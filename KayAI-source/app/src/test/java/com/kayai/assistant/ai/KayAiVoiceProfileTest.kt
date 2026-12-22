package com.kayai.assistant.ai

import org.junit.Assert.assertTrue
import org.junit.Test

class KayAiVoiceProfileTest {
    @Test
    fun hindiProfileRequestsDevanagariHindi() {
        val prompt = KayAiVoiceProfile.buildInstructions("CALM", "hindi", "")
        assertTrue(prompt.contains("natural Hindi using Devanagari"))
        assertTrue(prompt.contains("Speak calmly"))
    }

    @Test
    fun adaptiveProfileMirrorsTheUserLanguage() {
        val prompt = KayAiVoiceProfile.buildInstructions("CHULBULI", "adaptive", "")
        assertTrue(prompt.contains("Mirror the user's language and script naturally"))
    }

    @Test
    fun customPersonalityIsIncludedAndBounded() {
        val prompt = KayAiVoiceProfile.buildInstructions("CUSTOM", "hinglish", "Be playful and kind")
        assertTrue(prompt.contains("Follow the custom personality instructions"))
        assertTrue(prompt.contains("Be playful and kind"))
    }
}
