package com.kayai.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KayAiTtsVoiceSelectorTest {
    @Test
    fun prefersHighestQualityOfflineHindiVoice() {
        val selected = KayAiTtsVoiceSelector.select(
            listOf(
                KayAiTtsVoiceCandidate("basic", "hi", 200, 80, false),
                KayAiTtsVoiceCandidate("premium", "hi", 500, 140, false),
                KayAiTtsVoiceCandidate("online", "hi", 600, 40, true),
                KayAiTtsVoiceCandidate("english", "en", 600, 20, false)
            )
        )
        assertEquals("premium", selected?.id)
    }

    @Test
    fun prefersLowerLatencyWhenQualityIsEqual() {
        val selected = KayAiTtsVoiceSelector.select(
            listOf(
                KayAiTtsVoiceCandidate("slow", "hi", 500, 120, false),
                KayAiTtsVoiceCandidate("fast", "hi", 500, 30, false)
            )
        )
        assertEquals("fast", selected?.id)
    }

    @Test
    fun returnsNullWhenNoOfflineHindiVoiceExists() {
        val selected = KayAiTtsVoiceSelector.select(
            listOf(
                KayAiTtsVoiceCandidate("online", "hi", 600, 20, true),
                KayAiTtsVoiceCandidate("english", "en", 600, 20, false)
            )
        )
        assertNull(selected)
    }
}
