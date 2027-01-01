package com.kayai.assistant.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeWordGateTest {
    @Test
    fun balancedAcceptsHeyKayaAndBareKaya() {
        val gate = KayAiWakeWordGate(cooldownMs = 2_500L, sensitivity = KayAiWakeWordGate.Sensitivity.BALANCED)
        assertTrue(gate.shouldActivate("Hey Kaya, aaj mausam kaisa hai?", 10_000L))
        assertFalse(gate.shouldActivate("Hey Kaya", 11_000L)) // cooldown
        assertTrue(gate.shouldActivate("Kaya", 13_000L))
    }

    @Test
    fun strictRequiresWakePrefix() {
        val gate = KayAiWakeWordGate(cooldownMs = 3_500L, sensitivity = KayAiWakeWordGate.Sensitivity.STRICT)
        assertFalse(gate.shouldActivate("Kaya suno", 1_000L))
        assertTrue(gate.shouldActivate("Hey Kaya", 2_000L))
        assertFalse(gate.shouldActivate("Wake up Kaya", 4_000L)) // cooldown
        assertTrue(gate.shouldActivate("Wake up Kaya", 6_000L))
    }

    @Test
    fun responsiveHasShorterCooldown() {
        val gate = KayAiWakeWordGate(
            cooldownMs = KayAiWakeWordGate.Sensitivity.LOW.cooldownMs,
            sensitivity = KayAiWakeWordGate.Sensitivity.LOW,
        )
        assertTrue(gate.shouldActivate("Kaya", 1_000L))
        assertTrue(gate.shouldActivate("Ok Kaya", 2_300L))
    }

    @Test
    fun ignoresUnrelatedSpeech() {
        val gate = KayAiWakeWordGate(sensitivity = KayAiWakeWordGate.Sensitivity.BALANCED)
        assertFalse(gate.shouldActivate("aaj mausam kaisa hai", 1_000L))
        assertFalse(gate.shouldActivate("kal baarish hogi kya", 2_000L))
    }
}
