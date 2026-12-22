package com.kayai.assistant.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** KayAI's in-app neural voice (open-source Piper Hindi models). Works offline after one download. */
object KayAiNeuralVoice {
    const val FEMALE = "priyamvada"
    const val MALE = "pratham"
    private const val PREFS = "kayai_neural_voice"
    private var loaded: Pair<String, OfflineTts>? = null

    fun selected(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("voice", FEMALE) ?: FEMALE

    fun select(context: Context, voice: String) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("voice", voice).apply()

    private fun name(voice: String) = "vits-piper-hi_IN-$voice-medium"
    private fun dir(context: Context, voice: String) = File(context.filesDir, "kayai_tts/" + name(voice))
    fun isInstalled(context: Context, voice: String = selected(context)) = File(dir(context, voice), ".ready").isFile

    /** Blocking: call off the main thread. */
    @Synchronized
    fun download(context: Context, voice: String, onProgress: (Long) -> Unit) {
        if (isInstalled(context, voice)) return
        val root = File(context.filesDir, "kayai_tts").apply { mkdirs() }
        val temp = File(root, "tmp").apply { deleteRecursively(); mkdirs() }
        val connection = URL("https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/" + name(voice) + ".tar.bz2")
            .openConnection() as HttpURLConnection
        connection.connectTimeout = 20_000
        connection.readTimeout = 45_000
        try {
            check(connection.responseCode == 200) { "Voice download failed (HTTP ${connection.responseCode})" }
            TarArchiveInputStream(BZip2CompressorInputStream(connection.inputStream.buffered())).use { tar ->
                var total = 0L
                var reported = 0L
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val entry = tar.nextEntry ?: break
                    val out = File(temp, entry.name)
                    check(out.canonicalPath.startsWith(temp.canonicalPath + File.separator)) { "Unsafe archive entry" }
                    if (entry.isDirectory) { out.mkdirs(); continue }
                    if (!entry.isFile) continue
                    out.parentFile?.mkdirs()
                    out.outputStream().use { stream ->
                        while (true) {
                            val count = tar.read(buffer)
                            if (count < 0) break
                            stream.write(buffer, 0, count)
                            total += count
                            check(total < 400_000_000L) { "Voice archive too large" }
                            if (total - reported > 1_000_000) { reported = total; onProgress(total) }
                        }
                    }
                }
            }
            val unpacked = File(temp, name(voice))
            check(File(unpacked, "tokens.txt").isFile && File(unpacked, "espeak-ng-data").isDirectory) { "Voice files incomplete" }
            val target = dir(context, voice)
            target.deleteRecursively()
            check(unpacked.renameTo(target)) { "Could not install voice" }
            File(target, ".ready").createNewFile()
        } finally {
            connection.disconnect()
            temp.deleteRecursively()
        }
    }

    /** Blocking. The loaded model is kept in memory so later replies start fast. */
    @Synchronized
    fun engine(context: Context): OfflineTts {
        val voice = selected(context)
        loaded?.let { if (it.first == voice) return it.second }
        loaded?.second?.release()
        loaded = null
        val folder = dir(context, voice)
        val tts = OfflineTts(config = OfflineTtsConfig(model = OfflineTtsModelConfig(
            vits = OfflineTtsVitsModelConfig(
                model = File(folder, "hi_IN-$voice-medium.onnx").absolutePath,
                tokens = File(folder, "tokens.txt").absolutePath,
                dataDir = File(folder, "espeak-ng-data").absolutePath,
            ),
            numThreads = 4,
            provider = "cpu",
        )))
        loaded = voice to tts
        return tts
    }
}
