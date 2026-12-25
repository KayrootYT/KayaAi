package com.kayai.assistant.voice

/**
 * Pure thresholds for the energy VAD in [KayAiLiveAudioVad].
 *
 * The previous logic used `max(420, noiseFloor * 2.5)` and learned the noise floor at
 * 5% per 20 ms frame from every unvoiced frame. Soft speech below 420 RMS therefore
 * counted as "noise", pushed the floor up toward the speech level within a second,
 * and raised the threshold to ~2.5x that level — the listener locked itself out and
 * never heard the user again (a quieter voice than the loud starting syllable could
 * never trigger). This version learns the floor slowly upward (possible speech is
 * not absorbed as noise), quickly downward toward real silence, lowers the absolute
 * minimum for close/soft voices, and accepts a short candidate run above the floor
 * so syllable peaks trigger speech even before the main threshold is reached.
 */
object KayaVadThreshold {
    private const val MIN_FLOOR_RMS = 40.0
    private const val MAX_FLOOR_RMS = 800.0
    private const val MIN_START_RMS = 180.0
    private const val MAX_START_RMS = 1_600.0
    private const val START_FACTOR = 2.3

    /** RMS a frame must reach to start speech from silence. */
    fun startThreshold(noiseFloorRms: Double): Double {
        val floor = noiseFloorRms.coerceIn(MIN_FLOOR_RMS, MAX_FLOOR_RMS)
        return (floor * START_FACTOR).coerceIn(MIN_START_RMS, MAX_START_RMS)
    }

    /** Hysteresis: while already in speech, a lower level keeps the utterance alive. */
    fun activeThreshold(noiseFloorRms: Double, inSpeech: Boolean): Double =
        if (inSpeech) startThreshold(noiseFloorRms) * 0.65 else startThreshold(noiseFloorRms)

    /** Clearly above the learned floor, but possibly below the start threshold. */
    fun isCandidate(rms: Double, noiseFloorRms: Double): Boolean {
        val floor = noiseFloorRms.coerceIn(MIN_FLOOR_RMS, MAX_FLOOR_RMS)
        return rms >= maxOf(160.0, floor * 1.75)
    }

    /**
     * Minimum-statistics style floor update: fall fast toward quieter frames, crawl
     * upward only 0.4% per frame toward louder ones so sustained soft speech is
     * never absorbed into the noise floor quickly enough to lock the VAD out.
     */
    fun updatedFloor(noiseFloorRms: Double, rms: Double): Double {
        val floor = noiseFloorRms.coerceIn(MIN_FLOOR_RMS, MAX_FLOOR_RMS)
        val level = rms.coerceAtLeast(0.0)
        return if (level < floor) {
            (floor * 0.90 + level * 0.10).coerceAtLeast(MIN_FLOOR_RMS)
        } else {
            (floor + (level - floor) * 0.004).coerceAtMost(MAX_FLOOR_RMS)
        }
    }
}
