package com.kayai.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KayAiEmotionEngineTest {
    @Test fun parsesEmotionAndRemovesDirective() {
        val result = KayAiEmotionEngine.interpret("[[KAYA_EMOTION:JOY:0.8]]Yay! Bahut achha.")
        assertEquals("Yay! Bahut achha.", result.text)
        assertEquals(KayAiEmotion.JOY, result.style.emotion)
        assertEquals(0.8f, result.style.intensity, 0.001f)
    }

    @Test fun unknownOrMissingDirectiveFallsBackToNeutral() {
        val result = KayAiEmotionEngine.interpret("[[KAYA_EMOTION:UNKNOWN:0.9]]Hello")
        assertEquals("Hello", result.text)
        assertEquals(KayAiEmotion.NEUTRAL, result.style.emotion)
        assertEquals(KayAiSpeechStyle.NEUTRAL.rate, result.style.rate, 0.001f)
    }

    @Test fun intensityIsClamped() {
        val result = KayAiEmotionEngine.interpret("[[KAYA_EMOTION:ANGER:4.2]]Please stop.")
        assertEquals(1f, result.style.intensity, 0.001f)
        assertTrue(result.style.pitch <= 1.30f)
    }

    @Test fun removesMultipleDirectives() {
        val result = KayAiEmotionEngine.interpret("[[KAYA_EMOTION:JOY:0.5]]Hi [[KAYA_EMOTION:ANGER:0.2]]")
        assertEquals("Hi", result.text)
    }
    @Test fun visibleTextRemovesDirectiveAndLegacyMoodTag() {
        assertEquals(
            "Hello",
            KayAiEmotionEngine.stripLeadingTag("[[KAYA_EMOTION:PLAYFUL:0.4]] [happy:2] Hello")
        )
    }

    @Test fun visibleTextRemovesSingleBracketEmotionLeak() {
        assertEquals(
            "Jawab",
            KayAiEmotionEngine.stripLeadingTag("[[KAYA_EMOTION:NEUTRAL:0.3] Jawab")
        )
    }

    @Test fun malformedDirectiveIsRemovedAndFallsBackToNeutral() {
        val result = KayAiEmotionEngine.interpret("[[KAYA_EMOTION:JOY:very-high]]Hello")
        assertEquals("Hello", result.text)
        assertEquals(KayAiEmotion.NEUTRAL, result.style.emotion)
    }

    @Test fun emotionPolicyDefinesNonControllingPlayfulness() {
        val instructions = KayAiEmotionPolicy.instructions()
        assertTrue(instructions.contains("Never imply ownership"))
        assertTrue(instructions.lowercase().contains("do not claim to literally feel human emotions"))
        assertTrue(instructions.contains("Use NEUTRAL"))
    }

    @Test fun parsesNewIndianGirlEmotions() {
        val naraz = KayAiEmotionEngine.interpret("[[KAYA_EMOTION:NARAZ:0.7]]Hmm, ab baat nahi kar rahi.")
        assertEquals(KayAiEmotion.NARAZ, naraz.style.emotion)
        assertEquals("Naraz", KayAiEmotionEngine.displayLabel(naraz.style.emotion))

        val shy = KayAiEmotionEngine.interpret("[[KAYA_EMOTION:SHY:0.5]]Arre itna bhi mat bolo na.")
        assertEquals(KayAiEmotion.SHY, shy.style.emotion)
        assertEquals("Shy", KayAiEmotionEngine.displayLabel(shy.style.emotion))
    }

}
