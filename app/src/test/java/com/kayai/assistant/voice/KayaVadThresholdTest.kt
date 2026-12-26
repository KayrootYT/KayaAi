package com.kayai.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaVadThresholdTest {
    @Test
    fun softVoiceAboveQuietFloorStartsSpeech() {
        assertEquals(264.0, KayaVadThreshold.startThreshold(120.0), 0.001)
        assertTrue(300.0 >= KayaVadThreshold.startThreshold(120.0))
    }

    @Test
    fun silentRoomKeepsReasonableMinimumThreshold() {
        assertEquals(170.0, KayaVadThreshold.startThreshold(40.0), 0.001)
    }

    @Test
    fun loudRoomThresholdIsCappedNotImpossible() {
        assertEquals(1_430.0, KayaVadThreshold.startThreshold(650.0), 0.001)
        assertEquals(1_430.0, KayaVadThreshold.startThreshold(5_000.0), 0.001)
    }

    @Test
    fun inSpeechHysteresisIsLowerThanStart() {
        val start = KayaVadThreshold.startThreshold(200.0)
        val active = KayaVadThreshold.activeThreshold(200.0, inSpeech = true)
        assertTrue(active < start)
        assertEquals(start * 0.55, active, 0.001)
    }

    @Test
    fun floorFallsFastTowardSilence() {
        assertEquals(275.0, KayaVadThreshold.updatedFloor(300.0, 50.0), 0.001)
    }

    @Test
    fun floorCrawlsUpwardSoSoftSpeechIsNotAbsorbed() {
        val updated = KayaVadThreshold.updatedFloor(120.0, 300.0)
        assertEquals(120.72, updated, 0.001)
        assertTrue(updated < 121.0)
    }

    @Test
    fun candidateNeedsMoreThanSlightBackgroundNoise() {
        assertFalse(KayaVadThreshold.isCandidate(180.0, 120.0))
        assertTrue(KayaVadThreshold.isCandidate(300.0, 120.0))
    }

    @Test
    fun lowFrequencyRumbleIsNotSpeechLike() {
        val hum = ShortArray(320) { if (it % 320 < 160) 500 else -500 }
        assertFalse(KayaVadThreshold.isSpeechLike(hum))
    }

    @Test
    fun speechBandZeroCrossingsRemainEligible() {
        val sampleRate = 16_000.0
        val voiceLike = ShortArray(320) { index ->
            val time = index / sampleRate
            (1_000 * kotlin.math.sin(2.0 * Math.PI * 180.0 * time) +
                800 * kotlin.math.sin(2.0 * Math.PI * 400.0 * time) +
                500 * kotlin.math.sin(2.0 * Math.PI * 900.0 * time) +
                300 * kotlin.math.sin(2.0 * Math.PI * 1_800.0 * time)).toInt().toShort()
        }
        assertTrue(KayaVadThreshold.isSpeechLike(voiceLike))
    }

    @Test
    fun broadbandNoiseDoesNotPassSpeechConfidenceGate() {
        var seed = 12345
        val noise = ShortArray(320) {
            seed = seed * 1_103_515_245 + 12_345
            ((seed ushr 16) and 0x7fff).minus(16_384).toShort()
        }
        assertFalse(KayaSpeechConfidence.isSpeech(noise))
    }

    @Test
    fun silenceDoesNotPassSpeechConfidenceGate() {
        assertFalse(KayaSpeechConfidence.isSpeech(ShortArray(320)))
    }

    @Test
    fun emptyAndSingleSampleFramesAreRejected() {
        assertFalse(KayaVadThreshold.isSpeechLike(shortArrayOf()))
        assertFalse(KayaVadThreshold.isSpeechLike(shortArrayOf(100)))
    }
}
