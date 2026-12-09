package com.lunari.browser

import android.Manifest
import android.app.Activity
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.WebView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class Downloader(private val activity: Activity, private val current: () -> WebView) {

    private class Pending(
        val url: String,
        val userAgent: String?,
        val contentDisposition: String?,
        val mimeType: String?
    )

    private val handler = Handler(Looper.getMainLooper())
    private val nonces = ConcurrentHashMap.newKeySet<String>()
    private var pending: Pending? = null
    private var askedNotifications = false

    fun attach(view: WebView) {
        view.addJavascriptInterface(Bridge(), BRIDGE)
    }

    fun enqueue(url: String?, userAgent: String?, contentDisposition: String?, mimeType: String?) {
        if (url.isNullOrBlank()) return
        val request = Pending(url, userAgent, contentDisposition, mimeType)
        if (!hasStorageAccess()) {
            pending = request
            requestPermissions()
            return
        }
        askNotificationsOnce()
        run(request)
    }

    fun onPermissionResult(requestCode: Int) {
        if (requestCode != REQUEST_CODE) return
        val request = pending ?: return
        pending = null
        if (hasStorageAccess()) {
            run(request)
        } else {
            toast("Permiso de almacenamiento denegado")
        }
    }

    private fun hasStorageAccess(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return true
        return activity.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun requestPermissions() {
        val list = mutableListOf<String>()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            list.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && needsNotificationPermission()) {
            askedNotifications = true
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (list.isEmpty()) return
        activity.requestPermissions(list.toTypedArray(), REQUEST_CODE)
    }

    private fun needsNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        return activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
    }

    private fun askNotificationsOnce() {
        if (askedNotifications || !needsNotificationPermission()) return
        askedNotifications = true
        activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_CODE)
    }

    private fun run(request: Pending) {
        val url = request.url
        when {
            url.startsWith("blob:") -> fetchBlob(request)
            url.startsWith("data:") -> saveDataUrl(request)
            url.startsWith("http://") || url.startsWith("https://") -> startManagerDownload(request)
            else -> toast("No se puede descargar este enlace")
        }
    }

    private fun startManagerDownload(request: Pending) {
        try {
            val name = URLUtil.guessFileName(request.url, request.contentDisposition, request.mimeType)
            val dm = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val req = DownloadManager.Request(Uri.parse(request.url)).apply {
                if (!request.mimeType.isNullOrBlank()) setMimeType(request.mimeType)
                CookieManager.getInstance().getCookie(request.url)?.let { addRequestHeader("Cookie", it) }
                if (!request.userAgent.isNullOrBlank()) addRequestHeader("User-Agent", request.userAgent)
                current().url?.takeIf { it.startsWith("http") }?.let { addRequestHeader("Referer", it) }
                setTitle(name)
                setDescription(Uri.parse(request.url).host ?: "")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                allowScanningByMediaScanner()
            }
            dm.enqueue(req)
            toast("Descargando $name")
        } catch (e: Exception) {
            toast("No se pudo iniciar la descarga")
        }
    }

    private fun fetchBlob(request: Pending) {
        val nonce = UUID.randomUUID().toString()
        nonces.add(nonce)
        val name = URLUtil.guessFileName(request.url, request.contentDisposition, request.mimeType)
        val script = """
            (function () {
              var x = new XMLHttpRequest();
              x.open('GET', ${JSONObject.quote(request.url)});
              x.responseType = 'blob';
              x.onload = function () {
                var r = new FileReader();
                r.onloadend = function () {
                  var s = String(r.result);
                  $BRIDGE.save(
                    ${JSONObject.quote(nonce)},
                    s.substring(s.indexOf(',') + 1),
                    x.response.type || ${JSONObject.quote(request.mimeType ?: "application/octet-stream")},
                    ${JSONObject.quote(name)}
                  );
                };
                r.readAsDataURL(x.response);
              };
              x.onerror = function () { $BRIDGE.fail(${JSONObject.quote(nonce)}); };
              x.send();
            })();
        """.trimIndent()
        current().evaluateJavascript(script, null)
    }

    private fun saveDataUrl(request: Pending) {
        Thread {
            try {
                val url = request.url
                val comma = url.indexOf(',')
                if (comma < 0) throw IllegalArgumentException()
                val header = url.substring(5, comma)
                val payload = url.substring(comma + 1)
                val isBase64 = header.endsWith(";base64")
                val mime = header.substringBefore(';').ifBlank { request.mimeType ?: "application/octet-stream" }
                val bytes = if (isBase64) {
                    Base64.decode(payload, Base64.DEFAULT)
                } else {
                    URLDecoder.decode(payload, "UTF-8").toByteArray()
                }
                val name = URLUtil.guessFileName(null, request.contentDisposition, mime)
                write(name, mime, bytes)
            } catch (e: Exception) {
                toast("No se pudo guardar el archivo")
            }
        }.start()
    }

    private fun write(name: String, mime: String, bytes: ByteArray) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = activity.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException()
                resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw IllegalStateException()
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            } else {
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                dir.mkdirs()
                val file = uniqueFile(dir, name)
                file.outputStream().use { it.write(bytes) }
                MediaScannerConnection.scanFile(activity, arrayOf(file.absolutePath), arrayOf(mime), null)
            }
            toast("Guardado en Descargas: $name")
        } catch (e: Exception) {
            toast("No se pudo guardar el archivo")
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var file = File(dir, name)
        if (!file.exists()) return file
        val base = name.substringBeforeLast('.', name)
        val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
        var i = 1
        while (file.exists()) {
            file = File(dir, "$base ($i)$ext")
            i++
        }
        return file
    }

    private fun toast(message: String) {
        handler.post { Toast.makeText(activity, message, Toast.LENGTH_SHORT).show() }
    }

    private inner class Bridge {
        @JavascriptInterface
        fun save(nonce: String, base64: String, mime: String, name: String) {
            if (!nonces.remove(nonce)) return
            try {
                write(name, mime, Base64.decode(base64, Base64.DEFAULT))
            } catch (e: Exception) {
                toast("No se pudo guardar el archivo")
            }
        }

        @JavascriptInterface
        fun fail(nonce: String) {
            if (nonces.remove(nonce)) toast("No se pudo descargar el archivo")
        }
    }

    companion object {
        const val REQUEST_CODE = 4101
        private const val NOTIFICATION_CODE = 4102
        private const val BRIDGE = "LunariDownloader"
    }
}
