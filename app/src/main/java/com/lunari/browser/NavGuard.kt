package com.lunari.browser

import android.content.Context
import android.net.Uri

object NavGuard {

    private const val PREFS = "lunari"
    private const val KEY = "block_auto_redirects"
    private val INERT_SCHEMES = setOf("about", "data", "blob", "javascript", "file")

    @Volatile
    var enabled: Boolean = true
        private set

    @Volatile
    private var allowedUrl: String? = null

    fun init(context: Context) {
        enabled = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)
    }

    fun setEnabled(context: Context, on: Boolean) {
        enabled = on
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY, on)
            .apply()
    }

    fun allow(url: String) {
        allowedUrl = url
    }

    fun shouldBlockPage(target: Uri, current: Uri?, hasGesture: Boolean, isRedirect: Boolean): Boolean {
        if (!enabled || hasGesture || isRedirect) return false
        if (target.toString() == allowedUrl) return false
        val from = current ?: return false
        val fromScheme = from.scheme
        if (fromScheme != "http" && fromScheme != "https") return false
        if (LinkBypass.matches(from)) return false
        val fromHost = from.host ?: return false
        val toHost = target.host ?: return false
        return AdBlocker.site(toHost) != AdBlocker.site(fromHost)
    }

    fun shouldBlockExternal(scheme: String, hasGesture: Boolean): Boolean =
        enabled && !hasGesture && scheme !in INERT_SCHEMES
}
