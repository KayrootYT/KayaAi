package com.kayai.assistant.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Structured task checklist for multi-step requests, adapted from the Claude Code
 * TodoWrite pattern for Kaya's phone/web agent.
 *
 * The model updates the checklist with [[KAYA_ACTION:TODO:...]]. This state is
 * advisory UI/context metadata only: it never executes anything and never grants
 * permission for device actions.
 */
data class KayaTodoItem(
    val content: String,
    val status: String,
    val activeForm: String = content,
)

object KayaTaskTodoState {
    const val PENDING = "pending"
    const val IN_PROGRESS = "in_progress"
    const val COMPLETED = "completed"

    private const val PREFS = "kayai_task_todo_state"
    private const val KEY_ITEMS = "items"
    private const val MAX_ITEMS = 8
    private const val MAX_CONTENT = 140

    @Volatile
    private var items: List<KayaTodoItem> = emptyList()

    fun snapshot(): List<KayaTodoItem> = items

    @Synchronized
    fun restore(context: Context) {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ITEMS, null)
            ?: return
        items = runCatching { decode(raw) }.getOrElse { emptyList() }
    }

    @Synchronized
    fun clear(context: Context) {
        items = emptyList()
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_ITEMS)
            .apply()
    }

    /**
     * Applies a model-authored TODO payload. Returns false for an empty/unparseable
     * payload so the action engine can report an honest note.
     */
    @Synchronized
    fun applyPayload(context: Context, payload: String): Boolean {
        val raw = payload.trim()
        if (raw.isBlank()) return false
        if (raw.equals("clear", ignoreCase = true) || raw.equals("reset", ignoreCase = true)) {
            items = emptyList()
            persist(context)
            return true
        }
        val parsed = parse(raw)
        if (parsed.isEmpty()) return false
        items = parsed
        persist(context)
        return true
    }

    /** Pure parser shared by execution and unit tests. */
    fun parse(raw: String): List<KayaTodoItem> {
        val segments = raw.split(Regex("\\s*[|\\n]+\\s*"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(MAX_ITEMS)
        if (segments.isEmpty()) return emptyList()

        val parsed = mutableListOf<KayaTodoItem>()
        var anyExplicitStatus = false
        for (segment in segments) {
            var body = segment
            var status: String? = null

            val bracket = Regex("^\\[([^]]*)]\\s*").find(body)
            if (bracket != null) {
                status = when (bracket.groupValues[1].trim().lowercase()) {
                    "x", "✓", "done", "completed", "complete" -> COMPLETED
                    "~", ">", "in_progress", "in-progress", "doing", "active" -> IN_PROGRESS
                    else -> PENDING
                }
                anyExplicitStatus = true
                body = body.substring(bracket.range.last + 1).trim()
            }

            val prefix = Regex(
                "^(pending|todo|in_progress|in-progress|doing|active|completed|done|complete)\\s*[:\\-]\\s*",
                RegexOption.IGNORE_CASE,
            ).find(body)
            if (prefix != null) {
                status = when (prefix.groupValues[1].lowercase()) {
                    "completed", "done", "complete" -> COMPLETED
                    "in_progress", "in-progress", "doing", "active" -> IN_PROGRESS
                    else -> PENDING
                }
                anyExplicitStatus = true
                body = body.substring(prefix.range.last + 1).trim()
            }

            if (body.isBlank()) continue
            val content = body.substringBefore("=>").trim().take(MAX_CONTENT)
            val activeForm = body.substringAfter("=>", content).trim().take(MAX_CONTENT).ifBlank { content }
            if (content.isNotBlank()) {
                parsed += KayaTodoItem(content, status ?: PENDING, activeForm)
            }
        }
        if (parsed.isEmpty()) return emptyList()

        // No explicit statuses means a fresh list: start the first item immediately.
        val initial = if (!anyExplicitStatus) {
            parsed.mapIndexed { index, item ->
                if (index == 0) item.copy(status = IN_PROGRESS) else item.copy(status = PENDING)
            }
        } else parsed

        // Keep at most one in_progress item, matching the TodoWrite contract.
        val activeIndex = initial.indexOfFirst { it.status == IN_PROGRESS }
        val normalized = initial.mapIndexed { index, item ->
            when {
                item.status == IN_PROGRESS && index != activeIndex -> item.copy(status = PENDING)
                else -> item
            }
        }.toMutableList()
        if (normalized.none { it.status == IN_PROGRESS }) {
            val nextPending = normalized.indexOfFirst { it.status == PENDING }
            if (nextPending >= 0) {
                normalized[nextPending] = normalized[nextPending].copy(status = IN_PROGRESS)
            }
        }
        return normalized
    }

    fun summary(): String {
        val list = snapshot()
        if (list.isEmpty()) return "Task plan clear kar diya."
        val done = list.count { it.status == COMPLETED }
        val active = list.firstOrNull { it.status == IN_PROGRESS }
        return if (active != null) {
            "Plan update: ${active.content} (${done + 1}/${list.size} active)"
        } else {
            "Plan update: $done/${list.size} steps complete."
        }
    }

    /** Compact plan block injected into the system prompt so replan cycles stay consistent. */
    fun promptContext(): String {
        val list = snapshot()
        if (list.isEmpty()) return ""
        return buildString {
            appendLine("[CURRENT TASK PLAN]")
            list.forEach { item ->
                val mark = when (item.status) {
                    COMPLETED -> "x"
                    IN_PROGRESS -> "~"
                    else -> " "
                }
                appendLine("[$mark] ${item.content}")
            }
            appendLine("Keep this plan updated with [[KAYA_ACTION:TODO:...]] as steps finish or change. Mark completed only after verified success.")
        }.trim()
    }

    private fun persist(context: Context) {
        val array = JSONArray()
        items.forEach { item ->
            array.put(
                JSONObject()
                    .put("content", item.content)
                    .put("status", item.status)
                    .put("active", item.activeForm)
            )
        }
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (items.isEmpty()) prefs.edit().remove(KEY_ITEMS).apply()
        else prefs.edit().putString(KEY_ITEMS, array.toString()).apply()
    }

    private fun decode(raw: String): List<KayaTodoItem> {
        val array = JSONArray(raw)
        val result = mutableListOf<KayaTodoItem>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val content = obj.optString("content").trim().take(MAX_CONTENT)
            if (content.isBlank()) continue
            val status = obj.optString("status").let {
                if (it == COMPLETED || it == IN_PROGRESS) it else PENDING
            }
            val active = obj.optString("active").trim().take(MAX_CONTENT).ifBlank { content }
            result += KayaTodoItem(content, status, active)
        }
        return result.take(MAX_ITEMS)
    }
}
