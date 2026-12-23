package com.kayai.assistant.guardian

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.exp
import kotlin.math.sqrt

internal data class GuardianScore(
    val profile: GuardianProfile,
    val score: Float,
    val cosine: Float
)

internal data class GuardianMatch(
    val best: GuardianScore,
    val second: GuardianScore?,
    val accepted: Boolean,
    val tie: Boolean
)

/**
 * On-device Voice Guardian speaker embedder + cohort-calibrated scorer.
 * Mirrors the C1500Ok2 / T02 / C5194jF0 / IO2 math from Maya's APK without
 * claiming identical runtime accuracy on every phone.
 */
class GuardianEngine private constructor(
    val model: GuardianModel,
    private val interpreter: Interpreter,
    private val cohort: Array<FloatArray>
) : Closeable {
    val embeddingDim: Int = interpreter.getOutputTensor(0).shape().last()

    /**
     * Extracts L2-normalized speaker embedding(s). For long audio it follows
     * C1500Ok2.e(): sliding voiced chunks (RMS >= 0.006), embedding average,
     * then L2 normalization. Short recordings use a single embedding.
     */
    fun embed(samples: FloatArray): FloatArray? {
        if (samples.size < 8000) return null
        val window = model.windowSec * GuardianFeatureExtractor.SAMPLE_RATE
        val hop = window / 2
        if (samples.size <= window + hop) return embedWindow(samples)
        val sum = FloatArray(embeddingDim)
        var count = 0
        var start = 0
        while (start + window <= samples.size) {
            val chunk = samples.copyOfRange(start, start + window)
            if (rms(chunk) >= 0.006f) {
                val e = embedWindow(chunk)
                if (e != null) {
                    for (i in 0 until embeddingDim) sum[i] += e[i]
                    count++
                }
            }
            start += hop
        }
        if (count == 0) return embedWindow(samples)
        l2Normalize(sum)
        return sum
    }

    private fun embedWindow(samples: FloatArray): FloatArray? {
        val features = GuardianFeatureExtractor.logMel80(samples)
        val frames = features.size
        if (frames <= 0) return null
        val output = Array(1) { FloatArray(embeddingDim) }
        synchronized(this) {
            interpreter.resizeInput(0, intArrayOf(1, frames, GuardianFeatureExtractor.N_MELS))
            interpreter.allocateTensors()
            interpreter.run(arrayOf(features), output)
        }
        val embedding = output[0]
        l2Normalize(embedding)
        return embedding
    }

    /** T02.a: cosine with each cohort centroid, then mean/std of top-50 sims. */
    fun cohortStats(embedding: FloatArray): FloatArray {
        val n = cohort.size
        if (n == 0) return floatArrayOf(0f, 1f)
        val sims = FloatArray(n) { i -> dotProduct(embedding, cohort[i]) }
        sims.sort()
        val k = minOf(50, n)
        var sum = 0.0
        for (i in n - k until n) sum += sims[i]
        val mean = (sum / k).toFloat()
        var variance = 0.0
        for (i in n - k until n) {
            val d = sims[i] - mean
            variance += d * d
        }
        val std = sqrt(variance / k).toFloat() + 1.0e-6f
        return floatArrayOf(mean, std)
    }

    /**
     * Maya's IO2.B logistic calibration:
     * zCur = (cos - curMean) / curStd
     * zEnr = (cos - enrMean) / enrStd
     * score = sigmoid(((zCur + zEnr) / 2 - logisticA) / logisticB)
     */
    fun calibratedScore(cosine: Float, currentStats: FloatArray, enrolledStats: FloatArray): Float {
        val zCurrent = (cosine - currentStats[0]) / currentStats[1]
        val zEnrolled = (cosine - enrolledStats[0]) / enrolledStats[1]
        val avg = (zCurrent + zEnrolled) * 0.5f
        val exponent = (-(avg - model.logisticA)) / model.logisticB
        return 1f / (1f + exp(exponent.toDouble()).toFloat())
    }

    /**
     * Identifies the closest enrolled profile for the active model.
     * Default threshold 0.40 matches Maya's IO2.q default.
     */
    internal fun identify(samples: FloatArray, profiles: List<GuardianProfile>, threshold: Float = 0.40f): GuardianMatch? {
        val current = embed(samples) ?: return null
        val currentStats = cohortStats(current)
        val scored = ArrayList<GuardianScore>()
        for (profile in profiles) {
            if (profile.modelId != model.id) continue
            var bestScore = -1f
            var bestCosine = -1f
            for (enrolled in profile.embeddings) {
                if (enrolled.size != embeddingDim) continue
                val cos = cosineSimilarity(current, enrolled)
                val score = calibratedScore(cos, currentStats, cohortStats(enrolled))
                if (score > bestScore) {
                    bestScore = score
                    bestCosine = cos
                }
            }
            if (bestScore >= 0f) scored += GuardianScore(profile, bestScore, bestCosine)
        }
        if (scored.isEmpty()) return null
        scored.sortByDescending { it.score }
        val best = scored[0]
        val second = scored.getOrNull(1)
        val tie = second != null && (best.score - second.score) < 0.06f
        return GuardianMatch(best, second, best.score >= threshold, tie)
    }

    override fun close() {
        runCatching { interpreter.close() }
    }

    companion object {
        fun open(context: Context, model: GuardianModel): GuardianEngine {
            val store = GuardianModelStore(context)
            require(store.isInstalled(model)) { "Pehle ${model.displayName} model download karo." }
            val modelFile = store.modelPath(model)
            val buffer: ByteBuffer = FileInputStream(modelFile).use { input ->
                input.channel.map(FileChannel.MapMode.READ_ONLY, 0, input.channel.size())
            }
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            val interpreter = Interpreter(buffer, Interpreter.Options().setNumThreads(threads))
            val cohort = loadCohort(store.cohortPath(model))
            return GuardianEngine(model, interpreter, cohort)
        }

        /** Parses MAYACOH1 cohort files, L2-normalizing every row like C5194jF0.e(). */
        internal fun loadCohort(file: File): Array<FloatArray> {
            val bytes = file.readBytes()
            require(bytes.size >= 16) { "Cohort file bahut chhoti hai." }
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(8)
            buffer.get(magic)
            require(String(magic, Charsets.US_ASCII) == "MAYACOH1") { "bad cohort magic" }
            val rows = buffer.int
            val dims = buffer.int
            require(rows in 1..100_000 && dims in 1..4096) { "bad cohort shape $rows x $dims" }
            require(bytes.size >= 16L + rows.toLong() * dims.toLong() * 4L) { "Cohort file truncated." }
            return Array(rows) { r ->
                val row = FloatArray(dims)
                for (c in 0 until dims) row[c] = buffer.float
                l2Normalize(row)
                row
            }
        }
    }
}

/** Keeps one loaded interpreter to avoid RAM spikes from holding both models. */
internal object GuardianRuntime {
    private var current: GuardianEngine? = null

    @Synchronized
    fun engine(context: Context, model: GuardianModel): GuardianEngine {
        val existing = current
        if (existing != null && existing.model == model) return existing
        existing?.close()
        current = null
        val opened = GuardianEngine.open(context.applicationContext, model)
        current = opened
        return opened
    }

    @Synchronized
    fun close() {
        current?.close()
        current = null
    }
}

private fun rms(audio: FloatArray): Float {
    if (audio.isEmpty()) return 0f
    var sum = 0.0
    for (v in audio) sum += v * v
    return sqrt(sum / audio.size).toFloat()
}
