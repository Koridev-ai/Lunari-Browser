package com.lunari.browser

import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

object MegaCrypto {

    class FileKey(val aes: ByteArray, val nonce: ByteArray, val mac: ByteArray)

    private const val TOKEN_BYTES = 48
    private const val TOKEN_REPEATS = 262144

    fun decode(text: String): ByteArray =
        Base64.getUrlDecoder().decode(text.replace('+', '-').replace('/', '_').trimEnd('='))

    fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun decryptKey(data: ByteArray, key: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        return cipher.doFinal(data)
    }

    fun fileKey(node: ByteArray): FileKey {
        val aes = ByteArray(16) { (node[it].toInt() xor node[it + 16].toInt()).toByte() }
        return FileKey(aes, node.copyOfRange(16, 24), node.copyOfRange(24, 32))
    }

    fun attributes(data: ByteArray, key: ByteArray): String? {
        if (data.isEmpty() || data.size % 16 != 0) return null
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ByteArray(16)))
        val text = String(cipher.doFinal(data), Charsets.UTF_8).trimEnd('\u0000')
        return if (text.startsWith("MEGA{")) text.substring(4) else null
    }

    fun contentCipher(key: FileKey): Cipher {
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key.aes, "AES"), IvParameterSpec(key.nonce.copyOf(16)))
        return cipher
    }

    class Mac(private val key: FileKey) {
        private val secret = SecretKeySpec(key.aes, "AES")
        private val chunkIv = IvParameterSpec(key.nonce + key.nonce)
        private val chunk = Cipher.getInstance("AES/CBC/NoPadding")
        private val outer = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secret) }
        private var total = ByteArray(16)
        private var last = ByteArray(16)
        private var index = 1
        private var filled = 0

        init {
            chunk.init(Cipher.ENCRYPT_MODE, secret, chunkIv)
        }

        private fun limit(): Int = minOf(index, 8) * 131072

        fun update(data: ByteArray, length: Int) {
            var offset = 0
            while (offset < length) {
                val take = minOf(length - offset, limit() - filled)
                keep(chunk.update(data, offset, take))
                filled += take
                offset += take
                if (filled == limit()) close()
            }
        }

        private fun keep(output: ByteArray?) {
            if (output != null && output.size >= 16) last = output.copyOfRange(output.size - 16, output.size)
        }

        private fun close() {
            val rest = filled % 16
            keep(if (rest == 0) chunk.doFinal() else chunk.doFinal(ByteArray(16 - rest)))
            total = outer.doFinal(ByteArray(16) { (total[it].toInt() xor last[it].toInt()).toByte() })
            chunk.init(Cipher.ENCRYPT_MODE, secret, chunkIv)
            filled = 0
            index++
        }

        fun matches(): Boolean {
            if (filled > 0) close()
            val meta = ByteArray(8) {
                val base = if (it < 4) it else it + 4
                (total[base].toInt() xor total[base + 4].toInt()).toByte()
            }
            return meta.contentEquals(key.mac)
        }
    }

    fun solveHashcash(header: String, cancelled: () -> Boolean): String? {
        val parts = header.split(':')
        if (parts.size != 4 || parts[0].trim() != "1") return null
        val easiness = parts[1].trim().toIntOrNull()?.takeIf { it in 0..255 } ?: return null
        val token = parts[3].trim()
        val raw = try {
            decode(token)
        } catch (e: IllegalArgumentException) {
            return null
        }
        if (raw.size != TOKEN_BYTES) return null
        val threshold = (((easiness and 63) shl 1) + 1).toLong() shl ((easiness shr 6) * 7 + 3)
        val buffer = ByteArray(4 + TOKEN_BYTES * TOKEN_REPEATS)
        for (i in 0 until TOKEN_REPEATS) raw.copyInto(buffer, 4 + i * TOKEN_BYTES)
        val digest = MessageDigest.getInstance("SHA-256")
        var counter = 0
        while (!cancelled()) {
            for (i in 0 until 4) buffer[i] = (counter ushr (24 - i * 8)).toByte()
            val hash = digest.digest(buffer)
            var head = 0L
            for (i in 0 until 4) head = (head shl 8) or (hash[i].toLong() and 0xFF)
            if (head <= threshold) return "1:$token:${encode(buffer.copyOf(4))}"
            counter++
        }
        return null
    }
}
