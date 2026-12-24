package com.kayai.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaCloudTtsTest {
    @Test
    fun voiceCatalogueHasFemaleAndMaleGeminiVoices() {
        assertTrue(KayaCloudTts.FEMALE_VOICES.any { it.name == "Kore" })
        assertTrue(KayaCloudTts.FEMALE_VOICES.any { it.name == "Aoede" })
        assertTrue(KayaCloudTts.MALE_VOICES.any { it.name == "Puck" })
        assertTrue(KayaCloudTts.MALE_VOICES.any { it.name == "Charon" })
        assertTrue(KayaCloudTts.MALE_VOICES.any { it.name == "Sadachbia" })
        val femaleNames = KayaCloudTts.FEMALE_VOICES.map { it.name }.toSet()
        val maleNames = KayaCloudTts.MALE_VOICES.map { it.name }.toSet()
        assertTrue(femaleNames.intersect(maleNames).isEmpty())
        assertEquals("Kore", KayaCloudTts.voiceByName("kore")?.name)
        assertEquals("Female", KayaCloudTts.voiceByName("Leda")?.gender)
        assertEquals("Male", KayaCloudTts.voiceByName("Orus")?.gender)
    }

    @Test
    fun requestJsonContainsTextVoiceAndAudioModality() {
        val json = KayaCloudTts.buildRequestJson("Namaste, main Kaya hoon.", "Kore")
        assertTrue(json.contains("\"text\":\"Namaste, main Kaya hoon.\""))
        assertTrue(json.contains("\"voiceName\":\"Kore\""))
        assertTrue(json.contains("\"AUDIO\""))
        val escaped = KayaCloudTts.buildRequestJson("Bolo \"haan\" na", "Puck")
        assertTrue(escaped.contains("Bolo \\\"haan\\\" na"))
    }

    @Test
    fun parseSampleRateFromMime() {
        assertEquals(24_000, KayaCloudTts.parseSampleRate("audio/L16;rate=24000"))
        assertEquals(24_000, KayaCloudTts.parseSampleRate("audio/pcm"))
        assertEquals(16_000, KayaCloudTts.parseSampleRate("audio/L16;rate=16000"))
    }

    @Test
    fun bytesToPcm16IsLittleEndian() {
        // 0x0102 -> 258, 0xFFFE -> -2, trailing odd byte ignored.
        val pcm = KayaCloudTts.bytesToPcm16(byteArrayOf(0x02, 0x01, 0xFE.toByte(), 0xFF.toByte(), 0x55))
        assertEquals(2, pcm.size)
        assertEquals(258, pcm[0].toInt())
        assertEquals(-2, pcm[1].toInt())
    }

    @Test
    fun resamplePcm16ConvertsRates() {
        val pcm = shortArrayOf(0, 1000, -1000, 0)
        val same = KayaCloudTts.resamplePcm16(pcm, 24000, 24000)
        assertTrue(same.contentEquals(pcm))
        val doubled = KayaCloudTts.resamplePcm16(pcm, 8000, 16000)
        assertEquals(8, doubled.size)
        val halved = KayaCloudTts.resamplePcm16(pcm, 16000, 8000)
        assertEquals(2, halved.size)
    }

    @Test
    fun ttsOrderingFiltersToAvailableTtsModels() {
        val available = listOf("models/gemini-2.5-flash-preview-tts", "models/gemini-3.5-flash-lite")
        val ordered = KayaCloudTts.orderTtsModels("gemini-2.5-pro-preview-tts", available)
        assertEquals("gemini-2.5-flash-preview-tts", ordered.first())
        assertTrue(ordered.none { it.contains("flash-lite") })
    }
}
