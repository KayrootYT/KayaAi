package com.kayai.assistant.ai

import android.content.Context
import com.kayai.assistant.security.SecureSecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.UUID

/**
 * First-party Kaya Voice API client.
 *
 * Configure the HTTPS base URL in kayai_voice_api/base_url and store the bearer token
 * through SecureSecretStore under kaya.voice_api_token. No provider key is used here.
 */
class KayaVoiceApiClient(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val secrets = SecureSecretStore(app)

    fun configure(baseUrl: String) {
        val normalized = baseUrl.trim().trimEnd('/')
        val uri = URI(normalized)
        require(uri.scheme == "https") { "Kaya Voice API ke liye HTTPS zaroori hai." }
        require(uri.host != null && uri.userInfo == null && uri.query == null && uri.fragment == null) {
            "Kaya API URL invalid hai."
        }
        check(prefs.edit().putString(KEY_BASE_URL, normalized).commit()) {
            "Kaya API URL save nahi hua."
        }
    }

    fun saveToken(token: String) {
        require(token.isNotBlank() && token.length >= 24) { "Kaya API token invalid hai." }
        secrets.put(KEY_API_TOKEN, token.trim())
    }

    fun clearCredentials() {
        secrets.remove(KEY_API_TOKEN)
    }

    suspend fun health(): JSONObject = request("GET", "/health", null, null)

    suspend fun transcribe(
        audio: ByteArray,
        mimeType: String,
        language: String = "hi-IN",
        filename: String = "recording",
    ): String = withContext(Dispatchers.IO) {
        require(audio.isNotEmpty()) { "Audio file khaali hai." }
        require(audio.size <= MAX_UPLOAD_BYTES) { "Audio 24 MB se bada hai." }
        val boundary = "KayaBoundary-${UUID.randomUUID()}"
        val safeName = filename.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "recording" }
        val connection = open("POST", "/v1/audio/transcriptions?language=" + java.net.URLEncoder.encode(language, "UTF-8"))
        connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        connection.doOutput = true
        try {
            connection.outputStream.use { out ->
                out.write("--$boundary\r\n".toByteArray())
                out.write("Content-Disposition: form-data; name=\"file\"; filename=\"$safeName\"\r\n".toByteArray())
                val safeMime = mimeType.trim().takeIf { it.matches(Regex("[A-Za-z0-9!#val safeMime = mimeType.takeIf { it.matches(Regex("[A-Za-z0-9!#out.write("Content-Type: ${mimeType.ifBlank { "application/octet-stream" }}\r\n\r\n".toByteArray())^_.+-]+/[A-Za-z0-9!#out.write("Content-Type: ${mimeType.ifBlank { "application/octet-stream" }}\r\n\r\n".toByteArray())^_.+-]+")) } ?: "application/octet-stream"^_.+-]+/[A-Za-z0-9!#val safeMime = mimeType.takeIf { it.matches(Regex("[A-Za-z0-9!#out.write("Content-Type: ${mimeType.ifBlank { "application/octet-stream" }}\r\n\r\n".toByteArray())^_.+-]+/[A-Za-z0-9!#out.write("Content-Type: ${mimeType.ifBlank { "application/octet-stream" }}\r\n\r\n".toByteArray())^_.+-]+")) } ?: "application/octet-stream"^_.+-]+")) } ?: "application/octet-stream"
                out.write("Content-Type: $safeMime\r\n\r\n".toByteArray())
                out.write(audio)
                out.write("\r\n--$boundary--\r\n".toByteArray())
            }
            val body = readResponse(connection)
            val transcript = JSONObject(body).optString("text").trim()
            require(transcript.isNotBlank()) { "Kaya API ne khaali transcript diya." }
            transcript
        } finally {
            connection.disconnect()
        }
    }

    suspend fun synthesize(
        text: String,
        language: String = "hi-IN",
        voice: String = "kaya-female",
        style: String = "natural",
    ): ByteArray = withContext(Dispatchers.IO) {
        require(text.isNotBlank() && text.length <= 4000) { "TTS text 1-4000 characters hona chahiye." }
        val payload = JSONObject()
            .put("text", text)
            .put("language", language)
            .put("voice", voice)
            .put("style", style)
            .toString()
            .toByteArray(Charsets.UTF_8)
        val connection = open("POST", "/v1/audio/speech")
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        connection.doOutput = true
        try {
            connection.outputStream.use { it.write(payload) }
            val status = connection.responseCode
            if (status !in 200..299) throw apiError(status, readError(connection))
            val mime = connection.contentType.orEmpty()
            require(mime.startsWith("audio/") || mime == "application/octet-stream") {
                "Kaya API ne audio ke bajay invalid response diya."
            }
            connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_UPLOAD_BYTES) { "Kaya TTS response limit se bada hai." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray().also { require(it.isNotEmpty()) { "Kaya TTS audio khaali aaya." } }
            }
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun request(method: String, path: String, body: ByteArray?, contentType: String?): JSONObject =
        withContext(Dispatchers.IO) {
            val connection = open(method, path)
            try {
                if (body != null) {
                    connection.doOutput = true
                    if (contentType != null) connection.setRequestProperty("Content-Type", contentType)
                    connection.outputStream.use { it.write(body) }
                }
                JSONObject(readResponse(connection))
            } finally {
                connection.disconnect()
            }
        }

    private fun open(method: String, path: String): HttpURLConnection {
        val base = prefs.getString(KEY_BASE_URL, null)?.trimEnd('/')
            ?: error("Kaya Voice API URL configure nahi hai.")
        val token = secrets.get(KEY_API_TOKEN)?.takeIf { it.isNotBlank() }
            ?: error("Kaya Voice API token save nahi hai.")
        val connection = (URL(base + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = false
            useCaches = false
            setRequestProperty("Accept", "application/json, audio/*")
            setRequestProperty("Authorization", "Bearer $token")
        }
        return connection
    }

    private fun readResponse(connection: HttpURLConnection): String {
        val status = connection.responseCode
        if (status !in 200..299) throw apiError(status, readError(connection))
        return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    private fun readError(connection: HttpURLConnection): String =
        runCatching { connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty() }
            .getOrDefault("")

    private fun apiError(status: Int, response: String): IllegalStateException {
        val detail = runCatching { JSONObject(response).optString("detail") }.getOrNull()
            ?.take(240).orEmpty()
        return IllegalStateException("Kaya Voice API HTTP $status${if (detail.isBlank()) "" else ": $detail"}")
    }

    companion object {
        private const val PREFERENCES = "kayai_voice_api"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_API_TOKEN = "kaya.voice_api_token"
        private const val CONNECT_TIMEOUT_MS = 12_000
        private const val READ_TIMEOUT_MS = 90_000
        private const val MAX_UPLOAD_BYTES = 24 * 1024 * 1024
    }
}

