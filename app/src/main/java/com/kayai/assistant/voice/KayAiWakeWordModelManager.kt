package com.kayai.assistant.voice

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Downloads the compact English Sherpa-ONNX KWS model into app-private storage.
 *
 * The mirrored files are byte-identical to the upstream sherpa-onnx release and
 * are checked against published SHA-256 digests before being promoted from .part.
 * This class deliberately does not enable wake listening: the phrase tokenizer
 * and "HEY KAYA" keyword sequence must be validated before a spotter is created.
 */
class KayAiWakeWordModelManager(context: Context) {
    data class ModelFile(
        val name: String,
        val sha256: String,
        val minimumBytes: Long,
    )

    companion object {
        const val MODEL_ID = "sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01"
        private const val BASE_URL =
            "https://huggingface.co/ipsilondev/sherpa-onnx-kws-zipformer/resolve/main/en/"

        val FILES = listOf(
            ModelFile(
                "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
                "1e721676515bcd42a186979733981213c66c80db680e1cc582dfedf3be76e678",
                4_000_000L,
            ),
            ModelFile(
                "decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
                "e40ff43297abe815e8898494c17e71bba2152d9d40fa3eb803f75d0f7533329a",
                250_000L,
            ),
            ModelFile(
                "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
                "eae9da0c7e1e6c6a3f4cc42d167899c388f6c6701b94cb96320e4f55df79624c",
                150_000L,
            ),
            ModelFile(
                "tokens.txt",
                "fd2ded4050a55d2b1578870ba8697d02371980217806b7558bd0a5cc60f3ba53",
                4_000L,
            ),
            ModelFile(
                "bpe.vocab",
                "803718d32d9858e47a5f764ae58c538ea370ecb5db3d58e98a8cda0b31bf4111",
                10_000L,
            ),
        )
    }

    private val root = File(context.applicationContext.filesDir, "kayai_wake_models")
    val modelDirectory: File get() = File(root, MODEL_ID)

    @Synchronized
    fun isInstalled(): Boolean {
        return FILES.all { spec ->
            val file = File(modelDirectory, spec.name)
            file.isFile && file.length() >= spec.minimumBytes &&
                runCatching { sha256(file).equals(spec.sha256, ignoreCase = true) }.getOrDefault(false)
        }
    }

    /**
     * Downloads files one at a time. Each file is hash-verified before atomic rename.
     * Callback values represent aggregate downloaded bytes and the fixed expected total.
     */
    @Synchronized
    fun download(onProgress: (completedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }) {
        check(!isInstalled()) { "Wake-word model is already installed and verified." }
        check(modelDirectory.exists() || modelDirectory.mkdirs()) {
            "Could not create private wake-word model directory."
        }
        val totalBytes = FILES.sumOf { it.minimumBytes }
        var completed = 0L

        for (spec in FILES) {
            if (Thread.currentThread().isInterrupted) {
                throw InterruptedException("Wake-word model download cancelled.")
            }
            val target = File(modelDirectory, spec.name)
            if (target.isFile && target.length() >= spec.minimumBytes &&
                runCatching { sha256(target).equals(spec.sha256, true) }.getOrDefault(false)
            ) {
                completed += target.length()
                onProgress(completed, totalBytes)
                continue
            }

            val part = File(modelDirectory, spec.name + ".part")
            part.delete()
            val connection = (URL(BASE_URL + spec.name).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "KayaAi-Android/1.0")
            }
            try {
                connection.connect()
                check(connection.responseCode in 200..299) {
                    "Wake-word model download failed for ${spec.name} (HTTP ${connection.responseCode})."
                }
                BufferedInputStream(connection.inputStream).use { input ->
                    FileOutputStream(part).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var fileBytes = 0L
                        var lastReported = 0L
                        while (true) {
                            if (Thread.currentThread().isInterrupted) {
                                throw InterruptedException("Wake-word model download cancelled.")
                            }
                            val count = input.read(buffer)
                            if (count < 0) break
                            fileBytes += count
                            check(fileBytes <= MAX_FILE_BYTES) {
                                "Wake-word model file exceeded the safety limit."
                            }
                            output.write(buffer, 0, count)
                            if (fileBytes - lastReported >= PROGRESS_INTERVAL) {
                                lastReported = fileBytes
                                onProgress(completed + fileBytes, totalBytes)
                            }
                        }
                        output.fd.sync()
                    }
                }
                check(part.length() >= spec.minimumBytes) {
                    "Downloaded wake-word model file is incomplete: ${spec.name}."
                }
                check(sha256(part).equals(spec.sha256, ignoreCase = true)) {
                    "SHA-256 verification failed for ${spec.name}; file was rejected."
                }
                check(part.renameTo(target)) {
                    "Could not finalize wake-word model file: ${spec.name}."
                }
                completed += target.length()
                onProgress(completed, totalBytes)
            } catch (t: Throwable) {
                part.delete()
                throw t
            } finally {
                connection.disconnect()
            }
        }
        check(isInstalled()) { "Wake-word model failed final integrity verification." }
    }

    @Synchronized
    fun delete() {
        if (modelDirectory.exists()) {
            check(modelDirectory.deleteRecursively()) { "Could not delete wake-word model files." }
        }
    }

    private fun sha256(file: File): String {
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

    private companion object Limits {
        const val MAX_FILE_BYTES = 32L * 1024L * 1024L
        const val PROGRESS_INTERVAL = 256L * 1024L
    }
}
