package com.kayai.assistant.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Bounded local cards for shopping/trip search results. */
object KayaResultStore {
    private const val PREFS = "kayai_task_results"
    private const val KEY = "cards"
    private const val MAX = 30

    data class Card(
        val title: String,
        val subtitle: String,
        val url: String,
        val kind: String,
    )

    fun add(context: Context, kind: String, title: String, subtitle: String, url: String = "") {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val old = runCatching { JSONArray(prefs.getString(KEY, "[]")) }.getOrElse { JSONArray() }
        val next = JSONArray()
        next.put(JSONObject()
            .put("kind", kind.take(20))
            .put("title", title.take(160))
            .put("subtitle", subtitle.take(300))
            .put("url", url.take(500))
            .put("at", System.currentTimeMillis()))
        for (i in 0 until old.length()) {
            if (next.length() >= MAX) break
            next.put(old.optJSONObject(i))
        }
        prefs.edit().putString(KEY, next.toString()).commit()
    }

    fun all(context: Context): List<Card> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val array = runCatching { JSONArray(prefs.getString(KEY, "[]")) }.getOrElse { JSONArray() }
        return (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            Card(
                title = o.optString("title"),
                subtitle = o.optString("subtitle"),
                url = o.optString("url"),
                kind = o.optString("kind"),
            )
        }
    }

    fun isSafePublicResult(url: String): Boolean {
        val lower = url.lowercase()
        if (!lower.startsWith("https://")) return false
        val commitTerms = listOf("checkout", "payment", "paynow", "buy-now", "place-order", "confirm-booking")
        return commitTerms.none { it in lower }
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY).commit()
    }
}
