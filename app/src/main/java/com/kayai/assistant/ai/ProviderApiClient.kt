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

/**
 * BYOK provider router. Compatible providers use their documented OpenAI-style
 * chat-completions endpoint. Credentials stay in SecureSecretStore on-device.
 */
enum class AiProvider(
    val id: String,
    val title: String,
    val baseUrl: String,
    val defaultModel: String,
    val freeTierNote: String? = null,
    val keyUrl: String = "",
    val supportsVision: Boolean = false,
    val supportsTools: Boolean = false,
    val supportsStreaming: Boolean = true,
    val costTier: String = "paid",
) {
    GEMINI("gemini", "Google Gemini", "", GeminiClient.DEFAULT_MODEL, "Free Gemini API tier with model-specific quotas.", "https://aistudio.google.com/app/apikey",
        supportsVision = true, supportsTools = true, costTier = "free tier"),
    OPENAI("openai", "OpenAI", "https://api.openai.com/v1", "gpt-4.1-mini", null, "https://platform.openai.com/api-keys",
        supportsTools = true),
    OPENROUTER("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", "openrouter/free", "Free model routing; 50 free requests/day on free variants for accounts below the credit threshold.", "https://openrouter.ai/keys",
        supportsVision = false, costTier = "free/paid"),
    DEEPSEEK("deepseek", "DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat", null, "https://platform.deepseek.com/api_keys"),
    GROQ("groq", "Groq", "https://api.groq.com/openai/v1", "openai/gpt-oss-120b", "Free developer tier with model-specific daily and per-minute limits.", "https://console.groq.com/keys",
        costTier = "free tier"),
    TOGETHER("together", "Together AI", "https://api.together.xyz/v1", "meta-llama/Llama-3.3-70B-Instruct-Turbo", null, "https://api.together.ai/settings/api-keys"),
    MISTRAL("mistral", "Mistral", "https://api.mistral.ai/v1", "mistral-small-latest", null, "https://console.mistral.ai/api-keys/"),
    XAI("xai", "xAI", "https://api.x.ai/v1", "grok-3-mini", null, "https://console.x.ai/"),
    NVIDIA("nvidia", "NVIDIA NIM", "https://integrate.api.nvidia.com/v1", "nvidia/nemotron-3.5-lightning-30b-a3b", "Free NVIDIA Developer prototyping access; per-model limits can apply.", "https://build.nvidia.com/",
        supportsVision = true, costTier = "free tier"),
    DEEPINFRA("deepinfra", "DeepInfra", "https://api.deepinfra.com/v1/openai", "meta-llama/Meta-Llama-3.1-8B-Instruct", null, "https://deepinfra.com/dash/api_keys",
        supportsVision = true);

    companion object {
        fun fromId(value: String?): AiProvider =
            entries.firstOrNull { it.id == value?.trim()?.lowercase() } ?: GEMINI

        /** Capability-filtered fallback candidates; only compatible providers are returned. */
        fun compatibleFallbacks(failed: AiProvider, needVision: Boolean = false): List<AiProvider> =
            entries.filter { it != failed && (!needVision || it.supportsVision) }
    }
}

class ProviderApiClient(
    private val provider: AiProvider,
    private val apiKey: String,
    private val model: String = provider.defaultModel
) {
    init {
        require(provider != AiProvider.GEMINI) { "Use GeminiClient for Gemini." }
        require(apiKey.isNotBlank()) { "API key is required for ${provider.title}." }
        if (provider == AiProvider.NVIDIA) {
            require(apiKey.trim().startsWith("nvapi-")) {
                "NVIDIA key format is invalid. Create a hosted API key at build.nvidia.com; it normally starts with nvapi-. An NGC key is not interchangeable."
            }
        }
        require(model.matches(Regex("[a-zA-Z0-9._:/-]{1,160}"))) { "Invalid model ID." }
    }

    suspend fun generate(history: List<GeminiTurn>): String = withContext(Dispatchers.IO) {
        require(history.isNotEmpty() && history.any { it.role == "user" && it.text.isNotBlank() }) {
            "Conversation cannot be empty."
        }
        val messages = JSONArray()
        history.takeLast(14).forEach { turn ->
            val role = when (turn.role) {
                "user" -> "user"
                "model", "assistant" -> "assistant"
                else -> null
            } ?: return@forEach
            if (turn.text.isNotBlank()) {
                messages.put(JSONObject().put("role", role).put("content", turn.text.take(4_000)))
            }
        }
        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0.7)
            .put("max_tokens", 2048)

        val connection = (URL("${provider.baseUrl}/chat/completions").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 60_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Authorization", "Bearer $apiKey")
            if (provider == AiProvider.OPENROUTER) {
                setRequestProperty("HTTP-Referer", "https://github.com/KayrootYT/KayAI")
                setRequestProperty("X-Title", "KayAI Android")
            }
        }
        val cancelHook = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause != null) runCatching { connection.disconnect() }
        }
        try {
            coroutineContext.ensureActive()
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            coroutineContext.ensureActive()
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { reader -> reader.readText() }
            }.orEmpty()
            coroutineContext.ensureActive()
            val json = runCatching { JSONObject(body) }.getOrNull()
                ?: throw ProviderApiException("${provider.title} returned an unreadable response (HTTP $status).")
            if (status !in 200..299) {
                val providerMessage = json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                val message = when (status) {
                    401 -> if (provider == AiProvider.NVIDIA) "NVIDIA authentication failed (401). Re-save the nvapi- key from build.nvidia.com under NVIDIA. Check that it is active and belongs to the NVIDIA API Catalog; changing model ID cannot repair an invalid key." else "Authentication failed (401). Recheck the API key saved for ${provider.title}; provider keys are separate and are never reused when switching providers."
                    403 -> "Access denied (403). This key/account may not have access to the selected model."
                    404 -> "Model or endpoint not found (404). Check the exact model ID in the provider current model catalog."
                    else -> providerMessage ?: "Request failed (HTTP $status)."
                }
                throw ProviderApiException("${provider.title}: $message")
            }
            val answer = json.optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")?.opt("content")
                ?.let { value ->
                    when (value) {
                        is String -> value
                        is JSONArray -> buildString {
                            for (i in 0 until value.length()) {
                                val part = value.optJSONObject(i)
                                part?.optString("text")?.takeIf { it.isNotBlank() }?.let {
                                    if (isNotEmpty()) append('\n')
                                    append(it)
                                }
                            }
                        }
                        else -> ""
                    }
                }?.toString()?.trim().orEmpty()
            if (answer.isBlank()) throw ProviderApiException("${provider.title} returned no text.")
            answer
        } catch (cancelled: CancellationException) {
            runCatching { connection.disconnect() }
            throw cancelled
        } finally {
            cancelHook?.dispose()
            connection.disconnect()
        }
    }

    suspend fun test(): String = generate(listOf(GeminiTurn("user", "Reply with exactly: KayAI connection successful.")))
}

class ProviderApiException(message: String) : Exception(message)
