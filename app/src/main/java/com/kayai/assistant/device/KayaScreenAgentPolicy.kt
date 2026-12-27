package com.kayai.assistant.device

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Per-app opt-in policy and bounded task history for Screen Agent.
 * Sensitive packages are always denied, even if a stale allow entry exists.
 */
object KayaScreenAgentPolicy {
    private const val PREFS = "kayai_screen_agent_policy"
    private const val ALLOW = "allowed_packages"
    private const val HISTORY = "task_history"
    private const val MAX_HISTORY = 100

    private val sensitiveTerms = listOf(
        "bank", "pay", "wallet", "upi", "otp", "password", "authenticator", "card",
        "phonepe", "paytm", "googlepay", "google.pay", "amazonpay"
    )

    fun isSensitivePackage(packageName: String): Boolean =
        sensitiveTerms.any { it in packageName.lowercase() }

    fun setAllowed(context: Context, packageName: String, allowed: Boolean) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val set = prefs.getStringSet(ALLOW, emptySet()).orEmpty().toMutableSet()
        if (allowed && !isSensitivePackage(packageName)) set.add(packageName.take(180))
        else set.remove(packageName.take(180))
        prefs.edit().putStringSet(ALLOW, set).apply()
    }

    /** Pure policy check shared by runtime enforcement and unit tests. */
    fun canAutomate(packageName: String, allowedPackages: Set<String>): Boolean =
        packageName.isNotBlank() &&
            !isSensitivePackage(packageName) &&
            packageName in allowedPackages

    fun isAllowed(context: Context, packageName: String): Boolean {
        val allowed = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(ALLOW, emptySet())
            .orEmpty()
        return canAutomate(packageName, allowed)
    }

    fun record(context: Context, task: String, status: String, step: String) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val history = runCatching {
            val raw = prefs.getString(HISTORY, "[]")
            JSONArray(raw)
        }.getOrElse { JSONArray() }
        val next = JSONArray()
        next.put(JSONObject()
            .put("at", System.currentTimeMillis())
            .put("task", task.take(240))
            .put("status", status.take(40))
            .put("step", step.take(180)))
        for (i in 0 until history.length()) {
            if (next.length() >= MAX_HISTORY) break
            next.put(history.optJSONObject(i))
        }
        prefs.edit().putString(HISTORY, next.toString()).commit()
    }

    fun history(context: Context): List<JSONObject> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val array = runCatching { JSONArray(prefs.getString(HISTORY, "[]")) }.getOrElse { JSONArray() }
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    }

    fun clearHistory(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(HISTORY).commit()
    }
}
