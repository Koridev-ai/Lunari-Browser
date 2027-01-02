package com.lunari.browser

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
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
import java.io.File
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object ImageZip {

    private const val MAX_IMAGES = 600
    private const val MAX_BYTES = 2L * 1024 * 1024 * 1024
    private const val MIN_BYTES = 1024
    private val VIDEO_TYPES = setOf("mp4", "webm", "ogv", "ts")
    private val VIDEO_PATH = Regex("\\.(mp4|webm|m4v|mov|ogv|m3u8)$", RegexOption.IGNORE_CASE)
    private val sniffed = WeakHashMap<WebView, ConcurrentHashMap<String, String>>()

    fun mediaFor(view: WebView): ConcurrentHashMap<String, String> =
        sniffed.getOrPut(view) { ConcurrentHashMap() }

    fun sniff(media: ConcurrentHashMap<String, String>, url: Uri, headers: Map<String, String>) {
        if (url.scheme != "http" && url.scheme != "https") return
        val ranged = headers.keys.any { it.equals("Range", ignoreCase = true) }
        val named = VIDEO_PATH.containsMatchIn(url.path ?: "")
        if (media.size < MAX_IMAGES && (ranged || named)) media[url.toString()] = headers["Referer"] ?: ""
    }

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
          var video = /\.(mp4|webm|m4v|mov|ogv|m3u8)(\?|#|$)/i;
          document.querySelectorAll('video, video source').forEach(function (v) {
            add(v.currentSrc);
            add(v.getAttribute('src'));
            add(v.getAttribute('data-src'));
          });
          document.querySelectorAll('a[href]').forEach(function (a) {
            if (video.test(a.href)) add(a.href);
          });
          document.querySelectorAll('meta[property^="og:video"]').forEach(function (m) {
            if (video.test(m.content)) add(m.content);
          });
          performance.getEntriesByType('resource').forEach(function (r) {
            if (video.test(r.name)) add(r.name);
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
            toast(activity, "Abre una página con fotos o videos")
            return
        }
        val agent = view.settings.userAgentString
        val title = view.title
        view.evaluateJavascript(SCRIPT) { result ->
            if (activity.isFinishing) return@evaluateJavascript
            val referers = HashMap(mediaFor(view))
            val urls = (parse(result) + referers.keys).distinct()
            if (urls.isEmpty()) {
                toast(activity, "No se encontraron fotos ni videos")
                return@evaluateJavascript
            }
            AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Descargar fotos y videos ✦")
                .setMessage("Se encontraron ${urls.size} archivos. ¿Guardarlos en un ZIP?")
                .setPositiveButton("Descargar") { _, _ ->
                    downloader.withStorage { download(activity, urls, referers, page, agent, zipName(title, page)) }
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

    private fun download(
        activity: Activity,
        urls: List<String>,
        referers: Map<String, String>,
        page: String,
        agent: String,
        name: String
    ) {
        val cancelled = AtomicBoolean(false)
        val dialog = AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Descargando archivos")
            .setMessage("0 / ${urls.size}")
            .setCancelable(false)
            .setNegativeButton("Cancelar") { _, _ -> cancelled.set(true) }
            .show()
        val app = activity.applicationContext

        Thread {
            var saved = 0
            var videos = 0
            val failures = mutableListOf<String>()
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
                        val temp = File.createTempFile("zip", null, app.cacheDir)
                        try {
                            val referer = referers[url]?.takeIf { it.isNotEmpty() } ?: page
                            val extension = try {
                                fetch(url, referer, agent, temp, cancelled)
                            } catch (e: Exception) {
                                val host = Uri.parse(url).host ?: "datos"
                                val file = Uri.parse(url).lastPathSegment?.takeLast(30) ?: ""
                                failures.add("$host $file: ${e.message ?: e.javaClass.simpleName}")
                                null
                            }
                            if (extension != null && !cancelled.get()) {
                                if (extension in VIDEO_TYPES) videos++
                                saved++
                                zip.putNextEntry(ZipEntry("archivo_%03d.%s".format(saved, extension)))
                                temp.inputStream().use { it.copyTo(zip) }
                                zip.closeEntry()
                            }
                        } finally {
                            temp.delete()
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
                if (cancelled.get()) {
                    toast(activity, "Descarga cancelada")
                    return@runOnUiThread
                }
                val summary = if (success) {
                    "Guardado en Descargas: $name\nArchivos: $saved (videos: $videos)"
                } else {
                    "No se pudo crear el ZIP"
                }
                report(activity, summary, failures)
            }
        }.start()
    }

    private fun report(activity: Activity, summary: String, failures: List<String>) {
        val detail = if (failures.isEmpty()) "" else "\n\nFallaron ${failures.size}:\n" + failures.take(15).joinToString("\n")
        val text = summary + detail
        AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Resultado")
            .setMessage(text)
            .setPositiveButton("Cerrar", null)
            .setNeutralButton("Copiar") { _, _ ->
                val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Lunari", text))
            }
            .show()
    }

    private fun fetch(
        url: String,
        referer: String,
        agent: String,
        target: File,
        cancelled: AtomicBoolean
    ): String? {
        if (url.startsWith("data:")) {
            val comma = url.indexOf(',')
            val payload = url.substring(comma + 1)
            val bytes = if (url.substring(0, comma).endsWith(";base64")) {
                Base64.decode(payload, Base64.DEFAULT)
            } else {
                URLDecoder.decode(payload.replace("+", "%2B"), "UTF-8").toByteArray()
            }
            target.writeBytes(bytes)
        } else {
            target.outputStream().use { save(url, referer, agent, it, cancelled) }
        }
        val head = headOf(target)
        return when {
            head.startsWith("#EXTM3U") -> stream(url, referer, agent, target, cancelled)
            target.length() < MIN_BYTES -> null
            else -> extensionOf(head) ?: error("formato no reconocido")
        }
    }

    private fun save(url: String, referer: String, agent: String, out: OutputStream, cancelled: AtomicBoolean) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            connection.setRequestProperty("User-Agent", agent)
            connection.setRequestProperty("Referer", referer)
            connection.setRequestProperty("Accept", "*/*")
            CookieManager.getInstance().getCookie(url)?.let { connection.setRequestProperty("Cookie", it) }
            val code = connection.responseCode
            check(code in 200..299) { "error HTTP $code" }
            connection.inputStream.use { input ->
                val buffer = ByteArray(65536)
                var total = 0L
                while (true) {
                    check(!cancelled.get())
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    check(total <= MAX_BYTES)
                    out.write(buffer, 0, count)
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun stream(
        url: String,
        referer: String,
        agent: String,
        target: File,
        cancelled: AtomicBoolean
    ): String {
        var base = url
        var lines = target.readLines().map { it.trim() }
        if (lines.any { it.startsWith("#EXT-X-STREAM-INF") }) {
            if (lines.any { it.startsWith("#EXT-X-MEDIA:") && it.contains("TYPE=AUDIO") && it.contains("URI=") }) {
                error("HLS con audio separado")
            }
            val bandwidth = Regex("[:,]BANDWIDTH=(\\d+)")
            var best: String? = null
            var top = -1L
            lines.forEachIndexed { index, line ->
                if (!line.startsWith("#EXT-X-STREAM-INF")) return@forEachIndexed
                val value = bandwidth.find(line)?.groupValues?.get(1)?.toLong() ?: 0L
                val next = lines.drop(index + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                if (next != null && value > top) {
                    top = value
                    best = next
                }
            }
            base = URL(URL(base), best ?: error("HLS sin calidades")).toString()
            target.outputStream().use { save(base, referer, agent, it, cancelled) }
            lines = target.readLines().map { it.trim() }
        }
        val encrypted = lines.any { it.startsWith("#EXT-X-KEY") && !it.contains("METHOD=NONE") }
        val ranged = lines.any { it.contains("BYTERANGE") }
        check(!encrypted) { "HLS cifrado" }
        check(!ranged) { "HLS por rangos no compatible" }
        check("#EXT-X-ENDLIST" in lines) { "transmisión en vivo" }
        val map = lines.firstOrNull { it.startsWith("#EXT-X-MAP") }
            ?.let { Regex("URI=\"([^\"]+)\"").find(it)?.groupValues?.get(1) }
        val parts = listOfNotNull(map) + lines.filter { it.isNotEmpty() && !it.startsWith("#") }
        check(parts.isNotEmpty()) { "HLS vacío" }
        target.outputStream().use { out ->
            parts.forEach {
                save(URL(URL(base), it).toString(), referer, agent, out, cancelled)
                check(target.length() <= MAX_BYTES)
            }
        }
        return if (map != null) "mp4" else "ts"
    }

    private fun headOf(file: File): String = file.inputStream().use { input ->
        val buffer = ByteArray(256)
        val count = input.read(buffer)
        if (count <= 0) "" else String(buffer, 0, count, Charsets.ISO_8859_1)
    }

    private fun extensionOf(head: String): String? {
        return when {
            head.startsWith("\u00FF\u00D8\u00FF") -> "jpg"
            head.startsWith("\u0089PNG") -> "png"
            head.startsWith("GIF8") -> "gif"
            head.startsWith("RIFF") && head.length >= 12 && head.substring(8, 12) == "WEBP" -> "webp"
            head.startsWith("BM") -> "bmp"
            head.length >= 12 && head.substring(4, 8) == "ftyp" &&
                (head.substring(8, 12) == "avif" || head.substring(8, 12) == "avis") -> "avif"
            head.length >= 12 && head.substring(4, 8) == "ftyp" -> "mp4"
            head.startsWith("\u001AE\u00DF\u00A3") -> "webm"
            head.startsWith("OggS") -> "ogv"
            head.contains("<svg") -> "svg"
            else -> null
        }
    }

    private fun toast(activity: Activity, message: String) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
    }
}
