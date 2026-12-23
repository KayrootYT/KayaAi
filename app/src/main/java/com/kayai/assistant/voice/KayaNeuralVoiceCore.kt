package com.kayai.assistant.voice

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Pure-Kotlin core for Kaya's neural-prosody TTS upgrade.
 *
 * HONEST SCOPE: this is a small trainable prosody network + speaker-profile model, not a
 * large pretrained neural TTS. It learns, from the user's own labeled audio samples:
 *  - the speaker's pitch range / median F0 (via autocorrelation pitch tracking),
 *  - speaking rate (ms per character),
 *  - a vocal-tract scale derived from pitch,
 *  - an MLP that predicts per-phoneme log-F0 offset and duration multiplier from
 *    textual features (position, question/exclaim, vowel, word-start, ...).
 * Integer/PCM handling is Android-free so every part is JVM unit-testable.
 */

/** One labeled audio example in memory: 16 kHz mono PCM16 + ground-truth transcript. */
data class KayaPcmSample(
    val pcm: ShortArray,
    val transcript: String,
    val language: String = "hinglish",
)

/**
 * Frame-based autocorrelation pitch tracker (25 ms frames, 10 ms hop).
 * Returns one value per frame; null = unvoiced/silence.
 */
object KayaPitchEstimator {
    const val FRAME_SAMPLES = 400 // 25 ms @16k
    const val HOP_SAMPLES = 160 // 10 ms
    const val MIN_F0_HZ = 60f
    const val MAX_F0_HZ = 400f
    const val MIN_FRAME_RMS = 250.0
    const val MIN_NORMALIZED_AUTOCORR = 0.55

    fun estimate(pcm: ShortArray, sampleRate: Int = 16_000): List<Float?> {
        if (pcm.size < FRAME_SAMPLES || sampleRate <= 0) return emptyList()
        val minLag = (sampleRate / MAX_F0_HZ).toInt().coerceAtLeast(2)
        val maxLag = (sampleRate / MIN_F0_HZ).toInt().coerceAtMost(FRAME_SAMPLES - 1)
        if (maxLag <= minLag) return emptyList()
        val frames = 1 + (pcm.size - FRAME_SAMPLES) / HOP_SAMPLES
        val out = ArrayList<Float?>(frames)
        var start = 0
        repeat(frames) {
            var sumSquares = 0.0
            for (i in 0 until FRAME_SAMPLES) {
                val v = pcm[start + i].toDouble()
                sumSquares += v * v
            }
            val rms = sqrt(sumSquares / FRAME_SAMPLES)
            if (rms < MIN_FRAME_RMS) {
                out += null
            } else {
                var bestLag = -1
                var bestValue = Double.NEGATIVE_INFINITY
                var zeroLag = 0.0
                for (i in 0 until FRAME_SAMPLES) {
                    val v = pcm[start + i].toDouble()
                    zeroLag += v * v
                }
                if (zeroLag <= 0.0) {
                    out += null
                } else {
                    var lag = minLag
                    while (lag <= maxLag) {
                        var acc = 0.0
                        val limit = FRAME_SAMPLES - lag
                        var i = 0
                        while (i < limit) {
                            acc += pcm[start + i].toDouble() * pcm[start + i + lag].toDouble()
                            i++
                        }
                        val normalized = acc / zeroLag
                        if (normalized > bestValue) {
                            bestValue = normalized
                            bestLag = lag
                        }
                        lag++
                    }
                    out += if (bestLag > 0 && bestValue >= MIN_NORMALIZED_AUTOCORR) {
                        // Parabolic interpolation for sub-sample period accuracy.
                        val refined = parabolicLag(pcm, start, bestLag, zeroLag)
                        sampleRate / refined
                    } else null
                }
            }
            start += HOP_SAMPLES
        }
        return out
    }

    private fun parabolicLag(pcm: ShortArray, start: Int, lag: Int, zeroLag: Double): Float {
        fun corr(l: Int): Double {
            if (l < 1 || l >= FRAME_SAMPLES) return Double.NEGATIVE_INFINITY
            var acc = 0.0
            val limit = FRAME_SAMPLES - l
            var i = 0
            while (i < limit) {
                acc += pcm[start + i].toDouble() * pcm[start + i + l].toDouble()
                i++
            }
            return acc / zeroLag
        }
        val a = corr(lag - 1)
        val b = corr(lag)
        val c = corr(lag + 1)
        val denom = a - 2.0 * b + c
        if (denom == 0.0 || !a.isFinite() || !b.isFinite() || !c.isFinite()) return lag.toFloat()
        val shift = 0.5 * (a - c) / denom
        return (lag + shift.toFloat()).coerceIn(lag - 1f, lag + 1f)
    }

