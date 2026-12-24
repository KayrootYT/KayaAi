package com.kayai.assistant.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/**
 * Cloud speech-to-text via Gemini audio input (user's own Gemini API key, internet required).
 * Alternative to Kaya's own offline CTC model when no trained local model is active —
 * explicitly selectable in the UI, never a silent fallback.
 */
object KayaCloudStt {
    const val DEFAULT_MODEL = "gemini-2.5-flash"
    val FALLBACK_MODELS = listOf(DEFAULT_MODEL, "gemini-2.0-flash", "gemini-2.5-flash-lite")
    const val PROMPT =
        "Transcribe this Hindi/Hinglish/English speech exactly as spoken. Return only the transcript text, no explanation, no translation."

    /** Builds a 16 kHz mono PCM16 WAV byte array (pure, testable). */
    fun buildWav(pcm: ShortArray, sampleRate: Int = 16_000): ByteArray {
        val audioBytes = pcm.size * 2
        val out = ByteArray(44 + audioBytes)
        fun putStr(offset: Int, s: String) {
            s.forEachIndexed { i, c -> out[offset + i] = c.code.toByte() }
        }
        fun putInt(offset: Int, value: Int) {
            out[offset] = (value and 0xff).toByte()
            out[offset + 1] = ((value shr 8) and 0xff).toByte()
            out[offset + 2] = ((value shr 16) and 0xff).toByte()
            out[offset + 3] = ((value shr 24) and 0xff).toByte()
        }
        fun putShort(offset: Int, value: Int) {
            out[offset] = (value and 0xff).toByte()
            out[offset + 1] = ((value shr 8) and 0xff).toByte()
        }
        putStr(0, "RIFF"); putInt(4, 36 + audioBytes); putStr(8, "WAVEfmt ")
        putInt(12, 16); putShort(16, 1); putShort(18, 1)
        putInt(20, sampleRate); putInt(24, sampleRate * 2); putShort(28, 2); putShort(32, 16)
        putStr(36, "data"); putInt(40, audioBytes)
        pcm.forEachIndexed { i, sample ->
            val v = sample.toInt()
            out[44 + i * 2] = (v and 0xff).toByte()
            out[44 + i * 2 + 1] = ((v shr 8) and 0xff).toByte()
        }
        return out
    }

    fun buildRequestJson(base64Audio: String, mimeType: String): String {
        fun esc(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")
        return """{"contents":[{"parts":[{"text":"${esc(PROMPT)}"},""" +
            """{"inlineData":{"mimeType":"${esc(mimeType)}","data":"$base64Audio"}}]}],""" +
            """"generationConfig":{"temperature":0}}"""
    }

    suspend fun transcribePcm(pcm: ShortArray, apiKey: String, model: String = DEFAULT_MODEL): String =
        transcribeBytes(buildWav(pcm), "audio/wav", apiKey, model)

    suspend fun transcribeBytes(bytes: ByteArray, mimeType: String, apiKey: String, model: String = DEFAULT_MODEL): String {
        require(apiKey.isNotBlank()) { "Gemini API key saved nahi hai. Settings mein Gemini key daalo." }
        val base64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        val models = listOf(model) + FALLBACK_MODELS.filter { it != model }
        var lastError: Throwable? = null
        for (candidate in models) {
            try {
                return transcribeOnce(base64, mimeType, apiKey, candidate)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                lastError = failure
                val msg = failure.message.orEmpty()
                val modelGone = msg.contains("HTTP 404") || msg.contains("not found", ignoreCase = true) ||
                    msg.contains("not supported", ignoreCase = true)
                if (!modelGone) throw failure
            }
        }
        throw IllegalStateException("Cloud STT model nahi mila. Last error: ${lastError?.message?.take(180)}")
    }

    private suspend fun transcribeOnce(base64: String, mimeType: String, apiKey: String, model: String): String =
        withContext(Dispatchers.IO) {
            val connection = (URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"))
                .openConnection() as HttpURLConnection
            connection.requestMethod = "POST"
            connection.connectTimeout = 20_000
            connection.readTimeout = 90_000
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("x-goog-api-key", apiKey)
            val cancelHook = coroutineContext[Job]?.invokeOnCompletion { cause ->
                if (cause != null) runCatching { connection.disconnect() }
            }
            try {
                coroutineContext.ensureActive()
                connection.outputStream.use { it.write(buildRequestJson(base64, mimeType).toByteArray(Charsets.UTF_8)) }
                coroutineContext.ensureActive()
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val responseText = stream?.use {
                    BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { reader -> reader.readText() }
                }.orEmpty()
                coroutineContext.ensureActive()
                if (status !in 200..299) {
                    throw IllegalStateException("Gemini STT HTTP $status: ${errorMessageOf(responseText)}")
                }
                val root = JSONObject(responseText)
                val parts = root.optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")
                val builder = StringBuilder()
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        builder.append(parts.optJSONObject(i)?.optString("text").orEmpty())
                    }
                }
                builder.toString().trim()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                cancelHook?.dispose()
                connection.disconnect()
            }
        }

    /** Extracts just the API error message (single line) instead of echoing raw JSON. */
    fun errorMessageOf(responseText: String): String {
        val fromApi = runCatching {
            JSONObject(responseText).optJSONObject("error")?.optString("message").orEmpty()
        }.getOrDefault("")
        val clean = fromApi.ifBlank { responseText }
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(180)
        return clean.ifBlank { "unknown error" }
    }
}
