package com.kayai.assistant.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayAiWakeWordGateTest {
    @Test
    fun acceptsSupportedEnglishAndHindiWakePhrases() {
        val gate = KayAiWakeWordGate()
        assertTrue(gate.shouldActivate("Hey Kaya", 10_000L))
        assertTrue(KayAiWakeWordGate().shouldActivate("काया", 10_000L))
        assertTrue(KayAiWakeWordGate().shouldActivate("wake up", 10_000L))
    }

    @Test
    fun rejectsWakeWordEmbeddedInsideAnotherWord() {
        val gate = KayAiWakeWordGate()
        assertFalse(gate.shouldActivate("show me the kayaai settings", 10_000L))
        assertFalse(gate.shouldActivate("okayaya", 10_000L))
    }

    @Test
    fun suppressesDuplicateActivationsDuringCooldown() {
        val gate = KayAiWakeWordGate(cooldownMs = 2_500L)
        assertTrue(gate.shouldActivate("Hey Kaya", 10_000L))
        assertFalse(gate.shouldActivate("Kaya", 11_000L))
        assertTrue(gate.shouldActivate("Kaya", 12_500L))
    }

    @Test
    fun ambiguousHindiWordsNeedAPrefix() {
        assertFalse(KayAiWakeWordGate().shouldActivate("काय झालं", 10_000L))
        assertTrue(KayAiWakeWordGate().shouldActivate("हे काय", 10_000L))
    }

    @Test
    fun rejectsOutOfOrderClockValues() {
        val gate = KayAiWakeWordGate(cooldownMs = 1_000L)
        assertTrue(gate.shouldActivate("Kaya", 10_000L))
        assertFalse(gate.shouldActivate("Kaya", 9_999L))
    }
}