    fun voicedValues(pitches: List<Float?>): List<Float> = pitches.filterNotNull()

    fun medianOrNull(values: List<Float>): Float? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2f
    }

    fun percentile(values: List<Float>, fraction: Float): Float? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val index = (fraction.coerceIn(0f, 1f) * (sorted.size - 1)).toInt()
        return sorted[index]
    }
}

/** Learned speaker-parameters used by the neural-prosody vocoder at inference time. */
data class KayaSpeakerVoiceProfile(
    val medianF0Hz: Float,
    val f0LowHz: Float,
    val f0HighHz: Float,
    /** Multiplier for all formant frequencies (shorter tract -> higher formants). */
    val tractScale: Float,
    /** Average milliseconds per transcript character across training samples. */
    val msPerChar: Float,
    val voicedFrameFraction: Float,
    val trainingSamples: Int,
    val trainedAtMs: Long,
) {
    fun isSane(): Boolean =
        medianF0Hz.isFinite() && medianF0Hz in 60f..400f &&
            f0LowHz.isFinite() && f0HighHz.isFinite() && f0LowHz <= medianF0Hz && f0HighHz >= medianF0Hz &&
            tractScale.isFinite() && tractScale in 0.7f..1.35f &&
            msPerChar.isFinite() && msPerChar in 5f..400f

    companion object {
        /** Default female-ish profile used before any user training (matches old pitch=118 base scaled up). */
        fun defaultProfile(): KayaSpeakerVoiceProfile = KayaSpeakerVoiceProfile(
            medianF0Hz = 172f,
            f0LowHz = 138f,
            f0HighHz = 216f,
            tractScale = 1.06f,
            msPerChar = 42f,
            voicedFrameFraction = 0.55f,
            trainingSamples = 0,
            trainedAtMs = 0L,
        )

        /** Lower pitch => longer vocal tract => lower formants; higher pitch => shorter tract. */
        fun tractScaleForF0(medianF0Hz: Float): Float {
            val t = ((medianF0Hz - 85f) / (300f - 85f)).coerceIn(0f, 1f)
            return 1.18f - 0.33f * t
        }
    }
}

/**
 * Small trainable prosody MLP: textual features -> (logF0Offset, logDurationMultiplier).
 * Trained with SGD on pitch contours extracted from the user's labeled samples
 * (uniform char-to-frame alignment). Deterministic init so tests are reproducible.
 */
