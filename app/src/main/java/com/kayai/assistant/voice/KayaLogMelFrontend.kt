package com.kayai.assistant.voice

import java.io.File
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin 16 kHz log-mel spectrogram frontend for Kaya's own CTC acoustic model.
 * No external native library or pretrained weights required.
 */
object KayaLogMelFrontend {
    const val SAMPLE_RATE = 16_000
    const val FFT_SIZE = 512
    const val FRAME_LEN = 400 // 25 ms
    const val HOP_LEN = 160   // 10 ms
    const val N_MELS = 40

    private val hannWindow = FloatArray(FRAME_LEN) { i ->
        (0.5 - 0.5 * cos(2.0 * PI * i / (FRAME_LEN - 1))).toFloat()
    }
    private val melFilters: Array<FloatArray> by lazy { buildMelFilterbank() }

    fun readMono16kWav(file: File): FloatArray {
        RandomAccessFile(file, "r").use { raf ->
            require(raf.length() > 44L) { "${file.name}: WAV file is too small." }
            val header = ByteArray(44)
            raf.readFully(header)
            require(String(header, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(header, 8, 4, Charsets.US_ASCII) == "WAVE") {
                "${file.name}: Not a valid WAV file."
            }
            val channels = ((header[23].toInt() and 0xff) shl 8) or (header[22].toInt() and 0xff)
            val rate = (header[24].toInt() and 0xff) or
                ((header[25].toInt() and 0xff) shl 8) or
                ((header[26].toInt() and 0xff) shl 16) or
                ((header[27].toInt() and 0xff) shl 24)
            val bits = ((header[35].toInt() and 0xff) shl 8) or (header[34].toInt() and 0xff)
            require(bits == 16 && channels in 1..2 && rate in 8_000..48_000) {
                "${file.name}: Unsupported WAV format ($rate Hz, $channels ch, $bits-bit)."
            }
            val pcmBytes = ByteArray((raf.length() - 44L).toInt())
            raf.readFully(pcmBytes)
            val sampleCount = pcmBytes.size / (2 * channels)
            val mono = FloatArray(sampleCount)
            var idx = 0
            for (i in 0 until sampleCount) {
                var sum = 0f
                for (c in 0 until channels) {
                    val lo = pcmBytes[idx].toInt() and 0xff
                    val hi = pcmBytes[idx + 1].toInt()
                    val s = ((hi shl 8) or lo).toShort().toFloat() / 32768f
                    sum += s
                    idx += 2
                }
                mono[i] = sum / channels
            }
            return if (rate == SAMPLE_RATE) mono else resampleLinear(mono, rate, SAMPLE_RATE)
        }
    }

    fun extract(wavFile: File): Array<FloatArray> = extractFromFloat(readMono16kWav(wavFile))

    /** Reads 16 kHz mono PCM16 WAV samples (as written by the decoder and sample recorder). */
    fun readPcm16(file: File): ShortArray {
        require(file.isFile && file.length() > 44L) { "${file.name}: WAV file is empty or missing." }
        val pcmBytes = ByteArray((file.length() - 44L).toInt())
        RandomAccessFile(file, "r").use { raf ->
            val header = ByteArray(44)
            raf.readFully(header)
            require(String(header, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(header, 8, 4, Charsets.US_ASCII) == "WAVE") {
                "${file.name}: Not a valid WAV file."
            }
            val channels = ((header[23].toInt() and 0xff) shl 8) or (header[22].toInt() and 0xff)
            val rate = (header[24].toInt() and 0xff) or
                ((header[25].toInt() and 0xff) shl 8) or
                ((header[26].toInt() and 0xff) shl 16) or
                ((header[27].toInt() and 0xff) shl 24)
            val bits = ((header[35].toInt() and 0xff) shl 8) or (header[34].toInt() and 0xff)
            require(rate == SAMPLE_RATE && channels == 1 && bits == 16) {
                "${file.name}: Expected 16 kHz mono PCM16 WAV (got $rate Hz, $channels ch, $bits-bit)."
            }
            raf.readFully(pcmBytes)
        }
        return ShortArray(pcmBytes.size / 2) { i ->
            val lo = pcmBytes[i * 2].toInt() and 0xff
            val hi = pcmBytes[i * 2 + 1].toInt()
            ((hi shl 8) or lo).toShort()
        }
    }

    /** Extracts normalized log-mel features directly from 16 kHz mono PCM16 samples. */
    fun extractFromPcm16(samples: ShortArray): Array<FloatArray> {
        if (samples.size < FRAME_LEN) return emptyArray()
        val floats = FloatArray(samples.size) { samples[it] / 32768f }
        return extractFromFloat(floats)
    }

    fun extractFromFloat(samples: FloatArray): Array<FloatArray> {
        if (samples.size < FRAME_LEN) return emptyArray()
        // Pre-emphasis
        val emph = FloatArray(samples.size)
        emph[0] = samples[0]
        for (i in 1 until samples.size) emph[i] = samples[i] - 0.97f * samples[i - 1]

        val numFrames = 1 + (emph.size - FRAME_LEN) / HOP_LEN
        val out = Array(numFrames) { FloatArray(N_MELS) }
        val real = FloatArray(FFT_SIZE)
        val imag = FloatArray(FFT_SIZE)
        val power = FloatArray(FFT_SIZE / 2 + 1)

        for (f in 0 until numFrames) {
            val offset = f * HOP_LEN
            real.fill(0f)
            imag.fill(0f)
            for (i in 0 until FRAME_LEN) {
                real[i] = emph[offset + i] * hannWindow[i]
            }
            fftInPlace(real, imag)
            for (k in 0..FFT_SIZE / 2) {
                power[k] = (real[k] * real[k] + imag[k] * imag[k]) / FFT_SIZE
            }
            val melFrame = out[f]
            for (m in 0 until N_MELS) {
                val filter = melFilters[m]
                var e = 1e-7f
                for (k in 0..FFT_SIZE / 2) e += power[k] * filter[k]
                melFrame[m] = ln(e)
            }
        }
        // Per-utterance cepstral mean/variance normalization
        for (m in 0 until N_MELS) {
            var mean = 0f
            for (f in 0 until numFrames) mean += out[f][m]
            mean /= numFrames
            var variance = 0f
            for (f in 0 until numFrames) {
                val d = out[f][m] - mean
                variance += d * d
            }
            val std = sqrt(max(variance / numFrames, 1e-5f))
            for (f in 0 until numFrames) out[f][m] = (out[f][m] - mean) / std
        }
        return out
    }

    private fun resampleLinear(input: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
        val outLen = max(1, (input.size.toLong() * dstRate / srcRate).toInt())
        val scale = srcRate.toFloat() / dstRate
        return FloatArray(outLen) { i ->
            val pos = i * scale
            val l = min(pos.toInt(), input.lastIndex)
            val r = min(l + 1, input.lastIndex)
            val frac = pos - l
            input[l] * (1f - frac) + input[r] * frac
        }
    }

    private fun hzToMel(hz: Double): Double = 2595.0 * log10(1.0 + hz / 700.0)
    private fun melToHz(mel: Double): Double = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)

    private fun buildMelFilterbank(): Array<FloatArray> {
        val lowMel = hzToMel(60.0)
        val highMel = hzToMel(SAMPLE_RATE / 2.0)
        val melPoints = DoubleArray(N_MELS + 2) { i ->
            lowMel + (highMel - lowMel) * i / (N_MELS + 1)
        }
        val bins = IntArray(N_MELS + 2) { i ->
            ((FFT_SIZE + 1) * melToHz(melPoints[i]) / SAMPLE_RATE).toInt().coerceIn(0, FFT_SIZE / 2)
        }
        return Array(N_MELS) { m ->
            val f = FloatArray(FFT_SIZE / 2 + 1)
            val left = bins[m]
            val center = bins[m + 1]
            val right = bins[m + 2]
            for (k in left until center) {
                if (center > left) f[k] = (k - left).toFloat() / (center - left)
            }
            for (k in center..right) {
                if (right > center) f[k] = (right - k).toFloat() / (right - center)
            }
            f
        }
    }

    private fun fftInPlace(real: FloatArray, imag: FloatArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wlenRe = cos(ang).toFloat()
            val wlenIm = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var wRe = 1f
                var wIm = 0f
                for (k in 0 until len / 2) {
                    val uRe = real[i + k]
                    val uIm = imag[i + k]
                    val vRe = real[i + k + len / 2] * wRe - imag[i + k + len / 2] * wIm
                    val vIm = real[i + k + len / 2] * wIm + imag[i + k + len / 2] * wRe
                    real[i + k] = uRe + vRe
                    imag[i + k] = uIm + vIm
                    real[i + k + len / 2] = uRe - vRe
                    imag[i + k + len / 2] = uIm - vIm
                    val nextRe = wRe * wlenRe - wIm * wlenIm
                    wIm = wRe * wlenIm + wIm * wlenRe
                    wRe = nextRe
                }
                i += len
            }
            len = len shl 1
        }
    }
}
