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
 * Never marks an untrained random checkpoint as trained.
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
        val sampleCount: Int,
        val isTrained: Boolean,
        val sha256: String,
        val isActive: Boolean
    )

    fun activeModelId(): String = prefs.getString(KEY_ACTIVE_MODEL, "").orEmpty()

    fun setActiveModel(id: String?) {
        val clean = id?.trim().orEmpty()
        if (clean.isEmpty()) {
            prefs.edit().remove(KEY_ACTIVE_MODEL).apply()
            return
        }
        val info = listModels().firstOrNull { it.id == clean }
            ?: error("Model $clean nahi mila.")
        require(info.isTrained && info.trainingSteps > 0) {
            "Untrained model ko live recognition ke liye activate nahi kar sakte."
        }
        prefs.edit().putString(KEY_ACTIVE_MODEL, clean).apply()
    }

    @Synchronized
    fun saveModel(modelId: String, model: KayaAcousticModel, sampleCount: Int): ModelInfo {
        require(modelId.matches(Regex("[a-zA-Z0-9._-]{2,64}"))) { "Invalid model ID." }
        val file = File(root, "$modelId.json")
        val now = System.currentTimeMillis()
        val payload = model.toJson(modelId, now, sampleCount).toString(2)
        val tmp = File(root, "$modelId.json.tmp")
        tmp.writeText(payload, Charsets.UTF_8)
        if (file.exists()) file.delete()
        check(tmp.renameTo(file)) { "Model save nahi ho paya." }
        val sha = sha256(file)
        File(root, "$modelId.sha256").writeText(sha, Charsets.UTF_8)
        return inspectFile(file) ?: error("Saved model readable nahi hai.")
    }

    fun listModels(): List<ModelInfo> {
        val active = activeModelId()
        return root.listFiles { f -> f.isFile && f.extension == "json" }
            ?.sortedByDescending { it.lastModified() }
            ?.mapNotNull { inspectFile(it, active) }
            .orEmpty()
    }

    fun loadModel(modelId: String): KayaAcousticModel? {
        val file = File(root, "$modelId.json")
        if (!file.isFile) return null
        if (!verifyIntegrity(modelId)) return null
        return runCatching {
            KayaAcousticModel.fromJson(JSONObject(file.readText(Charsets.UTF_8)))
        }.getOrNull()
    }

    fun loadActiveTrainedModel(): KayaAcousticModel? {
        val id = activeModelId().takeIf { it.isNotBlank() } ?: return null
        return loadModel(id)?.takeIf { it.isTrained && it.trainingSteps > 0 }
    }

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
        if (activeModelId() == modelId) setActiveModel(null)
    }

    fun totalStorageBytes(): Long =
        root.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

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
        ModelInfo(
            id = id,
            fileName = file.name,
            createdAt = json.optLong("createdAt", file.lastModified()),
            sizeBytes = file.length(),
            trainingSteps = steps,
            lastLoss = json.optDouble("lastLoss", Double.NaN).toFloat(),
            validationCer = if (cer >= 0f) cer else Float.NaN,
            sampleCount = json.optInt("sampleCount", 0),
            isTrained = trained,
            sha256 = sha256(file),
            isActive = id == activeId && trained
        )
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
