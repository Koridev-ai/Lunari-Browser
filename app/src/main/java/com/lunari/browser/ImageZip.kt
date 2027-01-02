package com.lunari.browser

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.WebView
import android.widget.Toast
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object ImageZip {

    private const val MAX_IMAGES = 600
    private const val MAX_BYTES = 40 * 1024 * 1024
    private const val MIN_BYTES = 1024

    private val SCRIPT = """
        (function () {
          var found = [];
          var seen = {};
          function add(value) {
            if (!value) return;
            var url;
            try { url = new URL(value, document.baseURI).href; } catch (e) { return; }
            if (!/^(https?:|data:image\/)/i.test(url) || seen[url]) return;
            seen[url] = true;
            found.push(url);
          }
          function largest(set) {
            if (!set) return null;
            var best = null;
            var size = -1;
            var pattern = /\s*([^\s,][^\s]*[^\s,])(\s+[\d.]+[wx])?\s*(,|$)/g;
            var match;
            while ((match = pattern.exec(set)) !== null) {
              var value = parseFloat(match[2]) || 0;
              if (value > size) { size = value; best = match[1]; }
            }
            return best;
          }
          var file = /\.(jpe?g|png|webp|gif|avif|bmp)(\?|#|$)/i;
          document.querySelectorAll('img').forEach(function (img) {
            var link = img.closest('a[href]');
            if (link && file.test(link.href)) { add(link.href); return; }
            var full = largest(img.getAttribute('data-srcset') || img.getAttribute('srcset'));
            var lazy = img.getAttribute('data-original') || img.getAttribute('data-lazy-src') ||
              img.getAttribute('data-src');
            add(full || lazy || img.currentSrc || img.src);
          });
          document.querySelectorAll('a[href]').forEach(function (a) {
            if (file.test(a.href)) add(a.href);
          });
          document.querySelectorAll('video[poster]').forEach(function (v) { add(v.poster); });
          document.querySelectorAll('body *').forEach(function (el) {
            var bg = getComputedStyle(el).backgroundImage;
            if (!bg || bg === 'none') return;
            var pattern = /url\(["']?(.*?)["']?\)/g;
            var match;
            while ((match = pattern.exec(bg)) !== null) add(match[1]);
          });
          return found;
        })();
    """.trimIndent()

    fun start(activity: Activity, view: WebView, downloader: Downloader) {
        val page = view.url
        if (page == null || !(page.startsWith("http://") || page.startsWith("https://"))) {
            toast(activity, "Abre una página con imágenes")
            return
        }
        val agent = view.settings.userAgentString
        val title = view.title
        view.evaluateJavascript(SCRIPT) { result ->
            if (activity.isFinishing) return@evaluateJavascript
            val urls = parse(result)
            if (urls.isEmpty()) {
                toast(activity, "No se encontraron imágenes")
                return@evaluateJavascript
            }
            AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Descargar imágenes ✦")
                .setMessage("Se encontraron ${urls.size} imágenes. ¿Guardarlas en un ZIP?")
                .setPositiveButton("Descargar") { _, _ ->
                    downloader.withStorage { download(activity, urls, page, agent, zipName(title, page)) }
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    private fun parse(result: String?): List<String> = try {
        val array = JSONArray(result ?: "[]")
        (0 until minOf(array.length(), MAX_IMAGES)).map { array.getString(it) }
    } catch (e: Exception) {
        emptyList()
    }

    private fun zipName(title: String?, page: String): String {
        val raw = title?.takeIf { it.isNotBlank() } ?: Uri.parse(page).host ?: "imagenes"
        val clean = raw.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").trim().take(60).ifEmpty { "imagenes" }
        return "$clean ${System.currentTimeMillis() / 1000}.zip"
    }

    private fun download(activity: Activity, urls: List<String>, page: String, agent: String, name: String) {
        val cancelled = AtomicBoolean(false)
        val dialog = AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Descargando imágenes")
            .setMessage("0 / ${urls.size}")
            .setCancelable(false)
            .setNegativeButton("Cancelar") { _, _ -> cancelled.set(true) }
            .show()
        val app = activity.applicationContext

        Thread {
            var saved = 0
            var discard: (() -> Unit)? = null
            var success = false
            try {
                val output: OutputStream
                val publish: () -> Unit
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val resolver = app.contentResolver
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, name)
                        put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException()
                    discard = { resolver.delete(uri, null, null) }
                    output = resolver.openOutputStream(uri) ?: throw IllegalStateException()
                    publish = {
                        val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                        resolver.update(uri, done, null, null)
                    }
                } else {
                    val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    dir.mkdirs()
                    val file = File(dir, name)
                    discard = { file.delete() }
                    output = file.outputStream()
                    publish = {
                        MediaScannerConnection.scanFile(app, arrayOf(file.absolutePath), arrayOf("application/zip"), null)
                    }
                }

                ZipOutputStream(output.buffered()).use { zip ->
                    zip.setLevel(Deflater.NO_COMPRESSION)
                    for ((index, url) in urls.withIndex()) {
                        if (cancelled.get()) break
                        val bytes = try {
                            fetch(url, page, agent)
                        } catch (e: Exception) {
                            null
                        }
                        val extension = bytes?.let { extensionOf(it) }
                        if (bytes != null && extension != null) {
                            saved++
                            zip.putNextEntry(ZipEntry("imagen_%03d.%s".format(saved, extension)))
                            zip.write(bytes)
                            zip.closeEntry()
                        }
                        activity.runOnUiThread {
                            if (dialog.isShowing) dialog.setMessage("${index + 1} / ${urls.size}")
                        }
                    }
                }

                if (!cancelled.get() && saved > 0) {
                    publish()
                    success = true
                }
            } catch (e: Exception) {
                success = false
            }
            if (!success) {
                try {
                    discard?.invoke()
                } catch (e: Exception) {
                }
            }
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                if (dialog.isShowing) dialog.dismiss()
                toast(
                    activity,
                    when {
                        success -> "Guardado en Descargas: $name ($saved de ${urls.size})"
                        cancelled.get() -> "Descarga cancelada"
                        else -> "No se pudo crear el ZIP"
                    }
                )
            }
        }.start()
    }

    private fun fetch(url: String, page: String, agent: String): ByteArray? {
        if (url.startsWith("data:")) {
            val comma = url.indexOf(',')
            if (comma < 0) return null
            val payload = url.substring(comma + 1)
            val bytes = if (url.substring(0, comma).endsWith(";base64")) {
                Base64.decode(payload, Base64.DEFAULT)
            } else {
                URLDecoder.decode(payload.replace("+", "%2B"), "UTF-8").toByteArray()
            }
            return bytes.takeIf { it.size >= MIN_BYTES }
        }
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            connection.setRequestProperty("User-Agent", agent)
            connection.setRequestProperty("Referer", page)
            connection.setRequestProperty("Accept", "image/*,*/*;q=0.8")
            CookieManager.getInstance().getCookie(url)?.let { connection.setRequestProperty("Cookie", it) }
            if (connection.responseCode !in 200..299) return null
            return connection.inputStream.use { read(it) }
        } finally {
            connection.disconnect()
        }
    }

    private fun read(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16384)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            out.write(buffer, 0, count)
            if (out.size() > MAX_BYTES) return null
        }
        return out.toByteArray().takeIf { it.size >= MIN_BYTES }
    }

    private fun extensionOf(bytes: ByteArray): String? {
        val head = String(bytes, 0, minOf(bytes.size, 256), Charsets.ISO_8859_1)
        return when {
            head.startsWith("\u00FF\u00D8\u00FF") -> "jpg"
            head.startsWith("\u0089PNG") -> "png"
            head.startsWith("GIF8") -> "gif"
            head.startsWith("RIFF") && head.length >= 12 && head.substring(8, 12) == "WEBP" -> "webp"
            head.startsWith("BM") -> "bmp"
            head.length >= 12 && head.substring(4, 8) == "ftyp" &&
                (head.substring(8, 12) == "avif" || head.substring(8, 12) == "avis") -> "avif"
            head.contains("<svg") -> "svg"
            else -> null
        }
    }

    private fun toast(activity: Activity, message: String) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
    }
}
