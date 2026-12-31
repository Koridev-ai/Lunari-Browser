package com.lunari.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object TabStore {

    private const val PREFS = "lunari"
    private const val KEY = "open_tabs"
    private const val CURRENT_KEY = "current_tab"
    private const val FOLDER = "tabs"

    const val PREVIEW = "preview"
    const val ICON = "icon"

    class Saved(val id: Long, val url: String, val title: String)

    fun save(context: Context, tabs: List<Saved>, current: Int) {
        val list = JSONArray()
        tabs.forEach { list.put(JSONObject().put("id", it.id).put("url", it.url).put("title", it.title)) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, list.toString())
            .putInt(CURRENT_KEY, current)
            .apply()
    }

    fun load(context: Context): List<Saved> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        return try {
            val list = JSONArray(raw ?: "[]")
            (0 until list.length()).map {
                val item = list.getJSONObject(it)
                Saved(item.getLong("id"), item.optString("url"), item.optString("title"))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun current(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(CURRENT_KEY, 0)

    private fun file(context: Context, id: Long, kind: String): File =
        File(File(context.filesDir, FOLDER).apply { mkdirs() }, "$id-$kind.png")

    fun writeImage(context: Context, id: Long, kind: String, image: Bitmap) {
        try {
            file(context, id, kind).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } catch (e: Exception) {
        }
    }

    fun readImage(context: Context, id: Long, kind: String): Bitmap? =
        BitmapFactory.decodeFile(file(context, id, kind).path)

    fun delete(context: Context, id: Long) {
        file(context, id, PREVIEW).delete()
        file(context, id, ICON).delete()
    }
}
