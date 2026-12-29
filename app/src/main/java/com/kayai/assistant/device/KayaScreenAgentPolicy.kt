package com.kayai.assistant.device

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Safety policy and bounded task history for Screen Agent.
 * Like Maya, every normal app is controllable once Screen Agent is switched ON;
 * banking/UPI/finance packages stay blocked unconditionally, and the user can
 * optionally block specific apps from the settings picker.
 */
object KayaScreenAgentPolicy {
    private const val PREFS = "kayai_screen_agent_policy"
    private const val BLOCKED = "blocked_packages"
    private const val HISTORY = "task_history"
    private const val MAX_HISTORY = 100

    private val sensitiveTerms = listOf(
        "bank", "pay", "wallet", "upi", "otp", "password", "authenticator", "card",
        "phonepe", "paytm", "googlepay", "google.pay", "amazonpay"
    )

    fun isSensitivePackage(packageName: String): Boolean =
        sensitiveTerms.any { it in packageName.lowercase() }

    fun isSensitiveApp(packageName: String, appLabel: String = ""): Boolean =
        isSensitivePackage(packageName) || KayaBankingApps.classify(packageName, appLabel) != null

    private fun appLabel(context: Context, packageName: String): String = runCatching {
        val info = context.packageManager.getApplicationInfo(packageName, 0)
        context.packageManager.getApplicationLabel(info).toString()
    }.getOrDefault("")

    fun blockedPackages(context: Context): Set<String> =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(BLOCKED, emptySet()).orEmpty().toSet()

    /** Adds/removes an app from the optional blocklist. Sensitive packages are always denied anyway. */
    fun setBlocked(context: Context, packageName: String, blocked: Boolean) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val set = prefs.getStringSet(BLOCKED, emptySet()).orEmpty().toMutableSet()
        if (blocked && !isSensitiveApp(packageName, appLabel(app, packageName))) {
            set.add(packageName.take(180))
        } else {
            set.remove(packageName.take(180))
        }
        prefs.edit().putStringSet(BLOCKED, set).apply()
    }

    /**
     * Pure policy check shared by runtime enforcement and unit tests.
     * Normal apps are allowed by default; only sensitive apps and explicitly blocked
     * packages are denied.
     */
    fun canAutomate(packageName: String, blockedPackages: Set<String>, appLabel: String = ""): Boolean =
        packageName.isNotBlank() &&
            !isSensitiveApp(packageName, appLabel) &&
            packageName !in blockedPackages

    fun isAllowed(context: Context, packageName: String): Boolean =
        canAutomate(packageName, blockedPackages(context), appLabel(context, packageName))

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
