package com.kayai.assistant.guardian

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Audio feature front-end for Maya's Voice Guardian models.
 *
 * Mirrors the TORCHAUDIO_MEL path used by C1500Ok2.b():
 *  - 16 kHz mono float waveform
 *  - 256-sample reflection padding on both sides
 *  - 400-sample Hann(periodic=false) window, 160 hop, 512 FFT
 *  - 80 triangular mel bands from 20 Hz to 7600 Hz (global power spectrum)
 *  - natural log with 1e-10 floor, then per-mel mean normalization over frames
 * Model input: [1, frames, 80].
 */
internal object GuardianFeatureExtractor {
    const val SAMPLE_RATE = 16_000
    const val N_FFT = 512
    const val WIN_LENGTH = 400
    const val HOP_LENGTH = 160
    const val N_MELS = 80
    const val PAD = 256
    private const val F_MIN = 20.0
    private const val F_MAX = 7600.0

    private val window: DoubleArray = DoubleArray(WIN_LENGTH) { i ->
        0.5 - 0.5 * cos(2.0 * PI * i / (WIN_LENGTH - 1).toDouble())
    }

    private val melBanks: Array<DoubleArray> = buildMelBanks()

    private fun buildMelBanks(): Array<DoubleArray> {
        val melMin = 2595.0 * log10(1.0 + F_MIN / 700.0)
        val melMax = 2595.0 * log10(1.0 + F_MAX / 700.0)
        val points = N_MELS + 2
        val hz = DoubleArray(points) { i ->
            val mel = melMin + (melMax - melMin) * i.toDouble() / (points - 1).toDouble()
            700.0 * (10.0.pow(mel / 2595.0) - 1.0)
        }
        val bins = N_FFT / 2 + 1
        return Array(N_MELS) { band ->
            val lower = hz[band]
            val center = hz[band + 1]
            val upper = hz[band + 2]
            DoubleArray(bins) { k ->
                val freq = k.toDouble() * SAMPLE_RATE / N_FFT
                when {
                    freq < lower || freq > upper -> 0.0
                    freq <= center -> if (center > lower) (freq - lower) / (center - lower) else 0.0
                    else -> if (upper > center) (upper - freq) / (upper - center) else 0.0
                }
            }
        }
    }

    fun logMel80(samples: FloatArray): Array<FloatArray> {
        val n = samples.size
        require(n > 0) { "Audio khali hai." }
        val frames = n / HOP_LENGTH + 1
        val padded = FloatArray(n + PAD * 2)
        for (i in 0 until PAD) {
            val leftIndex = (PAD - i).coerceIn(0, n - 1)
            padded[i] = samples[leftIndex]
            val rightIndex = ((n - 2) - i).coerceIn(0, n - 1)
            padded[PAD + n + i] = samples[rightIndex]
        }
        System.arraycopy(samples, 0, padded, PAD, n)

        val features = Array(frames) { FloatArray(N_MELS) }
        val re = DoubleArray(N_FFT)
        val im = DoubleArray(N_FFT)
        val power = DoubleArray(N_FFT / 2 + 1)
        for (frame in 0 until frames) {
            java.util.Arrays.fill(re, 0.0)
            java.util.Arrays.fill(im, 0.0)
            val start = frame * HOP_LENGTH
            for (i in 0 until WIN_LENGTH) {
                re[i] = padded[start + i].toDouble() * window[i]
            }
            fft(re, im)
            for (k in 0..N_FFT / 2) {
                power[k] = re[k] * re[k] + im[k] * im[k]
            }
            val row = features[frame]
            for (band in 0 until N_MELS) {
                val bank = melBanks[band]
                var energy = 0.0
                for (k in bank.indices) {
                    energy += bank[k] * power[k]
                }
                if (energy < 1.0e-10) energy = 1.0e-10
                row[band] = ln(energy).toFloat()
            }
        }
        // Per-mel-band mean normalization across frames (same as C1500Ok2.b()).
        for (band in 0 until N_MELS) {
            var sum = 0.0
            for (frame in 0 until frames) sum += features[frame][band]
            val mean = (sum / frames).toFloat()
            for (frame in 0 until frames) features[frame][band] -= mean
        }
        return features
    }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val angle = -2.0 * PI / len.toDouble()
            val wRe = cos(angle)
            val wIm = sin(angle)
            var start = 0
            while (start < n) {
                var curRe = 1.0
                var curIm = 0.0
                val half = len / 2
                for (k in 0 until half) {
                    val a = start + k
                    val b = a + half
                    val vRe = re[b] * curRe - im[b] * curIm
                    val vIm = re[b] * curIm + im[b] * curRe
                    val uRe = re[a]
                    val uIm = im[a]
                    re[a] = uRe + vRe
                    im[a] = uIm + vIm
                    re[b] = uRe - vRe
                    im[b] = uIm - vIm
                    val nextRe = curRe * wRe - curIm * wIm
                    curIm = curRe * wIm + curIm * wRe
                    curRe = nextRe
                }
                start += len
            }
            len = len shl 1
        }
    }
}

/** Captures mono 16 kHz PCM16 microphone audio and converts it to float [-1, 1]. */
internal object GuardianRecorder {
    const val SAMPLE_RATE = 16_000

    suspend fun record(context: Context, seconds: Int): FloatArray = withContext(Dispatchers.IO) {
        check(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            "Microphone permission chahiye."
        }
        val totalSamples = SAMPLE_RATE * seconds.coerceIn(1, 15)
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        check(minBuffer > 0) { "Is device par 16 kHz audio capture available nahi hai." }
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuffer * 2, 4096)
        )
        check(recorder.state == AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            "Microphone recorder initialize nahi hua."
        }
        val out = FloatArray(totalSamples)
        try {
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Microphone start nahi hua." }
            var offset = 0
            val buffer = ShortArray(1600)
            while (offset < totalSamples) {
                val count = recorder.read(buffer, 0, minOf(buffer.size, totalSamples - offset))
                if (count <= 0) break
                for (i in 0 until count) {
                    out[offset + i] = buffer[i] / 32768f
                }
                offset += count
            }
            if (offset < SAMPLE_RATE) error("Recording bahut chhoti thi — dobara try karein.")
            if (offset == totalSamples) out else out.copyOf(offset)
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
        }
    }
}

internal fun l2Normalize(vector: FloatArray) {
    var sum = 0.0
    for (v in vector) sum += v * v
    val norm = sqrt(sum)
    if (norm < 1.0e-9) return
    val inv = (1.0 / norm).toFloat()
    for (i in vector.indices) vector[i] *= inv
}

internal fun dotProduct(a: FloatArray, b: FloatArray): Float {
    val n = minOf(a.size, b.size)
    var sum = 0f
    for (i in 0 until n) sum += a[i] * b[i]
    return sum
}

internal fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
    if (a.isEmpty() || a.size != b.size) return 0f
    var dot = 0.0
    var na = 0.0
    var nb = 0.0
    for (i in a.indices) {
        val x = a[i]
        val y = b[i]
        dot += x * y
        na += x * x
        nb += y * y
    }
    if (na < 1.0e-9 || nb < 1.0e-9) return 0f
    return (dot / (sqrt(na) * sqrt(nb))).toFloat()
}
