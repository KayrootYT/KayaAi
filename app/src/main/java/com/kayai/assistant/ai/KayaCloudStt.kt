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
 * Cloud speech-to-text via Gemini (user's own Gemini API key, internet required).
 *
 * Live speech (VAD utterances) defaults to **Gemini Transcribe Live 1**
 * (`gemini-transcribe-live-1`) over the Live API BidiGenerateContent WebSocket, streaming
 * 16 kHz PCM in 100 ms chunks for low-latency interim/final transcripts. Batch
 * `generateContent` audio input stays available as an explicit/fallback path for
 * pre-recorded chunks and for vision/TTS model listing compatibility.
 */
object KayaCloudStt {
    /** Dedicated streaming ASR model (WebSocket-only Live API). */
    const val LIVE_MODEL = KayaGeminiLiveStt.MODEL
    /** Default speech-to-text model for spoken utterances. */
    const val SPEECH_MODEL = LIVE_MODEL
    /** Batch generateContent model used by vision/agents and as the batch fallback. */
    const val DEFAULT_MODEL = "gemini-3.5-flash-lite"
    /** Static preference order, used when the live models list cannot be fetched. */
    val STT_PREFERENCE = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3-flash",
        "gemini-2.5-flash",
        "gemini-2.0-flash",
        "gemini-2.5-flash-lite",
    )
    val FALLBACK_MODELS = STT_PREFERENCE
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
        putInt(16, 16); putShort(20, 1); putShort(22, 1)
        putInt(24, sampleRate); putInt(28, sampleRate * 2); putShort(32, 2); putShort(34, 16)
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

    /**
     * Orders STT candidates: the caller's preferred model first (only when it is actually
     * available for this key), then the static preference list filtered by the live
     * available-models list, then any other available flash models. Pure/testable.
     */
    fun orderSttModels(preferred: String, available: List<String>): List<String> {
        val cleanPreferred = preferred.removePrefix("models/")
        val avail = available.map { it.removePrefix("models/") }
        val ordered = mutableListOf<String>()
        fun add(name: String) {
            val clean = name.removePrefix("models/")
            if (clean.isNotBlank() && clean !in ordered && (avail.isEmpty() || clean in avail)) ordered.add(clean)
        }
        add(cleanPreferred)
        if (cleanPreferred == LIVE_MODEL) add(LIVE_MODEL)
        STT_PREFERENCE.forEach { add(it) }
        avail.filter { it.contains("flash") && !it.contains("tts") && !it.contains("image") }
            .sorted()
            .forEach { add(it) }
        if (ordered.isEmpty()) {
            ordered.add(preferred)
            STT_PREFERENCE.forEach { if (it !in ordered) ordered.add(it) }
        }
        return ordered
    }

    @Volatile private var cachedModels: List<String>? = null
    @Volatile private var cachedModelsAtMs: Long = 0L
    @Volatile private var cachedModelsKeyHash: Int = 0

    /**
     * Lists models actually available to this API key (GET /v1beta/models).
     * Cached for 10 minutes. Returns empty list on any failure (callers fall back
     * to the static preference order). Never throws.
     */
    suspend fun listAvailableModels(apiKey: String): List<String> {
        val now = System.currentTimeMillis()
        val keyHash = apiKey.hashCode()
        cachedModels?.let { if (keyHash == cachedModelsKeyHash && now - cachedModelsAtMs < 600_000L) return it }
        val fetched = try {
            withContext(Dispatchers.IO) {
                val connection = (URL("https://generativelanguage.googleapis.com/v1beta/models?pageSize=200"))
                    .openConnection() as HttpURLConnection
                connection.requestMethod = "GET"
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                connection.setRequestProperty("x-goog-api-key", apiKey)
                try {
                    val code = connection.responseCode
                    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                    val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    if (code !in 200..299) return@withContext emptyList()
                    val arr = JSONObject(body).optJSONArray("models") ?: return@withContext emptyList()
                    (0 until arr.length()).mapNotNull { i ->
                        arr.optJSONObject(i)?.optString("name")?.removePrefix("models/")?.takeIf { it.isNotBlank() }
                    }
                } finally {
                    connection.disconnect()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            emptyList()
        }
        if (fetched.isNotEmpty()) {
            cachedModels = fetched
            cachedModelsAtMs = System.currentTimeMillis()
            cachedModelsKeyHash = keyHash
        }
        return fetched
    }

    /**
     * Transcribes a 16 kHz mono PCM16 utterance. Defaults to Gemini Transcribe Live 1
     * streaming over WebSocket; if the live stream fails or returns empty, falls back to
     * the batch generateContent path with the flash model and reports the combined error
     * only when both fail. [onInterim] receives live partial hypotheses.
     */
    suspend fun transcribePcm(
        pcm: ShortArray,
        apiKey: String,
        model: String = SPEECH_MODEL,
        onInterim: (String) -> Unit = {},
    ): String {
        if (model.removePrefix("models/") == LIVE_MODEL) {
            val liveError: Throwable = try {
                val text = KayaGeminiLiveStt.transcribePcm(
                    pcm = pcm,
                    apiKey = apiKey,
                    onInterim = onInterim,
                )
                if (text.isNotBlank()) return text
                IllegalStateException("Gemini Transcribe Live ne koi speech text return nahi kiya.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                failure
            }
            return try {
                transcribeBytes(buildWav(pcm), "audio/wav", apiKey, DEFAULT_MODEL)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (batchFailure: Throwable) {
                throw IllegalStateException(
                    "Gemini Transcribe Live fail hua (${liveError.message?.take(100)}), batch fallback bhi fail: " +
                        (batchFailure.message?.take(140) ?: "unknown error")
                )
            }
        }
        return transcribeBytes(buildWav(pcm), "audio/wav", apiKey, model)
    }

    suspend fun transcribeBytes(bytes: ByteArray, mimeType: String, apiKey: String, model: String = DEFAULT_MODEL): String {
        require(apiKey.isNotBlank()) { "Gemini API key saved nahi hai. Settings mein Gemini key daalo." }
        require(model.matches(Regex("[A-Za-z0-9._:/-]{1,120}")) && !model.contains('?') && !model.contains('#')) {
            "Invalid cloud STT model ID"
        }
        val base64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        val available = listAvailableModels(apiKey)
        val models = orderSttModels(model, available).filter { it != LIVE_MODEL }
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
                builder.toString().trim().takeIf { it.isNotBlank() }
                    ?: throw IllegalStateException("Cloud STT ne koi speech text return nahi kiya.")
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
