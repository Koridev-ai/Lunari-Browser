package com.lunari.browser

import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import android.text.format.Formatter
import android.webkit.MimeTypeMap
import android.widget.Toast
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

class MegaService : Service() {

    private class Target(val stream: OutputStream, val finish: (Boolean) -> Unit)

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val cancelled = ConcurrentHashMap.newKeySet<Int>()
    private var pending = 0
    private var wakeLock: PowerManager.WakeLock? = null

    private val notifications: NotificationManager
        get() = getSystemService(NotificationManager::class.java)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Descargas", NotificationManager.IMPORTANCE_LOW)
        )
        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lunari:mega")
            .apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L)
            }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            cancelled.add(intent.getIntExtra(EXTRA_ID, 0))
            if (pending == 0) stopSelf()
            return START_NOT_STICKY
        }
        val link = MegaApi.parse(intent?.getStringExtra(EXTRA_URL))
        if (link == null) {
            if (pending == 0) stopSelf()
            return START_NOT_STICKY
        }
        val id = nextId++
        val summary = progressNotification(id, "Carpeta de MEGA", "Preparando…", 0, true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(SUMMARY_ID, summary, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(SUMMARY_ID, summary)
        }
        pending++
        executor.execute { download(id, link) }
        return START_NOT_STICKY
    }

    private fun download(id: Int, link: MegaApi.Link) {
        val isCancelled = { id in cancelled }
        var title = "Carpeta de MEGA"
        var saved = 0
        var count = 0
        var error: String? = null
        try {
            val listing = MegaApi.list(link, isCancelled)
            title = listing.name
            count = listing.files.size
            val total = listing.files.sumOf { it.size }
            var done = 0L
            var shown = 0L
            for ((index, entry) in listing.files.withIndex()) {
                if (isCancelled()) break
                val report = { received: Long ->
                    val now = SystemClock.elapsedRealtime()
                    if (now - shown >= 1000) {
                        shown = now
                        val current = done + received
                        val detail = "${index + 1}/$count · ${Formatter.formatFileSize(this, current)} de " +
                            Formatter.formatFileSize(this, total)
                        val percent = if (total > 0) (current * 100 / total).toInt() else 0
                        notifications.notify(SUMMARY_ID, progressNotification(id, entry.name, detail, percent, false))
                    }
                }
                try {
                    save(link, entry, isCancelled, report)
                    saved++
                } catch (e: MegaException) {
                    if (e.message == QUOTA) throw e
                } catch (e: IOException) {
                }
                done += entry.size
            }
        } catch (e: MegaException) {
            error = e.message
        } catch (e: Exception) {
            error = "No se pudo descargar la carpeta"
        }
        val stopped = isCancelled()
        handler.post { finish(id, title, saved, count, if (stopped) "Cancelada" else error) }
    }

    private fun save(
        link: MegaApi.Link,
        entry: MegaApi.Entry,
        isCancelled: () -> Boolean,
        report: (Long) -> Unit
    ) {
        val target = create(entry)
        var success = false
        try {
            val cipher = MegaCrypto.contentCipher(entry.key)
            val mac = MegaCrypto.Mac(entry.key)
            val buffer = ByteArray(65536)
            var position = 0L
            var failures = 0
            while (position < entry.size) {
                if (isCancelled()) throw MegaException("Cancelado")
                try {
                    val base = MegaApi.downloadUrl(link.folder, entry.handle, isCancelled)
                    val connection = URL("$base/$position-${entry.size - 1}").openConnection() as HttpURLConnection
                    try {
                        connection.connectTimeout = 20000
                        connection.readTimeout = 30000
                        val status = connection.responseCode
                        if (status == 509) throw MegaException(QUOTA)
                        if (status != 200 && status != 206) throw IOException("HTTP $status")
                        connection.inputStream.use { input ->
                            while (position < entry.size) {
                                if (isCancelled()) throw MegaException("Cancelado")
                                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), entry.size - position).toInt())
                                if (read < 0) throw IOException("Incompleto")
                                val plain = cipher.update(buffer, 0, read) ?: continue
                                target.stream.write(plain)
                                mac.update(plain, plain.size)
                                position += read
                                failures = 0
                                report(position)
                            }
                        }
                    } finally {
                        connection.disconnect()
                    }
                } catch (e: IOException) {
                    if (++failures > 5) throw e
                    Thread.sleep(failures * 1000L)
                }
            }
            if (entry.size > 0 && !mac.matches()) throw MegaException("Archivo dañado")
            success = true
        } finally {
            try {
                target.stream.close()
            } finally {
                target.finish(success)
            }
        }
    }

    private fun create(entry: MegaApi.Entry): Target {
        val extension = entry.name.substringAfterLast('.', "").lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
        val folder = Environment.DIRECTORY_DOWNLOADS + "/" + entry.path
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, entry.name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, folder)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri: Uri = try {
                contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            } catch (e: Exception) {
                null
            } ?: throw IOException("No se pudo crear")
            val stream = contentResolver.openOutputStream(uri) ?: throw IOException("No se pudo abrir")
            return Target(stream) { success ->
                if (success) {
                    val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                    contentResolver.update(uri, done, null, null)
                } else {
                    contentResolver.delete(uri, null, null)
                }
            }
        }
        val directory = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), entry.path)
        directory.mkdirs()
        var file = File(directory, entry.name)
        var copy = 1
        val base = entry.name.substringBeforeLast('.')
        val suffix = if (entry.name.contains('.')) "." + entry.name.substringAfterLast('.') else ""
        while (file.exists()) file = File(directory, "$base (${copy++})$suffix")
        val result = file
        return Target(result.outputStream()) { success ->
            if (success) {
                MediaScannerConnection.scanFile(this, arrayOf(result.absolutePath), arrayOf(mime), null)
            } else {
                result.delete()
            }
        }
    }

    private fun progressNotification(id: Int, title: String, detail: String, percent: Int, unknown: Boolean): Notification {
        val cancel = PendingIntent.getService(
            this,
            id,
            Intent(this, MegaService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(detail)
            .setProgress(100, percent, unknown)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Cancelar", cancel).build())
            .build()
    }

    private fun finish(id: Int, title: String, saved: Int, count: Int, error: String?) {
        pending--
        cancelled.remove(id)
        val text = when {
            error != null -> "$error · $saved de $count guardados"
            saved == count -> "Descarga completa · $count archivos"
            else -> "$saved de $count guardados, ${count - saved} fallaron"
        }
        val open = PendingIntent.getActivity(
            this,
            id,
            Intent(DownloadManager.ACTION_VIEW_DOWNLOADS),
            PendingIntent.FLAG_IMMUTABLE
        )
        notifications.notify(
            id,
            Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        )
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
        if (pending == 0) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        executor.shutdownNow()
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "url"
        private const val EXTRA_ID = "id"
        private const val ACTION_CANCEL = "com.lunari.browser.CANCEL_MEGA"
        private const val CHANNEL = "descargas"
        private const val SUMMARY_ID = 2
        private const val QUOTA = "Límite de transferencia de MEGA alcanzado"
        private var nextId = 5000
    }
}
