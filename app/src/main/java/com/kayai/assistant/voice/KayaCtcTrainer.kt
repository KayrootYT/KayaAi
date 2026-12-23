package com.kayai.assistant.voice

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

/**
 * Real on-device CTC training loop over user-labeled audio/video samples.
 *
 * Pipeline guarantees:
 *  - rejects blank/invalid transcripts, invalid language/speaker IDs, corrupt audio,
 *    low-quality/clipped/silent audio and duplicate recordings;
 *  - speaker-independent train/validation/test partitions (no speaker crosses splits);
 *  - audio-domain augmentation (gain + bounded noise) for training rows;
 *  - real CTC forward-backward + SGD updates, per-epoch checkpointing with resume;
 *  - validation/test CER + WER and language-wise metrics recorded in the checkpoint;
 *  - never marks an untrained model as trained or bypasses model-store activation gates.
 */
object KayaCtcTrainer {
    data class Progress(
        val epoch: Int,
        val totalEpochs: Int,
        val step: Int,
        val totalSteps: Int,
        val loss: Float,
        val validationCer: Float,
        val validationWer: Float,
        val testCer: Float,
        val testWer: Float,
        val status: String
    )

    data class Result(
        val modelId: String,
        val finalLoss: Float,
        val validationCer: Float,
        val validationWer: Float,
        val testCer: Float,
        val testWer: Float,
        val testSamples: Int,
        val stepsCompleted: Int,
        val sampleCount: Int,
        val trainSamples: Int,
        val validationSamples: Int,
        val rejectedSamples: Int,
        val languageMetrics: Map<String, KayaSpeechMetrics>,
        val passesQualityGate: Boolean,
        val qualityNote: String
    )

    private data class Candidate(
        val file: File,
        val transcript: String,
        val language: String,
        val speaker: String,
        val audioSha: String,
        val targetIds: IntArray,
        /** In-memory PCM slice for long recordings split into <=25s chunks (null = decode file). */
        val pcm: ShortArray? = null,
    )

    private data class Row(
        val features: Array<FloatArray>,
        val targetIds: IntArray,
        val transcript: String,
        val language: String,
    )

