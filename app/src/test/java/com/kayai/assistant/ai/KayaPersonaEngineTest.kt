package com.kayai.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaPersonaEngineTest {
    @Test
    fun leadingMoodTagIsParsedAndKeptForDisplay() {
        val result = KayAiEmotionEngine.interpret("[happy:2] Yay! Bahut achha hua.")
        assertEquals(KayAiEmotion.JOY, result.style.emotion)
        assertEquals(0.65f, result.style.intensity, 0.001f)
        assertTrue(result.text.startsWith("[happy:2]"))
        val decimal = KayAiEmotionEngine.interpret("[playful:0.4] Arre yaar!")
        assertEquals(KayAiEmotion.PLAYFUL, decimal.style.emotion)
        assertEquals(0.4f, decimal.style.intensity, 0.001f)
        assertEquals("Arre yaar!", KayaPersonaTracker.applyTag(decimal.text, decimal.style))
    }

    @Test
    fun hinglishTagAliasesMapToEmotions() {
        assertEquals(KayAiEmotion.SURPRISE, KayAiEmotionEngine.interpret("[hairani:3] Haww! Sach mein?").style.emotion)
        assertEquals(KayAiEmotion.FAKE_ANGER, KayAiEmotionEngine.interpret("[fakeangry:2] Hmm, gussa hoon main.").style.emotion)
        assertEquals(KayAiEmotion.NARAZ, KayAiEmotionEngine.interpret("[nakhre:1] Thik hai, jaane do.").style.emotion)
        assertEquals(KayAiEmotion.WORRY, KayAiEmotionEngine.interpret("[fikar:2] Dhyan rakhna apna.").style.emotion)
        assertEquals(KayAiEmotion.PRIDE, KayAiEmotionEngine.interpret("[garv:2] Maine kiya!").style.emotion)
        assertEquals(KayAiEmotion.BOREDOM, KayAiEmotionEngine.interpret("[boriyat:1] Umm, bore ho raha hai.").style.emotion)
        assertEquals(KayAiEmotion.JEALOUS, KayAiEmotionEngine.interpret("[jalan:2] Usse itni baat ki?").style.emotion)
    }

    @Test
    fun kayaDirectiveStillWinsOverLeadingTag() {
        val result = KayAiEmotionEngine.interpret("[happy:1] [[KAYA_EMOTION:SHY:0.5]] Arre…")
        assertEquals(KayAiEmotion.SHY, result.style.emotion)
        assertEquals(0.5f, result.style.intensity, 0.001f)
        assertFalse(result.text.contains("KAYA_EMOTION"))
    }

    @Test
    fun levelMappingRoundTrips() {
        assertEquals(0, KayAiEmotionEngine.levelForIntensity(0f))
        assertEquals(1, KayAiEmotionEngine.levelForIntensity(0.35f))
        assertEquals(2, KayAiEmotionEngine.levelForIntensity(0.65f))
        assertEquals(3, KayAiEmotionEngine.levelForIntensity(1f))
        assertEquals(0.65f, KayAiEmotionEngine.intensityForLevel(2), 0.001f)
        assertEquals("happy", KayAiEmotionEngine.tagName(KayAiEmotion.JOY))
        assertEquals("fakeangry", KayAiEmotionEngine.tagName(KayAiEmotion.FAKE_ANGER))
        assertEquals("Naraz", KayAiEmotionEngine.displayLabel(KayAiEmotion.NARAZ))
        assertEquals("Hairan", KayAiEmotionEngine.displayLabel(KayAiEmotion.SURPRISE))
    }

    @Test
    fun userMoodDetectionReadsHinglish() {
        assertEquals(KayaUserMood.TIRED, KayaUserMoodDetector.detect("Main bahut thak gaya hoon"))
        assertEquals(KayaUserMood.HAPPY, KayaUserMoodDetector.detect("Aaj selected ho gaya, yay!"))
        assertEquals(KayaUserMood.SAD, KayaUserMoodDetector.detect("Aaj dil dukh raha hai, akela feel ho raha"))
        assertEquals(KayaUserMood.CRISIS, KayaUserMoodDetector.detect("Mujhe marne ka man kar raha hai"))
        assertEquals(KayaUserMood.AFFECTIONATE, KayaUserMoodDetector.detect("Sorry, man jao na please"))
        assertEquals(KayaUserMood.NEUTRAL, KayaUserMoodDetector.detect("Kal ka plan batao"))
    }

    @Test
    fun strongMoodDoesNotFlipSuddenly() {
        val previous = KayaPersonaState(KayAiEmotion.ANGER, 3)
        val model = KayAiEmotionEngine.styleFor(KayAiEmotion.JOY, 0.65f)
        val (next, style) = KayaPersonaTracker.adjustPure(previous, "kuch batao", model)
        // Stays with the previous strong mood, one notch cooler this turn.
        assertEquals(KayAiEmotion.ANGER, next.emotion)
        assertEquals(2, next.level)
        assertEquals(KayAiEmotion.ANGER, style.emotion)
    }

    @Test
    fun angerMeltsSlowlyWhenUserApologises() {
        val previous = KayaPersonaState(KayAiEmotion.ANGER, 3)
        val model = KayAiEmotionEngine.styleFor(KayAiEmotion.CARING, 0.65f)
        val (meltedOnce, _) = KayaPersonaTracker.adjustPure(previous, "sorry, man jao na", model)
        assertEquals(KayAiEmotion.ANGER, meltedOnce.emotion)
        assertEquals(2, meltedOnce.level)
        val (meltedTwice, _) = KayaPersonaTracker.adjustPure(meltedOnce, "please gussa mat ho", model)
        assertEquals(1, meltedTwice.level)
        assertEquals(KayAiEmotion.ANGER, meltedTwice.emotion)
    }

    @Test
    fun sameMoodStepsOneLevelAtATime() {
        val previous = KayaPersonaState(KayAiEmotion.JOY, 1)
        val model = KayAiEmotionEngine.styleFor(KayAiEmotion.JOY, 1f)
        val (next, style) = KayaPersonaTracker.adjustPure(previous, "kya haal hai", model)
        assertEquals(2, next.level)
        assertEquals(KayAiEmotion.JOY, style.emotion)
    }

    @Test
    fun tiredUserGetsSlowerCalmerVoice() {
        val relaxed = KayaPersonaState(KayAiEmotion.NEUTRAL, 0)
        val model = KayAiEmotionEngine.styleFor(KayAiEmotion.CARING, 0.65f)
        val (_, calm) = KayaPersonaTracker.adjustPure(relaxed, "main bahut thak gaya hoon", model)
        val (_, neutral) = KayaPersonaTracker.adjustPure(relaxed, "kuch batao", model)
        assertTrue("calm rate ${calm.rate} should be slower than neutral ${neutral.rate}", calm.rate < neutral.rate)
    }

    @Test
    fun crisisForcesCaringAndAddsEmergencyLine() {
        val previous = KayaPersonaState(KayAiEmotion.JOY, 2)
        val model = KayAiEmotionEngine.styleFor(KayAiEmotion.EXCITEMENT, 1f)
        val user = "Mujhe marne ka man kar raha hai"
        val (next, style) = KayaPersonaTracker.adjustPure(previous, user, model)
        assertEquals(KayAiEmotion.CARING, next.emotion)
        assertEquals(2, next.level)
        val withSafety = KayaPersonaTracker.ensureSafetyLine("Sun rahi hoon main." , user)
        assertTrue(withSafety.contains("112"))
        val tagged = KayaPersonaTracker.applyTag(withSafety, style)
        assertFalse(tagged.contains("[caring:2]"))
        assertTrue(tagged.contains("112"))
    }

    @Test
    fun applyTagStripsTagSoUserNeverSeesIt() {
        val style = KayAiEmotionEngine.styleFor(KayAiEmotion.JOY, 0.65f)
        assertEquals("Yay!", KayaPersonaTracker.applyTag("Yay!", style))
        assertEquals("Yay!", KayaPersonaTracker.applyTag("[sad:1] Yay!", style))
        assertEquals("Yay!", KayaPersonaTracker.applyTag("[happy:2] Yay!", style))
        assertEquals("", KayaPersonaTracker.applyTag("", style))
    }

    @Test
    fun forbiddenLinesAreRemoved() {
        val cleaned = KayaPersonaTracker.sanitizeForbidden(
            "Main aapki kaise madad kar sakti hoon? Batao na kya hua. Mujhe chhod ke mat jao please."
        )
        assertFalse(cleaned.lowercase().contains("kaise madad kar sakti"))
        assertFalse(cleaned.lowercase().contains("chhod ke mat jao"))
        assertTrue(cleaned.contains("Batao na"))
    }

    @Test
    fun progressOnlyNarrationIsRemovedFromFinalAnswer() {
        val cleaned = KayaPersonaTracker.sanitizeProgress(
            "Bata rahi hoon. Aaj temperature 28 degree Celsius hai."
        )
        assertEquals("Aaj temperature 28 degree Celsius hai.", cleaned)
        assertEquals("Abhi iska actual result verify nahi ho paya.", KayaPersonaTracker.sanitizeProgress("Abhi check karke batati hoon."))
        assertEquals("Abhi iska actual result verify nahi ho paya.", KayaPersonaTracker.sanitizeProgress("Abhi check karke batati hoon, phir batati hoon."))
        assertEquals("Abhi iska actual result verify nahi ho paya.", KayaPersonaTracker.sanitizeProgress("Ruko, abhi batati hoon."))
        assertTrue(KayaPersonaTracker.isProgressOnly("Ruko, abhi batati hoon."))
        assertTrue(KayaPersonaTracker.isProgressOnly("[neutral:1] Ruko, abhi batati hoon."))
        assertTrue(KayaPersonaTracker.isProgressOnly("Wait, let me check."))
        assertFalse(KayaPersonaTracker.isProgressOnly("Ruko, abhi batati hoon. Haridwar mein 22 degree hai."))
        assertEquals("Abhi iska actual result verify nahi ho paya.", KayaPersonaTracker.sanitizeProgress("Wait, main check karke batata hoon."))
        assertEquals("Abhi iska actual result verify nahi ho paya.", KayaPersonaTracker.sanitizeProgress("Ruko, dekh ke batata hoon."))
        assertEquals("Abhi iska actual result verify nahi ho paya.", KayaPersonaTracker.sanitizeProgress("Let me check, one moment."))
        assertTrue(KayaPersonaTracker.isProgressOnly("Wait, check kar raha hoon."))
        assertTrue(KayaPersonaTracker.isProgressOnly("Check karke batata hoon."))
        assertFalse(KayaPersonaTracker.isProgressOnly("Aaj temperature 28 degree Celsius hai."))
        assertFalse(KayaPersonaTracker.isProgressOnly("Theek hai."))
        assertEquals("Aaj temperature 28 degree Celsius hai.", KayaPersonaTracker.stripProgress("Wait, check kar raha hoon. Aaj temperature 28 degree Celsius hai."))
    }

    @Test
    fun speechPlannerStripsMoodTagBeforeSpeaking() {
        val spoken = com.kayai.assistant.voice.KayaSpeechText.normalize("[happy:2] Yay! Bahut achha hua.")
        assertFalse(spoken.startsWith("["))
        assertTrue(spoken.contains("Yay"))
    }

    @Test
    fun personaInstructionsContainCoreRules() {
        val prompt = KayAiVoiceProfile.buildInstructions("CHULBULI", "hinglish", "")
        assertTrue(prompt.contains("[mood:level]"))
        assertTrue(prompt.contains("112"))
        assertTrue(prompt.contains("har jawab sawaal par khatam mat karo") || prompt.contains("Har jawab sawaal"))
        assertTrue(prompt.contains("mujhe chhod ke mat jao") || prompt.contains("chhod ke mat jao"))
        assertTrue(prompt.contains("Interview") || prompt.contains("interview"))
        assertTrue(prompt.contains("zyada (3)"))
    }
}
