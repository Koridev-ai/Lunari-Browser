package com.lunari.browser

import android.annotation.TargetApi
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
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import android.text.format.Formatter
import android.webkit.CookieManager
import android.widget.Toast
import java.io.FileOutputStream
import java.net.URL

@TargetApi(Build.VERSION_CODES.Q)
class DownloadService : Service() {

    private class Job(
        val url: String,
        val name: String,
        val mime: String,
        val userAgent: String?,
        val referer: String?
    )

    private val handler = Handler(Looper.getMainLooper())
    private val active = mutableMapOf<Int, SegmentedFetcher>()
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
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lunari:descargas")
            .apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L)
            }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            active[intent.getIntExtra(EXTRA_ID, 0)]?.cancel()
            if (active.isEmpty()) stopSelf()
            return START_NOT_STICKY
        }
        val url = intent?.getStringExtra(EXTRA_URL)
        val name = intent?.getStringExtra(EXTRA_NAME)
        if (url == null || name == null) {
            if (active.isEmpty()) stopSelf()
            return START_NOT_STICKY
        }
        val summary = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Lunari está descargando")
            .setOngoing(true)
            .build()
        startForeground(SUMMARY_ID, summary, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        start(
            Job(
                url,
                name,
                intent.getStringExtra(EXTRA_MIME) ?: "application/octet-stream",
                intent.getStringExtra(EXTRA_USER_AGENT),
                intent.getStringExtra(EXTRA_REFERER)
            )
        )
        return START_NOT_STICKY
    }

    private fun headers(job: Job, target: URL): Map<String, String> {
        val result = mutableMapOf<String, String>()
        job.userAgent?.let { result["User-Agent"] = it }
        job.referer?.let { result["Referer"] = it }
        CookieManager.getInstance().getCookie(target.toString())?.let { result["Cookie"] = it }
        return result
    }

    private fun start(job: Job) {
        val id = nextId++
        val fetcher = SegmentedFetcher(job.url, { headers(job, it) })
        active[id] = fetcher

        val ticker = object : Runnable {
            private var last = 0L

            override fun run() {
                if (id !in active) return
                val now = fetcher.received.get()
                showProgress(id, job.name, now, fetcher.total, now - last)
                last = now
                handler.postDelayed(this, 1000)
            }
        }
        handler.post(ticker)

        Thread {
            var uri: Uri? = null
            var success = false
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, job.name)
                    put(MediaStore.Downloads.MIME_TYPE, job.mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val target = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException()
                uri = target
                val descriptor = contentResolver.openFileDescriptor(target, "rw") ?: throw IllegalStateException()
                descriptor.use { file ->
                    FileOutputStream(file.fileDescriptor).use { fetcher.download(it.channel) }
                }
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                contentResolver.update(target, done, null, null)
                success = true
            } catch (e: Exception) {
                uri?.let { contentResolver.delete(it, null, null) }
            }
            handler.post { finish(id, job, fetcher, success) }
        }.start()
    }

    private fun showProgress(id: Int, name: String, received: Long, total: Long, speed: Long) {
        val percent = if (total > 0) (received * 100 / total).toInt() else 0
        val detail = Formatter.formatFileSize(this, received) +
            (if (total > 0) " de " + Formatter.formatFileSize(this, total) else "") +
            " · " + Formatter.formatFileSize(this, speed) + "/s"
        val cancel = PendingIntent.getService(
            this,
            id,
            Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(name)
            .setContentText(detail)
            .setProgress(100, percent, total <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Cancelar", cancel).build())
            .build()
        notifications.notify(id, notification)
    }

    private fun finish(id: Int, job: Job, fetcher: SegmentedFetcher, success: Boolean) {
        active.remove(id)
        notifications.cancel(id)
        if (success) {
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
                    .setContentTitle(job.name)
                    .setContentText("Descarga completa")
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build()
            )
            Toast.makeText(this, "Guardado en Descargas: ${job.name}", Toast.LENGTH_SHORT).show()
        } else if (!fetcher.cancelled) {
            useSystemDownloader(job)
        }
        if (active.isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun useSystemDownloader(job: Job) {
        try {
            val request = DownloadManager.Request(Uri.parse(job.url)).apply {
                setMimeType(job.mime)
                headers(job, URL(job.url)).forEach { (name, value) -> addRequestHeader(name, value) }
                setTitle(job.name)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, job.name)
            }
            (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            Toast.makeText(this, "Reintentando con el descargador de Android", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "No se pudo descargar ${job.name}", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        active.values.forEach { it.cancel() }
        active.clear()
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_NAME = "name"
        const val EXTRA_MIME = "mime"
        const val EXTRA_USER_AGENT = "user_agent"
        const val EXTRA_REFERER = "referer"
        private const val EXTRA_ID = "id"
        private const val ACTION_CANCEL = "com.lunari.browser.CANCEL_DOWNLOAD"
        private const val CHANNEL = "descargas"
        private const val SUMMARY_ID = 1
        private var nextId = 100
    }
}