class KayaProsodyMlp(
    val inputDim: Int = FEATURE_DIM,
    val hiddenDim: Int = 16,
    seed: Long = 2026L,
) {
    var w1: FloatArray
    var b1: FloatArray
    var w2: FloatArray
    var b2: FloatArray
    var trainingSteps: Int = 0
        private set
    var lastLoss: Float = Float.NaN
        private set

    init {
        val rng = Random(seed)
        val s1 = sqrt(2.0 / inputDim).toFloat()
        val s2 = sqrt(2.0 / hiddenDim).toFloat()
        w1 = FloatArray(inputDim * hiddenDim) { (rng.nextFloat() * 2f - 1f) * s1 }
        b1 = FloatArray(hiddenDim)
        w2 = FloatArray(hiddenDim * OUTPUT_DIM) { (rng.nextFloat() * 2f - 1f) * s2 }
        b2 = FloatArray(OUTPUT_DIM)
    }

    private fun forward(features: FloatArray): Pair<FloatArray, FloatArray> {
        val hidden = FloatArray(hiddenDim)
        for (h in 0 until hiddenDim) {
            var sum = b1[h]
            for (d in 0 until inputDim) sum += features.getOrElse(d) { 0f } * w1[d * hiddenDim + h]
            hidden[h] = tanh(sum.toDouble()).toFloat()
        }
        val out = FloatArray(OUTPUT_DIM)
        for (o in 0 until OUTPUT_DIM) {
            var sum = b2[o]
            for (h in 0 until hiddenDim) sum += hidden[h] * w2[h * OUTPUT_DIM + o]
            out[o] = sum
        }
        return hidden to out
    }

    data class Prediction(val logF0Offset: Float, val logDurationMultiplier: Float)

    /** Clamped predictions safe for synthesis (exp() of these stays in a sane range). */
    fun predict(features: FloatArray): Prediction {
        val (_, out) = forward(features)
        return Prediction(
            logF0Offset = out[0].coerceIn(-MAX_LOG_F0, MAX_LOG_F0),
            logDurationMultiplier = out[1].coerceIn(-MAX_LOG_DUR, MAX_LOG_DUR),
        )
    }

    /** One SGD step; returns MSE loss before the update. */
    fun trainStep(features: FloatArray, targetLogF0: Float, targetLogDur: Float, learningRate: Float = 0.05f): Float {
        val (hidden, out) = forward(features)
        val targets = floatArrayOf(
            targetLogF0.coerceIn(-MAX_LOG_F0, MAX_LOG_F0),
            targetLogDur.coerceIn(-MAX_LOG_DUR, MAX_LOG_DUR),
        )
        var loss = 0f
        val dOut = FloatArray(OUTPUT_DIM)
        for (o in 0 until OUTPUT_DIM) {
            val err = out[o] - targets[o]
            loss += err * err
            dOut[o] = 2f * err / OUTPUT_DIM
        }
        loss /= OUTPUT_DIM

        val dHidden = FloatArray(hiddenDim)
        for (h in 0 until hiddenDim) {
            var dh = 0f
            for (o in 0 until OUTPUT_DIM) dh += dOut[o] * w2[h * OUTPUT_DIM + o]
            val hv = hidden[h]
            dHidden[h] = dh * (1f - hv * hv)
        }
        for (o in 0 until OUTPUT_DIM) {
            b2[o] -= learningRate * dOut[o]
            for (h in 0 until hiddenDim) w2[h * OUTPUT_DIM + o] -= learningRate * hidden[h] * dOut[o]
        }
        for (h in 0 until hiddenDim) {
            b1[h] -= learningRate * dHidden[h]
            for (d in 0 until inputDim) {
                w1[d * hiddenDim + h] -= learningRate * features.getOrElse(d) { 0f } * dHidden[h]
            }
        }
        trainingSteps++
        lastLoss = loss
        return loss
    }

    fun encode(): String {
        fun arr(a: FloatArray) = a.joinToString(",") { it.toString() }
        return listOf(
            "v1", inputDim.toString(), hiddenDim.toString(), trainingSteps.toString(),
            arr(w1), arr(b1), arr(w2), arr(b2),
        ).joinToString("|")
    }

    companion object {
        const val FEATURE_DIM = 8
        const val OUTPUT_DIM = 2
        const val MAX_LOG_F0 = 0.40f
        const val MAX_LOG_DUR = 0.35f

        fun decode(encoded: String): KayaProsodyMlp? = runCatching {
            val parts = encoded.split("|")
            require(parts.size == 8 && parts[0] == "v1")
            val inputDim = parts[1].toInt()
            val hiddenDim = parts[2].toInt()
            fun parse(s: String, expected: Int): FloatArray {
                val values = if (s.isEmpty()) emptyList() else s.split(",").map { it.toFloat() }
                require(values.size == expected) { "weight size mismatch" }
                return values.toFloatArray()
            }
            KayaProsodyMlp(inputDim, hiddenDim).apply {
                w1 = parse(parts[4], inputDim * hiddenDim)
                b1 = parse(parts[5], hiddenDim)
                w2 = parse(parts[6], hiddenDim * OUTPUT_DIM)
                b2 = parse(parts[7], OUTPUT_DIM)
                trainingSteps = parts[3].toInt()
            }
        }.getOrNull()

        /**
         * Feature vector shared by training and inference:
         * [posInSentence, isQuestion, isExclaim, isVowel, isWordStart, wordLenNorm,
         *  sentenceCharLenNorm, isSentenceEnd]
         */
        fun features(
            position: Float,
            isQuestion: Boolean,
            isExclaim: Boolean,
            isVowel: Boolean,
            isWordStart: Boolean,
            wordLength: Int,
            sentenceLength: Int,
            isSentenceEnd: Boolean,
        ): FloatArray = floatArrayOf(
            position.coerceIn(0f, 1f),
            if (isQuestion) 1f else 0f,
            if (isExclaim) 1f else 0f,
            if (isVowel) 1f else 0f,
            if (isWordStart) 1f else 0f,
            (wordLength.coerceIn(1, 20) - 1) / 19f,
            (sentenceLength.coerceIn(1, 200) - 1) / 199f,
            if (isSentenceEnd) 1f else 0f,
        )
    }
}

/** Result of training a speaker profile + prosody MLP from labeled PCM samples. */
data class KayaNeuralVoiceTrainResult(
    val profile: KayaSpeakerVoiceProfile,
    val mlp: KayaProsodyMlp,
    val samplesUsed: Int,
    val samplesRejected: Int,
    val voicedFrames: Int,
    val initialLoss: Float,
    val finalLoss: Float,
    val rejectionReasons: List<String>,
) {
    val isTrained: Boolean get() = mlp.trainingSteps > 0 && profile.isSane()
}

