package com.kayai.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KayAiSpeechStyleResolverTest {
    @Test
    fun calmProfileSlowsSpeechWithoutChangingEmotionIdentity() {
        val emotion = KayAiEmotionEngine.styleFor(KayAiEmotion.JOY, 0.5f)
        val resolved = KayAiSpeechStyleResolver.resolve("CALM", emotion)

        assertEquals(KayAiEmotion.JOY, resolved.emotion)
        assertEquals(emotion.intensity, resolved.intensity, 0.001f)
        assertTrue(resolved.rate < emotion.rate)
        assertTrue(resolved.pitch < emotion.pitch)
    }

    @Test
    fun energeticProfileRaisesPaceWithinSafeBounds() {
        val emotion = KayAiEmotionEngine.styleFor(KayAiEmotion.NEUTRAL, 0f)
        val resolved = KayAiSpeechStyleResolver.resolve("ENERGETIC", emotion)

        assertTrue(resolved.rate > emotion.rate)
        assertTrue(resolved.rate <= 1.35f)
        assertTrue(resolved.pitch <= 1.30f)
    }

    @Test
    fun customAndChulbuliKeepEmotionStyleUnchanged() {
        val emotion = KayAiEmotionEngine.styleFor(KayAiEmotion.PLAYFUL, 0.4f)
        assertEquals(emotion, KayAiSpeechStyleResolver.resolve("CUSTOM", emotion))
        assertEquals(emotion, KayAiSpeechStyleResolver.resolve("CHULBULI", emotion))
    }

    @Test
    fun professionalProfileKeepsSpeechMeasured() {
        val emotion = KayAiEmotionEngine.styleFor(KayAiEmotion.EXCITEMENT, 0.8f)
        val resolved = KayAiSpeechStyleResolver.resolve("PROFESSIONAL", emotion)
        assertTrue(resolved.rate < emotion.rate)
    }
}
