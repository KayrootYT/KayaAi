package com.kayai.assistant.ai

import android.content.Context
import com.kayai.assistant.LocalSkills
import com.kayai.assistant.data.ChatStore
import com.kayai.assistant.data.StoredMessage
import com.kayai.assistant.security.SecureSecretStore
import com.kayai.assistant.voice.LocalVoiceLearningStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
    ): KayaConversationReply = withContext(Dispatchers.IO) {
        // ChatStore load/append decrypts and re-serializes the whole history; running the
        // body on IO keeps that work (and the reply return before TTS) off the main thread.
        // Hard cap so a stuck provider/mission can never spin "thinking" for minutes.
        withTimeoutOrNull(CONVERSE_TIMEOUT_MS) {
            converseInternal(context, userText, persistToChatStore, onProgress)
        } ?: KayaConversationReply(
            text = "Abhi jawab dene me bahut der ho gayi. Thodi der baad phir pucho, ya chhota sawal pucho.",
            style = KayAiSpeechStyle.NEUTRAL,
            plan = KayAiAgentPlanner.plan(userText),
            durationMs = CONVERSE_TIMEOUT_MS,
        )
    }

    private suspend fun converseInternal(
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
        val historyOn = com.kayai.assistant.data.KayaChatHistoryState.isEnabled(appContext)
        val referenceContext = if (historyOn) chatStore.activeReferenceContext() else ""
        val priorHistory = if (historyOn) chatStore.load().takeLast(12).map { msg ->
            GeminiTurn(if (msg.fromUser) "user" else "model", KayAiEmotionEngine.stripLeadingTag(msg.text))
        } else emptyList()
        val refTurns = if (referenceContext.isNotBlank()) {
            listOf(
                GeminiTurn("user", referenceContext),
                GeminiTurn("model", "Theek hai, pichhli chat window ka context yaad hai.")
            )
        } else emptyList()
        val requestHistory = (refTurns + priorHistory + GeminiTurn("user", cleanInput)).takeLast(16)
        val startedAt = System.currentTimeMillis()
        val plan = KayAiAgentPlanner.plan(cleanInput)
        // Direct keyless Indian weather path: answers verified live questions without
        // requiring an LLM API key or inventing data. Explicit "open weather app" requests
        // still go through the normal agent/app path.
        val explicitAppRequest = listOf("weather app", "mausam app", "app khol", "app mein", "browser", "google").any {
            cleanInput.lowercase().contains(it)
        }
        if (!explicitAppRequest && KayaSmartRouter.isWeatherQuery(cleanInput)) {
            onProgress("Weather check kar rahi hoon…")
            val directWeather = com.kayai.assistant.weather.WeatherVoice.answer(appContext, cleanInput)
            if (directWeather.isNotBlank()) {
                if (persistToChatStore) {
                    val now = System.currentTimeMillis()
                    chatStore.append(StoredMessage(now, cleanInput, true, now))
                    chatStore.append(StoredMessage(now + 1, directWeather, false, now + 1))
                }
                return KayaConversationReply(
                    text = directWeather,
                    style = KayAiSpeechStyle.NEUTRAL,
                    plan = plan,
                    durationMs = System.currentTimeMillis() - startedAt,
                )
            }
        }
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
                    val skill = runCatching { withContext(Dispatchers.IO) { LocalSkills.findSkillById(appContext, pendingSkill.skillId) } }.getOrNull()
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

        // Built-in screen macros: deterministic, fast execution for known app workflows
        // (image/video generation, asking ChatGPT/Gemini). A required step failure falls
        // through to the AI agent loop, starting from wherever the screen is now.
        var macroFallbackNote: String? = null
        val builtinMacro = runCatching { KayaBuiltinMacros.match(cleanInput) }.getOrNull()
        if (builtinMacro != null) {
            onProgress("${builtinMacro.macro.name} macro chala rahi hoon…")
            val macroResult = KayaMacroRunner.run(
                context = appContext,
                match = builtinMacro,
                onProgress = { progress -> onProgress(progress) },
            )
            coroutineContext.ensureActive()
            val macro = builtinMacro.macro
            if (macroResult.ok) {
                val paramValue = builtinMacro.params.values.firstOrNull()?.trim().orEmpty()
                val replyText = if (macro.steps.lastOrNull()?.tool == "read_screen_text") {
                    onProgress("Jawab taiyaar kar rahi hoon…")
                    val observed = try {
                        completeWithObservation(
                            appContext,
                            requestHistory,
                            "User request: $cleanInput\nApp screen par dikha jawab (visible text captured from ${macro.name}):\n${macroResult.capturedText.take(3_500)}"
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        ""
                    }
                    observed.ifBlank { macroResult.capturedText.take(1_500) }
                } else {
                    when (macro.name) {
                        "chatgpt image" -> "ChatGPT me image bana kar gallery me save kar di" +
                            if (paramValue.isNotBlank()) " — \"${paramValue.take(90)}\"." else "."
                        "gemini image" -> "Gemini me image bana kar gallery me save kar di" +
                            if (paramValue.isNotBlank()) " — \"${paramValue.take(90)}\"." else "."
                        "gemini video" -> "Gemini me video bana kar save kar diya" +
                            if (paramValue.isNotBlank()) " — \"${paramValue.take(90)}\"." else "."
                        else -> "${macro.name} macro pura ho gaya."
                    }
                }
                val taggedMacro = KayaPersonaTracker.applyTag(
                    KayaPersonaTracker.ensureSafetyLine(replyText, cleanInput),
                    KayAiSpeechStyle.NEUTRAL
                )
                val finalMacroText = KayAiEmotionEngine.stripLeadingTag(taggedMacro)
                if (persistToChatStore) {
                    val now = System.currentTimeMillis()
                    runCatching {
                        chatStore.append(StoredMessage(now, cleanInput, true, now))
                        chatStore.append(StoredMessage(now + 1, finalMacroText, false, now + 1))
                    }
                }
                return KayaConversationReply(
                    text = finalMacroText,
                    style = KayAiSpeechStyle.NEUTRAL,
                    actionNotes = macroResult.notes.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(10),
                    plan = plan,
                    durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0),
                )
            } else if (macroResult.cancelled) {
                val finalMacroText = KayAiEmotionEngine.stripLeadingTag(
                    KayaPersonaTracker.applyTag(
                        KayaPersonaTracker.ensureSafetyLine("Screen task stop kar diya.", cleanInput),
                        KayAiSpeechStyle.NEUTRAL
                    )
                )
                if (persistToChatStore) {
                    val now = System.currentTimeMillis()
                    runCatching {
                        chatStore.append(StoredMessage(now, cleanInput, true, now))
                        chatStore.append(StoredMessage(now + 1, finalMacroText, false, now + 1))
                    }
                }
                return KayaConversationReply(
                    text = finalMacroText,
                    style = KayAiSpeechStyle.NEUTRAL,
                    actionNotes = macroResult.notes.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(10),
                    plan = plan,
                    durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0),
                )
            } else {
                macroFallbackNote = "Built-in macro '${macro.name}' required step fail hua: ${macroResult.failedStep}. " +
                    "Ab AI agent current screen se isi kaam ko continue karega."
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
        val activeSkill = runCatching { withContext(Dispatchers.IO) { LocalSkills.matchSkill(appContext, cleanInput) } }.getOrNull()
        val emotionParsed = KayAiEmotionEngine.interpret(actionParsed.text)
        coroutineContext.ensureActive()
        val agentStartedAt = System.currentTimeMillis()
        if (actionParsed.actions.isNotEmpty()) onProgress("Phone action chala rahi hoon…")
        var actionNotes = KayAiActionEngine.executeAll(
            appContext, actionParsed.actions, cleanInput, finishTask = false, activeSkill = activeSkill
        )
        macroFallbackNote?.let { note -> actionNotes = listOf(note) + actionNotes }
        val skillGatePending = activeSkill != null &&
            KayaSkillConfirmationGate.pendingFor(cleanInput, activeSkill.id) != null
        val firstHadScreenActions = actionParsed.actions.any { KayAiActionEngine.isScreenActionType(it.type) }
        var lastModelText = actionParsed.text.trim()
        // Maya-style mission loop: a reply that only promises to check ("ruko/check karke
        // batati hoon") must not end the turn. Enter the tool loop and force the brain to
        // either call the next action or give a verified answer.
        val promisedOnly = actionParsed.actions.isEmpty() && KayaPersonaTracker.isProgressOnly(lastModelText)
        val needsMission = !skillGatePending && (firstHadScreenActions || promisedOnly)
        if (needsMission) {
            if (promisedOnly) {
                KayaScreenTaskState.start(cleanInput, 1)
                actionNotes = actionNotes + "Pichhla reply sirf progress narration tha; koi tool/action nahi chala."
            }
            val webContextForMission = if (webSources.isNotEmpty()) {
                KayaWebSearch.formatForBrain(webSources).take(2_500)
            } else ""
            // Built once per mission (memories/profile/screen capture), reused every cycle.
            val missionBrainContext = KayAiAgentRuntime(appContext).buildSystemContext(cleanInput, activeSkill)
            var missionCycle = 0
            var progressCorrected = false
            var screenRecoveryAttempts = 0
            while (
                !skillGatePending &&
                System.currentTimeMillis() - startedAt < MISSION_BUDGET_MS &&
                KayaScreenTaskState.snapshot().status == "Running" &&
                KayaAgentLoop.shouldContinue(missionCycle, agentStartedAt, System.currentTimeMillis(), KayaScreenTaskState.cancelled)
            ) {
                missionCycle++
                coroutineContext.ensureActive()
                val screenSnapshot = runCatching {
                    com.kayai.assistant.KayAiAccessibilityService.instance?.readScreenElements(2_200).orEmpty()
                }.getOrDefault("")
                val missionPrompt = buildMissionPrompt(
                    userRequest = cleanInput,
                    notes = actionNotes,
                    screenSnapshot = screenSnapshot,
                    extraContext = webContextForMission,
                    lastReplyWasProgressOnly = lastModelText.isNotBlank() && KayaPersonaTracker.isProgressOnly(lastModelText),
                )
                onProgress(KayaAgentNarration.step.value.ifBlank { "Agli screen step chal rahi hoon…" })
                val stepRaw = try {
                    generateMissionStep(appContext, cleanInput, missionPrompt, activeSkill, missionBrainContext)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    actionNotes = actionNotes + "Replan fail: ${failure.message?.take(160) ?: "provider busy"}"
                    break
                }
                val stepParsed = KayAiActionEngine.parse(stepRaw)
                val stepText = stepParsed.text.trim()
                if (stepParsed.actions.isEmpty()) {
                    if (KayaPersonaTracker.isProgressOnly(stepText) && !progressCorrected) {
                        // One explicit corrective round before giving up on this model turn.
                        progressCorrected = true
                        lastModelText = stepText
                        continue
                    }
                    lastModelText = stepText
                    break
                }
                val stepNotes = KayAiActionEngine.executeAll(
                    appContext, stepParsed.actions, cleanInput, finishTask = false, activeSkill = activeSkill
                )
                actionNotes = actionNotes + stepNotes
                lastModelText = stepText
                if (KayaScreenTaskState.snapshot().status != "Running") break
                // Bounded screen-step recovery: repeated failures must change strategy, then stop
                // honestly instead of burning all 8 mission cycles on the same broken step.
                val stepHadScreenAction = stepParsed.actions.any { KayAiActionEngine.isScreenActionType(it.type) }
                val stepFailed = stepHadScreenAction && stepNotes.any(::isScreenFailureNote)
                if (stepFailed) {
                    screenRecoveryAttempts++
                    if (KayaTaskRecovery.shouldRetry(screenRecoveryAttempts, true)) {
                        actionNotes = actionNotes + when (KayaTaskRecovery.recoveryAction(screenRecoveryAttempts)) {
                            "SCROLL_DOWN" ->
                                "Recovery SCROLL_DOWN: screen step fail hua. SCROLL:DOWN karo ya naya READ_SCREEN lekar visible target dhoondo; wahi fail step repeat mat karo."
                            else ->
                                "Recovery WAIT_AND_RECHECK: step abhi bhi fail ho raha hai. WAIT:1500 karke READ_SCREEN se fresh state dekho; target na mile to exact blocker batao."
                        }
                    } else {
                        actionNotes = actionNotes + "Recovery STOP_AND_REPORT: lagataar $screenRecoveryAttempts screen attempts fail hue, isliye task rok kar user ko exact blocker report karo."
                        break
                    }
                } else if (stepNotes.isNotEmpty()) {
                    screenRecoveryAttempts = 0
                }
            }
        }
        val loopStatus = KayaScreenTaskState.snapshot()
        if (loopStatus.status == "Running") {
            val failed = actionNotes.any {
                it.contains("fail", ignoreCase = true) || it.contains("nahi mila", ignoreCase = true) ||
                    it.contains("nahi ho paya", ignoreCase = true) || it.contains("blocked", ignoreCase = true)
            }
            KayaScreenTaskState.finish(!failed)
            KayaScreenTaskState.persist(appContext)
        }
        coroutineContext.ensureActive()
        // Kaya persona layer: forbidden-line cleanup, serious-moment safety line,
        // gradual mood tracking, and a guaranteed leading [mood:level] tag on every reply.
        val gatedSkill = activeSkill.takeIf { skillGatePending }
        var candidateText = if (gatedSkill != null) {
            "Skill '${gatedSkill.name}' ko call, message, email ya delete jaisa step karna hai. " +
                "Pehle confirm karo — \"haan\" bolo to main aage badhun, ya \"cancel\" bolo."
        } else KayaPersonaTracker.sanitizeForbidden(
            if (needsMission) KayAiEmotionEngine.interpret(lastModelText).text else emotionParsed.text
        )
        val replanFailed = actionNotes.any { it.startsWith("Replan fail", ignoreCase = true) }
        // Tool-using agent loop: after real phone actions run, feed the observations
        // back to the model so the user gets a completed final answer, not "wait".
        val hasProblemNotes = actionNotes.any { note ->
            val lower = note.lowercase()
            lower.contains("nahi") || lower.contains("fail") || lower.contains("blocked") ||
                lower.contains("off hai") || lower.contains("safe/clear") || lower.contains("invalid")
        }
        if (!replanFailed && actionNotes.isNotEmpty() &&
            System.currentTimeMillis() - startedAt < MISSION_BUDGET_MS &&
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
        // A blocked final payment/order/booking step must always surface as a confirmation
        // request, never as the model's optimistic narration.
        actionNotes.firstOrNull { it.startsWith("Final ", ignoreCase = true) && it.contains("blocked", ignoreCase = true) }?.let { note ->
            val label = Regex("'([^']+)'").find(note)?.groupValues?.getOrNull(1) ?: "payment/order"
            candidateText = "Ek final step '$label' pe rok diya. Aage badhne se pehle \"haan\" bolo, ya \"nahi\" bolo to cancel."
        }
        val strippedCandidate = KayaPersonaTracker.stripProgress(candidateText)
        val baseText = if (strippedCandidate.isNotBlank()) {
            strippedCandidate
        } else if (replanFailed) {
            "Abhi AI provider busy hai ya jawab nahi de paya. Thodi der baad phir try karo."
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

    suspend fun generateConversationResponseWithSources(
        context: Context,
        history: List<GeminiTurn>,
        onProgress: (String) -> Unit = {}
    ): Pair<String, List<KayaWebResult>> = withContext(Dispatchers.IO) {
        generateConversationResponseWithSourcesInternal(context, history, onProgress)
    }

    private suspend fun generateConversationResponseWithSourcesInternal(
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
        val boundedHistory = history.takeLast(14).map { turn ->
            if (turn.role == "user") turn.copy(text = turn.text.take(3_000))
            else turn.copy(text = turn.text.take(1_500))
        }.toMutableList()
        val latestUserIndex = boundedHistory.indexOfLast { it.role == "user" }
        val runtime = KayAiAgentRuntime(appContext)
        val spokenText = if (latestUserIndex >= 0) boundedHistory[latestUserIndex].text else ""
        val activeSkill = runCatching { withContext(Dispatchers.IO) { LocalSkills.matchSkill(appContext, spokenText) } }.getOrNull()
        val latestUserText = LocalSkills.expand(appContext, spokenText)
        val previousUserTexts = boundedHistory.dropLast(1).filter { it.role == "user" }.map { it.text }
        val liveSearchQuery = KayaWebSearch.contextualSearchQuery(previousUserTexts, latestUserText)
        val research = spokenText.trim().startsWith("research ", true)
        if (research && provider != AiProvider.GEMINI) {
            // Fall through to key-less web search below instead of blocking the user.
        }
        val plan = KayAiAgentPlanner.plan(latestUserText)
        // Auto web search: latest/current questions (or location follow-ups to a live request)
        // search the internet key-lessly and ground the answer. Never answer current facts from guesses.
        val smartStrategy = runCatching { KayaSmartRouter.decide(appContext, latestUserText) }.getOrNull()
        val isWeatherQuery = smartStrategy?.intent == "weather" || KayaSmartRouter.isWeatherQuery(latestUserText)
        val shouldFetchLiveInfo = KayaWebSearch.shouldSearch(liveSearchQuery) || research || isWeatherQuery
        val needsLocation = isWeatherQuery
        // Search (plus direct Open-Meteo weather lookup) runs in parallel while the brain context builds.
        val weatherDeferred = CoroutineScope(coroutineContext).async {
            if (!isWeatherQuery || smartStrategy?.userForced == true) ""
            else {
                onProgress("Weather check kar rahi hoon…")
                KayaSmartRouter.fetchLiveWeatherSummary(appContext, liveSearchQuery)
            }
        }
        val webResultsDeferred = CoroutineScope(coroutineContext).async {
            if (!shouldFetchLiveInfo) {
                emptyList()
            } else {
                val searchStarted = System.currentTimeMillis()
                val locationContext = if (needsLocation) runCatching {
                    com.kayai.assistant.device.KayaLocationContext.describe(appContext)
                }.getOrDefault("") else ""
                val groundedSearchQuery = if (locationContext.isBlank()) liveSearchQuery
                else "$liveSearchQuery current local weather at $locationContext"
                onProgress("Web par check kar rahi hoon…")
                val found = searchSafely(groundedSearchQuery)
                KayaActionMemoryStore.record(
                    context = appContext,
                    intent = if (isWeatherQuery) "weather" else "live_web",
                    strategy = "background_web",
                    ok = found.isNotEmpty(),
                    summary = if (found.isNotEmpty()) "Found ${found.size} results for: ${liveSearchQuery.take(70)}"
                    else "No web results for: ${liveSearchQuery.take(70)}",
                    durationMs = System.currentTimeMillis() - searchStarted,
                )
                found
            }
        }
        val brainContext = runtime.buildSystemContext(latestUserText, activeSkill)
        val liveWeatherSummary = weatherDeferred.await()
        var webResults = webResultsDeferred.await()
        val webContext = buildString {
            if (liveWeatherSummary.isNotBlank()) {
                appendLine("[DIRECT BACKGROUND WEATHER — instant verified live reading; answer directly without opening an app]")
                appendLine(liveWeatherSummary)
                appendLine()
            }
            when {
                webResults.isNotEmpty() -> append(KayaWebSearch.formatForBrain(webResults))
                shouldFetchLiveInfo && liveWeatherSummary.isBlank() -> append(
                    """[LIVE WEB LOOKUP FAILED: no verifiable background results were retrieved. Pick the next easiest fallback from SMART STRATEGY (e.g. open Weather app if installed, or BROWSER_SEARCH for Google weather + READ_SCREEN/CAPTURE_AND_ANALYZE), or ask for a city if location is unavailable. Do not guess live values.]"""
                )
            }
        }.trim()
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
                System.currentTimeMillis() - startedAt < PROGRESS_RETRY_BUDGET_MS &&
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

    /** Builds the Maya-style mission prompt with tool results + fresh screen element #ids. */
    private fun buildMissionPrompt(
        userRequest: String,
        notes: List<String>,
        screenSnapshot: String,
        extraContext: String,
        lastReplyWasProgressOnly: Boolean
    ): String {
        val boundedNotes = notes.map { it.trim() }.filter { it.isNotBlank() }.takeLast(10).joinToString("\n") { note ->
            "- " + if (note.length > 900) note.take(900) + "…" else note
        }.ifBlank { "- (abhi koi action nahi chala)" }
        return buildString {
            appendLine("MISSION LOOP — User request: \"$userRequest\"")
            if (lastReplyWasProgressOnly) {
                appendLine("Notice: your previous reply was only a promise to check, with NO action and NO real result. Do not repeat it. Either emit the next action tag now, or give the verified answer/blocker.")
            }
            if (extraContext.isNotBlank()) {
                appendLine()
                appendLine(extraContext)
            }
            appendLine()
            appendLine("What has run so far (oldest first):")
            appendLine(boundedNotes)
            appendLine()
            if (screenSnapshot.isNotBlank()) {
                appendLine("Current fresh screen (element #ids valid only for this snapshot):")
                appendLine(screenSnapshot.take(2_200))
            } else {
                appendLine("Current screen: (not read yet — call [[KAYA_ACTION:READ_SCREEN:current]] if you need to see it)")
            }
            appendLine()
            appendLine("Reply with EITHER:")
            appendLine("1) exactly ONE action tag for the next step (e.g. [[KAYA_ACTION:TAP_ID:3]], [[KAYA_ACTION:VISION_TAP:<element>]], [[KAYA_ACTION:TYPE_TEXT:...]], [[KAYA_ACTION:READ_SCREEN:current]], [[KAYA_ACTION:GLOBAL_ACTION:BACK]], [[KAYA_ACTION:BROWSER_SEARCH:...]], [[KAYA_ACTION:OPEN_APP:...]], [[KAYA_ACTION:WAIT:1500]], [[KAYA_ACTION:WAIT_FOR_TEXT:Your video is ready|appear|300]], [[KAYA_ACTION:VERIFY_TEXT:...]], [[KAYA_ACTION:CAPTURE_AND_ANALYZE:<question>]]), or")
            appendLine("2) the final verified answer for the user in simple Hinglish, once the result is actually confirmed.")
            append("Rules: never reply with only 'ruko/check karke batati hoon'. Act now or state the verified result or exact blocker. Verify before claiming success. Final payment/booking/order/login/CAPTCHA needs explicit user confirmation via CONFIRM_ACTION.")
        }
    }

    /** Calls the brain with the mission state; reuses the same provider/context as normal chat. */
    private suspend fun generateMissionStep(
        appContext: Context,
        userRequest: String,
        mission: String,
        activeSkill: com.kayai.assistant.data.KayaSkillEntity?,
        prebuiltContext: String? = null
    ): String {
        val preferences = appContext.getSharedPreferences("kayai_ai_settings", Context.MODE_PRIVATE)
        val provider = AiProvider.fromId(preferences.getString("provider_id", "gemini"))
        val secretName = if (provider == AiProvider.GEMINI) "gemini.api_key" else "provider.${provider.id}.api_key"
        val key = SecureSecretStore(appContext).get(secretName)
            ?: throw IllegalStateException("No API key is saved for ${provider.title}. Configure it in Settings first.")
        val startedAt = System.currentTimeMillis()
        val plan = KayAiAgentPlanner.plan(userRequest)
        val runtime = KayAiAgentRuntime(appContext)
        val brainContext = prebuiltContext ?: runtime.buildSystemContext(userRequest, activeSkill)
        val history = listOf(
            GeminiTurn("user", "$brainContext\n\nUser request: $userRequest"),
            GeminiTurn("model", "Theek hai. Main step-by-step karungi, har action ka result verify karungi, aur progress narration ke bajaye seedha action ya verified jawab dungi."),
            GeminiTurn("user", mission),
        )
        return try {
            val result = callProvider(provider, key, preferences, history, webSearch = false)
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
        val turns = history.takeLast(10) + GeminiTurn(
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
        val callStartedAt = System.currentTimeMillis()
        suspend fun request(useModel: String = model): String = if (provider == AiProvider.GEMINI) {
            GeminiClient(key, useModel, webSearch).generate(turns)
        } else {
            ProviderApiClient(provider, key, useModel).generate(turns)
        }
        return try {
            try {
                request()
            } catch (_: java.io.IOException) {
                // One automatic retry for transient network drops/timeouts, never for auth/HTTP errors.
                kotlinx.coroutines.delay(700L)
                request()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            if (provider != AiProvider.GEMINI || !isTransientProviderFailure(failure)) throw failure
            // One busy Gemini model must not silence the whole voice turn. Try a short
            // list of alternate Gemini models, then let the caller show a friendly error.
            val alternatives = listOf("gemini-2.5-flash", "gemini-2.0-flash", "gemini-2.5-flash-lite")
                .filter { it != model }
            var lastFailure: Throwable = failure
            for (alternative in alternatives) {
                try {
                    return request(alternative)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (next: Throwable) {
                    lastFailure = next
                    if (!isTransientProviderFailure(next)) break
                    if (System.currentTimeMillis() - callStartedAt > FALLBACK_BUDGET_MS) break
                }
            }
            throw lastFailure
        }
    }

    /** Failure phrases produced by KayAiActionEngine.executeAll for screen actions. */
    private fun isScreenFailureNote(note: String): Boolean {
        val lower = note.lowercase()
        return lower.contains("fail") || lower.contains("nahi mila") || lower.contains("nahi mili") ||
            lower.contains("nahi ho paya") || lower.contains("nahi hua") || lower.contains("nahi khul") ||
            lower.contains("blocked") || lower.contains("invalid") || lower.contains("stale") ||
            lower.contains("control nahi") || lower.contains("timeout")
    }

    private fun isTransientProviderFailure(failure: Throwable): Boolean {
        val message = failure.message?.lowercase().orEmpty()
        return message.contains("503") || message.contains("429") || message.contains("high demand") ||
            message.contains("overloaded") || message.contains("unavailable") ||
            message.contains("timed out") || message.contains("timeout") ||
            message.contains("connection") || message.contains("network") ||
            message.contains("failed (http 5") || message.contains("failed (http 429")
    }

    private const val MAX_PROGRESS_RETRIES = 2
    private const val PROGRESS_RETRY_BUDGET_MS = 30_000L
    private const val FALLBACK_BUDGET_MS = 25_000L
    private const val MISSION_BUDGET_MS = 240_000L
    private const val CONVERSE_TIMEOUT_MS = 260_000L
}
