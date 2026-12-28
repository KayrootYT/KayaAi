package com.kayai.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaCloudSttTest {
    @Test
    fun buildWavWritesValidPcm16Header() {
        val wav = KayaCloudStt.buildWav(shortArrayOf(1, -2, 300), sampleRate = 16_000)
        assertEquals(44 + 6, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
        // Header field offsets (regression: these were shifted by 4 and made WAV malformed).
        fun leInt(off: Int) = (wav[off].toInt() and 0xff) or ((wav[off + 1].toInt() and 0xff) shl 8) or
            ((wav[off + 2].toInt() and 0xff) shl 16) or ((wav[off + 3].toInt() and 0xff) shl 24)
        fun leShort(off: Int) = (wav[off].toInt() and 0xff) or ((wav[off + 1].toInt() and 0xff) shl 8)
        assertEquals(42, leInt(4)) // RIFF chunk size = 36 + data(6)
        assertEquals(16, leInt(16)) // fmt subchunk size
        assertEquals(1, leShort(20)) // audio format PCM
        assertEquals(1, leShort(22)) // channels mono
        assertEquals(16_000, leInt(24)) // sample rate
        assertEquals(32_000, leInt(28)) // byte rate
        assertEquals(2, leShort(32)) // block align
        assertEquals(16, leShort(34)) // bits per sample
        assertEquals(6, leInt(40)) // data size
        // Sample 300 = 0x012C little-endian at offset 44+4.
        assertEquals(0x2C, wav[48].toInt() and 0xff)
        assertEquals(0x01, wav[49].toInt() and 0xff)
    }

    @Test
    fun requestJsonContainsAudioAndPrompt() {
        val json = KayaCloudStt.buildRequestJson("QUJD", "audio/wav")
        assertTrue(json.contains("\"mimeType\":\"audio/wav\""))
        assertTrue(json.contains("\"data\":\"QUJD\""))
        assertTrue(json.contains("Transcribe this Hindi/Hinglish/English"))
        // Regression: contents array must close before generationConfig, and no stray
        // quote may precede the inlineData object. (HTTP 400 "Invalid JSON payload".)
        assertTrue(json.contains("}}]}],\"generationConfig\""))
        assertTrue(json.contains("},{\"inlineData\""))
    }

    @Test
    fun fallbackModelsStartWithDefault() {
        assertEquals(KayaCloudStt.DEFAULT_MODEL, KayaCloudStt.FALLBACK_MODELS.first())
        assertTrue(KayaCloudStt.FALLBACK_MODELS.all { it.contains("flash") })
    }

    @Test
    fun sttOrderingUsesLiveAvailableModelsAndSkipsUnavailableOnes() {
        // Screenshot case: 2.5 models unavailable to this key, 3.5-flash-lite available.
        val available = listOf("models/gemini-3.5-flash-lite", "models/gemini-3-flash", "models/gemini-2.5-pro")
        val ordered = KayaCloudStt.orderSttModels("gemini-2.5-flash", available)
        assertFalse(ordered.contains("gemini-2.5-flash"))
        assertFalse(ordered.contains("gemini-2.5-flash-lite"))
        assertEquals("gemini-3.5-flash-lite", ordered.first())
        assertTrue(ordered.contains("gemini-3-flash"))
    }

    @Test
    fun sttOrderingFallsBackToStaticPreferenceWhenListEmpty() {
        val ordered = KayaCloudStt.orderSttModels("gemini-2.5-flash", emptyList())
        assertEquals("gemini-2.5-flash", ordered.first())
        assertEquals("gemini-3.5-flash-lite", ordered[1])
    }

    @Test
    fun speechDefaultUsesGeminiTranscribeLive() {
        assertEquals("gemini-transcribe-live-1", KayaCloudStt.LIVE_MODEL)
        assertEquals(KayaCloudStt.LIVE_MODEL, KayaCloudStt.SPEECH_MODEL)
        assertEquals(KayaGeminiLiveStt.MODEL, KayaCloudStt.LIVE_MODEL)
        // Batch generateContent default (used by vision/agents) stays a flash model.
        assertEquals("gemini-3.5-flash-lite", KayaCloudStt.DEFAULT_MODEL)
    }

    @Test
    fun livePreferredOrderingPutsTranscribeLiveFirstWhenAvailable() {
        val available = listOf("models/gemini-transcribe-live-1", "models/gemini-3.5-flash-lite")
        val ordered = KayaCloudStt.orderSttModels(KayaCloudStt.LIVE_MODEL, available)
        assertEquals("gemini-transcribe-live-1", ordered.first())
        assertTrue(ordered.contains("gemini-3.5-flash-lite"))
    }

    @Test
    fun liveUnavailableFallsBackToAvailableFlashModels() {
        val available = listOf("models/gemini-3.5-flash-lite", "models/gemini-3-flash")
        val ordered = KayaCloudStt.orderSttModels(KayaCloudStt.LIVE_MODEL, available)
        assertFalse(ordered.contains("gemini-transcribe-live-1"))
        assertEquals("gemini-3.5-flash-lite", ordered.first())
    }
}
