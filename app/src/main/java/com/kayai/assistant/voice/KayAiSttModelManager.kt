package com.kayai.assistant.voice

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Downloads public, Apache/MIT/CC-BY attributed sherpa-onnx-compatible ASR exports
 * into app-private storage. Model files are data, never executable app code.
 */
enum class KayAiSttModel(
    val id: String,
    val title: String,
    val estimatedSizeLabel: String,
    val estimatedTotalBytes: Long,
    val files: List<ModelFile>,
    val family: Family,
) {
    HINGLISH_SWIFT(
        id = "hi-hinglish-swift",
        title = "Hinglish Swift",
        estimatedSizeLabel = "~150 MB",
        estimatedTotalBytes = 150L * 1024L * 1024L,
        family = Family.WHISPER,
        files = listOf(
            ModelFile("encoder.int8.onnx", "hi-hinglish-swift/encoder.int8.onnx", 1_000_000L),
            ModelFile("decoder.int8.onnx", "hi-hinglish-swift/decoder.int8.onnx", 1_000_000L),
            ModelFile("tokens.txt", "hi-hinglish-swift/tokens.txt", 16_384L),
        ),
    ),
    HINGLISH_APEX(
        id = "hi-hinglish-apex",
        title = "Hinglish Pro (Apex)",
        estimatedSizeLabel = "~1.7 GB • high accuracy",
        estimatedTotalBytes = 1_776_000_000L,
        family = Family.WHISPER,
        files = listOf(
            ModelFile("encoder.int8.onnx", "hi-hinglish-apex/encoder.int8.onnx", 700_000_000L),
            ModelFile("decoder.int8.onnx", "hi-hinglish-apex/decoder.int8.onnx", 900_000_000L),
            ModelFile("tokens.txt", "hi-hinglish-apex/tokens.txt", 700_000L),
        ),
    ),
    HINDI(
        id = "hindi-indicconformer",
        title = "Hindi (IndicConformer)",
        estimatedSizeLabel = "~190 MB",
        estimatedTotalBytes = 190L * 1024L * 1024L,
        family = Family.NEMO_CTC,
        files = listOf(
            ModelFile("model.int8.onnx", "hi/model.int8.onnx", 1_000_000L),
            ModelFile("tokens.txt", "tokens.txt", 16_384L),
        ),
    ),
    ENGLISH(
        id = "english-fastconformer",
        title = "English (FastConformer)",
        estimatedSizeLabel = "~170 MB",
        estimatedTotalBytes = 170L * 1024L * 1024L,
        family = Family.NEMO_CTC,
        files = listOf(
            ModelFile("model.int8.onnx", "en/model.int8.onnx", 1_000_000L),
            ModelFile("tokens.txt", "en/tokens.txt", 16_384L),
        ),
    );

    enum class Family { WHISPER, NEMO_CTC }
    data class ModelFile(val localName: String, val remotePath: String, val minimumBytes: Long)

    companion object {
        const val REPOSITORY = "parismitaglobalsolutions/indicconformer-sherpa-onnx"
        private const val BASE_URL = "https://huggingface.co/$REPOSITORY/resolve/main/"
    }

    fun remoteUrl(file: ModelFile): String = BASE_URL + file.remotePath
}

class KayAiSttModelManager(context: Context) {
    private val root = File(context.applicationContext.filesDir, "kayai_stt_models")

    fun modelDirectory(model: KayAiSttModel): File = File(root, model.id)

    // Cheap on purpose: the UI calls this while drawing. Hashing is done once, during download.
    fun isInstalled(model: KayAiSttModel): Boolean {
        val dir = modelDirectory(model)
        return model.files.all { spec ->
            val file = File(dir, spec.localName)
            file.isFile && file.length() >= spec.minimumBytes && File(dir, spec.localName + ".sha256").isFile
        }
    }

