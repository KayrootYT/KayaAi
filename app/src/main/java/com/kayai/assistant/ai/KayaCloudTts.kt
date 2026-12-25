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

data class KayaCloudVoice(
    val name: String,
    val gender: String,
    val description: String,
)

/**
 * Neural cloud TTS via the user's own Gemini API key (the same class of voices VoisLabs
 * presents, e.g. Kore/Puck/Charon/Sadachbia — those are Gemini prebuilt voices).
 *
 * Requires internet + a saved Gemini key; falls back to Kaya's own offline voice in the
 * engine when unavailable. This is NOT free/infinite: usage is billed to the user's
 * Google API key per Google's pricing — the UI says so.
 */
object KayaCloudTts {
    const val DEFAULT_MODEL = "gemini-2.5-flash-preview-tts"
    const val SAMPLE_RATE = 24_000

    val FEMALE_VOICES = listOf(
        KayaCloudVoice("Kore", "Female", "Firm, clear Indian English/Hindi"),
        KayaCloudVoice("Aoede", "Female", "Breezy, expressive"),
        KayaCloudVoice("Leda", "Female", "Youthful, bright"),
        KayaCloudVoice("Callirrhoe", "Female", "Easy, friendly"),
        KayaCloudVoice("Autonoe", "Female", "Bright, detailed"),
        KayaCloudVoice("Erinome", "Female", "Clear, steady"),
        KayaCloudVoice("Despina", "Female", "Smooth, soft"),
        KayaCloudVoice("Laomedeia", "Female", "Upbeat, lively"),
        KayaCloudVoice("Pulcherrima", "Female", "Forward, confident"),
        KayaCloudVoice("Vindemiatrix", "Female", "Gentle, conversational"),
    )

    val MALE_VOICES = listOf(
        KayaCloudVoice("Puck", "Male", "Upbeat, playful"),
        KayaCloudVoice("Charon", "Male", "Informative, steady"),
        KayaCloudVoice("Fenrir", "Male", "Excitable, strong"),
        KayaCloudVoice("Orus", "Male", "Firm, authoritative"),
        KayaCloudVoice("Achernar", "Male", "Soft, warm"),
        KayaCloudVoice("Iapetus", "Male", "Clear, friendly"),
        KayaCloudVoice("Umbriel", "Male", "Easygoing, calm"),
        KayaCloudVoice("Algenib", "Male", "Gravelly, deep"),
        KayaCloudVoice("Alnilam", "Male", "Firm, resonant"),
        KayaCloudVoice("Rasalgethi", "Male", "Informative, mature"),
        KayaCloudVoice("Sadachbia", "Male", "Lively, deep Indian voice"),
        KayaCloudVoice("Enceladus", "Male", "Breathy, soft"),
    )

    val ALL_VOICES: List<KayaCloudVoice> = FEMALE_VOICES + MALE_VOICES

    fun voiceByName(name: String): KayaCloudVoice? = ALL_VOICES.firstOrNull { it.name.equals(name, ignoreCase = true) }

    /** Request JSON built as a plain string (no org.json) so it is JVM-testable. */
    fun buildRequestJson(text: String, voiceName: String): String {
        fun esc(s: String): String = s
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
        return """{"contents":[{"parts":[{"text":"${esc(text)}"}]}],""" +
            """"generationConfig":{"responseModalities":["AUDIO"],""" +
            """"speechConfig":{"voiceConfig":{"prebuiltVoiceConfig":{"voiceName":"${esc(voiceName)}"}}}}}"""
    }

    fun parseSampleRate(mimeType: String): Int {
        val rate = Regex("rate=(\\d+)").find(mimeType)?.groupValues?.getOrNull(1)?.toIntOrNull()
        return (rate ?: SAMPLE_RATE).coerceIn(8_000, 48_000)
    }

    /** Little-endian PCM16 bytes -> shorts (pure, testable). */
    fun bytesToPcm16(bytes: ByteArray): ShortArray {
        val count = bytes.size / 2
        return ShortArray(count) { i ->
            val lo = bytes[i * 2].toInt() and 0xff
            val hi = bytes[i * 2 + 1].toInt()
            ((hi shl 8) or lo).toShort()
        }
    }

    data class Synthesized(val pcm: ShortArray, val sampleRate: Int)

    /** Tried in order when a model name 404s (availability differs by key/region). */
    val FALLBACK_MODELS = listOf(
        DEFAULT_MODEL,
        "gemini-2.5-pro-preview-tts",
        "gemini-2.0-flash-preview-tts",
    )

