package com.kayai.assistant.guardian

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import kotlin.text.Charsets

/**
 * Voice Guardian model metadata.
 *
 * The four files are mirrored on Hugging Face at KAYROOT/kayavoice and are
 * pinned here by exact byte size and SHA-256. Hashes are of the Hugging Face
 * files themselves (ecapa6s.tflite / cohort.bin there differ from Maya's
 * older bundled manifest copy).
 */
enum class GuardianModel(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val modelFile: String,
    val cohortFile: String,
    val modelUrl: String,
    val cohortUrl: String,
    val modelSha256: String,
    val cohortSha256: String,
    val modelBytes: Long,
    val cohortBytes: Long,
    val logisticA: Float,
    val logisticB: Float,
    val windowSec: Int
) {
    POWERFUL(
        id = "rdn2b6s",
        displayName = "Powerful",
        subtitle = "ReDimNet2-B6 • 3s window • ~27 MB + cohort",
        modelFile = "rdn2b6s.tflite",
        cohortFile = "cohort_rdn2b6s.bin",
        modelUrl = "https://huggingface.co/KAYROOT/kayavoice/resolve/main/rdn2b6s.tflite",
        cohortUrl = "https://huggingface.co/KAYROOT/kayavoice/resolve/main/cohort_rdn2b6s.bin",
        modelSha256 = "2c4d63404fc2db013140c825213bbde66ea3024c4bc491c5ca69526cd3c3b8e3",
        cohortSha256 = "788204cd8563372d2862b83c86088a96efaee2d6a264f5e3627af6e717fcb21d",
        modelBytes = 27_050_368L,
        cohortBytes = 153_616L,
        logisticA = 3.6055f,
        logisticB = 2.785f,
        windowSec = 3
    ),
    MEDIUM(
        id = "ecapa6s",
        displayName = "Medium",
        subtitle = "ECAPA-TDNN • 6s window • ~44 MB + cohort",
        modelFile = "ecapa6s.tflite",
        cohortFile = "cohort.bin",
        modelUrl = "https://huggingface.co/KAYROOT/kayavoice/resolve/main/ecapa6s.tflite",
        cohortUrl = "https://huggingface.co/KAYROOT/kayavoice/resolve/main/cohort.bin",
        modelSha256 = "1aecfbac1569f83d9f6ea889912667b9d3f40ecd2557ede1b90d26da2bf30d8a",
        cohortSha256 = "19abccae38e6fe6a98d9aa83e40b8e40a4606ae1c3aa0768fc22f30b574dace7",
        modelBytes = 43_932_668L,
        cohortBytes = 153_616L,
        logisticA = 4.1612f,
        logisticB = 3.6431f,
        windowSec = 6
    )
}

/** Downloads, verifies and stores Guardian model + cohort files. */
class GuardianModelStore(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.filesDir, "guardian_models")

    fun modelDir(model: GuardianModel): File = File(root, model.id)
    fun modelPath(model: GuardianModel): File = File(modelDir(model), "model.tflite")
    fun cohortPath(model: GuardianModel): File = File(modelDir(model), "cohort.bin")
    private fun marker(model: GuardianModel) = File(modelDir(model), ".ok")

    private fun expectedMarker(model: GuardianModel): String =
        "${model.id}:${model.modelSha256}:${model.cohortSha256}"

    fun isInstalled(model: GuardianModel): Boolean {
        val modelFile = modelPath(model)
        val cohortFile = cohortPath(model)
        val marker = marker(model)
        if (!modelFile.isFile || !cohortFile.isFile || !marker.isFile) return false
        if (modelFile.length() != model.modelBytes || cohortFile.length() != model.cohortBytes) return false
        return runCatching { marker.readText().trim() == expectedMarker(model) }.getOrDefault(false)
    }

    fun installedSizeBytes(model: GuardianModel): Long {
        if (!isInstalled(model)) return 0L
        return modelPath(model).length() + cohortPath(model).length()
    }

    fun delete(model: GuardianModel) {
        modelDir(model).deleteRecursively()
    }

    /**
     * Blocking download intended for Dispatchers.IO. Writes .part files, checks
     * byte size and SHA-256, then atomically moves verified files into place.
     * [onProgress] is called on the calling (IO) thread with 0f..1f.
     */
    fun download(model: GuardianModel, onProgress: (Float) -> Unit = {}) {
        val dir = modelDir(model)
        if (!dir.exists() && !dir.mkdirs()) error("Model folder create nahi ho paya.")
        marker(model).delete()
        val total = (model.modelBytes + model.cohortBytes).toDouble()
        val modelPart = File(dir, "model.tflite.part")
        val cohortPart = File(dir, "cohort.bin.part")
        try {
            var base = 0L
            downloadVerified(model.modelUrl, modelPart, model.modelFile, model.modelBytes, model.modelSha256) { written ->
                onProgress(((base + written) / total).toFloat().coerceIn(0f, 1f))
            }
            base = model.modelBytes
            downloadVerified(model.cohortUrl, cohortPart, model.cohortFile, model.cohortBytes, model.cohortSha256) { written ->
                onProgress(((base + written) / total).toFloat().coerceIn(0f, 1f))
            }
            val finalModel = modelPath(model)
            val finalCohort = cohortPath(model)
            finalModel.delete()
            if (!modelPart.renameTo(finalModel)) error("model.tflite install nahi ho paya.")
            finalCohort.delete()
            if (!cohortPart.renameTo(finalCohort)) {
                finalModel.delete()
                error("cohort.bin install nahi ho paya.")
            }
            marker(model).writeText(expectedMarker(model))
            onProgress(1f)
        } catch (t: Throwable) {
            runCatching { modelPart.delete() }
            runCatching { cohortPart.delete() }
            marker(model).delete()
            throw t
        }
    }

    private fun downloadVerified(
        url: String,
        part: File,
        remoteName: String,
        expectedBytes: Long,
        expectedSha256: String,
        onProgress: (Long) -> Unit
    ) {
        runCatching { part.delete() }
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 30_000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "KayaAI-Android/1.0")
            setRequestProperty("Accept", "*/*")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) error("$remoteName download failed (HTTP $code)")
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            connection.inputStream.use { input ->
                FileOutputStream(part).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        written += count
                        if (written > expectedBytes + 1_048_576L) error("$remoteName download is larger than expected.")
                        onProgress(written)
                    }
                }
            }
            if (written != expectedBytes) {
                error("$remoteName size mismatch: got $written, expected $expectedBytes")
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            if (!actual.equals(expectedSha256, ignoreCase = true)) {
                error("$remoteName SHA-256 mismatch — file corrupted ya badal chuki hai.")
            }
        } catch (t: Throwable) {
            runCatching { part.delete() }
            throw t
        } finally {
            connection.disconnect()
        }
    }
}

