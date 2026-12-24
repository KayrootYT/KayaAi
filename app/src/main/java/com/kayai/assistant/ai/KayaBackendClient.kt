package com.kayai.assistant.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/**
 * Client for the self-hosted Kaya Voice Backend (see backend/).
 * Base URL lives in prefs "kaya_backend_url"; the API token lives in SecureSecretStore
 * as "kaya_backend_token" (never logged, never committed).
 */
object KayaBackendClient {
    const val BASE_URL_PREF = "kaya_backend_url"
    const val TOKEN_SECRET = "kaya_backend_token"
    const val DEFAULT_BASE_URL = ""

    data class ReadyInfo(
        val asrAvailable: Boolean,
        val ttsAvailable: Boolean,
        val message: String,
    )

    fun normalizeBaseUrl(raw: String): String = raw.trim().trimEnd('/')

    private fun errorDetail(body: String): String {
        val fromApi = runCatching {
            val json = JSONObject(body)
            json.optString("detail").ifBlank { json.optJSONObject("error")?.optString("message").orEmpty() }
        }.getOrDefault("")
        return fromApi.ifBlank { body }.replace(Regex("\\s+"), " ").trim().take(180).ifBlank { "unknown error" }
    }

    suspend fun health(baseUrl: String): Long = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val connection = open(baseUrl, "/health", null, null)
        val hook = cancelHook(connection)
        try {
            coroutineContext.ensureActive()
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("Backend health HTTP $code")
            connection.inputStream.use { it.readBytes() }
            System.currentTimeMillis() - started
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            hook?.dispose(); connection.disconnect()
        }
    }

    suspend fun ready(baseUrl: String, token: String): ReadyInfo = withContext(Dispatchers.IO) {
        val connection = open(baseUrl, "/ready", token, null)
        val hook = cancelHook(connection)
        try {
            coroutineContext.ensureActive()
            val code = connection.responseCode
            val body = readBody(connection, code)
            if (code !in 200..299) throw IllegalStateException("Backend ready HTTP $code: ${errorDetail(body)}")
            val json = JSONObject(body)
            val asr = json.optJSONObject("asr")
            val tts = json.optJSONObject("tts")
            ReadyInfo(
                asrAvailable = asr?.optBoolean("available", false) ?: false,
                ttsAvailable = tts?.optBoolean("available", false) ?: false,
                message = buildString {
                    append("Backend ")
                    append(json.optString("status", "unknown"))
                    append(": ASR ")
                    append(if (asr?.optBoolean("available", false) == true) "ready" else "unavailable (${asr?.optString("reason", "?")})")
                    append(", TTS ")
                    append(if (tts?.optBoolean("available", false) == true) "ready" else "unavailable (${tts?.optString("reason", "?")})")
                },
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            hook?.dispose(); connection.disconnect()
        }
    }

    suspend fun transcribePcm(pcm: ShortArray, baseUrl: String, token: String): String =
        transcribeBytes(KayaCloudStt.buildWav(pcm), "audio/wav", baseUrl, token)

    suspend fun transcribeBytes(bytes: ByteArray, mimeType: String, baseUrl: String, token: String): String =
        withContext(Dispatchers.IO) {
            val boundary = "----KayaBoundary" + System.nanoTime()
            val body = ByteArrayOutputStream().apply {
                write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
                write("Content-Disposition: form-data; name=\"audio\"; filename=\"kaya.wav\"\r\n".toByteArray(Charsets.UTF_8))
                write("Content-Type: $mimeType\r\n\r\n".toByteArray(Charsets.UTF_8))
                write(bytes)
                write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
            }.toByteArray()
            val connection = open(baseUrl, "/v1/asr/transcribe", token, "multipart/form-data; boundary=$boundary")
            val hook = cancelHook(connection)
            try {
                coroutineContext.ensureActive()
                connection.doOutput = true
                connection.outputStream.use { it.write(body) }
                coroutineContext.ensureActive()
                val code = connection.responseCode
                val responseText = readBody(connection, code)
                if (code !in 200..299) throw IllegalStateException("Kaya Backend ASR HTTP $code: ${errorDetail(responseText)}")
                JSONObject(responseText).optString("text").trim()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                hook?.dispose(); connection.disconnect()
            }
        }

    suspend fun synthesize(text: String, voice: String?, baseUrl: String, token: String): KayaCloudTts.Synthesized =
        withContext(Dispatchers.IO) {
            val payload = JSONObject().put("text", text.take(2_000))
            if (!voice.isNullOrBlank()) payload.put("voice", voice)
            val connection = open(baseUrl, "/v1/tts/synthesize", token, "application/json")
            val hook = cancelHook(connection)
            try {
                coroutineContext.ensureActive()
                connection.doOutput = true
                connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                coroutineContext.ensureActive()
                val code = connection.responseCode
                if (code !in 200..299) {
                    val body = readBody(connection, code)
                    throw IllegalStateException("Kaya Backend TTS HTTP $code: ${errorDetail(body)}")
                }
                val wav = connection.inputStream.use { it.readBytes() }
                parseWav(wav)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                hook?.dispose(); connection.disconnect()
            }
        }

    /** Minimal WAV parser for backend responses (44-byte header, PCM16 mono). */
    fun parseWav(wav: ByteArray): KayaCloudTts.Synthesized {
        require(wav.size >= 44) { "Backend audio bahut chhota hai." }
        fun leInt(offset: Int): Int =
            (wav[offset].toInt() and 0xff) or
                ((wav[offset + 1].toInt() and 0xff) shl 8) or
                ((wav[offset + 2].toInt() and 0xff) shl 16) or
                ((wav[offset + 3].toInt() and 0xff) shl 24)
        val rate = leInt(24).coerceIn(8_000, 48_000)
        // Find "data" chunk (header may be longer than 44 with extra subchunks).
        var dataOffset = 44
        var i = 12
        while (i + 8 <= wav.size) {
            val id = String(wav, i, 4, Charsets.US_ASCII)
            val size = leInt(i + 4)
            if (id == "data") {
                dataOffset = i + 8
                break
            }
            i += 8 + size + (size % 2)
        }
        val pcmBytes = wav.copyOfRange(dataOffset.coerceAtMost(wav.size), wav.size)
        return KayaCloudTts.Synthesized(KayaCloudTts.bytesToPcm16(pcmBytes), rate)
    }

    private fun open(baseUrl: String, path: String, token: String?, contentType: String?): HttpURLConnection {
        val normalized = normalizeBaseUrl(baseUrl)
        require(normalized.startsWith("http://") || normalized.startsWith("https://")) {
            "Kaya Backend URL sahi nahi hai (http/https se shuru karo)."
        }
        return (URL(normalized + path).openConnection() as HttpURLConnection).apply {
            requestMethod = if (path.contains("transcribe") || path.contains("synthesize")) "POST" else "GET"
            connectTimeout = 15_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            if (!token.isNullOrBlank()) setRequestProperty("X-API-Key", token)
            if (contentType != null) setRequestProperty("Content-Type", contentType)
        }
    }

    private fun cancelHook(connection: HttpURLConnection): Job? =
        coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause != null) runCatching { connection.disconnect() }
        }

    private fun readBody(connection: HttpURLConnection, code: Int): String {
        val stream: java.io.InputStream? = if (code in 200..299) connection.inputStream else connection.errorStream
        return stream?.use {
            BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { reader -> reader.readText() }
        }.orEmpty()
    }
}
