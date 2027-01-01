package com.kayai.assistant.core

import android.os.SystemClock

/** Phase 12 safety: bounded action rate limiting to prevent runaway loops or
 * repeated clicks even when a provider misbehaves. Complements KayaAgentLoop's
 * cycle cap, KayaTaskRecovery's retry cap and KayaScreenTaskState.cancel().
 */
internal object KayaActionRateLimiter {
    private const val MAX_ACTIONS_PER_MINUTE = 30
    private const val WINDOW_MS = 60_000L
    private val timestamps = ArrayDeque<Long>()

    @Synchronized
    fun allow(nowMs: Long = SystemClock.elapsedRealtime()): Boolean {
        while (timestamps.isNotEmpty() && nowMs - timestamps.first() > WINDOW_MS) timestamps.removeFirst()
        if (timestamps.size >= MAX_ACTIONS_PER_MINUTE) return false
        timestamps.addLast(nowMs)
        return true
    }

    @Synchronized
    fun reset() = timestamps.clear()
}