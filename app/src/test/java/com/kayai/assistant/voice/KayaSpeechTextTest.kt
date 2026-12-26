package com.kayai.assistant.voice

import com.kayai.assistant.ai.KayAiEmotion
import com.kayai.assistant.ai.KayAiEmotionEngine
import com.kayai.assistant.ai.KayAiSpeechStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaSpeechTextTest {
    @Test
    fun normalizeStripsDirectivesMarkdownUrlsAndEmoji() {
        val raw = "[[KAYA_EMOTION:JOY:0.8]] **Namaste!** [Kaya site](https://example.com) dekho https://foo.bar 😀\n- Pehla point\n& 50% ₹100"
        val clean = KayaSpeechText.normalize(raw)
        assertFalse(clean.contains("[[KAYA_EMOTION"))
        assertFalse(clean.contains("**"))
        assertFalse(clean.contains("https://"))
        assertFalse(clean.contains("😀"))
        assertTrue(clean.contains("Kaya site"))
        assertTrue(clean.contains("aur"))
        assertTrue(clean.contains("fifty percent"))
        assertTrue(clean.contains("rupees"))
        assertTrue(clean.contains("one hundred"))
    }

    @Test
    fun planCreatesSentenceChunksWithPausesAndFiniteProsody() {
        val chunks = KayaSpeechText.plan(
            "Namaste! Main Kaya hoon. Aap kaise ho?",
            KayAiSpeechStyle.NEUTRAL,
            baseRate = 0.94f,
            basePitch = 1.03f
        )
        assertEquals(3, chunks.size)
        assertTrue(chunks[0].pauseAfterMs > 0)
        assertTrue(chunks[1].pauseAfterMs > 0)
        assertEquals(0, chunks.last().pauseAfterMs)
        chunks.forEach {
            assertTrue(it.text.isNotBlank())
            assertTrue(it.rateMultiplier.isFinite() && it.rateMultiplier in 0.65f..1.5f)
            assertTrue(it.pitchMultiplier.isFinite() && it.pitchMultiplier in 0.7f..1.4f)
        }
        // Question gets a slightly higher pitch than the preceding statement pattern.
        assertTrue(chunks[2].pitchMultiplier > 1.03f * 0.99f)
    }

    @Test
    fun planHonorsStyleAndEmotionMultipliersWithoutExtremeValues() {
        val slow = KayAiSpeechStyle(KayAiEmotion.SADNESS, 1f, 0.82f, 0.85f)
        val fast = KayAiSpeechStyle(KayAiEmotion.EXCITEMENT, 1f, 1.35f, 1.30f)
        val slowChunks = KayaSpeechText.plan("Main yahan hoon.", slow)
        val fastChunks = KayaSpeechText.plan("Chalo shuru karein!", fast)
        assertEquals(1, slowChunks.size)
        assertEquals(1, fastChunks.size)
        assertTrue(slowChunks[0].rateMultiplier < fastChunks[0].rateMultiplier)
        assertTrue(slowChunks[0].pitchMultiplier < fastChunks[0].pitchMultiplier)
        assertTrue(fastChunks[0].rateMultiplier <= 1.5f)
        assertTrue(fastChunks[0].pitchMultiplier <= 1.4f)
    }

    @Test
    fun planSplitsLongClausesAndCapsChunkCount() {
        val long = buildString {
            repeat(6) { append("Yeh ek lamba vaakya hai jo comma ke saath chalta hai, ") }
            append("aur phir khatam hota hai.")
        }
        val chunks = KayaSpeechText.plan(long, KayAiSpeechStyle.NEUTRAL)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.text.length <= 240 })

        val many = (1..100).joinToString(" ") { "Line$it." }
        assertEquals(40, KayaSpeechText.plan(many, KayAiSpeechStyle.NEUTRAL).size)
    }

    @Test
    fun emptyOrDirectiveOnlyTextProducesNoSpeech() {
        assertTrue(KayaSpeechText.plan("   ", KayAiSpeechStyle.NEUTRAL).isEmpty())
        assertTrue(KayaSpeechText.plan("[[KAYA_EMOTION:JOY:0.4]]", KayAiSpeechStyle.NEUTRAL).isEmpty())
    }

    @Test
    fun emotionDirectiveIsRemovedByBothEmotionAndSpeechPlanners() {
        val parsed = KayAiEmotionEngine.interpret("[[KAYA_EMOTION:JOY:0.8]] Khush hoon!")
        assertEquals(KayAiEmotion.JOY, parsed.style.emotion)
        assertEquals("Khush hoon!", parsed.text)
        val chunks = KayaSpeechText.plan("[[KAYA_EMOTION:JOY:0.8]] Khush hoon!", parsed.style)
        assertEquals(1, chunks.size)
        assertEquals("Khush hoon!", chunks[0].text)
    }

    @Test
    fun legacyMoodTagIsNeverSentToTts() {
        val clean = KayaSpeechText.normalize("[playful:2] Main aa gayi.")
        assertFalse(clean.contains("playful"))
        assertEquals("Main aa gayi.", clean)
    }

    @Test
    fun numbersAndAbbreviationsExpandToSpeakableWords() {
        val clean = KayaSpeechText.normalize("Mere paas 5 rupees hain, saal 2024 hai aur 3.5 kilo aata chahiye")
        assertTrue(clean.contains("five"))
        assertTrue(clean.contains("two zero two four"))
        assertTrue(clean.contains("three point five"))
        assertFalse(clean.any { it.isDigit() })
        val abbr = KayaSpeechText.normalize("Dr. sahab pls kal milo, ASAP!")
        assertTrue(abbr.lowercase().contains("doctor"))
        assertTrue(abbr.lowercase().contains("please"))
        assertTrue(abbr.lowercase().contains("as soon as possible"))
    }
}
