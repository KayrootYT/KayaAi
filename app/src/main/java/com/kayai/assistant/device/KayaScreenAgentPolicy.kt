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

    // Package identity checks are deliberately independent of labels/heuristics:
    // a banking app must remain blocked even if Android returns a localized label.
    private val sensitivePackageIds = setOf(
        "com.phonepe.app",
        "com.paytm.android.app",
        "com.google.android.apps.nipona",
        "com.google.android.apps.nbu.paisa.user",
        "com.google.android.apps.googlepay"
    )

    private val sensitiveTerms = listOf(
        "bank", "pay", "wallet", "upi", "otp", "password", "authenticator", "card",
        "phonepe", "paytm", "googlepay", "google.pay", "amazonpay"
    )

    fun isSensitivePackage(packageName: String): Boolean {
        val normalized = packageName.trim().lowercase()
        return normalized in sensitivePackageIds ||
            sensitiveTerms.any { it in normalized }
    }

    fun isSensitiveApp(packageName: String, appLabel: String = ""): Boolean =
        isSensitivePackage(packageName) || KayaBankingApps.classify(packageName, appLabel) != null

    private fun appLabel(context: Context, packageName: String): String = runCatching {
        val info = context.packageManager.getApplicationInfo(packageName, 0)
        context.packageManager.getApplicationLabel(info).toString()
    }.getOrDefault("")

    fun setAllowed(context: Context, packageName: String, allowed: Boolean) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val set = prefs.getStringSet(ALLOW, emptySet()).orEmpty().toMutableSet()
        if (allowed && !isSensitiveApp(packageName, appLabel(app, packageName))) set.add(packageName.take(180))
        else set.remove(packageName.take(180))
        prefs.edit().putStringSet(ALLOW, set).apply()
    }

    fun allowedPackages(context: Context): Set<String> =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(ALLOW, emptySet()).orEmpty().toSet()

    /** Pure policy check shared by runtime enforcement and unit tests. */
    fun canAutomate(packageName: String, allowedPackages: Set<String>, appLabel: String = ""): Boolean =
        packageName.isNotBlank() &&
            !isSensitiveApp(packageName, appLabel) &&
            packageName in allowedPackages

    fun isAllowed(context: Context, packageName: String): Boolean =
        canAutomate(packageName, allowedPackages(context), appLabel(context, packageName))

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
