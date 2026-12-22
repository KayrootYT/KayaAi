package com.kayai.assistant.ai

import android.content.Context
import com.kayai.assistant.security.SecureSecretStore
import com.kayai.assistant.voice.LocalVoiceLearningStore

/** Shared BYOK entry point for non-chat AI tools. */
object FeatureAiService {
    suspend fun generateResponse(context: Context, prompt: String): String {
        require(prompt.isNotBlank()) { "Enter a request first." }
        val appContext = context.applicationContext
        val preferences = appContext.getSharedPreferences("kayai_ai_settings", Context.MODE_PRIVATE)
        val provider = AiProvider.fromId(preferences.getString("provider_id", "gemini"))
        val secretName = if (provider == AiProvider.GEMINI) "gemini.api_key" else "provider.${provider.id}.api_key"
        val key = SecureSecretStore(appContext).get(secretName)
            ?: throw IllegalStateException("No API key is saved for ${provider.title}. Configure it in Settings first.")
        val runtime = KayAiAgentRuntime(appContext)
        val plan = KayAiAgentPlanner.plan(prompt)
        val enrichedPrompt = runtime.prepareUserText(prompt.trim().take(8_000), plan)
        val startedAt = System.currentTimeMillis()
        return try {
            val turns = listOf(GeminiTurn("user", enrichedPrompt))
            val result = if (provider == AiProvider.GEMINI) {
                GeminiClient(key, preferences.getString("model_id.${provider.id}", provider.defaultModel)
                ?.takeIf { it.isNotBlank() } ?: provider.defaultModel).generate(turns)
            } else {
                ProviderApiClient(provider, key, preferences.getString("model_id.${provider.id}", provider.defaultModel)
                ?.takeIf { it.isNotBlank() } ?: provider.defaultModel).generate(turns)
            }
            val answer = result.trim().takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("The selected AI provider returned an empty response.")
            runtime.record(provider.id, plan, startedAt, success = true)
            answer
        } catch (error: Throwable) {
            runtime.record(provider.id, plan, startedAt, success = false)
            throw error
        }
    }

    suspend fun generateConversationResponse(context: Context, history: List<GeminiTurn>): String {
        require(history.isNotEmpty() && history.any { it.role == "user" && it.text.isNotBlank() }) {
            "Voice conversation is empty."
        }
        val appContext = context.applicationContext
        val preferences = appContext.getSharedPreferences("kayai_ai_settings", Context.MODE_PRIVATE)
        val provider = AiProvider.fromId(preferences.getString("provider_id", "gemini"))
        val secretName = if (provider == AiProvider.GEMINI) "gemini.api_key" else "provider.${provider.id}.api_key"
        val key = SecureSecretStore(appContext).get(secretName)
            ?: throw IllegalStateException("No API key is saved for ${provider.title}. Configure it in Settings first.")
        val selectedModel = preferences.getString("model_id.${provider.id}", provider.defaultModel)
            ?.takeIf { it.isNotBlank() } ?: provider.defaultModel
        val voiceProfile = KayAiVoiceProfile.instructions(appContext)
        val boundedHistory = history.takeLast(24).map { turn ->
            if (turn.role == "user") turn.copy(text = turn.text.take(8_000))
            else turn.copy(text = turn.text.take(4_000))
        }.toMutableList()
        val latestUserIndex = boundedHistory.indexOfLast { it.role == "user" }
        val runtime = KayAiAgentRuntime(appContext)
        val spokenText = if (latestUserIndex >= 0) boundedHistory[latestUserIndex].text else ""
        val latestUserText = com.kayai.assistant.LocalSkills.expand(appContext, spokenText)
        val research = spokenText.trim().startsWith("research ", true)
        if (research && provider != AiProvider.GEMINI) return "Web research ke liye Settings me Gemini chuniye."
        val plan = KayAiAgentPlanner.plan(latestUserText)
        val memoryAwareRequest = runtime.prepareUserText(latestUserText, plan)
        if (latestUserIndex >= 0) {
            boundedHistory[latestUserIndex] = boundedHistory[latestUserIndex].copy(
                text = "You are KayAI, a consistent assistant with this voice character: $voiceProfile " +
                    "Listen to the user's latest request and answer it directly. Never repeat or read the user's message back. " +
                    "Keep ordinary replies to 1-3 short sentences; use more detail only when the user explicitly asks. " +
                    "At the very beginning of your response, emit exactly one hidden metadata directive in this format: [[KAYA_EMOTION:JOY:0.6]]. " +
                    "Choose one emotion from NEUTRAL, JOY, SADNESS, ANGER, FRUSTRATION, EXCITEMENT, AFFECTION, PLAYFUL, JEALOUS; intensity must be 0.0 to 1.0. " +
                    "Then write the user-facing answer. Never explain or repeat the directive. Use NEUTRAL when unsure; do not fake strong emotions. " +
                    "Do not narrate that you are an AI or list unrelated capabilities.\n\nUser said: " + memoryAwareRequest
            )
        }
        val startedAt = System.currentTimeMillis()
        return try {
            val result = if (provider == AiProvider.GEMINI) {
                GeminiClient(key, selectedModel, research).generate(boundedHistory)
            } else {
                ProviderApiClient(provider, key, selectedModel).generate(boundedHistory)
            }
            val answer = result.trim().takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("The selected AI provider returned an empty response.")
            runtime.record(provider.id, plan, startedAt, success = true)
            answer
        } catch (error: Throwable) {
            runtime.record(provider.id, plan, startedAt, success = false)
            throw error
        }
    }

    suspend fun generate(context: Context, instruction: String): String {
        require(instruction.isNotBlank()) { "Enter a request first." }
        val appContext = context.applicationContext
        val preferences = appContext.getSharedPreferences("kayai_ai_settings", Context.MODE_PRIVATE)
        val provider = AiProvider.fromId(preferences.getString("provider_id", "gemini"))
        val secretName = if (provider == AiProvider.GEMINI) "gemini.api_key" else "provider.${provider.id}.api_key"
        val key = SecureSecretStore(appContext).get(secretName)
            ?: throw IllegalStateException("No API key is saved for ${provider.title}. Configure it in Settings first.")
        val prompt = "You are KayAI's marketing assistant. Create useful, accurate, non-deceptive marketing material. Do not invent product claims, prices, testimonials, guarantees or statistics. Ask for missing facts instead of making them up.\n\nUser request:\n${instruction.trim().take(8_000)}"
        val turns = listOf(GeminiTurn("user", prompt))
        val result = if (provider == AiProvider.GEMINI) {
            GeminiClient(key, preferences.getString("model_id.${provider.id}", provider.defaultModel)
                ?.takeIf { it.isNotBlank() } ?: provider.defaultModel).generate(turns)
        } else {
            ProviderApiClient(provider, key, preferences.getString("model_id.${provider.id}", provider.defaultModel)
                ?.takeIf { it.isNotBlank() } ?: provider.defaultModel).generate(turns)
        }
        return result.trim().takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("The selected AI provider returned an empty response.")
    }
}