data class GuardianProfile(
    val id: String,
    val name: String,
    val role: String,
    val modelId: String,
    val createdAt: Long,
    val embeddings: List<FloatArray>
)

/** Local-only Voice Guardian profile store (audio embeddings, never raw audio). */
class GuardianProfileStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "guardian_profiles.json")

    @Synchronized
    fun list(modelId: String? = null): List<GuardianProfile> {
        val all = loadAll()
        return if (modelId == null) all else all.filter { it.modelId == modelId }
    }

    @Synchronized
    fun addSample(name: String, role: String, modelId: String, embedding: FloatArray): GuardianProfile {
        val cleanName = name.trim().take(60)
        require(cleanName.isNotEmpty()) { "Profile name khali nahi ho sakta." }
        require(embedding.isNotEmpty()) { "Embedding khali hai." }
        val copy = embedding.copyOf()
        l2Normalize(copy)
        val all = loadAll()
        val index = all.indexOfFirst {
            it.modelId == modelId && it.name.equals(cleanName, ignoreCase = true)
        }
        val updated: GuardianProfile
        if (index >= 0) {
            val old = all[index]
            val merged = (old.embeddings + copy).takeLast(MAX_EMBEDDINGS_PER_PROFILE)
            updated = old.copy(name = cleanName, role = role, embeddings = merged)
            all[index] = updated
        } else {
            updated = GuardianProfile(
                id = "vp_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}",
                name = cleanName,
                role = role,
                modelId = modelId,
                createdAt = System.currentTimeMillis(),
                embeddings = listOf(copy)
            )
            all.add(updated)
        }
        saveAll(all)
        return updated
    }

    @Synchronized
    fun delete(profileId: String) {
        val all = loadAll()
        if (all.removeAll { it.id == profileId }) saveAll(all)
    }

    @Synchronized
    fun clearModel(modelId: String) {
        val all = loadAll()
        if (all.removeAll { it.modelId == modelId }) saveAll(all)
    }

    private fun loadAll(): MutableList<GuardianProfile> {
        if (!file.isFile) return mutableListOf()
        return runCatching {
            val root = JSONObject(file.readText())
            val array = root.optJSONArray("profiles") ?: JSONArray()
            val result = mutableListOf<GuardianProfile>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val embeddings = mutableListOf<FloatArray>()
                val embArray = obj.optJSONArray("embeddings") ?: JSONArray()
                for (e in 0 until embArray.length()) {
                    val a = embArray.optJSONArray(e) ?: continue
                    if (a.length() == 0) continue
                    embeddings += FloatArray(a.length()) { j -> a.optDouble(j, 0.0).toFloat() }
                }
                if (embeddings.isEmpty()) continue
                result += GuardianProfile(
                    id = obj.optString("id", "vp_${obj.optLong("createdAt")}"),
                    name = obj.optString("name", "Unknown"),
                    role = obj.optString("role", "guest"),
                    modelId = obj.optString("model", GuardianModel.POWERFUL.id),
                    createdAt = obj.optLong("createdAt"),
                    embeddings = embeddings
                )
            }
            result.toMutableList()
        }.getOrElse { mutableListOf() }
    }

    private fun saveAll(profiles: List<GuardianProfile>) {
        val array = JSONArray()
        for (p in profiles) {
            val embeddings = JSONArray()
            for (e in p.embeddings) {
                val a = JSONArray()
                for (v in e) a.put(v.toDouble())
                embeddings.put(a)
            }
            array.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("role", p.role)
                    .put("model", p.modelId)
                    .put("createdAt", p.createdAt)
                    .put("embeddings", embeddings)
            )
        }
        val text = JSONObject().put("version", 1).put("profiles", array).toString()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        if (file.exists()) file.delete()
        if (!tmp.renameTo(file)) {
            file.writeText(text)
            tmp.delete()
        }
    }

    companion object {
        private const val MAX_EMBEDDINGS_PER_PROFILE = 10
    }
}
/** Preferences shared by Voice Guardian settings and the live voice pipeline. */
object GuardianAutoSettings {
    private const val PREFS = "voice_guardian_auto"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_MODEL = "model"

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun selectedModel(context: Context): GuardianModel {
        val id = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MODEL, GuardianModel.POWERFUL.id)
        return GuardianModel.values().firstOrNull { it.id == id } ?: GuardianModel.POWERFUL
    }

    fun setSelectedModel(context: Context, model: GuardianModel) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_MODEL, model.id).apply()
    }
}
