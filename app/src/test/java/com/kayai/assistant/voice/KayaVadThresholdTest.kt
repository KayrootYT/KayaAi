package com.kayai.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaVadThresholdTest {
    @Test
    fun softVoiceAboveQuietFloorStartsSpeech() {
        // Old logic needed RMS >= 420 here; a soft voice at ~300 was never heard.
        assertEquals(240.0, KayaVadThreshold.startThreshold(120.0), 0.001)
        assertTrue(300.0 >= KayaVadThreshold.startThreshold(120.0))
    }

    @Test
    fun silentRoomKeepsLowMinimumThreshold() {
        assertEquals(150.0, KayaVadThreshold.startThreshold(40.0), 0.001)
    }

    @Test
    fun loudRoomThresholdIsCappedNotImpossible() {
        assertEquals(1_300.0, KayaVadThreshold.startThreshold(800.0), 0.001)
        assertEquals(1_300.0, KayaVadThreshold.startThreshold(5_000.0), 0.001)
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
        // Old logic: 180 * 0.95 + 300 * 0.05 = 186 per frame -> lock-out within a second.
        val updated = KayaVadThreshold.updatedFloor(120.0, 300.0)
        assertEquals(120.72, updated, 0.001)
        assertTrue(updated < 121.0)
    }

    @Test
    fun softSpeechSyllablePeaksStartSpeechAboveFloor() {
        // Real speech is not constant RMS: soft consonant frames (~180) alternate
        // with vowel peaks (~450). Replicate the VAD guard exactly: a frame starts
        // speech when it reaches the start threshold OR completes a 4-frame
        // candidate run; the floor only learns from non-candidate frames.
        var floor = 180.0
        var run = 0
        var triggered = false
        val pattern = listOf(180.0, 450.0, 420.0, 200.0, 460.0, 430.0, 190.0, 440.0, 450.0, 210.0)
        outer@ for (rep in 0 until 5) {
            for (rms in pattern) {
                run = if (KayaVadThreshold.isCandidate(rms, floor)) run + 1 else 0
                val voiced = rms >= KayaVadThreshold.startThreshold(floor) || run >= 4
                if (voiced) { triggered = true; break@outer }
                if (run == 0) floor = KayaVadThreshold.updatedFloor(floor, rms)
            }
        }
        assertTrue("soft speech peaks must start speech", triggered)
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
