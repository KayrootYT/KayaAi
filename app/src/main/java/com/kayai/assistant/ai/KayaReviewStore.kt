package com.kayai.assistant.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Local review-only summary for shopping/trip tasks. */
object KayaReviewStore {
    private const val PREFS = "kayai_task_reviews"
    private const val KEY = "latest"

    data class Review(
        val kind: String,
        val title: String,
        val lines: List<String>,
        val approved: Boolean,
    )

    fun save(context: Context, kind: String, title: String, lines: List<String>) {
        val array = JSONArray()
        lines.take(12).forEach { line -> array.put(line.take(300)) }
        val json = JSONObject()
            .put("kind", kind.take(20))
            .put("title", title.take(160))
            .put("lines", array)
            .put("approved", false)
            .put("at", System.currentTimeMillis())
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, json.toString()).commit()
    }

    fun latest(context: Context): Review? {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return null
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val arr = o.optJSONArray("lines") ?: JSONArray()
        val lines = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { v -> v.isNotBlank() } }
        return Review(o.optString("kind"), o.optString("title"), lines, o.optBoolean("approved", false))
    }

    fun approve(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY, "{}") ?: "{}"
        val o = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
        o.put("approved", true)
        prefs.edit().putString(KEY, o.toString()).commit()
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY).commit()
    }
}
