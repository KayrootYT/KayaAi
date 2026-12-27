package com.kayai.assistant.ai

/** Pure bounded retry policy for screen actions. */
object KayaTaskRecovery {
    const val MAX_ATTEMPTS = 3

    fun shouldRetry(attempt: Int, targetFailed: Boolean): Boolean =
        targetFailed && attempt < MAX_ATTEMPTS

    fun recoveryAction(attempt: Int): String = when (attempt) {
        1 -> "SCROLL_DOWN"
        2 -> "WAIT_AND_RECHECK"
        else -> "STOP_AND_REPORT"
    }
}
