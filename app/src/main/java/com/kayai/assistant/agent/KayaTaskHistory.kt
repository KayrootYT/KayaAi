package com.kayai.assistant.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Small on-device task history. Stores summaries, never prompts, credentials or raw tool payloads. */
object KayaTaskHistory {
    data class Record(
        val id: String,
        val createdAtMillis: Long,
        val taskTitle: String,
        val summary: String,
        val successful: Boolean,
        val completedSteps: Int,
        val totalSteps: Int,
    )

    private const val PREFS = "kaya_autonomous_task_history"
    private const val KEY_RECORDS = "records"
    private const val MAX_RECORDS = 30

    fun list(context: Context): List<Record> = synchronized(this) {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_RECORDS, "[]").orEmpty()
        val array = runCatching { JSONArray(raw) }.getOrElse { JSONArray() }
        (0 until array.length()).mapNotNull { index ->
            runCatching {
                val item = array.getJSONObject(index)
                Record(
                    id = item.getString("id"),
                    createdAtMillis = item.getLong("at"),
                    taskTitle = item.getString("task"),
                    summary = item.getString("summary"),
                    successful = item.getBoolean("success"),
                    completedSteps = item.getInt("completed"),
                    totalSteps = item.getInt("total"),
                )
            }.getOrNull()
        }
    }

    fun record(
        context: Context,
        task: String,
        summary: String,
        completedSteps: Int,
        totalSteps: Int,
    ) = synchronized(this) {
        val app = context.applicationContext
        val previous = list(app)
        val safeTask = redact(task).take(180)
        val safeSummary = redact(summary).take(600)
        val record = Record(
            id = UUID.randomUUID().toString(),
            createdAtMillis = System.currentTimeMillis(),
            taskTitle = safeTask,
            summary = safeSummary,
            successful = completedSteps >= totalSteps && totalSteps > 0,
            completedSteps = completedSteps.coerceAtLeast(0),
            totalSteps = totalSteps.coerceAtLeast(0),
        )
        val array = JSONArray()
        (listOf(record) + previous).take(MAX_RECORDS).forEach { item ->
            array.put(JSONObject()
                .put("id", item.id)
                .put("at", item.createdAtMillis)
                .put("task", item.taskTitle)
                .put("summary", item.summary)
                .put("success", item.successful)
                .put("completed", item.completedSteps)
                .put("total", item.totalSteps))
        }
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_RECORDS, array.toString())
            .apply()
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_RECORDS).apply()
    }

    private fun redact(value: String): String = value
        .replace(Regex("[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}", RegexOption.IGNORE_CASE), "[email]")
        .replace(Regex("(?<!\\d)(?:\\+?91[- ]?)?[6-9]\\d{9}(?!\\d)"), "[phone]")
        .replace(Regex("\\b\\d{6}\\b"), "[code]")
        .replace(Regex("(?i)(api[_ -]?key|token|password|otp)\\s*[:=]\\s*[^\\s,;]+")) { match -> match.groupValues[1] + "=[redacted]" }
}
