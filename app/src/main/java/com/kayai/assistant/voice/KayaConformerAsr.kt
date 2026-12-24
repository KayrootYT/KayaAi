package com.kayai.assistant.voice

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Kaya's Transformer-encoder CTC ASR (inference in pure Kotlin, no native deps).
 *
 * Architecture (mirrored exactly by training/train_asr.py for weight export):
 *  log-mel frames -> pair-stacking subsample x2 -> Linear(80 -> dModel)
 *  -> sinusoidal positions -> N x [Pre-LN Multi-Head Self-Attention + FFN(GELU)]
 *  -> Final LN -> Linear(dModel -> vocab) -> LogSoftmax -> CTC greedy decode.
 *
 * Weights come from a JSON export (format "kaya-conformer-ctc") produced by the
 * Python training pipeline. This class only runs inference; training happens offline.
 * Honest status: no trained conformer weights ship in the repo yet — this engine loads
 * and runs real weights when a trained export is imported/activated.
 */
class KayaConformerAsr(
    val tokenizer: KayaTokenizer,
    val dModel: Int = 64,
    val nHead: Int = 4,
    val ffDim: Int = 128,
    val embedW: FloatArray,
    val embedB: FloatArray,
    val layers: List<Layer>,
    val headW: FloatArray,
    val headB: FloatArray,
    val finalLnW: FloatArray,
    val finalLnB: FloatArray,
) {
    data class Layer(
        val ln1W: FloatArray, val ln1B: FloatArray,
        val qW: FloatArray, val qB: FloatArray,
        val kW: FloatArray, val kB: FloatArray,
        val vW: FloatArray, val vB: FloatArray,
        val outW: FloatArray, val outB: FloatArray,
        val ln2W: FloatArray, val ln2B: FloatArray,
        val ff1W: FloatArray, val ff1B: FloatArray,
        val ff2W: FloatArray, val ff2B: FloatArray,
    )

    var lexiconWords: Set<String> = emptySet()
    val vocabSize: Int get() = tokenizer.vocabSize

    data class Detail(val text: String, val confidence: Float, val frames: Int)

    private fun matVec(input: FloatArray, w: FloatArray, b: FloatArray, inDim: Int, outDim: Int): FloatArray {
        val out = FloatArray(outDim)
        for (o in 0 until outDim) {
            var sum = b.getOrElse(o) { 0f }
            for (i in 0 until inDim) sum += input.getOrElse(i) { 0f } * w.getOrElse(i * outDim + o) { 0f }
            out[o] = sum
        }
        return out
    }

    private fun layerNorm(x: FloatArray, w: FloatArray, b: FloatArray): FloatArray {
        val n = x.size
        var mean = 0f
        for (v in x) mean += v
        mean /= n
        var variance = 0f
        for (v in x) variance += (v - mean) * (v - mean)
        variance /= n
        val inv = 1f / sqrt(variance + 1e-5f)
        return FloatArray(n) { i -> ((x[i] - mean) * inv) * w.getOrElse(i) { 1f } + b.getOrElse(i) { 0f } }
    }

    private fun gelu(x: Float): Float {
        val inner = sqrt(2.0 / PI).toFloat() * (x + 0.044715f * x * x * x)
        return 0.5f * x * (1f + tanh(inner.toDouble()).toFloat())
    }

    private fun softmax(values: FloatArray): FloatArray {
        var maxValue = Float.NEGATIVE_INFINITY
        for (v in values) if (v > maxValue) maxValue = v
        var sum = 0.0
        val out = FloatArray(values.size)
        for (i in values.indices) {
            val e = exp((values[i] - maxValue).toDouble())
            out[i] = e.toFloat()
            sum += e
        }
        val denom = max(sum, 1e-12).toFloat()
        for (i in out.indices) out[i] /= denom
        return out
    }

    fun forwardLogProbs(features: Array<FloatArray>): Array<FloatArray> {
        if (features.isEmpty()) return emptyArray()
        val melDim = features[0].size
        val stackedDim = melDim * 2
        val t2 = (features.size + 1) / 2
        // Subsample: stack pairs of frames, project, add sinusoidal positions.
        var seq = Array(t2) { t ->
            val stacked = FloatArray(stackedDim)
            for (d in 0 until melDim) {
                stacked[d] = features[minOf(2 * t, features.lastIndex)][d]
                stacked[melDim + d] = features[minOf(2 * t + 1, features.lastIndex)][d]
            }
            val projected = matVec(stacked, embedW, embedB, stackedDim, dModel)
            for (j in 0 until dModel) {
                val angle = t.toDouble() / 10_000.0.pow((2.0 * (j / 2)) / dModel)
                projected[j] += (if (j % 2 == 0) kotlin.math.sin(angle) else kotlin.math.cos(angle)).toFloat()
            }
            projected
        }

        val headDim = max(1, dModel / nHead)
        for (layer in layers) {
            // --- Multi-head self-attention (pre-norm, residual) ---
            val normed = Array(seq.size) { layerNorm(seq[it], layer.ln1W, layer.ln1B) }
            val queries = Array(seq.size) { matVec(normed[it], layer.qW, layer.qB, dModel, dModel) }
            val keys = Array(seq.size) { matVec(normed[it], layer.kW, layer.kB, dModel, dModel) }
            val values = Array(seq.size) { matVec(normed[it], layer.vW, layer.vB, dModel, dModel) }
            val attnOut = Array(seq.size) { FloatArray(dModel) }
            val scale = 1f / sqrt(headDim.toFloat())
            for (h in 0 until nHead) {
                val offset = h * headDim
                for (i in seq.indices) {
                    val scores = FloatArray(seq.size)
                    for (j in seq.indices) {
                        var dot = 0f
                        for (d in 0 until headDim) dot += queries[i][offset + d] * keys[j][offset + d]
                        scores[j] = dot * scale
                    }
                    val weights = softmax(scores)
                    for (d in 0 until headDim) {
                        var sum = 0f
                        for (j in seq.indices) sum += weights[j] * values[j][offset + d]
                        attnOut[i][offset + d] = sum
                    }
                }
            }
            seq = Array(seq.size) { i ->
                val projected = matVec(attnOut[i], layer.outW, layer.outB, dModel, dModel)
                FloatArray(dModel) { d -> seq[i][d] + projected[d] }
            }
            // --- Feed-forward (pre-norm, GELU, residual) ---
            seq = Array(seq.size) { i ->
                val normed2 = layerNorm(seq[i], layer.ln2W, layer.ln2B)
                val hidden = matVec(normed2, layer.ff1W, layer.ff1B, dModel, ffDim)
                for (j in hidden.indices) hidden[j] = gelu(hidden[j])
                val projected = matVec(hidden, layer.ff2W, layer.ff2B, ffDim, dModel)
                FloatArray(dModel) { d -> seq[i][d] + projected[d] }
            }
        }

        val out = Array(seq.size) { FloatArray(vocabSize) }
        for (t in seq.indices) {
            val normed = layerNorm(seq[t], finalLnW, finalLnB)
            val logits = matVec(normed, headW, headB, dModel, vocabSize)
            var maxLogit = Float.NEGATIVE_INFINITY
            for (v in logits) if (v > maxLogit) maxLogit = v
            var sumExp = 0.0
            for (v in logits) sumExp += exp((v - maxLogit).toDouble())
            val logZ = maxLogit + ln(max(sumExp, 1e-12)).toFloat()
            for (v in logits.indices) out[t][v] = logits[v] - logZ
        }
        return out
    }

    fun transcribeDetailed(features: Array<FloatArray>): Detail {
        if (features.isEmpty()) return Detail("", 0f, 0)
        val logProbs = forwardLogProbs(features)
        if (logProbs.isEmpty()) return Detail("", 0f, 0)
        val bestIds = IntArray(logProbs.size)
        var confidenceSum = 0.0
        for (t in logProbs.indices) {
            var bestIdx = 0
            var bestVal = Float.NEGATIVE_INFINITY
            val row = logProbs[t]
            for (v in row.indices) {
                if (row[v] > bestVal) {
                    bestVal = row[v]
                    bestIdx = v
                }
            }
            bestIds[t] = bestIdx
            confidenceSum += exp(bestVal.toDouble())
        }
        return Detail(
            text = tokenizer.decodeCtc(bestIds),
            confidence = (confidenceSum / logProbs.size).toFloat(),
            frames = logProbs.size,
        )
    }

    companion object {
        fun fromJson(json: JSONObject): KayaConformerAsr {
            fun arr(name: String): FloatArray {
                val a = json.getJSONArray(name)
                return FloatArray(a.length()) { a.getDouble(it).toFloat() }
            }
            fun layerArr(obj: JSONObject, name: String): FloatArray {
                val a = obj.getJSONArray(name)
                return FloatArray(a.length()) { a.getDouble(it).toFloat() }
            }
            val tokensArray = json.getJSONArray("tokenizerTokens")
            val tokens = List(tokensArray.length()) { tokensArray.getString(it) }
            val layerJson = json.getJSONArray("layers")
            val layers = List(layerJson.length()) { idx ->
                val o = layerJson.getJSONObject(idx)
                Layer(
                    ln1W = layerArr(o, "ln1W"), ln1B = layerArr(o, "ln1B"),
                    qW = layerArr(o, "qW"), qB = layerArr(o, "qB"),
                    kW = layerArr(o, "kW"), kB = layerArr(o, "kB"),
                    vW = layerArr(o, "vW"), vB = layerArr(o, "vB"),
                    outW = layerArr(o, "outW"), outB = layerArr(o, "outB"),
                    ln2W = layerArr(o, "ln2W"), ln2B = layerArr(o, "ln2B"),
                    ff1W = layerArr(o, "ff1W"), ff1B = layerArr(o, "ff1B"),
                    ff2W = layerArr(o, "ff2W"), ff2B = layerArr(o, "ff2B"),
                )
            }
            return KayaConformerAsr(
                tokenizer = KayaTokenizer(tokens),
                dModel = json.optInt("dModel", 64),
                nHead = json.optInt("nHead", 4),
                ffDim = json.optInt("ffDim", 128),
                embedW = arr("embedW"),
                embedB = arr("embedB"),
                layers = layers,
                headW = arr("headW"),
                headB = arr("headB"),
                finalLnW = arr("finalLnW"),
                finalLnB = arr("finalLnB"),
            ).apply {
                json.optJSONArray("lexiconWords")?.let { a ->
                    lexiconWords = List(a.length()) { a.optString(it) }.filter { it.isNotBlank() }.toSet()
                }
            }
        }
    }
}