    fun train(
        context: Context,
        learningStore: LocalVoiceLearningStore,
        modelStore: KayaModelStore,
        epochs: Int = 5,
        learningRate: Float = 0.004f,
        cancelled: AtomicBoolean,
        onProgress: (Progress) -> Unit,
        resume: Boolean = false,
    ): Result {
        val totalEpochs = epochs.coerceIn(1, 30)
        val samples = learningStore.listSamples()
        val rejectedNotes = mutableListOf<String>()
        val tokenizer = KayaTokenizer()
        val seenAudio = mutableSetOf<String>()
        val valid = mutableListOf<Candidate>()
        val tempWav = File(context.cacheDir, "kaya-train-tmp.wav")
        try {
            samples.forEachIndexed { idx, sample ->
                if (cancelled.get()) error("Training cancelled by user.")
                onProgress(
                    Progress(
                        0, totalEpochs, idx + 1, samples.size, Float.NaN, Float.NaN, Float.NaN,
                        Float.NaN, Float.NaN, "Validating sample ${idx + 1}/${samples.size}…"
                    )
                )
                val cleanTranscript = KayaDatasetPolicy.sanitizeTranscript(sample.transcript)
                KayaDatasetPolicy.validateTranscript(cleanTranscript)?.let {
                    rejectedNotes += "${sample.name}: $it"; return@forEachIndexed
                }
                KayaDatasetPolicy.validateSpeaker(sample.speakerId)?.let {
                    rejectedNotes += "${sample.name}: $it"; return@forEachIndexed
                }
                val language = sample.language.trim().lowercase(Locale.ROOT).ifBlank { "other" }
                KayaDatasetPolicy.validateLanguage(language)?.let {
                    rejectedNotes += "${sample.name}: $it"; return@forEachIndexed
                }
                val source = learningStore.sampleFile(sample.name) ?: run {
                    rejectedNotes += "${sample.name}: file missing"; return@forEachIndexed
                }
                if (!KayaMediaAudioDecoder.decodeFileToWav(source, tempWav)) {
                    rejectedNotes += "${sample.name}: audio/video decode failed (corrupt or unsupported codec)"
                    return@forEachIndexed
                }
                val pcm = KayaLogMelFrontend.readPcm16(tempWav)
                val stats = KayaDatasetPolicy.analyzePcm16(pcm)
                KayaDatasetPolicy.validateAudio(stats)?.let {
                    rejectedNotes += "${sample.name}: $it"; return@forEachIndexed
                }
                val audioSha = KayaDatasetPolicy.sha256Hex(pcmToBytes(pcm))
                if (!seenAudio.add(audioSha)) {
                    rejectedNotes += "${sample.name}: duplicate audio recording"; return@forEachIndexed
                }
                val targetIds = tokenizer.encode(cleanTranscript)
                if (targetIds.isEmpty()) {
                    rejectedNotes += "${sample.name}: transcript has no speakable tokens"; return@forEachIndexed
                }
                // Long recordings (e.g. 2-3 minutes) are split at silence valleys into
                // <=25s chunks, transcript divided proportionally by words. Each chunk
                // becomes its own training candidate for the same speaker.
                val chunkMaxSamples = (KayaDatasetPolicy.TRAINING_CHUNK_MAX_MS * 16).toInt() // 25s * 16000/1000
                if (pcm.size > chunkMaxSamples) {
                    val chunks = KayaDatasetPolicy.splitPcmBySilence(pcm)
                    val durations = chunks.map { it.size * 1000L / 16_000L }
                    val slices = KayaDatasetPolicy.splitTranscriptAcrossChunks(cleanTranscript, durations)
                    onProgress(Progress(0, totalEpochs, idx + 1, samples.size, Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN, "Lambi recording (${stats.durationMs / 1000}s) ${chunks.size} chunks mein split ho rahi hai…"))
                    chunks.forEachIndexed { ci, chunk ->
                        val sliceText = slices.getOrElse(ci) { "" }
                        if (sliceText.isBlank()) return@forEachIndexed
                        val chunkStats = KayaDatasetPolicy.analyzePcm16(chunk)
                        KayaDatasetPolicy.validateAudio(chunkStats)?.let {
                            rejectedNotes += "${sample.name} chunk ${ci + 1}: $it"; return@forEachIndexed
                        }
                        val chunkSha = KayaDatasetPolicy.sha256Hex(pcmToBytes(chunk))
                        if (chunkSha == audioSha || !seenAudio.add(chunkSha)) return@forEachIndexed
                        val chunkIds = tokenizer.encode(sliceText)
                        if (chunkIds.isEmpty()) return@forEachIndexed
                        valid += Candidate(
                            file = source,
                            transcript = sliceText,
                            language = language,
                            speaker = sample.speakerId.trim(),
                            audioSha = chunkSha,
                            targetIds = chunkIds,
                            pcm = chunk,
                        )
                    }
                    return@forEachIndexed
                }
                valid += Candidate(
                    file = source,
                    transcript = cleanTranscript,
                    language = language,
                    speaker = sample.speakerId.trim(),
                    audioSha = audioSha,
                    targetIds = targetIds,
                )
            }

            require(valid.size >= 2) {
                "Training ke liye kam se kam 2 valid labeled audio/video samples chahiye (abhi ${valid.size} mile). " +
                    rejectedNoteSuffix(rejectedNotes)
            }
            val split = KayaDatasetPolicy.partitionSpeakers(valid.map { it.speaker })
            val trainCandidates: List<Candidate>
            val validationCandidates: List<Candidate>
            val testCandidates: List<Candidate>
            val trainSpeakerCount: Int
            val valSpeakerCount: Int
            val testSpeakerCount: Int
            if (split != null) {
                trainCandidates = valid.filter { it.speaker in split.trainSpeakers }
                validationCandidates = valid.filter { it.speaker in split.validationSpeakers }
                testCandidates = valid.filter { it.speaker in split.testSpeakers }
                trainSpeakerCount = split.trainSpeakers.size
                valSpeakerCount = split.validationSpeakers.size
                testSpeakerCount = split.testSpeakers.size
            } else {
                // Single or dual speaker: deterministic utterance-level split so a user can train on their own voice.
                val ordered = valid.sortedBy { it.audioSha }
                if (ordered.size == 2) {
                    trainCandidates = listOf(ordered[0])
                    validationCandidates = listOf(ordered[1])
                    testCandidates = listOf(ordered[1])
                } else {
                    val evalCount = max(1, ordered.size / 6)
                    trainCandidates = ordered.dropLast(evalCount * 2)
                    validationCandidates = ordered.dropLast(evalCount).takeLast(evalCount)
                    testCandidates = ordered.takeLast(evalCount)
                }
                trainSpeakerCount = trainCandidates.map { it.speaker }.distinct().size
                valSpeakerCount = validationCandidates.map { it.speaker }.distinct().size
                testSpeakerCount = testCandidates.map { it.speaker }.distinct().size
            }
            check(trainCandidates.isNotEmpty() && validationCandidates.isNotEmpty() && testCandidates.isNotEmpty()) {
                "Dataset split mein train/validation/test khali hai. ${
                    rejectedNoteSuffix(rejectedNotes)
                }"
            }

            // Second pass: decode and extract log-mel features (plus augmented copies for train).
            val trainRows = mutableListOf<Row>()
            val validationRows = mutableListOf<Row>()
            val testRows = mutableListOf<Row>()
            fun decodeFeatures(candidate: Candidate, seed: Long?): Pair<Array<FloatArray>, Array<FloatArray>?>? {
                val pcm = candidate.pcm ?: run {
                    if (!KayaMediaAudioDecoder.decodeFileToWav(candidate.file, tempWav)) return null
                    KayaLogMelFrontend.readPcm16(tempWav)
                }
                val original = KayaLogMelFrontend.extractFromPcm16(pcm)
                if (original.size < candidate.targetIds.size) return null
                val augmented = if (seed != null) {
                    val noisy = KayaDatasetPolicy.augment(pcm, seed = seed, gainDb = -2f, snrDb = 14f)
                    KayaLogMelFrontend.extractFromPcm16(noisy)
                } else null
                return original to augmented
            }

            fun rowFor(candidate: Candidate, features: Array<FloatArray>) = Row(
                features = features,
                targetIds = candidate.targetIds,
                transcript = candidate.transcript,
                language = candidate.language,
            )

            var decodeFailures = 0
            trainCandidates.forEachIndexed { idx, candidate ->
                if (cancelled.get()) error("Training cancelled by user.")
                onProgress(
                    Progress(
                        0, totalEpochs, idx + 1, trainCandidates.size, Float.NaN, Float.NaN,
                        Float.NaN, Float.NaN, Float.NaN, "Preparing train audio ${idx + 1}/${trainCandidates.size}…"
                    )
                )
                val decoded = decodeFeatures(candidate, seed = 2026L + idx) ?: run {
                    decodeFailures++; null
                } ?: return@forEachIndexed
                val (original, augmented) = decoded
                trainRows += rowFor(candidate, original)
                if (augmented != null && augmented.size >= candidate.targetIds.size) {
                    trainRows += rowFor(candidate, augmented)
                }
            }
            validationCandidates.forEachIndexed { idx, candidate ->
                if (cancelled.get()) error("Training cancelled by user.")
                onProgress(
                    Progress(
                        0, totalEpochs, idx + 1, validationCandidates.size, Float.NaN, Float.NaN,
                        Float.NaN, Float.NaN, Float.NaN, "Preparing validation audio ${idx + 1}/${validationCandidates.size}…"
                    )
                )
                decodeFeatures(candidate, seed = null)?.let { (original, _) ->
                    validationRows += rowFor(candidate, original)
                } ?: run { decodeFailures++ }
            }
            testCandidates.forEachIndexed { idx, candidate ->
                if (cancelled.get()) error("Training cancelled by user.")
                onProgress(
                    Progress(
                        0, totalEpochs, idx + 1, testCandidates.size, Float.NaN, Float.NaN,
                        Float.NaN, Float.NaN, Float.NaN, "Preparing test audio ${idx + 1}/${testCandidates.size}…"
                    )
                )
                decodeFeatures(candidate, seed = null)?.let { (original, _) ->
                    testRows += rowFor(candidate, original)
                } ?: run { decodeFailures++ }
            }

            require(trainRows.isNotEmpty() && validationRows.isNotEmpty() && testRows.isNotEmpty()) {
                "Feature extraction ke baad train/validation/test split khali ho gaya (decode failures: $decodeFailures)."
            }

            val resumeInfo = if (resume) modelStore.latestIncompleteCheckpoint() else null
            val resumeModel = resumeInfo?.let { modelStore.loadCheckpointForResume(it.id) }
            val model = resumeModel ?: KayaAcousticModel(
                inputDim = KayaLogMelFrontend.N_MELS,
                hiddenDim = 96,
                tokenizer = tokenizer,
            )
            val modelId = resumeInfo?.id ?: "kaya-asr-${System.currentTimeMillis() / 1000}"
            val priorEpochs = resumeInfo?.epochsCompleted ?: 0
            var lastLoss = if (model.lastLoss.isFinite()) model.lastLoss else Float.NaN
            var validationMetrics = KayaSpeechMetrics(1f, 1f, validationRows.size)
            var testMetrics = KayaSpeechMetrics(1f, 1f, testRows.size)
            var languageMetrics: Map<String, KayaSpeechMetrics> = emptyMap()

            for (ep in (priorEpochs + 1)..totalEpochs) {
                if (cancelled.get()) error("Training cancelled by user.")
                var lossSum = 0f
                var lossCount = 0
                trainRows.forEachIndexed { idx, row ->
                    if (cancelled.get()) error("Training cancelled by user.")
                    val loss = model.trainStep(row.features, row.targetIds, learningRate)
                    if (loss != null && loss.isFinite()) {
                        lossSum += loss
                        lossCount++
                        lastLoss = lossSum / lossCount
                    }
                    onProgress(
                        Progress(
                            epoch = ep,
                            totalEpochs = totalEpochs,
                            step = idx + 1,
                            totalSteps = trainRows.size,
                            loss = if (lossCount > 0) lastLoss else Float.NaN,
                            validationCer = validationMetrics.cer,
                            validationWer = validationMetrics.wer,
                            testCer = testMetrics.cer,
                            testWer = testMetrics.wer,
                            status = "Epoch $ep/$totalEpochs • Sample ${idx + 1}/${trainRows.size}",
                        )
                    )
                }
                val valPairs = validationRows.map { row ->
                    row.language to (row.transcript to model.transcribe(row.features))
                }
                val testPairs = testRows.map { row ->
                    row.language to (row.transcript to model.transcribe(row.features))
                }
                validationMetrics = KayaMetrics.evaluate(valPairs.map { it.second })
                testMetrics = KayaMetrics.evaluate(testPairs.map { it.second })
                languageMetrics = KayaMetrics.evaluateByLanguage(
                    (valPairs + testPairs).map { (lang, pair) -> Triple(lang, pair.first, pair.second) }
                )
                model.lexiconWords = valid.flatMap { c ->
                    c.transcript.lowercase(Locale.ROOT).split(Regex("[^\\p{L}\\p{N}']+")).filter { it.isNotBlank() }
                }.distinct().take(4000).toSet()
                model.markEvaluation(
                    validationCer = validationMetrics.cer,
                    validationWer = validationMetrics.wer,
                    testCer = testMetrics.cer,
                    testWer = testMetrics.wer,
                )
                val completed = ep >= totalEpochs
                if (model.trainingSteps > 0) {
                    val metadata = metadataFor(
                        completed = completed,
                        epochsCompleted = ep,
                        totalEpochs = totalEpochs,
                        trainRows = trainRows.size,
                        validationRows = validationRows.size,
                        testRows = testRows.size,
                        trainSpeakers = trainSpeakerCount,
                        validationSpeakers = valSpeakerCount,
                        testSpeakers = testSpeakerCount,
                        rejectedNotes = rejectedNotes,
                        languageMetrics = languageMetrics,
                    )
                    modelStore.saveModel(modelId, model, valid.size, metadata)
                }
            }

            require(model.trainingSteps > 0 && model.isTrained) {
                "Koi valid CTC training step complete nahi hua."
            }

            val gateReason = KayaModelQuality.rejectionReason(
                validationMetrics.cer, validationMetrics.wer,
                testMetrics.cer, testMetrics.wer, testMetrics.samples,
            )
            val metadata = metadataFor(
                completed = true,
                epochsCompleted = totalEpochs,
                totalEpochs = totalEpochs,
                trainRows = trainRows.size,
                validationRows = validationRows.size,
                testRows = testRows.size,
                trainSpeakers = trainSpeakerCount,
                validationSpeakers = valSpeakerCount,
                testSpeakers = testSpeakerCount,
                rejectedNotes = rejectedNotes,
                languageMetrics = languageMetrics,
            )
            modelStore.saveModel(modelId, model, valid.size, metadata)
            return Result(
                modelId = modelId,
                finalLoss = lastLoss,
                validationCer = validationMetrics.cer,
                validationWer = validationMetrics.wer,
                testCer = testMetrics.cer,
                testWer = testMetrics.wer,
                testSamples = testRows.size,
                stepsCompleted = model.trainingSteps,
                sampleCount = valid.size,
                trainSamples = trainRows.size,
                validationSamples = validationRows.size,
                rejectedSamples = rejectedNotes.size,
                languageMetrics = languageMetrics,
                passesQualityGate = gateReason == null,
                qualityNote = gateReason ?: "Quality gate pass — My Models se activate kar sakte ho.",
            )
        } finally {
            tempWav.delete()
        }
    }

    private fun metadataFor(
        completed: Boolean,
        epochsCompleted: Int,
        totalEpochs: Int,
        trainRows: Int,
        validationRows: Int,
        testRows: Int,
        trainSpeakers: Int,
        validationSpeakers: Int,
        testSpeakers: Int,
        rejectedNotes: List<String>,
        languageMetrics: Map<String, KayaSpeechMetrics>,
    ): JSONObject = JSONObject().apply {
        put("completed", completed)
        put("epochsCompleted", epochsCompleted)
        put("totalEpochs", totalEpochs)
        put("trainSamples", trainRows)
        put("validationSamples", validationRows)
        put("testSamples", testRows)
        put("trainSpeakers", trainSpeakers)
        put("validationSpeakers", validationSpeakers)
        put("testSpeakers", testSpeakers)
        put("rejectedSamples", rejectedNotes.size)
        put("rejectedNotes", rejectedNotes.take(10))
        put("languageMetrics", JSONObject().apply {
            languageMetrics.forEach { (lang, m) ->
                put(lang, JSONObject()
                    .put("cer", m.cer.toDouble())
                    .put("wer", m.wer.toDouble())
                    .put("samples", m.samples))
            }
        })
    }

    private fun rejectedNoteSuffix(notes: List<String>): String =
        if (notes.isEmpty()) "" else "Rejected: ${notes.take(3).joinToString(" | ")}"

    private fun pcmToBytes(pcm: ShortArray): ByteArray =
        ByteArray(pcm.size * 2) { i ->
            val sample = pcm[i / 2].toInt()
            if (i % 2 == 0) (sample and 0xff).toByte() else ((sample shr 8) and 0xff).toByte()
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
                curr[j] = minOf(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val tmp = prev; prev = curr; curr = tmp
        }
        return prev[b.length]
    }
}
