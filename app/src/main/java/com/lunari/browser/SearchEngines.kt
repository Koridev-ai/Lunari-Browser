package com.lunari.browser

import android.content.Context

data class SearchEngine(val id: String, val name: String, val url: String)

object SearchEngines {

    private const val PREFS = "lunari"
    private const val KEY = "engine"

    val options = listOf(
        SearchEngine("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q="),
        SearchEngine("google", "Google", "https://www.google.com/search?q="),
        SearchEngine("brave", "Brave Search", "https://search.brave.com/search?q="),
        SearchEngine("bing", "Bing", "https://www.bing.com/search?q=")
    )

    fun current(context: Context): SearchEngine {
        val id = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        return options.firstOrNull { it.id == id } ?: options.first()
    }

    fun select(context: Context, engine: SearchEngine) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, engine.id)
            .apply()
    }
}
