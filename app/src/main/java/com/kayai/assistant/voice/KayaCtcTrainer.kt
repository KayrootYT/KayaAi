package com.kayai.assistant.voice

import android.content.Context
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

/**
 * Real on-device CTC training loop over user-labeled audio/video samples.
 * Never fakes progress or marks an untrained model as trained.
 */
object KayaCtcTrainer {
    data class Progress(
        val epoch: Int,
        val totalEpochs: Int,
        val step: Int,
        val totalSteps: Int,
        val loss: Float,
        val validationCer: Float,
        val status: String
    )

    data class Result(
        val modelId: String,
        val finalLoss: Float,
        val validationCer: Float,
        val stepsCompleted: Int,
        val sampleCount: Int
    )

    fun train(
        context: Context,
        learningStore: LocalVoiceLearningStore,
        modelStore: KayaModelStore,
        epochs: Int = 5,
        learningRate: Float = 0.004f,
        cancelled: AtomicBoolean,
        onProgress: (Progress) -> Unit
    ): Result {
        val samples = learningStore.listSamples().filter { it.transcript.isNotBlank() }
        require(samples.size >= 2) {
            "Training ke liye kam se kam 2 labeled audio/video samples chahiye."
        }

        val tokenizer = KayaTokenizer()
        val prepared = mutableListOf<Pair<Array<FloatArray>, IntArray>>()
        val tempWav = File(context.cacheDir, "kaya-train-tmp.wav")
        try {
            samples.forEachIndexed { idx, sample ->
                if (cancelled.get()) error("Training cancelled.")
                onProgress(Progress(0, epochs, idx + 1, samples.size, Float.NaN, Float.NaN, "Preparing audio ${idx + 1}/${samples.size}…"))
                val sourceFile = learningStore.sampleFile(sample.name) ?: return@forEachIndexed
                if (!KayaMediaAudioDecoder.decodeFileToWav(sourceFile, tempWav)) return@forEachIndexed
                val features = KayaLogMelFrontend.extract(tempWav)
                val targetIds = tokenizer.encode(sample.transcript)
                if (features.size >= targetIds.size && targetIds.isNotEmpty()) {
                    prepared += features to targetIds
                }
            }
        } finally {
            tempWav.delete()
        }

        require(prepared.size >= 2) {
            "Valid 16 kHz audio features kam se kam 2 samples se extract hone chahiye."
        }

        // Split: keep last sample (or 20%) for held-out CER evaluation
        val valCount = maxOf(1, prepared.size / 5)
        val trainSet = prepared.dropLast(valCount)
        val valSet = prepared.takeLast(valCount)

        val model = KayaAcousticModel(
            inputDim = KayaLogMelFrontend.N_MELS,
            hiddenDim = 96,
            tokenizer = tokenizer
        )
        val modelId = "kaya-asr-${System.currentTimeMillis() / 1000}"
        var lastLoss = Float.NaN
        var lastCer = 1f

        for (ep in 1..epochs) {
            if (cancelled.get()) error("Training cancelled by user.")
            var lossSum = 0f
            var lossCount = 0
            trainSet.forEachIndexed { idx, (feat, target) ->
                if (cancelled.get()) error("Training cancelled by user.")
                val loss = model.trainStep(feat, target, learningRate)
                if (loss != null && loss.isFinite()) {
                    lossSum += loss
                    lossCount++
                    lastLoss = lossSum / lossCount
                }
                onProgress(
                    Progress(
                        epoch = ep,
                        totalEpochs = epochs,
                        step = idx + 1,
                        totalSteps = trainSet.size,
                        loss = lastLoss,
                        validationCer = lastCer,
                        status = "Epoch $ep/$epochs • Sample ${idx + 1}/${trainSet.size}"
                    )
                )
            }
            lastCer = evaluateCer(model, valSet, tokenizer)
            model.markEvaluation(lastCer)
            // Save real checkpoint at end of each epoch
            if (model.trainingSteps > 0) {
                modelStore.saveModel(modelId, model, prepared.size)
            }
        }

        require(model.trainingSteps > 0 && model.isTrained) {
            "Koi valid CTC training step complete nahi hua."
        }
        modelStore.saveModel(modelId, model, prepared.size)
        return Result(
            modelId = modelId,
            finalLoss = lastLoss,
            validationCer = lastCer,
            stepsCompleted = model.trainingSteps,
            sampleCount = prepared.size
        )
    }

    private fun evaluateCer(
        model: KayaAcousticModel,
        valSet: List<Pair<Array<FloatArray>, IntArray>>,
        tokenizer: KayaTokenizer
    ): Float {
        if (valSet.isEmpty()) return 1f
        var edits = 0
        var chars = 0
        for ((feat, targetIds) in valSet) {
            val hyp = model.transcribe(feat)
            val ref = targetIds.joinToString("") { tokenizer.tokens[it] }.trim()
            edits += levenshtein(ref, hyp)
            chars += maxOf(1, ref.length)
        }
        return (edits.toFloat() / chars).coerceIn(0f, 1f)
    }

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            val tmp = prev; prev = curr; curr = tmp
        }
        return prev[b.length]
    }
}
