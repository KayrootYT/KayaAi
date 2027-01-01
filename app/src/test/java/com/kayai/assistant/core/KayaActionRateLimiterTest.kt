package com.kayai.assistant.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaActionRateLimiterTest {
    @Test
    fun boundsActionsPerMinuteAndRecoversAfterWindow() {
        KayaActionRateLimiter.reset()
        repeat(30) { assertTrue(KayaActionRateLimiter.allow(1_000L + it * 100L)) }
        assertFalse(KayaActionRateLimiter.allow(4_000L))
        assertTrue(KayaActionRateLimiter.allow(70_000L))
        KayaActionRateLimiter.reset()
    }
}