    /** Orders TTS candidates against the key's live available-models list (pure/testable). */
    fun orderTtsModels(preferred: String, available: List<String>): List<String> {
        val avail = available.map { it.removePrefix("models/") }
        val ttsAvail = avail.filter { it.contains("tts") }
        val ordered = mutableListOf<String>()
        fun add(name: String) {
            val clean = name.removePrefix("models/")
            if (clean.isNotBlank() && clean !in ordered && (ttsAvail.isEmpty() || clean in ttsAvail)) ordered.add(clean)
        }
        add(preferred)
        FALLBACK_MODELS.forEach { add(it) }
        ttsAvail.sorted().forEach { add(it) }
        if (ordered.isEmpty()) {
            ordered.add(preferred)
            FALLBACK_MODELS.forEach { if (it !in ordered) ordered.add(it) }
        }
        return ordered
    }

    suspend fun synthesize(
        text: String,
        voiceName: String,
        apiKey: String,
        model: String = DEFAULT_MODEL,
    ): Synthesized {
        // Do not fetch the complete Gemini model catalog before every spoken
        // response. That request can add 15-30 seconds to TTS. Static models
        // are tried in order and 404 fallback remains available.
        val available = emptyList<String>()
        val models = orderTtsModels(model, available)
        var lastError: Throwable? = null
        for (candidate in models) {
            try {
                return synthesizeOnce(text, voiceName, apiKey, candidate)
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
        throw IllegalStateException(
            "Gemini TTS model nahi mila (404). Models try kiye: ${models.joinToString(", ")}. " +
                "Last error: ${lastError?.message?.take(180)}"
        )
    }

    /** Short check used by the UI preview: returns an error message, or null when healthy. */
    suspend fun probe(voiceName: String, apiKey: String): String? = try {
        synthesize("Namaste", voiceName, apiKey)
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Throwable) {
        failure.message ?: "Cloud voice check fail hua."
    }

    private suspend fun synthesizeOnce(
        text: String,
        voiceName: String,
        apiKey: String,
        model: String,
    ): Synthesized = withContext(Dispatchers.IO) {
        require(apiKey.isNotBlank()) { "Gemini API key saved nahi hai. Settings mein Gemini key daalo." }
        val cleanText = text.trim().take(900)
        require(cleanText.isNotBlank()) { "Bolne ke liye text khaali hai." }
        val body = buildRequestJson(cleanText, voiceName).toByteArray(Charsets.UTF_8)
        val connection = (URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"))
            .openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.connectTimeout = 20_000
        connection.readTimeout = 60_000
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("x-goog-api-key", apiKey)
        val cancelHook = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause != null) runCatching { connection.disconnect() }
        }
        try {
            coroutineContext.ensureActive()
            connection.outputStream.use { it.write(body) }
            coroutineContext.ensureActive()
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.use {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { reader -> reader.readText() }
            }.orEmpty()
            coroutineContext.ensureActive()
            if (status !in 200..299) {
                throw IllegalStateException("Gemini TTS HTTP $status: ${errorMessageOf(responseText)}")
            }
            val root = JSONObject(responseText)
            val parts = root.optJSONArray("candidates")?.optJSONObject(0)
                ?.optJSONObject("content")?.optJSONArray("parts")
            val inline = parts?.optJSONObject(0)?.optJSONObject("inlineData")
                ?: throw IllegalStateException("Gemini TTS response mein audio nahi mila.")
            val base64 = inline.optString("data")
            val mime = inline.optString("mimeType", "audio/L16;rate=24000")
            require(base64.isNotBlank()) { "Gemini TTS audio khaali aaya." }
            val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
            Synthesized(bytesToPcm16(bytes), parseSampleRate(mime))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            cancelHook?.dispose()
            connection.disconnect()
        }
    }

    /** Linear-resamples PCM16 between rates (pure, testable). */
    fun resamplePcm16(pcm: ShortArray, fromRate: Int, toRate: Int): ShortArray {
        if (fromRate == toRate || pcm.isEmpty() || fromRate <= 0 || toRate <= 0) return pcm
        val outLen = ((pcm.size.toLong() * toRate) / fromRate).toInt().coerceAtLeast(1)
        val scale = fromRate.toFloat() / toRate
        return ShortArray(outLen) { i ->
            val pos = i * scale
            val l = pos.toInt().coerceIn(0, pcm.lastIndex)
            val r = (l + 1).coerceAtMost(pcm.lastIndex)
            val frac = pos - l
            val value = pcm[l] * (1f - frac) + pcm[r] * frac
            value.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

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
