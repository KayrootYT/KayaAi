package com.kayai.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaVoicePlaybackProfileTest {
    @Test
    fun characterModeChangesRateAndPitchLikeOwnTts() {
        val sweet = KayaVoicePlaybackProfile.compute("SWEET", "hinglish", 0.94f, 1.03f, false)
        val calm = KayaVoicePlaybackProfile.compute("CALM", "hinglish", 0.94f, 1.03f, false)
        val energetic = KayaVoicePlaybackProfile.compute("ENERGETIC", "hinglish", 0.94f, 1.03f, false)
        assertTrue(calm.rate < sweet.rate)
        assertTrue(energetic.rate > sweet.rate)
        assertTrue(calm.pitch < sweet.pitch)
        assertTrue(energetic.pitch > sweet.pitch)
    }

    @Test
    fun baseSpeedAndPitchPrefsAreApplied() {
        val slow = KayaVoicePlaybackProfile.compute("SWEET", "hinglish", 0.85f, 0.90f, false)
        val fast = KayaVoicePlaybackProfile.compute("SWEET", "hinglish", 1.15f, 1.15f, false)
        assertTrue(fast.rate > slow.rate)
        assertTrue(fast.pitch > slow.pitch)
    }

    @Test
    fun maleCharacterUsesLowerPitch() {
        val kaya = KayaVoicePlaybackProfile.compute("SWEET", "hinglish", 0.94f, 1.03f, false)
        val kabir = KayaVoicePlaybackProfile.compute("SWEET", "hinglish", 0.94f, 1.03f, true)
        assertTrue(kabir.pitch < kaya.pitch)
        assertEquals(kaya.rate, kabir.rate, 0.0001f)
    }

    @Test
    fun replyLanguageAndDevanagariSelectHindiVoice() {
        assertEquals(
            "hi-IN",
            KayaVoicePlaybackProfile.compute("SWEET", "hindi", 0.94f, 1.03f, false, text = "hello").languageTag
        )
        assertEquals(
            "hi-IN",
            KayaVoicePlaybackProfile.compute("SWEET", "hinglish", 0.94f, 1.03f, false, text = "नमस्ते कैसे हो").languageTag
        )
        assertEquals(
            "en-IN",
            KayaVoicePlaybackProfile.compute("SWEET", "hinglish", 0.94f, 1.03f, false, text = "Hello Kaya").languageTag
        )
    }
}
