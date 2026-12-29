package com.kayai.assistant.ai

import android.util.Base64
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

/** Sarvam Bulbul v4 Flash for Hindi/English code-mixed speech. */
object KayaSarvamTts {
    const val DEFAULT_MODEL = "bulbul:v4-flash"
    const val DEFAULT_SPEAKER = "simran_enhi_companion"
    const val SAMPLE_RATE = 22_050

    data class Synthesized(val pcm: ShortArray, val sampleRate: Int)

    suspend fun synthesize(text: String, apiKey: String, speaker: String = DEFAULT_SPEAKER): Synthesized =
        withContext(Dispatchers.IO) {
            require(apiKey.isNotBlank()) { "Sarvam API key saved nahi hai." }
            val body = JSONObject()
                .put("text", text.trim().take(2_500))
                .put("language_code", "hi-IN")
                .put("model", DEFAULT_MODEL)
                .put("speaker", speaker)
                .put("speech_sample_rate", SAMPLE_RATE)
                .put("output_audio_codec", "wav")
                .put("enable_preprocessing", true)
                .toString().toByteArray(Charsets.UTF_8)
            val connection = (URL("https://api.sarvam.ai/text-to-speech").openConnection() as HttpURLConnection)
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 45_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("api-subscription-key", apiKey)
            val cancelHook = coroutineContext[Job]?.invokeOnCompletion { if (it != null) runCatching { connection.disconnect() } }
            try {
                coroutineContext.ensureActive()
                connection.outputStream.use { it.write(body) }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val response = stream?.use { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
                if (status !in 200..299) {
                    val message = runCatching { JSONObject(response).optJSONObject("error")?.optString("message").orEmpty() }
                        .getOrDefault("").ifBlank { response }.replace(Regex("\\s+"), " ").take(220)
                    throw IllegalStateException("Sarvam TTS HTTP $status: $message")
                }
                val encoded = JSONObject(response).optJSONArray("audios")?.optString(0).orEmpty()
                require(encoded.isNotBlank()) { "Sarvam TTS response mein audio nahi mila." }
                val parsed = parseWav(Base64.decode(encoded, Base64.DEFAULT))
                require(parsed.first.size >= 160) { "Sarvam TTS audio bahut chhota hai." }
                Synthesized(parsed.first, parsed.second)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                cancelHook?.dispose()
                connection.disconnect()
            }
        }

    /** Minimal chat-completion check to verify a saved or pasted Sarvam API key. */
    suspend fun testConnection(apiKey: String): String = withContext(Dispatchers.IO) {
        require(apiKey.isNotBlank()) { "Sarvam API key saved nahi hai." }
        val body = JSONObject()
            .put("model", "sarvam-105b-conversations")
            .put(
                "messages",
                org.json.JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("content", "Reply with exactly: Sarvam connection successful.")
                )
            )
            .put("max_tokens", 24)
            .toString().toByteArray(Charsets.UTF_8)
        val connection = (URL("https://api.sarvam.ai/v1/chat/completions").openConnection() as HttpURLConnection)
        connection.requestMethod = "POST"
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("api-subscription-key", apiKey)
        val cancelHook = coroutineContext[Job]?.invokeOnCompletion { if (it != null) runCatching { connection.disconnect() } }
        try {
            coroutineContext.ensureActive()
            connection.outputStream.use { it.write(body) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.use { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            if (status !in 200..299) {
                val message = runCatching { JSONObject(response).optJSONObject("error")?.optString("message").orEmpty() }
                    .getOrDefault("").ifBlank { response }.replace(Regex("\\s+"), " ").take(220)
                throw IllegalStateException("Sarvam HTTP $status: $message")
            }
            val content = JSONObject(response)
                .optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")?.optString("content").orEmpty().trim()
            require(content.isNotBlank()) { "Sarvam se khaali reply mila." }
            content
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            cancelHook?.dispose()
            connection.disconnect()
        }
    }

    private fun parseWav(wav: ByteArray): Pair<ShortArray, Int> {
        require(wav.size >= 44 && String(wav, 0, 4, Charsets.US_ASCII) == "RIFF") { "Sarvam ne valid WAV nahi diya." }
        fun leInt(o: Int) = (wav[o].toInt() and 255) or ((wav[o + 1].toInt() and 255) shl 8) or
            ((wav[o + 2].toInt() and 255) shl 16) or ((wav[o + 3].toInt() shl 24))
        val rate = leInt(24).coerceIn(8_000, 48_000)
        var offset = 44
        var size = wav.size - offset
        var i = 12
        while (i + 8 <= wav.size) {
            val id = String(wav, i, 4, Charsets.US_ASCII)
            val chunk = leInt(i + 4).coerceAtLeast(0)
            if (id == "data") { offset = i + 8; size = chunk.coerceAtMost(wav.size - offset); break }
            i += 8 + chunk + chunk % 2
        }
        return KayaCloudTts.bytesToPcm16(wav.copyOfRange(offset, offset + size)) to rate
    }
}
