package com.kayai.assistant.voice

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.ensureActive

/**
 * On-demand installer for KAYROOT/KayaSTT.
 *
 * Resolves main once, pins that immutable commit for the complete install, then verifies
 * every artifact against the Hub tree's LFS SHA-256 or Git blob SHA-1 before atomic rename.
 * Model weights remain in app-private filesDir and are never packaged in the APK.
 */
object KayaSttHuggingFaceDownloader {
    private const val REPO = "KAYROOT/KayaSTT"
    private const val API = "https://huggingface.co/api/models/$REPO"
    private val REQUIRED = listOf(
        "cached_decode.onnx",
        "encode.onnx",
        "preprocess.onnx",
        "tokens.txt",
        "uncached_decode.onnx",
    )

    data class Progress(val file: String, val completedFiles: Int, val totalFiles: Int, val received: Long, val total: Long)

    private fun root(context: Context) = File(context.applicationContext.filesDir, "kaya_stt/kayastt")

    fun installedDirectory(context: Context): File? {
        val dir = File(root(context), "current")
        return dir.takeIf { REQUIRED.all { name -> File(dir, name).isFile && File(dir, name).length() > 0L } }
    }

    fun isInstalled(context: Context): Boolean = installedDirectory(context) != null

    suspend fun download(context: Context, onProgress: (Progress) -> Unit = {}): File =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val appRoot = root(context).apply { mkdirs() }
            val modelInfo = getJson("$API")
            val revision = modelInfo.optString("sha").trim()
            require(revision.matches(Regex("[0-9a-fA-F]{40}"))) {
                "Hugging Face ne immutable model revision nahi diya."
            }
            val tree = getJsonArray("$API/tree/$revision?recursive=true&expand=true")
            val records = mutableMapOf<String, JSONObject>()
            for (i in 0 until tree.length()) {
                val item = tree.optJSONObject(i) ?: continue
                val path = item.optString("path")
                if (path in REQUIRED) records[path] = item
            }
            require(records.keys.containsAll(REQUIRED)) {
                "KayaSTT repository me required model files ka complete set nahi mila."
            }

            val staging = File(appRoot, "install-$revision.tmp")
            if (staging.exists()) staging.deleteRecursively()
            staging.mkdirs()
            var receivedTotal = 0L
            try {
                REQUIRED.forEachIndexed { index, name ->
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val record = records.getValue(name)
                    val expectedSize = record.optLong("size", -1L)
                    require(expectedSize > 0L && expectedSize <= 100L * 1024L * 1024L) {
                        "KayaSTT file size invalid hai: $name"
                    }
                    val lfs = record.optJSONObject("lfs")
                    val lfsSha = lfs?.optString("oid").orEmpty().removePrefix("sha256:")
                    val gitOid = record.optString("oid").trim()
                    require(lfsSha.matches(Regex("[0-9a-fA-F]{64}")) || gitOid.matches(Regex("[0-9a-fA-F]{40}"))) {
                        "Hugging Face ne $name ka verifiable checksum nahi diya."
                    }
                    val targetTmp = File(staging, "$name.part")
                    val target = File(staging, name)
                    val connection = (URL("https://huggingface.co/$REPO/resolve/$revision/$name").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 20_000
                        readTimeout = 60_000
                        instanceFollowRedirects = true
                        requestMethod = "GET"
                    }
                    try {
                        connection.connect()
                        require(connection.responseCode in 200..299) { "Download failed ($name): HTTP ${connection.responseCode}" }
                        val digest256 = MessageDigest.getInstance("SHA-256")
                        val digest1 = MessageDigest.getInstance("SHA-1")
                        var count = 0L
                        connection.inputStream.buffered().use { input ->
                            targetTmp.outputStream().buffered().use { output ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    count += n
                                    require(count <= expectedSize) { "Downloaded file size exceeded: $name" }
                                    digest256.update(buffer, 0, n)
                                    digest1.update(buffer, 0, n)
                                    output.write(buffer, 0, n)
                                    onProgress(Progress(name, index, REQUIRED.size, count, expectedSize))
                                }
                            }
                        }
                        require(count == expectedSize) { "File size mismatch: $name" }
                        val actual256 = digest256.digest().joinToString("") { "%02x".format(it) }
                        digest1.digest() // Consume the streaming digest; Git blob verification below includes its object header.
                        if (lfsSha.matches(Regex("[0-9a-fA-F]{64}"))) {
                            require(actual256.equals(lfsSha, true)) { "SHA-256 mismatch: $name" }
                        } else {
                            // Git blob object hash is SHA1("blob <size>\\0" + bytes).
                            val bytes = targetTmp.readBytes()
                            val blobDigest = MessageDigest.getInstance("SHA-1")
                            blobDigest.update("blob $count".toByteArray(Charsets.UTF_8))
                            blobDigest.update(0.toByte())
                            blobDigest.update(bytes)
                            val blobOid = blobDigest.digest().joinToString("") { "%02x".format(it) }
                            require(blobOid.equals(gitOid, true)) {
                                "Git object checksum mismatch: $name"
                            }
                        }
                        check(targetTmp.renameTo(target)) { "Atomic model file install failed: $name" }
                        receivedTotal += count
                    } finally {
                        connection.disconnect()
                        targetTmp.delete()
                    }
                }
                val marker = File(staging, "revision.txt")
                marker.writeText(revision, Charsets.UTF_8)
                val current = File(appRoot, "current")
                val backup = File(appRoot, "previous")
                if (backup.exists()) backup.deleteRecursively()
                if (current.exists()) check(current.renameTo(backup)) { "Existing KayaSTT model could not be backed up." }
                if (!staging.renameTo(current)) {
                    if (backup.exists()) backup.renameTo(current)
                    error("KayaSTT install could not be activated.")
                }
                backup.deleteRecursively()
                current
            } catch (failure: Throwable) {
                staging.deleteRecursively()
                throw failure
            }
        }

    private fun getJson(url: String): JSONObject = JSONObject(URL(url).openStream().bufferedReader().use { it.readText() })
    private fun getJsonArray(url: String): JSONArray = JSONArray(URL(url).openStream().bufferedReader().use { it.readText() })
}
