package com.kayai.assistant.voice

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Kaya's own randomly initialized neural CTC acoustic model (no external weights).
 * Architecture: 40-dim log-mel -> Linear(hiddenDim) + ReLU -> Linear(vocabSize) -> LogSoftmax -> CTC.
 * Supports real on-device CTC forward-backward training and greedy CTC decoding.
 */
class KayaAcousticModel(
    val inputDim: Int = KayaLogMelFrontend.N_MELS,
    val hiddenDim: Int = 96,
    val tokenizer: KayaTokenizer = KayaTokenizer(),
    seed: Long = 2026L
) {
    val vocabSize: Int = tokenizer.vocabSize
    var w1: FloatArray
    var b1: FloatArray
    var w2: FloatArray
    var b2: FloatArray

    var trainingSteps: Int = 0
        private set
    var lastLoss: Float = Float.NaN
        private set
    var validationCer: Float = Float.NaN
        private set
    var validationWer: Float = Float.NaN
        private set
    var testCer: Float = Float.NaN
        private set
    var testWer: Float = Float.NaN
        private set
    var isTrained: Boolean = false
        private set
    /** Words seen in training transcripts; used to rerank beam hypotheses (mini language model). */
    var lexiconWords: Set<String> = emptySet()

    init {
        val rng = Random(seed)
        val scale1 = sqrt(2.0 / inputDim).toFloat()
        val scale2 = sqrt(2.0 / hiddenDim).toFloat()
        w1 = FloatArray(inputDim * hiddenDim) { ((rng.nextFloat() * 2f - 1f) * scale1) }
        b1 = FloatArray(hiddenDim)
        w2 = FloatArray(hiddenDim * vocabSize) { ((rng.nextFloat() * 2f - 1f) * scale2) }
        b2 = FloatArray(vocabSize)
    }

    /** Runs forward pass and returns [T][vocabSize] log-probabilities. */
    fun forwardLogProbs(features: Array<FloatArray>): Array<FloatArray> {
        val tLen = features.size
        val logProbs = Array(tLen) { FloatArray(vocabSize) }
        val hidden = FloatArray(hiddenDim)
        for (t in 0 until tLen) {
            val x = features[t]
            for (h in 0 until hiddenDim) {
                var sum = b1[h]
                val base = h
                for (d in 0 until inputDim) {
                    sum += x[d] * w1[d * hiddenDim + base]
                }
                hidden[h] = if (sum > 0f) sum else 0f
            }
            val logits = logProbs[t]
            var maxLogit = Float.NEGATIVE_INFINITY
            for (v in 0 until vocabSize) {
                var sum = b2[v]
                for (h in 0 until hiddenDim) {
                    sum += hidden[h] * w2[h * vocabSize + v]
                }
                logits[v] = sum
                if (sum > maxLogit) maxLogit = sum
            }
            var sumExp = 0.0
            for (v in 0 until vocabSize) {
                sumExp += exp((logits[v] - maxLogit).toDouble())
            }
            val logZ = maxLogit + ln(max(sumExp, 1e-12)).toFloat()
            for (v in 0 until vocabSize) {
                logits[v] -= logZ
            }
        }
        return logProbs
    }

    data class Detail(val text: String, val confidence: Float, val frames: Int)

    fun transcribe(features: Array<FloatArray>): String = transcribeDetailed(features).text

    /**
     * Greedy CTC decode plus a mean per-frame peak-probability confidence. A randomly
     * initialized / poorly trained model produces very low confidence, which lets callers
     * reject noise-like output instead of acting on junk text.
     */
    fun transcribeDetailed(features: Array<FloatArray>): Detail {
        if (features.isEmpty()) return Detail("", 0f, 0)
        val logProbs = forwardLogProbs(features)
        var confidenceSum = 0.0
        for (row in logProbs) {
            var bestVal = Float.NEGATIVE_INFINITY
            for (v in row) if (v > bestVal) bestVal = v
            confidenceSum += exp(bestVal.toDouble())
        }
        return Detail(
            text = beamDecode(logProbs),
            confidence = (confidenceSum / logProbs.size).toFloat(),
            frames = logProbs.size,
        )
    }

    /** CTC prefix beam search (width [BEAM_WIDTH]) with optional lexicon reranking. */
    private fun beamDecode(logProbs: Array<FloatArray>): String {
        class Beam(var pBlank: Double = NEG_INF, var pNonBlank: Double = NEG_INF) {
            fun total(): Double = logAddExp(pBlank, pNonBlank)
        }
        val blank = tokenizer.blankId
        var beams: Map<List<Int>, Beam> = mapOf(emptyList<Int>() to Beam(pBlank = 0.0))
        for (row in logProbs) {
            val candidates = row.indices.sortedByDescending { row[it] }.take(20)
            val next = mutableMapOf<List<Int>, Beam>()
            fun getBeam(key: List<Int>): Beam = next.getOrPut(key) { Beam() }
            for ((prefix, beam) in beams) {
                val total = beam.total()
                val bBlank = getBeam(prefix)
                bBlank.pBlank = logAddExp(bBlank.pBlank, total + row[blank])
                for (c in candidates) {
                    if (c == blank) continue
                    val lp = row[c].toDouble()
                    if (prefix.lastOrNull() == c) {
                        // Repeated char collapses into the same prefix (non-blank path only).
                        val same = getBeam(prefix)
                        same.pNonBlank = logAddExp(same.pNonBlank, beam.pNonBlank + lp)
                        // Appending the same char again requires a blank separator.
                        val appended = getBeam(prefix + c)
                        appended.pNonBlank = logAddExp(appended.pNonBlank, beam.pBlank + lp)
                    } else {
                        val appended = getBeam(prefix + c)
                        appended.pNonBlank = logAddExp(appended.pNonBlank, total + lp)
                    }
                }
            }
            beams = next.entries
                .sortedByDescending { logAddExp(it.value.pBlank, it.value.pNonBlank) }
                .take(BEAM_WIDTH)
                .associate { it.key to Beam(it.value.pBlank, it.value.pNonBlank) }
        }
        val ranked = beams.entries.sortedByDescending { logAddExp(it.value.pBlank, it.value.pNonBlank) }
        if (ranked.isEmpty()) return ""
        if (lexiconWords.isEmpty()) return tokenizer.decodeCtc(ranked.first().key.toIntArray())
        // Mini language-model rerank: prefer hypotheses whose words were seen in training.
        var bestText = ""
        var bestScore = Double.NEGATIVE_INFINITY
        ranked.take(12).forEach { entry ->
            val text = tokenizer.decodeCtc(entry.key.toIntArray())
            val words = text.split(' ').filter { it.isNotBlank() }
            var score = logAddExp(entry.value.pBlank, entry.value.pNonBlank)
            words.forEach { w ->
                score += if (w.lowercase() in lexiconWords) LEXICON_KNOWN_BONUS else LEXICON_UNKNOWN_PENALTY
            }
            if (score > bestScore) { bestScore = score; bestText = text }
        }
        return bestText
    }

    /**
     * Performs one real CTC forward-backward + SGD update on a single utterance.
     * Returns the utterance CTC loss (or null if the utterance is too short for the target).
     */
    fun trainStep(features: Array<FloatArray>, targetIds: IntArray, learningRate: Float = 0.004f): Float? {
        val tLen = features.size
        if (tLen == 0 || targetIds.isEmpty()) return null
        val sLen = targetIds.size * 2 + 1
        if (tLen < targetIds.size) return null

        // Extended label sequence with blanks: [blank, y0, blank, y1, ..., blank]
        val ext = IntArray(sLen) { s -> if (s % 2 == 0) tokenizer.blankId else targetIds[s / 2] }

        // Forward cache for hidden activations
        val hiddenAll = Array(tLen) { FloatArray(hiddenDim) }
        val logProbs = Array(tLen) { FloatArray(vocabSize) }
        for (t in 0 until tLen) {
            val x = features[t]
            val hVec = hiddenAll[t]
            for (h in 0 until hiddenDim) {
                var sum = b1[h]
                for (d in 0 until inputDim) sum += x[d] * w1[d * hiddenDim + h]
                hVec[h] = if (sum > 0f) sum else 0f
            }
            val logits = logProbs[t]
            var maxLogit = Float.NEGATIVE_INFINITY
            for (v in 0 until vocabSize) {
                var sum = b2[v]
                for (h in 0 until hiddenDim) sum += hVec[h] * w2[h * vocabSize + v]
                logits[v] = sum
                if (sum > maxLogit) maxLogit = sum
            }
            var sumExp = 0.0
            for (v in 0 until vocabSize) sumExp += exp((logits[v] - maxLogit).toDouble())
            val logZ = maxLogit + ln(max(sumExp, 1e-12)).toFloat()
            for (v in 0 until vocabSize) logits[v] -= logZ
        }

        // CTC Forward (alpha)
        val negInf = -1e9
        val alpha = Array(tLen) { DoubleArray(sLen) { negInf } }
        alpha[0][0] = logProbs[0][ext[0]].toDouble()
        if (sLen > 1) alpha[0][1] = logProbs[0][ext[1]].toDouble()
        for (t in 1 until tLen) {
            for (s in 0 until sLen) {
                var sum = alpha[t - 1][s]
                if (s >= 1) sum = logAddExp(sum, alpha[t - 1][s - 1])
                if (s >= 2 && ext[s] != tokenizer.blankId && ext[s] != ext[s - 2]) {
                    sum = logAddExp(sum, alpha[t - 1][s - 2])
                }
                alpha[t][s] = sum + logProbs[t][ext[s]]
            }
        }
        val logLikelihood = if (sLen >= 2) logAddExp(alpha[tLen - 1][sLen - 1], alpha[tLen - 1][sLen - 2]) else alpha[tLen - 1][0]
        if (!logLikelihood.isFinite() || logLikelihood <= -1e8) return null

        // CTC Backward (beta)
        val beta = Array(tLen) { DoubleArray(sLen) { negInf } }
        beta[tLen - 1][sLen - 1] = 0.0
        if (sLen >= 2) beta[tLen - 1][sLen - 2] = 0.0
        for (t in tLen - 2 downTo 0) {
            for (s in 0 until sLen) {
                var sum = beta[t + 1][s] + logProbs[t + 1][ext[s]]
                if (s + 1 < sLen) sum = logAddExp(sum, beta[t + 1][s + 1] + logProbs[t + 1][ext[s + 1]])
                if (s + 2 < sLen && ext[s] != tokenizer.blankId && ext[s] != ext[s + 2]) {
                    sum = logAddExp(sum, beta[t + 1][s + 2] + logProbs[t + 1][ext[s + 2]])
                }
                beta[t][s] = sum
            }
        }

        // Gradients w.r.t. logits and parameters
        val dW2 = FloatArray(w2.size)
        val dB2 = FloatArray(b2.size)
        val dW1 = FloatArray(w1.size)
        val dB1 = FloatArray(b1.size)
        val occ = DoubleArray(vocabSize)
        val dLogit = FloatArray(vocabSize)
        val dHidden = FloatArray(hiddenDim)

        for (t in 0 until tLen) {
            occ.fill(negInf)
            for (s in 0 until sLen) {
                val tok = ext[s]
                occ[tok] = logAddExp(occ[tok], alpha[t][s] + beta[t][s])
            }
            val row = logProbs[t]
            val hVec = hiddenAll[t]
            val x = features[t]
            for (v in 0 until vocabSize) {
                val prob = exp(row[v].toDouble())
                val posterior = exp(occ[v] - logLikelihood)
                dLogit[v] = (prob - posterior).toFloat().coerceIn(-5f, 5f)
                dB2[v] += dLogit[v]
            }
            dHidden.fill(0f)
            for (h in 0 until hiddenDim) {
                val hv = hVec[h]
                var dh = 0f
                val w2Base = h * vocabSize
                for (v in 0 until vocabSize) {
                    val dl = dLogit[v]
                    dW2[w2Base + v] += hv * dl
                    dh += dl * w2[w2Base + v]
                }
                dHidden[h] = if (hv > 0f) dh else 0f
            }
            for (h in 0 until hiddenDim) {
                val dh = dHidden[h]
                if (dh == 0f) continue
                dB1[h] += dh
                for (d in 0 until inputDim) {
                    dW1[d * hiddenDim + h] += x[d] * dh
                }
            }
        }

        val scale = learningRate / tLen
        for (i in w2.indices) w2[i] -= scale * dW2[i].coerceIn(-10f, 10f)
        for (i in b2.indices) b2[i] -= scale * dB2[i].coerceIn(-10f, 10f)
        for (i in w1.indices) w1[i] -= scale * dW1[i].coerceIn(-10f, 10f)
        for (i in b1.indices) b1[i] -= scale * dB1[i].coerceIn(-10f, 10f)

        val loss = (-logLikelihood / targetIds.size).toFloat()
        trainingSteps++
        lastLoss = loss
        isTrained = true
        return loss
    }

    fun markEvaluation(cer: Float) {
        validationCer = cer
    }

    fun markEvaluation(validationCer: Float, validationWer: Float, testCer: Float, testWer: Float) {
        this.validationCer = validationCer
        this.validationWer = validationWer
        this.testCer = testCer
        this.testWer = testWer
    }

    fun toJson(
        modelId: String,
        createdAt: Long,
        sampleCount: Int,
        metadata: JSONObject = JSONObject(),
    ): JSONObject = JSONObject().apply {
        put("format", "kaya-ctc-asr")
        put("schemaVersion", 2)
        put("modelId", modelId)
        put("createdAt", createdAt)
        put("inputDim", inputDim)
        put("hiddenDim", hiddenDim)
        put("vocabSize", vocabSize)
        put("trainingSteps", trainingSteps)
        put("isTrained", isTrained && trainingSteps > 0)
        put("lastLoss", if (lastLoss.isFinite()) lastLoss.toDouble() else 0.0)
        put("validationCer", if (validationCer.isFinite()) validationCer.toDouble() else -1.0)
        put("validationWer", if (validationWer.isFinite()) validationWer.toDouble() else -1.0)
        put("testCer", if (testCer.isFinite()) testCer.toDouble() else -1.0)
        put("testWer", if (testWer.isFinite()) testWer.toDouble() else -1.0)
        put("sampleCount", sampleCount)
        put("tokenizer", tokenizer.toJson())
        put("lexiconWords", JSONArray(lexiconWords.sorted()))
        put("w1", floatArrayToJson(w1))
        put("b1", floatArrayToJson(b1))
        put("w2", floatArrayToJson(w2))
        put("b2", floatArrayToJson(b2))
        val keys = metadata.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key !in RESERVED_KEYS) put(key, metadata.get(key))
        }
    }

    private val RESERVED_KEYS = setOf(
        "format", "schemaVersion", "modelId", "createdAt", "inputDim", "hiddenDim", "vocabSize",
        "trainingSteps", "isTrained", "lastLoss", "validationCer", "validationWer", "testCer",
        "testWer", "sampleCount", "tokenizer", "w1", "b1", "w2", "b2",
    )

    companion object {
        private const val BEAM_WIDTH = 24
        private const val NEG_INF = -1e9
        private const val LEXICON_KNOWN_BONUS = 1.2
        private const val LEXICON_UNKNOWN_PENALTY = -0.35
        private fun logAddExp(a: Double, b: Double): Double {
            if (a <= -1e8) return b
            if (b <= -1e8) return a
            val m = max(a, b)
            return m + ln(1.0 + exp(-kotlin.math.abs(a - b)))
        }

        private fun floatArrayToJson(arr: FloatArray): JSONArray = JSONArray().apply {
            for (v in arr) put(v.toDouble())
        }

        private fun jsonToFloatArray(arr: JSONArray): FloatArray =
            FloatArray(arr.length()) { i -> arr.getDouble(i).toFloat() }

        fun fromJson(json: JSONObject): KayaAcousticModel {
            val tokenizer = KayaTokenizer.fromJson(json.getJSONObject("tokenizer"))
            val inputDim = json.getInt("inputDim")
            val hiddenDim = json.getInt("hiddenDim")
            return KayaAcousticModel(inputDim, hiddenDim, tokenizer).apply {
                w1 = jsonToFloatArray(json.getJSONArray("w1"))
                b1 = jsonToFloatArray(json.getJSONArray("b1"))
                w2 = jsonToFloatArray(json.getJSONArray("w2"))
                b2 = jsonToFloatArray(json.getJSONArray("b2"))
                trainingSteps = json.optInt("trainingSteps", 0)
                lastLoss = json.optDouble("lastLoss", Double.NaN).toFloat()
                val cer = json.optDouble("validationCer", -1.0).toFloat()
                validationCer = if (cer >= 0f) cer else Float.NaN
                val wer = json.optDouble("validationWer", -1.0).toFloat()
                validationWer = if (wer >= 0f) wer else Float.NaN
                val tCer = json.optDouble("testCer", -1.0).toFloat()
                testCer = if (tCer >= 0f) tCer else Float.NaN
                val tWer = json.optDouble("testWer", -1.0).toFloat()
                testWer = if (tWer >= 0f) tWer else Float.NaN
                isTrained = json.optBoolean("isTrained", false) && trainingSteps > 0
                json.optJSONArray("lexiconWords")?.let { arr ->
                    lexiconWords = List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }.toSet()
                }
            }
        }
    }
}
