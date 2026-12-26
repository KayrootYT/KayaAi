package com.kayai.assistant.voice

/**
 * Conservative, low-cost speech gate for 16 kHz PCM frames.
 *
 * RMS alone is not enough: a fan, road rumble or handling noise can sit above an
 * energy threshold and repeatedly open false utterances. We combine a higher
 * candidate threshold, a longer confirmation run and a broad zero-crossing guard.
 * This is still a lightweight heuristic (not a neural VAD); it deliberately avoids
 * claiming that arbitrary background noise can be classified perfectly.
 */
object KayaVadThreshold {
    private const val MIN_FLOOR_RMS = 40.0
    private const val MAX_FLOOR_RMS = 650.0
    private const val MIN_START_RMS = 170.0
    private const val MAX_START_RMS = 1_600.0
    private const val START_FACTOR = 2.2
    private const val MIN_CANDIDATE_RMS = 160.0
    private const val CANDIDATE_FACTOR = 1.75

    /** RMS a frame must reach to start speech from silence. */
    fun startThreshold(noiseFloorRms: Double): Double {
        val floor = noiseFloorRms.coerceIn(MIN_FLOOR_RMS, MAX_FLOOR_RMS)
        return (floor * START_FACTOR).coerceIn(MIN_START_RMS, MAX_START_RMS)
    }

    /** Hysteresis: while already in speech, a lower level keeps the utterance alive. */
    fun activeThreshold(noiseFloorRms: Double, inSpeech: Boolean): Double =
        if (inSpeech) startThreshold(noiseFloorRms) * 0.55 else startThreshold(noiseFloorRms)

    /** A frame must be clearly above the floor before it contributes to speech confirmation. */
    fun isCandidate(rms: Double, noiseFloorRms: Double): Boolean {
        val floor = noiseFloorRms.coerceIn(MIN_FLOOR_RMS, MAX_FLOOR_RMS)
        return rms >= maxOf(MIN_CANDIDATE_RMS, floor * CANDIDATE_FACTOR)
    }

    /**
     * Rejects near-DC/low-frequency rumble and very broadband hiss before energy can
     * open the microphone gate. Speech spans a broad, non-extreme zero-crossing range.
     * The bounds are intentionally permissive for Hindi consonants and soft voices.
     */
    fun isSpeechLike(frame: ShortArray): Boolean {
        if (frame.size < 2) return false
        var crossings = 0
        var previous = frame[0].toInt()
        for (i in 1 until frame.size) {
            val current = frame[i].toInt()
            if ((previous < 0 && current >= 0) || (previous >= 0 && current < 0)) crossings++
            previous = current
        }
        val rate = crossings.toDouble() / (frame.size - 1)
        return rate in 0.008..0.38
    }

    /**
     * Minimum-statistics style floor update: fall fast toward quieter frames, crawl
     * upward only 0.4% per frame so sustained soft speech is not quickly absorbed.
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
