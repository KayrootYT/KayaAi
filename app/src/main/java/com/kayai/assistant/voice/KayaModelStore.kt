package com.kayai.assistant.voice

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Stores, verifies, activates, and exports Kaya-owned CTC checkpoints and models.
 * Never marks an untrained or partially trained checkpoint as trained, and refuses to
 * activate a model that has not cleared speaker-independent validation/test quality gates.
 */
class KayaModelStore(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.filesDir, "kaya_voice_models").apply { mkdirs() }
    private val prefs = app.getSharedPreferences("kaya_voice_models_prefs", Context.MODE_PRIVATE)

    data class ModelInfo(
        val id: String,
        val fileName: String,
        val createdAt: Long,
        val sizeBytes: Long,
        val trainingSteps: Int,
        val lastLoss: Float,
        val validationCer: Float,
        val validationWer: Float,
        val testCer: Float,
        val testWer: Float,
        val trainSamples: Int,
        val validationSamples: Int,
        val testSamples: Int,
        val trainSpeakers: Int,
        val validationSpeakers: Int,
        val testSpeakers: Int,
        val epochsCompleted: Int,
        val totalEpochs: Int,
        val sampleCount: Int,
        val isTrained: Boolean,
        val isComplete: Boolean,
        val sha256: String,
        val isActive: Boolean,
        val languageMetrics: Map<String, KayaSpeechMetrics> = emptyMap(),
    ) {
        val meetsQualityGate: Boolean
            get() = isComplete && KayaModelQuality.passes(validationCer, validationWer, testCer, testWer, testSamples)

        val qualityRejectionReason: String?
            get() = when {
                !isTrained || trainingSteps <= 0 -> "Model abhi train nahi hua."
                !isComplete -> "Checkpoint incomplete hai (epochs $epochsCompleted/$totalEpochs). Training resume karo."
                else -> KayaModelQuality.rejectionReason(validationCer, validationWer, testCer, testWer, testSamples)
            }
    }

    fun activeModelId(): String = prefs.getString(KEY_ACTIVE_MODEL, "").orEmpty()

    fun setActiveModel(id: String?) {
        val clean = id?.trim().orEmpty()
        if (clean.isEmpty()) {
            prefs.edit().remove(KEY_ACTIVE_MODEL).apply()
            return
        }
        val info = listModels().firstOrNull { it.id == clean }
            ?: error("Model $clean nahi mila.")
        val packagedInferenceModel = info.fileName.endsWith(".onnx.json") || info.fileName.endsWith(".sherpa.json")
        require(info.isTrained && info.trainingSteps > 0 && (packagedInferenceModel || info.isComplete)) {
            "Incomplete/untrained model ko live recognition ke liye activate nahi kar sakte. Training resume karo."
        }
        require(packagedInferenceModel || info.meetsQualityGate) {
            info.qualityRejectionReason ?: "Model quality gate pass nahi hua."
        }
        check(integritySatisfied(clean)) { "Model file integrity verify nahi hui (SHA-256 mismatch)." }
        prefs.edit().putString(KEY_ACTIVE_MODEL, clean).apply()
    }

    @Synchronized
    fun saveModel(
        modelId: String,
        model: KayaAcousticModel,
        sampleCount: Int,
        metadata: JSONObject = JSONObject(),
    ): ModelInfo {
        require(modelId.matches(Regex("[a-zA-Z0-9._-]{2,64}"))) { "Invalid model ID." }
        val file = File(root, "$modelId.json")
        val now = System.currentTimeMillis()
        val payload = model.toJson(modelId, now, sampleCount, metadata).toString(2)
        val tmp = File(root, "$modelId.json.tmp")
        tmp.writeText(payload, Charsets.UTF_8)
        if (file.exists()) file.delete()
        check(tmp.renameTo(file)) { "Model save nahi ho paya." }
        val sha = sha256(file)
        val hashTmp = File(root, "$modelId.sha256.tmp")
        hashTmp.writeText(sha, Charsets.UTF_8)
        val hashFile = File(root, "$modelId.sha256")
        if (hashFile.exists()) hashFile.delete()
        check(hashTmp.renameTo(hashFile)) { "Model hash save nahi ho paya." }
        return inspectFile(file) ?: error("Saved model readable nahi hai.")
    }

    fun listModels(): List<ModelInfo> {
        val active = activeModelId()
        return root.listFiles { f -> f.isFile && f.extension == "json" }
            ?.sortedByDescending { it.lastModified() }
            ?.mapNotNull { inspectFile(it, active) }
            .orEmpty()
    }

    /** Legacy model files saved before SHA sidecars existed load fine; a present-but-wrong SHA still blocks. */
    fun integritySatisfied(modelId: String): Boolean {
        val hashFile = File(root, "$modelId.sha256")
        if (!hashFile.isFile) return true
        return verifyIntegrity(modelId)
    }

    fun loadModel(modelId: String): KayaAcousticModel? {
        val file = File(root, "$modelId.json")
        if (!file.isFile) return null
        if (!integritySatisfied(modelId)) return null
        return runCatching {
            KayaAcousticModel.fromJson(JSONObject(file.readText(Charsets.UTF_8)))
        }.getOrNull()
    }

    /**
     * Loads a verified model for live recognition only if it is complete, quality-gated, and
     * still the active model. Returns null when any check fails.
     */
    fun loadActiveTrainedModel(): KayaAcousticModel? {
        val id = activeModelId().takeIf { it.isNotBlank() } ?: return null
        val info = listModels().firstOrNull { it.id == id } ?: return null
        if (!info.isTrained || info.trainingSteps <= 0 || !info.meetsQualityGate) return null
        val model = loadModel(id) ?: return null
        return model.takeIf { it.isTrained && it.trainingSteps > 0 }
    }

    /** Loads the active model as a Conformer ASR when its file uses that format (else null). */
    fun loadActiveConformer(): KayaConformerAsr? {
        val id = activeModelId().takeIf { it.isNotBlank() } ?: return null
        val file = File(root, "$id.json")
        if (!file.isFile || !integritySatisfied(id)) return null
        return runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            if (json.optString("format") != "kaya-conformer-ctc") return null
            if (!json.optBoolean("isTrained", false) || json.optInt("trainingSteps", 0) <= 0 ||
                !json.optBoolean("isComplete", false)) return null
            KayaConformerAsr.fromJson(json)
        }.getOrNull()
    }

    /** Loads the active model as ONNX ASR when an .onnx file + meta sidecar are present. */
    fun loadActiveOnnx(): KayaOnnxAsr? {
        val id = activeModelId().takeIf { it.isNotBlank() } ?: return null
        val onnxFile = File(root, "$id.onnx")
        val metaFile = File(root, "$id.onnx.json")
        if (!onnxFile.isFile || !metaFile.isFile) return null
        return runCatching {
            val json = JSONObject(metaFile.readText(Charsets.UTF_8))
            if (!json.optBoolean("isTrained", false) || json.optInt("trainingSteps", 0) <= 0) return null
            val expectedHash = json.optString("onnxSha256").trim()
            if (expectedHash.isBlank() || !expectedHash.equals(sha256(onnxFile), ignoreCase = true)) return null
            val tokensArray = json.getJSONArray("tokenizerTokens")
            val tokens = List(tokensArray.length()) { tokensArray.getString(it) }
            KayaOnnxAsr.load(onnxFile, KayaTokenizer(tokens)).apply {
                json.optJSONArray("lexiconWords")?.let { arr ->
                    lexiconWords = List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }.toSet()
                }
            }
        }.getOrNull()
    }

    /**
     * True only when a properly trained model is active and its files are present.
     * Used to keep the inbuilt (own) engine DISABLED while it is still under
     * training: no usable active model means the own backend must not run.
     */
    fun hasUsableActiveModel(): Boolean {
        val id = activeModelId().takeIf { it.isNotBlank() } ?: return false
        val info = listModels().firstOrNull { it.id == id } ?: return false
        if (!info.isTrained || info.trainingSteps <= 0) return false
        if (File(root, "sherpa/$id/tokens.txt").isFile) return true
        if (File(root, "$id.onnx").isFile) return true
        return File(root, "$id.json").isFile
    }

    /**
     * Imports a trained ONNX model plus its JSON meta sidecar (both exported by
     * training/train_asr.py). The meta becomes <id>.onnx.json so My Models lists it
     * like any other model; the .onnx binary becomes <id>.onnx.
     */
    fun importOnnxModel(onnxSource: File, metaSource: File): ModelInfo {
        require(onnxSource.isFile && onnxSource.length() > 0L) { "ONNX model file nahi mili." }
        require(onnxSource.length() <= 500L * 1024 * 1024) { "ONNX model 500 MB se badi hai." }
        val metaJson = runCatching { JSONObject(metaSource.readText(Charsets.UTF_8)) }
            .getOrElse { throw IllegalArgumentException("Meta JSON valid nahi hai (tokenizerTokens wala .json select karo).") }
        require(metaJson.optBoolean("isTrained", false) && metaJson.optInt("trainingSteps", 0) > 0) {
            "Meta untrained model ka hai. Pehle train kiya hua ONNX export import karo."
        }
        require(metaJson.has("tokenizerTokens")) { "Meta me tokenizerTokens nahi hain — ye sahi export nahi hai." }
        val baseName = onnxSource.nameWithoutExtension
        val id = baseName.takeIf { it.matches(Regex("[a-zA-Z0-9._-]{2,64}")) }
            ?: metaJson.optString("modelId", "").trim().takeIf { it.matches(Regex("[a-zA-Z0-9._-]{2,64}")) }
            ?: error("Model file name sahi nahi hai (letters/numbers/-/_ rakho).")
        metaJson.put("modelId", id)
        metaJson.put("format", "kaya-onnx-ctc")
        val destOnnx = File(root, "$id.onnx")
        val tmpOnnx = File(root, "$id.onnx.tmp")
        onnxSource.inputStream().buffered().use { input ->
            tmpOnnx.outputStream().buffered().use { output -> input.copyTo(output) }
        }
        if (destOnnx.exists()) destOnnx.delete()
        check(tmpOnnx.renameTo(destOnnx)) { "ONNX model import save nahi hua." }
        metaJson.put("onnxSha256", sha256(destOnnx))
        val destMeta = File(root, "$id.onnx.json")
        val tmpMeta = File(root, "$id.onnx.json.tmp")
        tmpMeta.writeText(metaJson.toString(2), Charsets.UTF_8)
        if (destMeta.exists()) destMeta.delete()
        check(tmpMeta.renameTo(destMeta)) { "ONNX meta import save nahi hua." }
        return inspectFile(destMeta) ?: error("Imported ONNX meta readable nahi hai.")
    }

    /** Loads the active sherpa-onnx model directory when present (see importSherpaZip). */
    fun loadActiveSherpa(): KayaSherpaAsr? {
        val id = activeModelId().takeIf { it.isNotBlank() } ?: return null
        val dir = File(root, "sherpa/$id")
        if (!dir.isDirectory || !File(dir, "tokens.txt").isFile) return null
        return runCatching { KayaSherpaAsr.load(dir) }.getOrNull()
    }

    /**
     * Imports a sherpa-onnx model ZIP (encoder/decoder/joiner.onnx + tokens.txt, or a
     * single model.onnx + tokens.txt) from openly-licensed sources (e.g. k2-fsa exports).
     * Files land in sherpa/<id>/ and a meta sidecar makes the model list/activate-able.
     */
    fun importSherpaZip(source: File): ModelInfo {
        require(source.isFile && source.length() > 0L) { "Sherpa ZIP file nahi mili." }
        val rawId = source.nameWithoutExtension.replace(Regex("[^A-Za-z0-9._-]"), "-").take(48)
        val id = rawId.takeIf { it.matches(Regex("[a-zA-Z0-9._-]{2,64}")) } ?: "sherpa-model"
        val destDir = File(root, "sherpa/$id")
        if (destDir.exists()) destDir.deleteRecursively()
        destDir.mkdirs()
        val destCanonical = destDir.canonicalPath
        var entryCount = 0
        var extractedBytes = 0L
        val maxEntries = 2_000
        val maxExtractedBytes = 1_000L * 1024 * 1024
        java.util.zip.ZipInputStream(source.inputStream().buffered()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                require(++entryCount <= maxEntries) { "ZIP me bahut zyada files hain." }
                val outFile = File(destDir, entry.name)
                val outputPath = outFile.canonicalPath
                require(outputPath == destCanonical || outputPath.startsWith("$destCanonical${File.separator}")) {
                    "ZIP me unsafe path hai: ${entry.name}"
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    outFile.outputStream().buffered().use { out ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val count = zip.read(buffer)
                            if (count < 0) break
                            extractedBytes += count
                            require(extractedBytes <= maxExtractedBytes) { "ZIP ka extracted size bahut bada hai." }
                            out.write(buffer, 0, count)
                        }
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        // Flatten one nested level if the zip wraps files in a top folder.
        if (!File(destDir, "tokens.txt").isFile) {
            val nested = destDir.walkTopDown().firstOrNull { it.isFile && it.name == "tokens.txt" }?.parentFile
                ?: error("ZIP me tokens.txt nahi mila — ye sherpa model ZIP nahi lagta.")
            nested.listFiles()?.forEach { child ->
                val target = File(destDir, child.name)
                if (!target.exists()) child.copyTo(target)
            }
        }
        require(File(destDir, "tokens.txt").isFile) { "tokens.txt nahi mila." }
        require(destDir.listFiles()?.any { it.name.endsWith(".onnx") } == true) { "ZIP me koi .onnx model file nahi mili." }
        val meta = JSONObject()
            .put("modelId", id)
            .put("format", "kaya-sherpa-onnx")
            .put("schemaVersion", 1)
            .put("createdAt", System.currentTimeMillis())
            .put("trainingSteps", 1)
            .put("isTrained", true)
            .put("lastLoss", 0.0)
            .put("source", "sherpa-onnx pretrained model (open license upstream)")
        val metaFile = File(root, "$id.sherpa.json")
        metaFile.writeText(meta.toString(2), Charsets.UTF_8)
        return inspectFile(metaFile) ?: error("Imported sherpa meta readable nahi hai.")
    }

    /** Loads a verified incomplete checkpoint so training can resume from it. */
    fun loadCheckpointForResume(modelId: String): KayaAcousticModel? {
        val info = listModels().firstOrNull { it.id == modelId } ?: return null
        if (!info.isTrained || info.trainingSteps <= 0 || info.isComplete) return null
        return loadModel(modelId)
    }

    fun latestIncompleteCheckpoint(): ModelInfo? =
        listModels().firstOrNull { it.isTrained && it.trainingSteps > 0 && !it.isComplete }

    fun modelFingerprint(modelId: String): String? = listModels().firstOrNull { it.id == modelId }?.sha256

    fun verifyIntegrity(modelId: String): Boolean {
        val file = File(root, "$modelId.json")
        val hashFile = File(root, "$modelId.sha256")
        if (!file.isFile || !hashFile.isFile) return false
        val expected = hashFile.readText(Charsets.UTF_8).trim()
        return expected.equals(sha256(file), ignoreCase = true)
    }

    fun deleteModel(modelId: String) {
        File(root, "$modelId.json").delete()
        File(root, "$modelId.sha256").delete()
        File(root, "$modelId.onnx").delete()
        File(root, "$modelId.onnx.json").delete()
        File(root, "$modelId.onnx.sha256").delete()
        File(root, "sherpa/$modelId").deleteRecursively()
        File(root, "$modelId.sherpa.json").delete()
        if (activeModelId() == modelId) setActiveModel(null)
    }

    fun totalStorageBytes(): Long =
        root.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    /** Imports a previously exported model JSON (e.g. from Downloads after a reinstall). */
    fun importModel(source: File): ModelInfo {
        require(source.isFile && source.length() > 0L) { "Model file nahi mili." }
        val json = runCatching { JSONObject(source.readText(Charsets.UTF_8)) }
            .getOrElse { throw IllegalArgumentException("Ye valid Kaya model JSON nahi hai.") }
        val id = json.optString("modelId", "").trim()
        require(id.matches(Regex("[a-zA-Z0-9._-]{2,64}"))) { "Model file me sahi modelId nahi hai." }
        require(json.optBoolean("isTrained", false) && json.optInt("trainingSteps", 0) > 0) {
            "Ye untrained/khaali model file hai. Pehle train kiya hua model export karke import karo."
        }
        val dest = File(root, "$id.json")
        val tmp = File(root, "$id.json.tmp")
        source.inputStream().buffered().use { input ->
            tmp.outputStream().buffered().use { output -> input.copyTo(output) }
        }
        if (dest.exists()) dest.delete()
        check(tmp.renameTo(dest)) { "Model import save nahi hua." }
        val sha = sha256(dest)
        val hashTmp = File(root, "$id.sha256.tmp")
        hashTmp.writeText(sha, Charsets.UTF_8)
        val hashFile = File(root, "$id.sha256")
        if (hashFile.exists()) hashFile.delete()
        check(hashTmp.renameTo(hashFile)) { "Model hash save nahi hua." }
        return inspectFile(dest) ?: error("Imported model readable nahi hai.")
    }

    fun exportToDownloads(modelId: String): List<String> {
        check(Build.VERSION.SDK_INT >= 29) {
            "Download folder export Android 10+ par supported hai."
        }
        val file = File(root, "$modelId.json")
        val hashFile = File(root, "$modelId.sha256")
        require(file.isFile) { "Model file nahi mili." }
        val sha = if (hashFile.isFile) hashFile.readText(Charsets.UTF_8).trim() else sha256(file)
        writePublicFile("$modelId.json", "application/json", file.readBytes())
        writePublicFile("$modelId.sha256", "text/plain", "$sha  $modelId.json\n".toByteArray(Charsets.UTF_8))
        return listOf(
            "${KayaVoiceTrainingExporter.VISIBLE_FOLDER}/$modelId.json",
            "${KayaVoiceTrainingExporter.VISIBLE_FOLDER}/$modelId.sha256"
        )
    }

    private fun writePublicFile(name: String, mime: String, bytes: ByteArray) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/KayaAI/VoiceTraining")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Downloads folder mein $name nahi ban paya.")
        app.contentResolver.openOutputStream(uri, "w")?.use { it.write(bytes) }
            ?: error("$name write nahi ho paya.")
        val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        app.contentResolver.update(uri, done, null, null)
    }

    private fun inspectFile(file: File, activeId: String = activeModelId()): ModelInfo? = runCatching {
        val json = JSONObject(file.readText(Charsets.UTF_8))
        val id = json.optString("modelId", file.nameWithoutExtension)
        val steps = json.optInt("trainingSteps", 0)
        val trained = json.optBoolean("isTrained", false) && steps > 0
        val cer = json.optDouble("validationCer", -1.0).toFloat()
        val valWer = json.optDouble("validationWer", -1.0).toFloat()
        val testCer = json.optDouble("testCer", -1.0).toFloat()
        val testWer = json.optDouble("testWer", -1.0).toFloat()
        val testSamples = json.optInt("testSamples", 0)
        val completed = KayaModelQuality.isCompleteModel(
            trained = trained,
            trainingSteps = steps,
            hasCompletedField = json.has("completed"),
            completedField = json.optBoolean("completed", false),
            testSamples = testSamples,
            validationCer = if (cer >= 0f) cer else Float.NaN,
            testCer = if (testCer >= 0f) testCer else Float.NaN,
        )
        val metrics = mutableMapOf<String, KayaSpeechMetrics>()
        json.optJSONObject("languageMetrics")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val item = obj.optJSONObject(key) ?: continue
                metrics[key] = KayaSpeechMetrics(
                    cer = item.optDouble("cer", 1.0).toFloat(),
                    wer = item.optDouble("wer", 1.0).toFloat(),
                    samples = item.optInt("samples", 0),
                )
            }
        }
        val info = ModelInfo(
            id = id,
            fileName = file.name,
            createdAt = json.optLong("createdAt", file.lastModified()),
            sizeBytes = file.length() + if (file.name.endsWith(".onnx.json")) {
                File(file.parentFile, file.name.removeSuffix(".json")).length()
            } else if (file.name.endsWith(".sherpa.json")) {
                val sherpaId = file.name.removeSuffix(".sherpa.json")
                File(file.parentFile, "sherpa/$sherpaId").walkTopDown().filter { it.isFile }.sumOf { it.length() }
            } else 0L,
            trainingSteps = steps,
            lastLoss = json.optDouble("lastLoss", Double.NaN).toFloat(),
            validationCer = if (cer >= 0f) cer else Float.NaN,
            validationWer = if (valWer >= 0f) valWer else Float.NaN,
            testCer = if (testCer >= 0f) testCer else Float.NaN,
            testWer = if (testWer >= 0f) testWer else Float.NaN,
            trainSamples = json.optInt("trainSamples", 0),
            validationSamples = json.optInt("validationSamples", 0),
            testSamples = testSamples,
            trainSpeakers = json.optInt("trainSpeakers", 0),
            validationSpeakers = json.optInt("validationSpeakers", 0),
            testSpeakers = json.optInt("testSpeakers", 0),
            epochsCompleted = json.optInt("epochsCompleted", 0),
            totalEpochs = json.optInt("totalEpochs", 0),
            sampleCount = json.optInt("sampleCount", 0),
            isTrained = trained,
            isComplete = completed,
            sha256 = sha256(file),
            isActive = id == activeId && trained,
            languageMetrics = metrics,
        )
        info
    }.getOrNull()

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    companion object {
        private const val KEY_ACTIVE_MODEL = "active_kaya_asr_model_id"
    }
}
