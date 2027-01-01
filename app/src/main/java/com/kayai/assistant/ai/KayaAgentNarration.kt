package com.kayai.assistant.ai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Live, human-readable step narration for autonomous screen tasks.
 * Every action the agent executes publishes a short Hinglish line that the
 * overlay caption, voice screen, chat and notification show immediately —
 * like a person narrating each step while using the phone.
 */
object KayaAgentNarration {
    private val _step = MutableStateFlow("")
    val step: StateFlow<String> = _step.asStateFlow()

    fun publish(text: String) {
        val clean = text.trim().take(100)
        if (clean.isBlank()) return
        val lower = clean.lowercase()
        // Permission/warning/error lines are not step narration; skip them so the
        // overlay and voice never repeat "permission nahi mili" mid-action.
        if (listOf(
                "permission", "accessibility", "blocked", "error", "fail", "settings",
                "off hai", "nahi mila", "nahi hua", "nahi ho paya"
            ).any { it in lower }
        ) return
        _step.value = clean
    }

    fun clear() {
        _step.value = ""
    }

    fun describe(type: String, payload: String): String {
        val p = payload.trim().take(46)
        return when (type) {
            "OPEN_APP" -> "$p app khol rahi hoon…"
            "OPEN_URL", "BROWSER_SEARCH" -> "$p dhoondh rahi hoon…"
            "CLICK_TEXT", "CLICK_DESCRIPTION", "TAP", "TAP_TEXT", "TAP_ELEMENT" ->
                if (p.isNotBlank()) "'$p' par tap kar rahi hoon…" else "Screen par option chun rahi hoon…"
            "TYPE_TEXT", "TYPE" -> "'$p' likh rahi hoon…"
            "SCROLL", "SCROLL_DOWN", "SCROLL_UP", "SWIPE" -> "Aage scroll karke option dhoondh rahi hoon…"
            "WAIT", "WAIT_FOR_TEXT", "WAIT_AND_RECHECK" -> "Screen load hone ka wait kar rahi hoon…"
            "READ_SCREEN" -> "Screen ka naya state padh rahi hoon…"
            "CAPTURE_AND_ANALYZE" -> "Screen dekh kar agla step chun rahi hoon…"
            "PRESS_ENTER", "PRESS_BACK", "PRESS_HOME" -> "Aage badh rahi hoon…"
            "CONFIRM_ACTION" -> "Confirmation maang rahi hoon…"
            else -> if (p.isNotBlank()) "$type: $p" else "$type step chal rahi hoon…"
        }
    }
}
