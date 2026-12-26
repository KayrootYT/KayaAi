package com.kayai.assistant.voice

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * Lightweight frame-level speech confidence estimator for 16 kHz PCM.
 *
 * This is a guard in front of the endpoint detector, not a replacement for a trained
 * neural VAD. It combines speech-band energy, zero-crossing rate, spectral flatness
 * and single-tone dominance so steady hum and broadband hiss are less likely to open
 * a turn. Android's hardware/platform NoiseSuppressor and AEC are attached separately.
 */
object KayaSpeechConfidence {
    const val MIN_CONFIDENCE = 0.62f
    private const val SAMPLE_RATE = 16_000.0

    data class Features(
        val confidence: Float,
        val zeroCrossingRate: Double,
        val speechBandRatio: Double,
        val spectralFlatness: Double,
        val dominantBinRatio: Double
    )

    fun analyze(frame: ShortArray): Features {
        if (frame.size < 64) return Features(0f, 0.0, 0.0, 1.0, 1.0)

        var crossings = 0
        var previous = frame[0].toInt()
        var totalEnergy = 0.0
        for (i in frame.indices) {
            val sample = frame[i].toDouble()
            totalEnergy += sample * sample
            if (i > 0) {
                val current = sample.toInt()
                if ((previous < 0 && current >= 0) || (previous >= 0 && current < 0)) crossings++
                previous = current
            }
        }
        val zcr = crossings.toDouble() / (frame.size - 1)
        if (totalEnergy < 1.0) return Features(0f, zcr, 0.0, 1.0, 1.0)

        // DFT power at every second positive-frequency bin keeps the work bounded
        // (~13k multiply-accumulates per 20 ms frame).
        var allBandPower = 0.0
        var speechBandPower = 0.0
        var maxSpeechBinPower = 0.0
        var logPowerSum = 0.0
        var speechBinCount = 0
        val n = frame.size.toDouble()
        for (bin in 1..(frame.size / 2 - 1) step 2) {
            val frequency = bin * SAMPLE_RATE / n
            val omega = 2.0 * PI * bin / n
            val coeff = 2.0 * cos(omega)
            var q1 = 0.0
            var q2 = 0.0
            for (sample in frame) {
                val q0 = coeff * q1 - q2 + sample.toDouble()
                q2 = q1
                q1 = q0
            }
            val power = max(0.0, q1 * q1 + q2 * q2 - coeff * q1 * q2)
            allBandPower += power
            if (frequency in 150.0..3_800.0) {
                speechBandPower += power
                maxSpeechBinPower = max(maxSpeechBinPower, power)
                logPowerSum += ln(power + 1.0)
                speechBinCount++
            }
        }

        val bandRatio = if (allBandPower > 0.0) speechBandPower / allBandPower else 0.0
        val meanPower = if (speechBinCount > 0) speechBandPower / speechBinCount else 0.0
        val flatness = if (meanPower > 0.0 && speechBinCount > 0) {
            (exp(logPowerSum / speechBinCount) / (meanPower + 1.0)).coerceIn(0.0, 1.0)
        } else  {
            1.0
        }
        val dominantRatio = if (speechBandPower > 0.0) maxSpeechBinPower / speechBandPower else 1.0

        val zcrScore = when {
            zcr in 0.015..0.30 -> 1.0
            zcr in 0.008..0.36 -> 0.55
            else -> 0.0
        }
        val bandScore = ((bandRatio - 0.42) / 0.48).coerceIn(0.0, 1.0)
        val flatnessScore = (1.0 - ((flatness - 0.08) / 0.72)).coerceIn(0.0, 1.0)
        val tonalPenalty = if (dominantRatio > 0.72) 0.0 else 1.0
        val confidence = (0.28 * zcrScore + 0.44 * bandScore + 0.28 * flatnessScore) * tonalPenalty

        return Features(
            confidence = confidence.toFloat().coerceIn(0f, 1f),
            zeroCrossingRate = zcr,
            speechBandRatio = bandRatio,
            spectralFlatness = flatness,
            dominantBinRatio = dominantRatio
        )
    }

    fun isSpeech(frame: ShortArray): Boolean = analyze(frame).confidence >= MIN_CONFIDENCE
}
