package com.kayai.assistant.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

data class GeminiTurn(val role: String, val text: String)

/**
 * Gemini Developer API adapter using the recommended Interactions API.
 * Requests are stateless (store=false); KayAI retains encrypted chat history locally.
 */
class GeminiClient(
    private val apiKey: String,
    private val model: String = DEFAULT_MODEL,
    private val webSearch: Boolean = false
) {
    init {
        require(apiKey.isNotBlank()) { "Gemini API key is required" }
        require(model.matches(Regex("[a-zA-Z0-9._-]{1,100}"))) { "Invalid Gemini model ID" }
    }

    suspend fun generate(prompt: String): String =
        generate(listOf(GeminiTurn("user", prompt)))

    suspend fun generate(history: List<GeminiTurn>): String = withContext(Dispatchers.IO) {
        require(history.isNotEmpty() && history.any { it.role == "user" && it.text.isNotBlank() }) {
            "Conversation cannot be empty"
        }

        // Interactions API accepts a single input string. Preserve role boundaries explicitly.
        val input = history.takeLast(MAX_CONTEXT_TURNS)
            .filter { (it.role == "user" || it.role == "model") && it.text.isNotBlank() }
            .joinToString("\n\n") { turn ->
                val speaker = if (turn.role == "user") "User" else "Assistant"
                "$speaker:\n${turn.text}"
            }.take(MAX_INPUT_CHARS)

        val connection = (URL(INTERACTIONS_ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 90_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Api-Revision", "2026-05-20")
            setRequestProperty("x-goog-api-key", apiKey)
        }

        val cancelHook = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause != null) runCatching { connection.disconnect() }
        }

        try {
            coroutineContext.ensureActive()
            val payload = JSONObject()
                .put("model", model)
                .put("input", input)
                // Keep user conversation content out of server-side interaction storage.
                .put("store", false)
                .put("generation_config", JSONObject()
                    .put("temperature", 0.7)
                    .put("max_output_tokens", 2048))

            if (webSearch) payload.put("tools", JSONArray().put(JSONObject().put("type", "google_search")))

            connection.outputStream.use {
                coroutineContext.ensureActive()
                it.write(payload.toString().toByteArray(Charsets.UTF_8))
            }

            coroutineContext.ensureActive()
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.use { inputStream ->
                BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8)).use { it.readText() }
            }.orEmpty()
            coroutineContext.ensureActive()

            val json = runCatching { JSONObject(response) }.getOrNull()
                ?: throw GeminiException("Gemini returned an unreadable response (HTTP $status)")

            if (status !in 200..299) {
                val error = json.optJSONObject("error")
                val message = error?.optString("message")?.takeIf { it.isNotBlank() }
                    ?: "Gemini request failed (HTTP $status)"
                throw GeminiException(message)
            }

            val answer = extractOutputText(json)
            if (answer.isBlank()) {
                throw GeminiException("Gemini returned no text. Please try again.")
            }
            answer
        } catch (cancelled: CancellationException) {
            runCatching { connection.disconnect() }
            throw cancelled
        } finally {
            cancelHook?.dispose()
            connection.disconnect()
        }
    }

    private fun extractOutputText(response: JSONObject): String {
        response.optString("output_text").takeIf { it.isNotBlank() }?.let { return it.trim() }

        val collected = StringBuilder()
        val outputs = response.optJSONArray("outputs") ?: JSONArray()
        for (index in 0 until outputs.length()) {
            val output = outputs.optJSONObject(index) ?: continue
            if (output.optString("type").equals("text", ignoreCase = true)) {
                output.optString("text").takeIf { it.isNotBlank() }?.let {
                    if (collected.isNotEmpty()) collected.append('\n')
                    collected.append(it)
                }
            }
            val content = output.optJSONArray("content") ?: continue
            for (partIndex in 0 until content.length()) {
                val part = content.optJSONObject(partIndex) ?: continue
                if (part.optString("type").equals("text", ignoreCase = true)) {
                    part.optString("text").takeIf { it.isNotBlank() }?.let {
                        if (collected.isNotEmpty()) collected.append('\n')
                        collected.append(it)
                    }
                }
            }
        }
        if (collected.isNotEmpty()) return collected.toString().trim()

        val steps = response.optJSONArray("steps") ?: JSONArray()
        for (index in 0 until steps.length()) {
            val step = steps.optJSONObject(index) ?: continue
            val type = step.optString("type")
            if (type != "model_output") continue
            val content = step.optJSONArray("content") ?: continue
            for (partIndex in 0 until content.length()) {
                val part = content.optJSONObject(partIndex) ?: continue
                if (part.optString("type") == "text") {
                    val value = part.optString("text")
                    if (value.isNotBlank()) {
                        if (collected.isNotEmpty()) collected.append('\n')
                        collected.append(value)
                    }
                }
            }
        }
        return collected.toString().trim()
    }

    suspend fun test(): String = generate("Reply with exactly: KayAI connection successful.")

    companion object {
        const val DEFAULT_MODEL = "gemini-3.5-flash-lite"
        private const val INTERACTIONS_ENDPOINT =
            "https://generativelanguage.googleapis.com/v1beta/interactions"
        private const val MAX_CONTEXT_TURNS = 20
        private const val MAX_INPUT_CHARS = 60_000
    }
}

class GeminiException(message: String) : Exception(message)
