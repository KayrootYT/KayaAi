package com.kayai.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaVadThresholdTest {
    @Test
    fun softVoiceAboveQuietFloorStartsSpeech() {
        // Old logic needed RMS >= 420 here; a soft voice at ~300 was never heard.
        assertEquals(276.0, KayaVadThreshold.startThreshold(120.0), 0.001)
        assertTrue(300.0 >= KayaVadThreshold.startThreshold(120.0))
    }

    @Test
    fun silentRoomKeepsLowMinimumThreshold() {
        assertEquals(180.0, KayaVadThreshold.startThreshold(40.0), 0.001)
    }

    @Test
    fun loudRoomThresholdIsCappedNotImpossible() {
        assertEquals(1_600.0, KayaVadThreshold.startThreshold(800.0), 0.001)
        assertEquals(1_600.0, KayaVadThreshold.startThreshold(5_000.0), 0.001)
    }

    @Test
    fun inSpeechHysteresisIsLowerThanStart() {
        val start = KayaVadThreshold.startThreshold(200.0)
        val active = KayaVadThreshold.activeThreshold(200.0, inSpeech = true)
        assertTrue(active < start)
        assertEquals(start * 0.65, active, 0.001)
    }

    @Test
    fun floorFallsFastTowardSilence() {
        assertEquals(275.0, KayaVadThreshold.updatedFloor(300.0, 50.0), 0.001)
    }

    @Test
    fun floorCrawlsUpwardSoSoftSpeechIsNotAbsorbed() {
        // Old logic: 180 * 0.95 + 300 * 0.05 = 186 per frame -> lock-out within a second.
        val updated = KayaVadThreshold.updatedFloor(120.0, 300.0)
        assertEquals(120.72, updated, 0.001)
        assertTrue(updated < 121.0)
    }

    @Test
    fun sustainedSoftSpeechStaysCandidateAboveFloor() {
        var floor = 180.0
        repeat(50) { floor = KayaVadThreshold.updatedFloor(floor, 300.0) }
        // Even after the floor creeps toward the voice, syllable peaks remain
        // candidates (the run detector in the VAD starts speech from these).
        assertTrue(KayaVadThreshold.isCandidate(300.0, floor))
    }

    @Test
    fun loudSyllablePeakIsCandidateInNoisyRoom() {
        assertTrue(KayaVadThreshold.isCandidate(600.0, 300.0))
    }

    @Test
    fun silenceIsNeverCandidate() {
        assertTrue(!KayaVadThreshold.isCandidate(60.0, 120.0))
        assertTrue(!KayaVadThreshold.isCandidate(0.0, 40.0))
    }
}
