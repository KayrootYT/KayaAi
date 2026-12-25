package com.kayai.assistant.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.exp

/**
 * ONNX Runtime inference for exported Kaya Conformer models.
 *
 * Model contract (from training/train_asr.py --onnx):
 *  inputs:  "logmel"  float32 [1, T, 40], "lengths" int64 [1]
 *  outputs: "log_probs" float32 [1, ceil(T/2), vocab]
 * A JSON meta sidecar (<id>.onnx.json) carries tokenizer tokens + training metadata
 * (same fields as the JSON model export) and is what My Models lists/activates.
 *
 * Honest status: no trained .onnx weights ship in the repo; this engine runs real
 * ONNX sessions when a trained export is imported and activated.
 */
class KayaOnnxAsr(
    val tokenizer: KayaTokenizer,
    private val session: OrtSession,
    private val env: OrtEnvironment,
) : AutoCloseable {
    var lexiconWords: Set<String> = emptySet()
    val vocabSize: Int get() = tokenizer.vocabSize

    data class Detail(val text: String, val confidence: Float, val frames: Int)

    fun transcribeDetailed(features: Array<FloatArray>): Detail {
        if (features.isEmpty()) return Detail("", 0f, 0)
        val t = features.size
        val melDim = features[0].size
        val buffer = FloatBuffer.allocate(t * melDim)
        for (frame in features) {
            for (v in frame) buffer.put(v)
        }
        buffer.rewind()
        val featsTensor = OnnxTensor.createTensor(env, buffer, longArrayOf(1, t.toLong(), melDim.toLong()))
        val lengthsTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(t.toLong())), longArrayOf(1))
        val inputMap = mapOf<String, OnnxTensor>("logmel" to featsTensor, "lengths" to lengthsTensor)
        try {
            session.run(inputMap).use { result ->
                val output = result.get(0) as? OnnxTensor ?: return Detail("", 0f, 0)
                val raw = output.value
                // value shape: [1][T2][V]
                @Suppress("UNCHECKED_CAST")
                val framesArray = (raw as Array<Array<FloatArray>>)[0]
                if (framesArray.isEmpty()) return Detail("", 0f, 0)
                val bestIds = IntArray(framesArray.size)
                var confidenceSum = 0.0
                for (i in framesArray.indices) {
                    val row = framesArray[i]
                    var bestIdx = 0
                    var bestVal = Float.NEGATIVE_INFINITY
                    for (v in row.indices) {
                        if (row[v] > bestVal) {
                            bestVal = row[v]
                            bestIdx = v
                        }
                    }
                    bestIds[i] = bestIdx
                    confidenceSum += exp(bestVal.toDouble())
                }
                return Detail(
                    text = tokenizer.decodeCtc(bestIds),
                    confidence = (confidenceSum / framesArray.size).toFloat(),
                    frames = framesArray.size,
                )
            }
        } finally {
            featsTensor.close()
            lengthsTensor.close()
        }
    }

    override fun close() {
        runCatching { session.close() }
    }

    companion object {
        @Volatile private var sharedEnv: OrtEnvironment? = null

        fun environment(): OrtEnvironment = sharedEnv ?: synchronized(this) {
            sharedEnv ?: OrtEnvironment.getEnvironment().also { sharedEnv = it }
        }

        fun load(onnxFile: File, tokenizer: KayaTokenizer): KayaOnnxAsr {
            val env = environment()
            val options = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(2)
            }
            val session = env.createSession(onnxFile.absolutePath, options)
            return KayaOnnxAsr(tokenizer, session, env)
        }
    }
}
