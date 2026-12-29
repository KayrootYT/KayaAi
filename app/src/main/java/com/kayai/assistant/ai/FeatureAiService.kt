package com.kayai.assistant.ai

import android.content.Context
import com.kayai.assistant.LocalSkills
import com.kayai.assistant.data.ChatStore
import com.kayai.assistant.data.StoredMessage
import com.kayai.assistant.security.SecureSecretStore
import com.kayai.assistant.voice.LocalVoiceLearningStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal data class KayaConversationReply(
    val text: String,
    val style: KayAiSpeechStyle,
    val actionNotes: List<String> = emptyList(),
    val plan: KayAiAgentPlanner.Plan,
    val durationMs: Long,
    val webSources: List<KayaWebResult> = emptyList()
)

/** Shared BYOK entry point uniting Mind, Memory, Skills, Style Learning, Emotions, and Phone Actions. */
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
            val result = callProvider(provider, key, preferences, turns, webSearch = false)
            val answer = result.trim().takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("The selected AI provider returned an empty response.")
            runtime.record(provider.id, plan, startedAt, success = true)
            answer
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            runtime.record(provider.id, plan, startedAt, success = false)
            throw error
        }
    }

    /**
     * Unified conversation pipeline used by Chat, Voice (JarvisScreen), and Overlay.
     * - Loads shared history, memories, skills, soul, and learned speaking style.
     * - Parses & executes [[KAYA_ACTION:...]] tags safely (always stripped from text).
     * - Parses & strips [[KAYA_EMOTION:...]] tags into speech style.
     * - Records user phrasing for opt-in self-learning when enabled.
     * - Persists turns to shared [ChatStore] so Chat & Voice remember each other.
     */
    internal suspend fun converse(
        context: Context,
        userText: String,
        persistToChatStore: Boolean = true
    ): KayaConversationReply {
        val cleanInput = userText.trim()
        require(cleanInput.isNotEmpty()) { "Message cannot be empty." }
        val appContext = context.applicationContext
        if (KayaAgentLoop.isInterruptCommand(cleanInput)) {
            KayaScreenTaskState.cancel()
            KayaScreenTaskState.persist(appContext)
            if (persistToChatStore) ChatStore(appContext).append(StoredMessage(System.currentTimeMillis(), cleanInput, true, System.currentTimeMillis()))
            return KayaConversationReply(
                text = "Current screen task stop kar diya.",
                style = KayAiSpeechStyle.NEUTRAL,
                plan = KayAiAgentPlanner.plan(cleanInput),
                durationMs = 0L,
            )
        }
        val chatStore = ChatStore(appContext)
        val priorHistory = chatStore.load().takeLast(20).map { msg ->
            GeminiTurn(if (msg.fromUser) "user" else "model", KayAiEmotionEngine.stripLeadingTag(msg.text))
        }
        val requestHistory = (priorHistory + GeminiTurn("user", cleanInput)).takeLast(22)
        val startedAt = System.currentTimeMillis()
        val plan = KayAiAgentPlanner.plan(cleanInput)

        val (rawResponse, webSources) = generateConversationResponseWithSources(appContext, requestHistory)
        val taskKind = KayaTaskTemplates.kind(cleanInput)
        if (taskKind != KayaTaskTemplates.Kind.GENERIC) {
            val reviewLines = webSources.take(6).map { source ->
                source.title.take(140) + if (source.snippet.isNotBlank()) " — " + source.snippet.take(180) else ""
            }
            KayaReviewStore.save(
                appContext,
                taskKind.name,
                if (taskKind == KayaTaskTemplates.Kind.TRIP) "Trip plan review" else "Shopping comparison",
                reviewLines.ifEmpty { listOf("Details reviewed. Final booking/order requires explicit confirmation.") }
            )
            webSources.take(8).forEach { source ->
                if (KayaResultStore.isSafePublicResult(source.url)) {
                    KayaResultStore.add(appContext, taskKind.name, source.title, source.snippet, source.url)
                }
            }
        }
        // Cancellation is cooperative: the HTTP layer disconnects the socket on cancel, and we
        // must never run actions or persist chat turns for an interrupted/stale voice turn.
        coroutineContext.ensureActive()
        val actionParsed = KayAiActionEngine.parse(rawResponse)
        val emotionParsed = KayAiEmotionEngine.interpret(actionParsed.text)
        coroutineContext.ensureActive()
        val agentStartedAt = System.currentTimeMillis()
        var agentCycle = 1
        var actionNotes = KayAiActionEngine.executeAll(appContext, actionParsed.actions, cleanInput, finishTask = false)
        while (
            KayaScreenTaskState.snapshot().status == "Running" &&
            KayaAgentLoop.shouldContinue(agentCycle, agentStartedAt, System.currentTimeMillis(), KayaScreenTaskState.cancelled)
        ) {
            agentCycle++
            coroutineContext.ensureActive()
            // One more bounded replan cycle: the current screen snapshot is included in
            // buildSystemContext on the next provider call. This loop never bypasses confirmation.
            val screenNow = runCatching {
                com.kayai.assistant.KayAiAccessibilityService.instance?.captureScreenContext(1_100).orEmpty()
            }.getOrDefault("")
            if (screenNow.isBlank()) break
            val replanHistory = requestHistory + GeminiTurn("user", "Continue this screen task only: $cleanInput. Current screen: $screenNow")
            val replanRaw = generateConversationResponseWithSources(appContext, replanHistory).first
            val replanParsed = KayAiActionEngine.parse(replanRaw)
            if (replanParsed.actions.isEmpty()) break
            actionNotes = actionNotes + KayAiActionEngine.executeAll(appContext, replanParsed.actions, cleanInput, finishTask = false)
        }
        val loopStatus = KayaScreenTaskState.snapshot()
        if (loopStatus.status == "Running") {
            val failed = actionNotes.any { it.contains("fail", ignoreCase = true) || it.contains("nahi mila", ignoreCase = true) }
            KayaScreenTaskState.finish(!failed)
            KayaScreenTaskState.persist(appContext)
        }
        coroutineContext.ensureActive()
        // Kaya persona layer: forbidden-line cleanup, serious-moment safety line,
        // gradual mood tracking, and a guaranteed leading [mood:level] tag on every reply.
        val baseText = KayaPersonaTracker.sanitizeProgress(
            KayaPersonaTracker.sanitizeForbidden(emotionParsed.text)
        ).ifBlank {
            actionNotes.firstOrNull() ?: "Theek hai."
        }
        val personaStyle = KayaPersonaTracker.adjust(appContext, cleanInput, emotionParsed.style)
        val finalText = KayAiEmotionEngine.stripLeadingTag(
            KayaPersonaTracker.applyTag(
                KayaPersonaTracker.ensureSafetyLine(baseText, cleanInput),
                personaStyle,
            )
        )

        // Self-learning: save user phrasing when auto-learning is turned on.
        runCatching { LocalVoiceLearningStore(appContext).recordApprovedTranscript(cleanInput) }

        // Keep Chat, Voice, and Overlay sharing one continuous conversation memory.
        if (persistToChatStore) {
            coroutineContext.ensureActive()
            val now = System.currentTimeMillis()
            runCatching {
                chatStore.append(StoredMessage(now, cleanInput, true, now))
                chatStore.append(StoredMessage(now + 1, finalText, false, now + 1))
            }
        }

        return KayaConversationReply(
            text = finalText,
            style = personaStyle,
            actionNotes = actionNotes,
            plan = plan,
            durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0),
            webSources = webSources
        )
    }

    suspend fun generateConversationResponse(context: Context, history: List<GeminiTurn>): String =
        generateConversationResponseWithSources(context, history).first

    suspend fun generateConversationResponseWithSources(
        context: Context,
        history: List<GeminiTurn>
    ): Pair<String, List<KayaWebResult>> {
        require(history.isNotEmpty() && history.any { it.role == "user" && it.text.isNotBlank() }) {
            "Voice conversation is empty."
        }
        val appContext = context.applicationContext
        val preferences = appContext.getSharedPreferences("kayai_ai_settings", Context.MODE_PRIVATE)
        val provider = AiProvider.fromId(preferences.getString("provider_id", "gemini"))
        val secretName = if (provider == AiProvider.GEMINI) "gemini.api_key" else "provider.${provider.id}.api_key"
        val key = SecureSecretStore(appContext).get(secretName)
            ?: throw IllegalStateException("No API key is saved for ${provider.title}. Configure it in Settings first.")
        val boundedHistory = history.takeLast(24).map { turn ->
            if (turn.role == "user") turn.copy(text = turn.text.take(8_000))
            else turn.copy(text = turn.text.take(4_000))
        }.toMutableList()
        val latestUserIndex = boundedHistory.indexOfLast { it.role == "user" }
        val runtime = KayAiAgentRuntime(appContext)
        val spokenText = if (latestUserIndex >= 0) boundedHistory[latestUserIndex].text else ""
        val latestUserText = LocalSkills.expand(appContext, spokenText)
        val previousUserTexts = boundedHistory.dropLast(1).filter { it.role == "user" }.map { it.text }
        val liveSearchQuery = KayaWebSearch.contextualSearchQuery(previousUserTexts, latestUserText)
        val research = spokenText.trim().startsWith("research ", true)
        if (research && provider != AiProvider.GEMINI) {
            // Fall through to key-less web search below instead of blocking the user.
        }
        val plan = KayAiAgentPlanner.plan(latestUserText)
        val brainContext = runtime.buildSystemContext(latestUserText)
        // Auto web search: latest/current questions (or location follow-ups to a live request)
        // search the internet key-lessly and ground the answer. Never answer current facts from guesses.
        val shouldFetchLiveInfo = KayaWebSearch.shouldSearch(liveSearchQuery) || research
        val locationContext = if (
            latestUserText.contains("temperature", true) ||
            latestUserText.contains("weather", true) ||
            latestUserText.contains("mausam", true) ||
            latestUserText.contains("तापमान")
        ) runCatching {
            com.kayai.assistant.device.KayaLocationContext.describe(appContext)
        }.getOrDefault("") else ""
        val groundedSearchQuery = if (locationContext.isBlank()) liveSearchQuery
        else "$liveSearchQuery current local weather at $locationContext"
        val webResults = if (shouldFetchLiveInfo) {
            runCatching { KayaWebSearch.search(groundedSearchQuery) }.getOrDefault(emptyList())
        } else emptyList()
        val webContext = when {
            webResults.isNotEmpty() -> KayaWebSearch.formatForBrain(webResults)
            shouldFetchLiveInfo -> """[LIVE WEB LOOKUP FAILED: no verifiable search results were retrieved for this request. Do not guess or invent current weather, prices, scores, news, opening hours, or other live facts. Tell the user clearly that live information could not be verified and ask for a location if the query needs one.]"""
            else -> ""
        }
        if (latestUserIndex >= 0) {
            val suffix = if (webContext.isBlank()) "" else "\n\n$webContext"
            boundedHistory[latestUserIndex] = boundedHistory[latestUserIndex].copy(
                text = "$brainContext$suffix\n\nUser said: $latestUserText"
            )
        }
        val startedAt = System.currentTimeMillis()
        return try {
            val firstResponse = callProvider(provider, key, preferences, boundedHistory, webSearch = research)
            var answer = firstResponse.trim().takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("The selected AI provider returned an empty response.")

            // Some models answer a live voice request with only a filler such as
            // "Ruko, abhi batati hoon" and never provide the requested result.
            // Ask once more for the actual answer before returning anything to TTS.
            if (KayaPersonaTracker.isProgressOnly(answer)) {
                val retryHistory = boundedHistory.toMutableList().apply {
                    add(
                        GeminiTurn(
                            "user",
                            "Your previous response only acknowledged the request. Do the actual task now and give the completed answer. Do not say 'wait', 'one moment', 'let me check', or any other progress update. If current information cannot be verified from the supplied context, clearly say so."
                        )
                    )
                }
                val retryResponse = callProvider(provider, key, preferences, retryHistory, webSearch = research)
                answer = retryResponse.trim().takeIf { it.isNotBlank() }
                    ?: throw IllegalStateException("The selected AI provider returned an empty response after retry.")
                if (KayaPersonaTracker.isProgressOnly(answer)) {
                    throw IllegalStateException("AI provider returned only a progress message twice; no completed answer was received.")
                }
            }

            runtime.record(provider.id, plan, startedAt, success = true)
            answer to webResults
        } catch (cancelled: CancellationException) {
            throw cancelled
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
        val result = callProvider(provider, key, preferences, turns, webSearch = false)
        return result.trim().takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("The selected AI provider returned an empty response.")
    }

    private suspend fun callProvider(
        provider: AiProvider,
        key: String,
        preferences: android.content.SharedPreferences,
        turns: List<GeminiTurn>,
        webSearch: Boolean
    ): String {
        val model = preferences.getString("model_id.${provider.id}", provider.defaultModel)
            ?.takeIf { it.isNotBlank() } ?: provider.defaultModel
        return if (provider == AiProvider.GEMINI) {
            GeminiClient(key, model, webSearch).generate(turns)
        } else {
            ProviderApiClient(provider, key, model).generate(turns)
        }
    }
}
