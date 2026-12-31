package com.lunari.browser

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong

class SegmentedFetcher(
    private val url: String,
    private val headers: (URL) -> Map<String, String>,
    private val connections: Int = 6,
    private val segmentSize: Long = 2L * 1024 * 1024
) {

    private class Segment(var position: Long, val end: Long)

    val received = AtomicLong()

    @Volatile
    var total = -1L
        private set

    @Volatile
    var cancelled = false
        private set

    private val open: MutableSet<HttpURLConnection> = ConcurrentHashMap.newKeySet<HttpURLConnection>()

    fun cancel() {
        cancelled = true
        Thread { open.toList().forEach { it.disconnect() } }.start()
    }

    fun download(channel: FileChannel) {
        channel.truncate(0)
        val first = connect("bytes=0-")
        val size: Long
        try {
            val code = first.responseCode
            if (code != 200 && code != 206) throw IOException("HTTP $code")
            size = if (code == 206) rangeTotal(first) else first.contentLengthLong
            total = size
            if (code != 206 || size < segmentSize * 2) {
                copy(first, channel, Segment(0, if (size > 0) size else Long.MAX_VALUE))
                if (size > 0 && received.get() < size) throw IOException("Descarga incompleta")
                return
            }
        } finally {
            close(first)
        }
        parallel(channel, size)
    }

    private fun parallel(channel: FileChannel, size: Long) {
        val queue = ConcurrentLinkedQueue<Segment>()
        var start = 0L
        while (start < size) {
            val end = minOf(start + segmentSize, size)
            queue.add(Segment(start, end))
            start = end
        }
        val workers = (1..connections).map { Thread { work(channel, queue) }.apply { this.start() } }
        workers.forEach { it.join() }
        work(channel, queue)
        if (cancelled) throw IOException("Cancelada")
        if (queue.isNotEmpty() || received.get() < size) throw IOException("Descarga incompleta")
    }

    private fun work(channel: FileChannel, queue: ConcurrentLinkedQueue<Segment>) {
        var failures = 0
        while (!cancelled && failures < 4) {
            val segment = queue.poll() ?: return
            val before = segment.position
            try {
                val connection = connect("bytes=${segment.position}-${segment.end - 1}")
                try {
                    if (connection.responseCode != 206) throw IOException("HTTP ${connection.responseCode}")
                    val range = connection.getHeaderField("Content-Range").orEmpty()
                    if (!range.startsWith("bytes ${segment.position}-") || rangeTotal(connection) != total) {
                        throw IOException("Rango inesperado")
                    }
                    copy(connection, channel, segment)
                    if (segment.position < segment.end) throw IOException("Segmento incompleto")
                } finally {
                    close(connection)
                }
                failures = 0
            } catch (e: IOException) {
                queue.add(segment)
                if (segment.position == before) failures++
                if (!cancelled) Thread.sleep(500L * failures)
            }
        }
    }

    private fun copy(connection: HttpURLConnection, channel: FileChannel, segment: Segment) {
        val buffer = ByteArray(64 * 1024)
        connection.inputStream.use { input ->
            while (segment.position < segment.end) {
                if (cancelled) throw IOException("Cancelada")
                val wanted = minOf(buffer.size.toLong(), segment.end - segment.position).toInt()
                val read = input.read(buffer, 0, wanted)
                if (read < 0) break
                val data = ByteBuffer.wrap(buffer, 0, read)
                while (data.hasRemaining()) {
                    segment.position += channel.write(data, segment.position)
                }
                received.addAndGet(read.toLong())
            }
        }
    }

    private fun rangeTotal(connection: HttpURLConnection): Long =
        connection.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: -1L

    private fun connect(range: String): HttpURLConnection {
        var target = URL(url)
        repeat(8) {
            val connection = target.openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 20000
            connection.readTimeout = 30000
            headers(target).forEach { (name, value) -> connection.setRequestProperty(name, value) }
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.setRequestProperty("Range", range)
            open.add(connection)
            val code = connection.responseCode
            if (code !in listOf(301, 302, 303, 307, 308)) return connection
            val location = connection.getHeaderField("Location") ?: return connection
            close(connection)
            target = URL(target, location)
        }
        throw IOException("Demasiadas redirecciones")
    }

    private fun close(connection: HttpURLConnection) {
        open.remove(connection)
        connection.disconnect()
    }
}
