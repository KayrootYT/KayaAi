package com.kayai.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaEchoGateTest {
    @Test
    fun guardWindowAlwaysIgnoresTtsEcho() {
        val gate = KayaEchoGate(frameMs = 20L, calibrateFromMs = 60L, guardMs = 320L)
        gate.setTtsActive(true, 0L)
        // Even very loud TTS leakage in the guard window must not trigger barge-in.
        assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(9_000.0, 20L))
        assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(9_000.0, 100L))
        assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(9_000.0, 300L))
    }

    @Test
    fun residualEchoAfterCalibrationIsIgnoredUntilEnoughSpeechFrames() {
        val gate = KayaEchoGate(
            frameMs = 20L, calibrateFromMs = 60L, guardMs = 320L,
            minRms = 520.0, echoFloorFactor = 1.9, speechStartFrames = 4
        )
        gate.setTtsActive(true, 0L)
        // Calibrate residual echo floor at 1200 RMS during 60..320 ms.
        assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(1_200.0, 80L))
        assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(1_200.0, 160L))
        assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(1_200.0, 240L))
        assertTrue(gate.echoFloorRms() >= 1_200.0)

        // Echo-level frames after guard are ignored and do not accumulate speech run.
        repeat(10) { i ->
            assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(1_500.0, 340L + i * 20L))
        }
        // Threshold is max(520, 1200 * 1.9 = 2280). Three loud user frames are not enough.
        assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(2_600.0, 600L))
        assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(2_600.0, 620L))
        assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(2_600.0, 640L))
        assertEquals(KayaEchoGate.Decision.BARGE_IN, gate.observe(2_600.0, 660L))
    }

    @Test
    fun loudUserVoiceBargesInImmediatelyAfterGuard() {
        val gate = KayaEchoGate(frameMs = 20L, calibrateFromMs = 60L, guardMs = 320L, loudBargeRms = 3800.0)
        gate.setTtsActive(true, 0L)
        assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(900.0, 100L))
        assertEquals(KayaEchoGate.Decision.BARGE_IN, gate.observe(5_000.0, 400L))
    }

    @Test
    fun ownVoiceEchoWithHighConfidenceRemainsIgnored() {
        val gate = KayaEchoGate()
        gate.setTtsActive(true, 0L)
        repeat(40) { index ->
            assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(2_000.0, 20L + index * 20L, speechConfidence = 0.72f))
        }
    }

    @Test
    fun positiveSpeechRunResetsWhenEchoDrops() {
        val gate = KayaEchoGate(frameMs = 20L, calibrateFromMs = 60L, guardMs = 320L, speechStartFrames = 4)
        gate.setTtsActive(true, 0L)
        gate.observe(500.0, 100L)
        assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(2_600.0, 400L))
        assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(2_600.0, 420L))
        assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(2_600.0, 440L))
        // Quiet/echo frame breaks the run.
        assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(500.0, 460L))
        assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(2_600.0, 480L))
        assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(2_600.0, 500L))
        assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(2_600.0, 520L))
        assertEquals(KayaEchoGate.Decision.BARGE_IN, gate.observe(2_600.0, 540L))
    }

    @Test
    fun postTtsReleaseWindowIgnoresEchoTailThenTracksSpeech() {
        val gate = KayaEchoGate(frameMs = 20L, releaseMs = 220L)
        gate.setTtsActive(true, 0L)
        gate.observe(500.0, 100L)
        gate.setTtsActive(false, 1_000L)
        assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(1_500.0, 1_010L))
        assertEquals(KayaEchoGate.Decision.IGNORE, gate.observe(1_500.0, 1_200L))
        assertEquals(KayaEchoGate.Decision.TRACK, gate.observe(1_500.0, 1_230L))
        assertEquals(KayaEchoGate.Decision.TRACK, gate.observe(700.0, 1_250L))
    }

    @Test
    fun acceptedBargeInClearsReleaseWindowSoUserSpeechContinues() {
        val gate = KayaEchoGate()
        gate.setTtsActive(true, 0L)
        gate.observe(500.0, 100L)
        assertEquals(KayaEchoGate.Decision.BARGE_IN, gate.observe(5_000.0, 400L))
        gate.onBargeInAccepted()
        // Playback is stopping because the user is already speaking: the next frames are tracked.
        assertEquals(KayaEchoGate.Decision.TRACK, gate.observe(3_000.0, 420L))
        assertEquals(KayaEchoGate.Decision.TRACK, gate.observe(0.0, 440L))
    }

    @Test
    fun highEnergyBackgroundNoiseWithoutSpeechConfidenceDoesNotBargeIn() {
        val gate = KayaEchoGate()
        gate.setTtsActive(true, 1_000L)
        repeat(20) { index ->
            assertEquals(
                KayaEchoGate.Decision.IGNORE,
                gate.observe(5_000.0, 1_400L + index * 20L, speechConfidence = 0.15f)
            )
        }
        assertTrue(gate.isSpeaking())
    }

    @Test
    fun resetClearsAllState() {
        val gate = KayaEchoGate()
        gate.setTtsActive(true, 0L)
        gate.observe(1_000.0, 100L)
        gate.reset()
        assertEquals(KayaEchoGate.Decision.TRACK, gate.observe(5_000.0, 120L))
        assertEquals(0.0, gate.echoFloorRms(), 0.0001)
        assertEquals(false, gate.isSpeaking())
    }
}
