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
        persistToChatStore: Boolean = true,
        onProgress: (String) -> Unit = {}
    ): KayaConversationReply {
        val cleanInput = userText.trim()
        require(cleanInput.isNotEmpty()) { "Message cannot be empty." }
        val appContext = context.applicationContext
        if (KayaAgentLoop.isInterruptCommand(cleanInput)) {
            KayaScreenTaskState.cancel()
            KayaScreenTaskState.persist(appContext)
            runCatching { KayaTaskTodoState.clear(appContext) }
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
        // A fresh request starts a fresh checklist; an in-flight task or explicit
        // "continue/next" request keeps the existing plan for the agent loop.
        runCatching {
            val lowerInput = cleanInput.lowercase()
            val continuation = listOf("continue", "aage", "next", "baaki", "jari", "carry on", "resume")
                .any { lowerInput.startsWith(it) }
            if (!continuation && KayaScreenTaskState.snapshot().status != "Running") {
                KayaTaskTodoState.clear(appContext)
            }
        }

        val pendingSkill = KayaSkillConfirmationGate.current()
        if (pendingSkill != null) {
            when (KayaSkillConfirmationGate.classify(cleanInput, pendingSkill)) {
                KayaSkillConfirmationGate.Reply.CONFIRM -> {
                    KayaSkillConfirmationGate.clear()
                    coroutineContext.ensureActive()
                    val skill = runCatching { LocalSkills.findSkillById(appContext, pendingSkill.skillId) }.getOrNull()
                    val notes: List<String>
                    val text: String
                    if (skill == null || !skill.enabled) {
                        notes = listOf("Skill ab enabled/available nahi hai, isliye action nahi chalaya.")
                        text = "Ye skill ab enabled nahi hai, isliye action cancel kar diya."
                    } else {
                        onProgress("Confirmed skill action chala rahi hoon…")
                        notes = KayAiActionEngine.executeAll(
                            appContext,
                            pendingSkill.actions,
                            pendingSkill.userRequest,
                            finishTask = true,
                            activeSkill = skill,
                            skillConfirmed = true,
                        )
                        text = if (notes.isEmpty()) "Ho gaya." else notes.joinToString(" ").take(1_200)
                    }
                    if (persistToChatStore) {
                        val now = System.currentTimeMillis()
                        runCatching {
                            chatStore.append(StoredMessage(now, cleanInput, true, now))
                            chatStore.append(StoredMessage(now + 1, text, false, now + 1))
                        }
                    }
                    return KayaConversationReply(
                        text = text,
                        style = KayAiSpeechStyle.NEUTRAL,
                        actionNotes = notes.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(10),
                        plan = plan,
                        durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0),
                    )
                }
                KayaSkillConfirmationGate.Reply.CANCEL -> {
                    KayaSkillConfirmationGate.clear()
                    val text = "Theek hai, cancel kar diya."
                    if (persistToChatStore) {
                        val now = System.currentTimeMillis()
                        runCatching {
                            chatStore.append(StoredMessage(now, cleanInput, true, now))
                            chatStore.append(StoredMessage(now + 1, text, false, now + 1))
                        }
                    }
                    return KayaConversationReply(
                        text = text,
                        style = KayAiSpeechStyle.NEUTRAL,
                        plan = plan,
                        durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0),
                    )
                }
                else -> KayaSkillConfirmationGate.clear()
            }
        }

        onProgress("Soch rahi hoon…")
        val (rawResponse, webSources) = generateConversationResponseWithSources(appContext, requestHistory, onProgress)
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
        val activeSkill = runCatching { LocalSkills.matchSkill(appContext, cleanInput) }.getOrNull()
        val emotionParsed = KayAiEmotionEngine.interpret(actionParsed.text)
        coroutineContext.ensureActive()
        val agentStartedAt = System.currentTimeMillis()
        var agentCycle = 1
        if (actionParsed.actions.isNotEmpty()) onProgress("Phone action chala rahi hoon…")
        var actionNotes = KayAiActionEngine.executeAll(
            appContext, actionParsed.actions, cleanInput, finishTask = false, activeSkill = activeSkill
        )
        val skillGatePending = activeSkill != null &&
            KayaSkillConfirmationGate.pendingFor(cleanInput, activeSkill.id) != null
        while (
            !skillGatePending &&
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
            onProgress("Agli screen step chal rahi hoon…")
            val replanRaw = generateConversationResponseWithSources(appContext, replanHistory, onProgress).first
            val replanParsed = KayAiActionEngine.parse(replanRaw)
            if (replanParsed.actions.isEmpty()) break
            actionNotes = actionNotes + KayAiActionEngine.executeAll(
                appContext, replanParsed.actions, cleanInput, finishTask = false, activeSkill = activeSkill
            )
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
        var candidateText = if (skillGatePending && activeSkill != null) {
            "Skill '${activeSkill.name}' ko call, message, email ya delete jaisa step karna hai. " +
                "Pehle confirm karo — \"haan\" bolo to main aage badhun, ya \"cancel\" bolo."
        } else KayaPersonaTracker.sanitizeForbidden(emotionParsed.text)
        // Tool-using agent loop: after real phone actions run, feed the observations
        // back to the model so the user gets a completed final answer, not "wait".
        val hasProblemNotes = actionNotes.any { note ->
            val lower = note.lowercase()
            lower.contains("nahi") || lower.contains("fail") || lower.contains("blocked") ||
                lower.contains("off hai") || lower.contains("safe/clear") || lower.contains("invalid")
        }
        if (actionNotes.isNotEmpty() &&
            (candidateText.isBlank() || KayaPersonaTracker.isProgressOnly(candidateText) || hasProblemNotes)
        ) {
            onProgress("Final answer taiyaar kar rahi hoon…")
            val observed = completeWithObservation(
                appContext,
                requestHistory,
                "User request: $cleanInput\n" + actionNotes.joinToString("\n") { "- $it" }
            )
            if (observed.isNotBlank()) candidateText = observed
        }
        val strippedCandidate = KayaPersonaTracker.stripProgress(candidateText)
        val baseText = if (strippedCandidate.isNotBlank()) {
            strippedCandidate
        } else if (actionNotes.isNotEmpty()) {
            actionNotes.joinToString(". ").take(1_200)
        } else {
            KayaPersonaTracker.sanitizeProgress(candidateText)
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
            actionNotes = actionNotes.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(10),
            plan = plan,
            durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0),
            webSources = webSources
        )
    }

    suspend fun generateConversationResponse(context: Context, history: List<GeminiTurn>): String =
        generateConversationResponseWithSources(context, history).first

    suspend fun generateConversationResponseWithSources(
        context: Context,
        history: List<GeminiTurn>,
        onProgress: (String) -> Unit = {}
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
        val activeSkill = runCatching { LocalSkills.matchSkill(appContext, spokenText) }.getOrNull()
        val latestUserText = LocalSkills.expand(appContext, spokenText)
        val previousUserTexts = boundedHistory.dropLast(1).filter { it.role == "user" }.map { it.text }
        val liveSearchQuery = KayaWebSearch.contextualSearchQuery(previousUserTexts, latestUserText)
        val research = spokenText.trim().startsWith("research ", true)
        if (research && provider != AiProvider.GEMINI) {
            // Fall through to key-less web search below instead of blocking the user.
        }
        val plan = KayAiAgentPlanner.plan(latestUserText)
        val brainContext = runtime.buildSystemContext(latestUserText, activeSkill)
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
        var webResults = if (shouldFetchLiveInfo) {
            onProgress("Web par check kar rahi hoon…")
            searchSafely(groundedSearchQuery)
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
            var answer = callProvider(provider, key, preferences, boundedHistory, webSearch = research).trim()
            var retries = 0
            // Agentic recovery: if the model only promised "wait/check karke batata hoon"
            // (no real action tags), run a live lookup if needed and force a final answer.
            while (
                retries < MAX_PROGRESS_RETRIES &&
                answer.isNotBlank() &&
                KayaPersonaTracker.isProgressOnly(answer) &&
                KayAiActionEngine.parse(answer).actions.isEmpty()
            ) {
                retries++
                if (webResults.isEmpty() && retries == 1) {
                    onProgress("Web par check kar rahi hoon…")
                    val found = searchSafely(liveSearchQuery)
                    if (found.isNotEmpty()) webResults = found
                }
                onProgress("Result verify kar rahi hoon…")
                val correction = buildString {
                    if (webResults.isNotEmpty()) appendLine(KayaWebSearch.formatForBrain(webResults))
                    appendLine(
                        "[FINAL ANSWER REQUIRED NOW] Pichhla jawab sirf progress narration tha: '${answer.take(180)}'. " +
                            "Tumhare paas background worker nahi hai — abhi isi reply mein final answer do. " +
                            "Agar live info mil gayi hai to seedha result batao. Agar verify nahi ho saki to " +
                            "saaf batao ki verify nahi ho paya aur jo pakka pata hai wahi batao. " +
                            "'Wait', 'ruko', 'check karke batata hoon', 'dekh kar batati hoon' jaise shabd bilkul mat likho."
                    )
                }
                val retryHistory = boundedHistory + GeminiTurn("model", answer) + GeminiTurn("user", correction)
                val retried = callProvider(provider, key, preferences, retryHistory, webSearch = research).trim()
                if (retried.isNotBlank()) answer = retried
            }
            val finalAnswer = answer.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("The selected AI provider returned an empty response.")
            runtime.record(provider.id, plan, startedAt, success = true)
            finalAnswer to webResults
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

    /** After real tool/action results, ask the brain for a short completed final answer. */
    private suspend fun completeWithObservation(
        appContext: Context,
        history: List<GeminiTurn>,
        observation: String
    ): String {
        val preferences = appContext.getSharedPreferences("kayai_ai_settings", Context.MODE_PRIVATE)
        val provider = AiProvider.fromId(preferences.getString("provider_id", "gemini"))
        val secretName = if (provider == AiProvider.GEMINI) "gemini.api_key" else "provider.${provider.id}.api_key"
        val key = SecureSecretStore(appContext).get(secretName) ?: return ""
        val turns = history.takeLast(18) + GeminiTurn(
            "user",
            "Phone/tool results (real observations from just now):\n${observation.take(2_500)}\n\n" +
                "Ab user ko seedha final answer do jo in results par based ho. " +
                "Jo steps sach mein hue unhi ko confirm karo; jo fail/reject/block hua use saaf batao — " +
                "jhoothi success claim mat karo. Progress narration ('wait', 'check karke batata hoon'), " +
                "action tags ya tags mat likho."
        )
        return try {
            callProvider(provider, key, preferences, turns, webSearch = false).trim()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            ""
        }
    }

    private suspend fun searchSafely(query: String): List<KayaWebResult> = try {
        KayaWebSearch.search(query)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        emptyList()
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
        suspend fun request(): String = if (provider == AiProvider.GEMINI) {
            GeminiClient(key, model, webSearch).generate(turns)
        } else {
            ProviderApiClient(provider, key, model).generate(turns)
        }
        return try {
            request()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: java.io.IOException) {
            // One automatic retry for transient network drops/timeouts, never for auth/HTTP errors.
            kotlinx.coroutines.delay(700L)
            request()
        }
    }

    private const val MAX_PROGRESS_RETRIES = 2
}
