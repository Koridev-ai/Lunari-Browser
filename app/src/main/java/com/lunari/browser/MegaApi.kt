package com.lunari.browser

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicLong

class MegaException(message: String) : Exception(message)

object MegaApi {

    class Link(val folder: String, val key: String, val selected: String?)

    class Entry(val handle: String, val path: String, val name: String, val size: Long, val key: MegaCrypto.FileKey)

    class Listing(val name: String, val files: List<Entry>)

    private class Node(
        val handle: String,
        val parent: String,
        val folder: Boolean,
        val name: String,
        val size: Long,
        val raw: ByteArray
    )

    private const val ENDPOINT = "https://g.api.mega.co.nz/cs"
    private val sequence = AtomicLong(System.currentTimeMillis() % 1000000000L)
    private val hosts = setOf("mega.nz", "mega.co.nz", "mega.app")
    private val modern = Regex("^/folder/([A-Za-z0-9_-]{8})$")
    private val modernFragment = Regex("^([A-Za-z0-9_-]{22})(?:/(?:folder|file)/([A-Za-z0-9_-]{8}))?")
    private val legacy = Regex("^F!([A-Za-z0-9_-]{8})!([A-Za-z0-9_-]{22})(?:[!?]([A-Za-z0-9_-]{8}))?")

    fun parse(url: String?): Link? {
        val uri = try {
            java.net.URI(url ?: return null)
        } catch (e: Exception) {
            return null
        }
        if (uri.host?.removePrefix("www.") !in hosts) return null
        val fragment = uri.rawFragment ?: return null
        legacy.find(fragment)?.let {
            return Link(it.groupValues[1], it.groupValues[2], it.groupValues[3].ifEmpty { null })
        }
        val folder = modern.find(uri.path ?: "") ?: return null
        val match = modernFragment.find(fragment) ?: return null
        return Link(folder.groupValues[1], match.groupValues[1], match.groupValues[2].ifEmpty { null })
    }

    fun list(link: Link, cancelled: () -> Boolean): Listing {
        val command = JSONObject().put("a", "f").put("c", 1).put("ca", 1).put("r", 1)
        val array = call(link.folder, command, cancelled).getJSONArray("f")
        val folderKey = MegaCrypto.decode(link.key)
        val nodes = LinkedHashMap<String, Node>()
        for (i in 0 until array.length()) {
            val node = decrypt(array.getJSONObject(i), folderKey) ?: continue
            nodes[node.handle] = node
        }
        val root = nodes.values.firstOrNull { it.folder && it.parent !in nodes }
            ?: throw MegaException("No se pudo leer la carpeta, revisa que el enlace tenga la clave")
        val selected = link.selected?.let { nodes[it] }
        if (link.selected != null && selected == null) throw MegaException("Ese elemento ya no está en la carpeta")
        val top = selected ?: root
        val files = mutableListOf<Entry>()
        for (node in nodes.values) {
            if (node.folder) continue
            val chain = mutableListOf<Node>()
            var current: Node? = node
            while (current != null && current.handle != top.handle && chain.size < 64) {
                chain.add(current)
                current = nodes[current.parent]
            }
            if (current?.handle != top.handle) continue
            val parts = mutableListOf(safe(root.name))
            if (top.handle != root.handle && top.folder) parts.add(safe(top.name))
            chain.drop(1).asReversed().forEach { parts.add(safe(it.name)) }
            files.add(Entry(node.handle, parts.joinToString("/"), safe(node.name), node.size, MegaCrypto.fileKey(node.raw)))
        }
        files.sortWith(compareBy<Entry> { it.path.lowercase() }.thenBy { it.name.lowercase() })
        return Listing(if (top.folder) top.name else root.name, files)
    }

    fun downloadUrl(folder: String, handle: String, cancelled: () -> Boolean): String {
        val command = JSONObject().put("a", "g").put("g", 1).put("ssl", 2).put("n", handle)
        val url = call(folder, command, cancelled).optString("g")
        if (url.isEmpty()) throw MegaException("MEGA no entregó el archivo")
        return url
    }

    private fun decrypt(json: JSONObject, folderKey: ByteArray): Node? {
        return try {
            val type = json.getInt("t")
            if (type != 0 && type != 1) return null
            val encrypted = MegaCrypto.decode(json.getString("k").substringBefore('/').substringAfter(':'))
            val raw = MegaCrypto.decryptKey(encrypted, folderKey)
            if (raw.size != if (type == 0) 32 else 16) return null
            val key = if (type == 0) MegaCrypto.fileKey(raw).aes else raw
            val text = MegaCrypto.attributes(MegaCrypto.decode(json.getString("a")), key) ?: return null
            val name = JSONObject(text).getString("n")
            Node(json.getString("h"), json.optString("p"), type == 1, name, json.optLong("s"), raw)
        } catch (e: Exception) {
            null
        }
    }

    private fun safe(name: String): String {
        val clean = name.replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1F]"), "_").trim().trim('.')
        if (clean.isEmpty()) return "sin nombre"
        if (clean.length <= 120) return clean
        val extension = clean.substringAfterLast('.', "").takeIf { it.length in 1..10 }
        return if (extension == null) clean.take(120) else clean.take(119 - extension.length) + "." + extension
    }

    private fun call(folder: String, command: JSONObject, cancelled: () -> Boolean): JSONObject {
        val body = JSONArray().put(command).toString().toByteArray()
        val url = URL("$ENDPOINT?id=${sequence.incrementAndGet()}&n=$folder")
        var proof: String? = null
        var wait = 500L
        repeat(7) {
            if (cancelled()) throw MegaException("Cancelado")
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 20000
                connection.readTimeout = 30000
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                proof?.let { connection.setRequestProperty("X-Hashcash", it) }
                connection.outputStream.use { it.write(body) }
                val status = connection.responseCode
                if (status == 402) {
                    val challenge = connection.getHeaderField("X-Hashcash")
                        ?: throw MegaException("MEGA rechazó la petición")
                    proof = MegaCrypto.solveHashcash(challenge, cancelled)
                        ?: throw MegaException("No se pudo completar la verificación de MEGA")
                } else if (status == 200) {
                    val text = connection.inputStream.bufferedReader().use { it.readText() }.trim()
                    val first = if (text.startsWith("[")) JSONArray(text).get(0) else text.toIntOrNull()
                    if (first is JSONObject) return first
                    val code = (first as? Number)?.toInt() ?: 0
                    if (code != -3 && code != -4) throw MegaException(describe(code))
                    Thread.sleep(wait)
                    wait *= 2
                } else {
                    Thread.sleep(wait)
                    wait *= 2
                }
            } catch (e: IOException) {
                Thread.sleep(wait)
                wait *= 2
            } finally {
                connection.disconnect()
            }
        }
        throw MegaException("MEGA no responde, inténtalo más tarde")
    }

    private fun describe(code: Int): String = when (code) {
        -9 -> "El enlace ya no existe"
        -11 -> "Sin acceso a esta carpeta"
        -16 -> "El enlace fue bloqueado por MEGA"
        -17 -> "Límite de transferencia de MEGA alcanzado"
        -18 -> "MEGA no está disponible ahora"
        else -> "Error de MEGA ($code)"
    }
}
