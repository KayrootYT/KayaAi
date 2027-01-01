package com.kayai.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaSmartRouterAndVisionTest {
    @Test
    fun detectsWeatherQueriesInHindiHinglishAndEnglish() {
        assertTrue(KayaSmartRouter.isWeatherQuery("temperature batao"))
        assertTrue(KayaSmartRouter.isWeatherQuery("Delhi ka mausam kaisa hai"))
        assertTrue(KayaSmartRouter.isWeatherQuery("आज तापमान कितना है"))
        assertTrue(KayaSmartRouter.isWeatherQuery("will it rain today"))
        assertFalse(KayaSmartRouter.isWeatherQuery("YouTube par gaana chalao"))
    }

    @Test
    fun extractsCityWhenPresentAndReturnsNullForLocalRequests() {
        assertEquals("Delhi", KayaSmartRouter.extractCity("Delhi ka temperature batao"))
        assertEquals("Dehradun", KayaSmartRouter.extractCity("weather in Dehradun today"))
        assertEquals("Mumbai", KayaSmartRouter.extractCity("Mumbai mein mausam kaisa hai"))
        assertNull(KayaSmartRouter.extractCity("temperature batao"))
        assertNull(KayaSmartRouter.extractCity("aaj ka mausam kaisa hai"))
    }

    @Test
    fun localOcrMatchIsLanguageAwareAndRejectsUnrelatedLabels() {
        assertEquals(100, KayaLocalScreenOcr.matchScore("Search", "SEARCH"))
        assertEquals(85, KayaLocalScreenOcr.matchScore("खोज", "खोज बटन"))
        assertEquals(0, KayaLocalScreenOcr.matchScore("Send message", "Cancel"))
    }

    @Test
    fun localOcrNormalizesPunctuationAndWhitespace() {
        assertEquals("send message", KayaLocalScreenOcr.normalize("  Send   Message! "))
        assertEquals("खोज बटन", KayaLocalScreenOcr.normalize("खोज-बटन"))
    }

    @Test
    fun parsesVisionElementMatchAndRejectsLowConfidenceOrOutOfBounds() {
        val ok = KayaVisionClient.parseElementMatch(
            """```json
            {"found":true,"x":0.42,"y":0.73,"label":"Search","confidence":0.88,"note":"top icon"}
            ```"""
        )
        assertTrue(ok.found)
        assertEquals(0.42f, ok.normX, 0.001f)
        assertEquals(0.73f, ok.normY, 0.001f)
        assertEquals("Search", ok.label)

        val lowConf = KayaVisionClient.parseElementMatch(
            """{"found":true,"x":0.5,"y":0.5,"label":"Button","confidence":0.2}"""
        )
        assertFalse(lowConf.found)

        val outOfBounds = KayaVisionClient.parseElementMatch(
            """{"found":true,"x":1.5,"y":0.5,"label":"Button","confidence":0.9}"""
        )
        assertFalse(outOfBounds.found)
    }
}
