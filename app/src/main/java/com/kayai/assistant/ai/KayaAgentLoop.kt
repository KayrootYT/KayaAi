package com.kayai.assistant.ai

/** Bounded replanning loop limits for on-device screen tasks. */
object KayaAgentLoop {
    const val MAX_CYCLES = 8
    const val MAX_ACTIONS_PER_CYCLE = 12
    const val MAX_TASK_MS = 10 * 60 * 1000L

    fun shouldContinue(cycle: Int, startedAtMs: Long, nowMs: Long, cancelled: Boolean): Boolean {
        if (cancelled) return false
        if (cycle >= MAX_CYCLES) return false
        return nowMs - startedAtMs <= MAX_TASK_MS
    }
}
