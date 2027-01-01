package com.kayai.assistant.ai

import java.util.Locale

/** Bounded replanning loop limits for on-device screen tasks. */
object KayaAgentLoop {
    const val MAX_CYCLES = 18
    const val MAX_ACTIONS_PER_CYCLE = 12
    const val MAX_TASK_MS = 4 * 60 * 1000L

    /** Recognize explicit stop phrases in English, Hindi, and Hinglish without substring matches. */
    /** Short standalone barge-in words; matched only when the whole utterance is the command. */
    private val STANDALONE_INTERRUPTS = setOf(
        "bas", "baas", "बस", "ruk", "रुक", "thahar", "ठहर", "hold on", "wait"
    )

    fun isInterruptCommand(command: String): Boolean {
        val q = command.lowercase(Locale.ROOT).trim()
        if (q in STANDALONE_INTERRUPTS) return true
        val phrases = listOf(
            "stop", "ruko", "ruk ja", "ruk jao",
            "रुको", "रुक जाओ", "रुक जा",
            "cancel", "cancel kar", "cancel karo", "band karo", "band kar do",
            "बंद करो", "बंद कर दो", "रोक दो", "काट दो", "interrupt"
        )
        return phrases.any { phrase ->
            Regex("(^|[^\\p{L}\\p{N}])" + Regex.escape(phrase) + "([^\\p{L}\\p{N}]|$)")
                .containsMatchIn(q)
        }
    }

    fun shouldContinue(cycle: Int, startedAtMs: Long, nowMs: Long, cancelled: Boolean): Boolean {
        if (cancelled) return false
        if (cycle >= MAX_CYCLES) return false
        return nowMs - startedAtMs <= MAX_TASK_MS
    }
}