    /**
     * Downloads each file to a temporary sibling and atomically renames it only after
     * a successful HTTP transfer and minimum-size validation.
     */
    @Synchronized
    fun download(
        model: KayAiSttModel,
        onProgress: (completedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ) {
        check(!isInstalled(model)) { "This STT model is already installed." }
        val directory = modelDirectory(model)
        check(directory.exists() || directory.mkdirs()) { "Could not create private STT model folder." }
        val expected = model.files.associate { it.localName to -1L }.toMutableMap()
        var completedBefore = 0L

        for (file in model.files) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("STT model download cancelled.")
            val target = File(directory, file.localName)
            val digestFile = File(directory, file.localName + ".sha256")
            val existingIsVerified = target.isFile && target.length() >= file.minimumBytes &&
                digestFile.isFile && runCatching {
                    digestFile.readText(Charsets.US_ASCII).trim()
                        .equals(KayAiSttFileIntegrity.sha256(target), ignoreCase = true)
                }.getOrDefault(false)
            if (existingIsVerified) {
                completedBefore += target.length()
                onProgress(completedBefore, maxOf(model.estimatedTotalBytes, completedBefore))
                continue
            }
            val temporary = File(directory, file.localName + ".part")
            temporary.delete()
            val connection = (URL(model.remoteUrl(file)).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 20_000
                readTimeout = 45_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "KayAI-Android-STT/1.0")
            }
            try {
                connection.connect()
                check(connection.responseCode in 200..299) {
                    "Model download failed (HTTP ${connection.responseCode})."
                }
                val contentLength = connection.contentLengthLong
                check(contentLength <= MAX_FILE_BYTES) {
                    "Model file exceeds the 512 MB safety limit."
                }
                if (contentLength > 0) expected[file.localName] = contentLength
                val totalBytes = maxOf(model.estimatedTotalBytes, expected.values.filter { it > 0 }.sum())
                var lastReportedBytes = 0L
                BufferedInputStream(connection.inputStream).use { input ->
                    FileOutputStream(temporary).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var downloaded = 0L
                        while (true) {
                            if (Thread.currentThread().isInterrupted) throw InterruptedException("STT model download cancelled.")
                            val count = input.read(buffer)
                            if (count < 0) break
                            downloaded += count
                            check(downloaded <= MAX_FILE_BYTES) { "Model file exceeded the 512 MB safety limit." }
                            output.write(buffer, 0, count)
                            if (downloaded - lastReportedBytes >= PROGRESS_INTERVAL_BYTES) {
                                lastReportedBytes = downloaded
                                onProgress(completedBefore + downloaded, totalBytes)
                            }
                        }
                        output.fd.sync()
                    }
                }
                check(temporary.length() >= file.minimumBytes) {
                    "Downloaded model file is incomplete: ${file.localName}."
                }
                if (contentLength > 0) {
                    check(temporary.length() == contentLength) {
                        "Downloaded model file size does not match the server response: ${file.localName}."
                    }
                }
                val digest = KayAiSttFileIntegrity.sha256(temporary)
                check(digest.matches(Regex("[0-9a-f]{64}"))) { "Could not calculate model file digest." }
                if (target.exists()) check(target.delete()) { "Could not replace invalid model file: ${file.localName}." }
                check(temporary.renameTo(target)) { "Could not finalize model file: ${file.localName}." }
                val digestPart = File(directory, file.localName + ".sha256.part")
                digestPart.writeText(digest, Charsets.US_ASCII)
                check(digestPart.renameTo(digestFile)) { "Could not save model integrity record: ${file.localName}." }
                completedBefore += target.length()
            } catch (t: Throwable) {
                temporary.delete()
                throw t
            } finally {
                connection.disconnect()
            }
        }
        check(isInstalled(model)) { "Model files did not pass final integrity checks." }
    }

    fun delete(model: KayAiSttModel) {
        val directory = modelDirectory(model)
        if (directory.exists()) check(directory.deleteRecursively()) { "Could not remove STT model files." }
    }

    companion object {
        private const val MAX_FILE_BYTES = 1_100L * 1024L * 1024L
        private const val PROGRESS_INTERVAL_BYTES = 1024L * 1024L
    }
}


/**
 * Local SHA-256 integrity checks for downloaded model files.
 * This detects later corruption; it does not authenticate an upstream publisher.
 */
internal object KayAiSttFileIntegrity {
    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
