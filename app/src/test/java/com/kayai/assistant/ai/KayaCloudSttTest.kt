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
        assertTrue(json.contains("}}}]},\"generationConfig\""))
        assertFalse(json.contains("\"{\"inlineData\""))
    }

    @Test
    fun fallbackModelsStartWithDefault() {
        assertEquals(KayaCloudStt.DEFAULT_MODEL, KayaCloudStt.FALLBACK_MODELS.first())
        assertTrue(KayaCloudStt.FALLBACK_MODELS.all { it.contains("flash") })
    }
}
