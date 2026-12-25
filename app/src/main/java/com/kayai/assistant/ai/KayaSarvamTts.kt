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

/**
 * Sarvam Bulbul v4 Flash TTS.
 *
 * Bulbul is optimized for Indian-language and English-Hindi code-mixed speech.
 * The API key is read by the caller from SecureSecretStore and is never bundled
 * in the APK or repository.
 */
object KayaSarvamTts {
    const val DEFAULT_MODEL = "bulbul:v4-flash"
    const val DEFAULT_SPEAKER = "simran_enhi_companion"
    const val SAMPLE_RATE = 22_050

    data class Synthesized(val pcm: ShortArray, val sampleRate: Int)

    suspend fun synthesize(
        text: String,
        apiKey: String,
        speaker: String = DEFAULT_SPEAKER,
    ): Synthesized = withContext(Dispatchers.IO) {
        require(apiKey.isNotBlank()) { "Sarvam API key saved nahi hai." }
        val cleanText = text.trim().take(2_500)
        require(cleanText.isNotBlank()) { "Bolne ke liye text khaali hai." }
        val body = JSONObject()
            .put("text", cleanText)
            .put("language_code", "hi-IN")
            .put("speaker", speaker)
            .put("model", DEFAULT_MODEL)
            .put("speech_sample_rate", SAMPLE_RATE)
            .put("output_audio_codec", "wav")
            .put("enable_preprocessing", true)
            .toString()
            .toByteArray(Charsets.UTF_8)
        val connection = (URL("https://api.sarvam.ai/text-to-speech")
            .openConnection() as HttpURLConnection)
        connection.requestMethod = "POST"
        connection.connectTimeout = 15_000
        connection.readTimeout = 45_000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("api-subscription-key", apiKey)
        val cancelHook = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause != null) runCatching { connection.disconnect() }
        }
        try {
            coroutineContext.ensureActive()
            connection.outputStream.use { it.write(body) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.use {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { reader -> reader.readText() }
            }.orEmpty()
            coroutineContext.ensureActive()
            if (status !in 200..299) {
                val message = runCatching {
                    JSONObject(response).optJSONObject("error")?.optString("message").orEmpty()
                }.getOrDefault("").ifBlank { response }.replace(Regex("\\s+"), " ").take(220)
                throw IllegalStateException("Sarvam TTS HTTP $status: $message")
            }
            val encoded = JSONObject(response).optJSONArray("audios")
                ?.optString(0).orEmpty()
            require(encoded.isNotBlank()) { "Sarvam TTS response mein audio nahi mila." }
            val wav = Base64.decode(encoded, Base64.DEFAULT)
            val parsed = parseWav(wav)
            require(parsed.first.size >= 160) { "Sarvam TTS audio bahut chhota hai." }
            Synthesized(parsed.first, parsed.second)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            cancelHook?.dispose()
            connection.disconnect()
        }
    }

    private fun parseWav(wav: ByteArray): Pair<ShortArray, Int> {
        require(wav.size >= 44 && String(wav, 0, 4, Charsets.US_ASCII) == "RIFF") {
            "Sarvam ne valid WAV audio nahi diya."
        }
        fun leInt(offset: Int): Int =
            (wav[offset].toInt() and 0xff) or
                ((wav[offset + 1].toInt() and 0xff) shl 8) or
                ((wav[offset + 2].toInt() and 0xff) shl 16) or
                ((wav[offset + 3].toInt() and 0xff) shl 24)
        val rate = leInt(24).coerceIn(8_000, 48_000)
        var dataOffset = 44
        var dataSize = wav.size - dataOffset
        var i = 12
        while (i + 8 <= wav.size) {
            val id = String(wav, i, 4, Charsets.US_ASCII)
            val size = leInt(i + 4).coerceAtLeast(0)
            if (id == "data") {
                dataOffset = i + 8
                dataSize = size.coerceAtMost(wav.size - dataOffset)
                break
            }
            i += 8 + size + (size % 2)
        }
        return KayaCloudTts.bytesToPcm16(wav.copyOfRange(dataOffset, dataOffset + dataSize)) to rate
    }
}
