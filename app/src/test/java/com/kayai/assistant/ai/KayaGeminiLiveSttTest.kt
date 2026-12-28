package com.kayai.assistant.ai

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class KayaGeminiLiveSttTest {
    @Test
    fun setupJsonMatchesLiveTranscribeProtocol() {
        val json = KayaGeminiLiveStt.setupJson(
            languageCodes = listOf("hi-IN", "en-IN"),
            customVocabulary = listOf("Kaya", "Gemini"),
        )
        assertTrue(json.contains("\"model\":\"models/gemini-transcribe-live-1\""))
        assertTrue(json.contains("\"responseModalities\":[\"TEXT\"]"))
        assertTrue(json.contains("\"inputAudioTranscription\":{\"languageCodes\":[\"hi-IN\",\"en-IN\"]"))
        assertTrue(json.contains("\"mode\":\"VERBATIM\""))
        assertTrue(json.contains("\"customVocabulary\":[\"Kaya\",\"Gemini\"]"))
        assertTrue(json.contains("\"automaticActivityDetection\":{\"disabled\":true}"))
    }

    @Test
    fun setupJsonAllowsAutomaticLanguageDetectionWithEmptyList() {
        val json = KayaGeminiLiveStt.setupJson()
        assertTrue(json.contains("\"languageCodes\":[]"))
        assertFalse(json.contains("customVocabulary"))
    }

    @Test
    fun websocketUrlUsesLiveEndpointAndEncodesKey() {
        val url = KayaGeminiLiveStt.websocketUrl("abc+123/x")
        assertTrue(url.startsWith(KayaGeminiLiveStt.WS_ENDPOINT + "?key="))
        assertTrue(url.endsWith("abc%2B123%2Fx"))
    }

    @Test
    fun manualVadAndAudioMessagesMatchProtocol() {
        assertEquals("{\"realtimeInput\":{\"activityStart\":{}}}", KayaGeminiLiveStt.activityStartJson())
        assertEquals("{\"realtimeInput\":{\"activityEnd\":{}}}", KayaGeminiLiveStt.activityEndJson())
        assertEquals("{\"realtimeInput\":{\"audioStreamEnd\":true}}", KayaGeminiLiveStt.audioStreamEndJson())
        val chunk = KayaGeminiLiveStt.audioChunkJson("QUJD")
        assertTrue(chunk.contains("\"mimeType\":\"audio/pcm;rate=16000\""))
        assertTrue(chunk.contains("\"data\":\"QUJD\""))
    }

    @Test
    fun pcm16LittleEndianEncodingAndBase64Chunk() {
        val samples = shortArrayOf(1, -2, 300)
        val bytes = KayaGeminiLiveStt.pcm16LeBytes(samples)
        assertArrayEquals(byteArrayOf(1, 0, -2, -1, 0x2c, 0x01), bytes)
        val json = KayaGeminiLiveStt.encodePcmChunk(samples)
        val expected = Base64.getEncoder().encodeToString(bytes)
        assertTrue(json.contains("\"data\":\"$expected\""))
    }
}