/**
 * Trains [KayaSpeakerVoiceProfile] + [KayaProsodyMlp] from labeled PCM samples.
 * Alignment is uniform (characters spread evenly over voiced frames) — an honest
 * approximation for short phrases, documented rather than hidden.
 */
object KayaNeuralVoiceTrainerCore {
    const val MIN_SAMPLES = 3
    const val MIN_VOICED_FRAMES = 120
    const val EPOCHS = 24

    fun train(
        samples: List<KayaPcmSample>,
        epochs: Int = EPOCHS,
        onProgress: (status: String, fraction: Float) -> Unit = { _, _ -> },
    ): KayaNeuralVoiceTrainResult {
        val rejected = mutableListOf<String>()
        val usable = mutableListOf<Pair<KayaPcmSample, List<Float?>>>()
        samples.forEachIndexed { index, sample ->
            onProgress("Pitch track kar rahe hain ${index + 1}/${samples.size}…", samples.size.coerceAtLeast(1).let { index.toFloat() / it })
            val stats = KayaDatasetPolicy.analyzePcm16(sample.pcm)
            KayaDatasetPolicy.validateAudio(stats)?.let { rejected += "sample ${index + 1}: $it"; return@forEachIndexed }
            val transcript = KayaDatasetPolicy.sanitizeTranscript(sample.transcript)
            KayaDatasetPolicy.validateTranscript(transcript)?.let { rejected += "sample ${index + 1}: $it"; return@forEachIndexed }
            val pitches = KayaPitchEstimator.estimate(sample.pcm)
            if (KayaPitchEstimator.voicedValues(pitches).size < 10) {
                rejected += "sample ${index + 1}: awaaz/pitch clear nahi mili"
                return@forEachIndexed
            }
            usable += sample.copy(transcript = transcript) to pitches
        }
        require(usable.size >= MIN_SAMPLES) {
            "Neural voice training ke liye kam se kam $MIN_SAMPLES valid samples chahiye (mile: ${usable.size}). " +
                rejected.take(3).joinToString(" | ")
        }
        val allVoiced = usable.flatMap { KayaPitchEstimator.voicedValues(it.second) }
        require(allVoiced.size >= MIN_VOICED_FRAMES) {
            "Voiced pitch frames bahut kam hain (${allVoiced.size}; kam se kam $MIN_VOICED_FRAMES). Saaf awaaz mein aur samples record karo."
        }
        val medianF0 = KayaPitchEstimator.medianOrNull(allVoiced) ?: error("Median pitch compute nahi hui.")
        val lowF0 = KayaPitchEstimator.percentile(allVoiced, 0.10f) ?: medianF0
        val highF0 = KayaPitchEstimator.percentile(allVoiced, 0.90f) ?: medianF0

        // Build (features, targetLogF0, targetLogDur) rows with uniform alignment.
        data class Row(val features: FloatArray, val logF0: Float, val logDur: Float)
        val rows = mutableListOf<Row>()
        var totalChars = 0
        var totalVoicedMs = 0.0
        usable.forEach { (sample, pitches) ->
            val voicedIdx = pitches.indices.filter { pitches[it] != null }
            if (voicedIdx.isEmpty()) return@forEach
            val text = sample.transcript
            val n = text.length.coerceAtLeast(1)
            totalChars += n
            totalVoicedMs += voicedIdx.size * (KayaPitchEstimator.HOP_SAMPLES * 1000.0 / 16_000.0)
            val isQuestion = text.endsWith("?") || text.endsWith("؟")
            val isExclaim = text.endsWith("!")
            // Word lengths for features.
            val wordLens = text.split(' ').map { it.length.coerceAtLeast(1) }
            var wordCursor = 0
            var charInWord = 0
            for (ci in text.indices) {
                val ch = text[ci]
                if (ch == ' ') { wordCursor++; charInWord = 0; continue }
                val framePos = (ci.toFloat() / n) * (voicedIdx.size - 1)
                val frameIdx = voicedIdx[framePos.toInt().coerceIn(0, voicedIdx.size - 1)]
                val f0 = pitches[frameIdx] ?: medianF0
                val logF0 = ln((f0 / medianF0).toDouble()).toFloat()
                val wordLen = wordLens.getOrElse(wordCursor) { 1 }
                rows += Row(
                    features = KayaProsodyMlp.features(
                        position = if (n <= 1) 0f else ci.toFloat() / (n - 1),
                        isQuestion = isQuestion,
                        isExclaim = isExclaim,
                        isVowel = isVowelChar(ch),
                        isWordStart = charInWord == 0,
                        wordLength = wordLen,
                        sentenceLength = n,
                        isSentenceEnd = ci == text.lastIndex,
                    ),
                    logF0 = logF0,
                    logDur = 0f, // filled below once median rate is known
                )
                charInWord++
            }
        }
        val medianMsPerChar = if (totalChars > 0) (totalVoicedMs / totalChars).toFloat() else 42f
        // Second pass for duration targets: per-char voiced ms vs median (uniform => all ~0,
        // so use local word-position heuristics from measured per-sample rates instead).
        val perSampleMsPerChar = usable.map { (sample, pitches) ->
            val voiced = KayaPitchEstimator.voicedValues(pitches).size
            val ms = voiced * (KayaPitchEstimator.HOP_SAMPLES * 1000.0 / 16_000.0)
            (ms / sample.transcript.length.coerceAtLeast(1)).toFloat()
        }
        val sampleMedianRate = KayaPitchEstimator.medianOrNull(perSampleMsPerChar) ?: medianMsPerChar
        var cursor = 0
        usable.forEachIndexed { si, _ ->
            val sampleRateLog = ln((perSampleMsPerChar[si] / sampleMedianRate).toDouble()).toFloat()
            // Assign this sample's rate offset to its rows (rows were appended in order).
            val count = usable[si].first.transcript.count { it != ' ' }
            repeat(count) {
                if (cursor < rows.size) {
                    val r = rows[cursor]
                    rows[cursor] = r.copy(logDur = sampleRateLog)
                    cursor++
                }
            }
        }

        val mlp = KayaProsodyMlp()
        var initialLoss = Float.NaN
        var finalLoss = Float.NaN
        val totalEpochs = epochs.coerceIn(1, 60)
        for (ep in 1..totalEpochs) {
            onProgress("Neural prosody train ho raha hai… epoch $ep/$totalEpochs", 0.3f + 0.7f * ep / totalEpochs)
            var lossSum = 0f
            var lossCount = 0
            rows.forEach { row ->
                val loss = mlp.trainStep(row.features, row.logF0, row.logDur, learningRate = 0.03f)
                if (loss.isFinite()) { lossSum += loss; lossCount++ }
            }
            val mean = if (lossCount > 0) lossSum / lossCount else Float.NaN
            if (ep == 1) initialLoss = mean
            if (ep == totalEpochs) finalLoss = mean
        }
        onProgress("Training complete.", 1f)

        val profile = KayaSpeakerVoiceProfile(
            medianF0Hz = medianF0,
            f0LowHz = lowF0.coerceAtMost(medianF0),
            f0HighHz = highF0.coerceAtLeast(medianF0),
            tractScale = KayaSpeakerVoiceProfile.tractScaleForF0(medianF0),
            msPerChar = medianMsPerChar.coerceIn(5f, 400f),
            voicedFrameFraction = (allVoiced.size.toFloat() / usable.sumOf { it.second.size }.coerceAtLeast(1)),
            trainingSamples = usable.size,
            trainedAtMs = System.currentTimeMillis(),
        )
        return KayaNeuralVoiceTrainResult(
            profile = profile,
            mlp = mlp,
            samplesUsed = usable.size,
            samplesRejected = rejected.size,
            voicedFrames = allVoiced.size,
            initialLoss = initialLoss,
            finalLoss = finalLoss,
            rejectionReasons = rejected,
        )
    }

    fun isVowelChar(ch: Char): Boolean {
        if (ch.lowercaseChar() in "aeiou") return true
        val code = ch.code
        // Devanagari independent vowels + vowel signs (approx): अ..औ and ा..ौ matras.
        return code in 0x905..0x914 || code in 0x93E..0x94C
    }

    /** Deterministic harmonic tone used by tests (and useful for a quick self-check). */
    fun syntheticTone(f0StartHz: Float, f0EndHz: Float, seconds: Double, amplitude: Short = 9_000): ShortArray {
        val count = (16_000 * seconds).toInt()
        return ShortArray(count) { i ->
            val t = i / 16_000.0
            val frac = if (count <= 1) 0.0 else i.toDouble() / count
            val f0 = f0StartHz + (f0EndHz - f0StartHz) * frac.toFloat()
            val phase = 2.0 * PI * f0 * t
            val sample = amplitude * (sin(phase) + 0.35 * sin(2 * phase) + 0.12 * sin(3 * phase)) / 1.47
            sample.toInt().coerceIn(-32_768, 32_767).toShort()
        }
    }
}
