package com.lunari.browser

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

object SiteStore {

    private const val PREFS = "lunari"
    private const val KEY = "visits"
    private const val MIN_VISITS = 3
    private const val MAX_SITES = 8
    private const val MAX_STORED = 200
    private const val KEEP_STORED = 100
    private const val PINNED_KEY = "pinned"
    const val MAX_PINNED = 12

    private val DEFAULTS = setOf("youtube.com", "github.com")

    private fun normalize(host: String): String =
        host.lowercase().removePrefix("www.").removePrefix("m.")

    private fun load(context: Context): JSONObject {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        return try {
            JSONObject(raw ?: "{}")
        } catch (e: Exception) {
            JSONObject()
        }
    }

    fun record(context: Context, url: String?) {
        val uri = Uri.parse(url ?: return)
        if (uri.scheme != "http" && uri.scheme != "https") return
        val host = normalize(uri.host ?: return)
        if (!host.contains('.')) return
        val json = load(context)
        json.put(host, json.optInt(host, 0) + 1)
        if (json.length() > MAX_STORED) {
            val keep = json.keys().asSequence()
                .sortedByDescending { json.optInt(it) }
                .take(KEEP_STORED)
                .toSet()
            json.keys().asSequence().toList().forEach { if (it !in keep) json.remove(it) }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, json.toString())
            .apply()
    }

    fun pinned(context: Context): JSONArray {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PINNED_KEY, null)
        return try {
            JSONArray(raw ?: "[]")
        } catch (e: Exception) {
            JSONArray()
        }
    }

    fun pinnedName(context: Context, url: String): String? {
        val list = pinned(context)
        val index = indexOfPinned(list, url)
        return if (index < 0) null else list.getJSONObject(index).optString("name")
    }

    fun pin(context: Context, url: String, name: String) {
        val list = pinned(context)
        if (list.length() >= MAX_PINNED || indexOfPinned(list, url) >= 0) return
        list.put(JSONObject().put("url", url).put("name", name))
        savePinned(context, list)
    }

    fun unpin(context: Context, url: String) {
        val list = pinned(context)
        val index = indexOfPinned(list, url)
        if (index < 0) return
        list.remove(index)
        savePinned(context, list)
    }

    private fun indexOfPinned(list: JSONArray, url: String): Int =
        (0 until list.length()).firstOrNull { list.optJSONObject(it)?.optString("url") == url } ?: -1

    private fun savePinned(context: Context, list: JSONArray) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(PINNED_KEY, list.toString())
            .apply()
    }

    fun frequent(context: Context): JSONArray {
        val json = load(context)
        val hosts = json.keys().asSequence()
            .filter { it !in DEFAULTS && json.optInt(it) >= MIN_VISITS }
            .sortedByDescending { json.optInt(it) }
            .take(MAX_SITES)
            .toList()
        return JSONArray(hosts)
    }
}
