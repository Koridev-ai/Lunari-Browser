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
