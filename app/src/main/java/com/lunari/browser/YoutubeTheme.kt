package com.lunari.browser

import android.content.Context
import android.webkit.CookieManager

object YoutubeTheme {

    private const val PREFS = "lunari"
    private const val KEY = "youtube_dark"
    private const val URL = "https://www.youtube.com"

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun set(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY, on)
            .apply()
        write(on)
    }

    fun apply(context: Context) {
        write(enabled(context))
    }

    private fun write(on: Boolean) {
        val manager = CookieManager.getInstance()
        val existing = manager.getCookie(URL) ?: ""
        val pref = existing.split(";")
            .map { it.trim() }
            .firstOrNull { it.startsWith("PREF=") }
            ?.removePrefix("PREF=")
            ?: ""
        val parts = pref.split("&")
            .filter { it.isNotEmpty() && !it.startsWith("f6=") }
            .toMutableList()
        if (on) parts.add("f6=400")
        val cookie = if (parts.isEmpty()) {
            "PREF=; Domain=.youtube.com; Path=/; Max-Age=0; Secure"
        } else {
            "PREF=" + parts.joinToString("&") + "; Domain=.youtube.com; Path=/; Max-Age=31536000; Secure"
        }
        manager.setCookie(URL, cookie)
        manager.flush()
    }
}
