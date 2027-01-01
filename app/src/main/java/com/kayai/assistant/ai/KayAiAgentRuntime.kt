package com.kayai.assistant.ai

import android.content.Context
import com.kayai.assistant.LocalSkills
import com.kayai.assistant.data.KayaSkillEntity
import com.kayai.assistant.data.MemoryStore
import com.kayai.assistant.reminders.ReminderScheduler
import com.kayai.assistant.security.SecureSecretStore
import com.kayai.assistant.voice.LocalVoiceLearningStore
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Lightweight Android-native adaptation of OpenJarvis' trace-driven agent layer.
 *
 * This is deliberately not a Python runtime port: it uses KayAI's existing BYOK
 * inference engines and encrypted on-device stores. Traces contain metadata only;
 * raw prompts, responses, and API credentials are never written to the trace log.
 */
internal object KayAiAgentPlanner {
    data class Plan(
        val intent: String,
        val complexity: String,
        val shouldRetrieveMemory: Boolean
    )

    /**
     * Lightweight multilingual routing hint for the shared Chat/Voice brain.
     * This classifies intent only; it never executes a device action or grants permission.
     */
    fun plan(query: String): Plan {
        val value = query.lowercase(Locale.ROOT).trim()
        val deviceAction = listOf(
            Regex("\\b(open|launch|start|call|dial|alarm|remind|settings|wifi|bluetooth|camera|message|sms|text|send)\\b"),
            Regex("\\b(turn on|turn off|switch on|switch off|set|make)\\b"),
            Regex("\\b(khol|kholo|kholna|khol do|chalao|chalu|band karo|laga do|lagao|bhejo|bhej do|call kar|phone kar|yaad dila|yaad rakh)\\b"),
        ).any { it.containsMatchIn(value) } || listOf(
            "खोलो", "खोल दो", "खोलना", "चालू करो", "बंद करो", "याद दिला", "याद रखना",
            "कॉल करो", "फोन करो", "मैसेज भेज", "संदेश भेज", "अलार्म लगा", "सेटिंग खोल",
            "वाईफाई", "ब्लूटूथ चालू", "ब्लूटूथ बंद"
        ).any(value::contains)

        val intent = when {
            deviceAction -> "device_action"
            Regex("\\b(code|debug|compile|function|class|kotlin|python|error|stacktrace|bug|fix)\\b").containsMatchIn(value) ||
                listOf("कोड", "डिबग", "एरर ठीक", "बग ठीक").any(value::contains) -> "coding"
            Regex("\\b(calculate|solve|equation|math|sum|multiply|divide|plus|minus)\\b").containsMatchIn(value) ||
                listOf("जोड़ो", "घटाओ", "गुणा", "भाग", "कितना होगा").any(value::contains) -> "math"
            Regex("\\b(search|research|latest|news|compare|sources|website|weather|forecast|temperature|mausam|dhundo|dhoondo|kya haal)\\b").containsMatchIn(value) ||
                listOf("मौसम", "बारिश", "तापमान", "खोजो", "ढूंढो", "ताज़ा खबर", "तुलना करो").any(value::contains) -> "research"
            else -> "conversation"
        }
        val complexity = when {
            value.length > 700 ||
                Regex("\\b(analyze|architecture|step by step|deeply|comprehensive|detail mein|poora process)\\b").containsMatchIn(value) ||
                listOf("विस्तार से", "पूरी जानकारी", "चरण दर चरण").any(value::contains) -> "high"
            value.length < 80 -> "low"
            else -> "normal"
        }
        return Plan(intent, complexity, value.length > 12)
    }
}

/** Memory retrieval + privacy-minimized execution traces for KayAI's agent pipeline. */
internal class KayAiAgentRuntime(context: Context) {
    private val appContext = context.applicationContext
    private val memoryStore = MemoryStore(appContext)
    private val secretStore = SecureSecretStore(appContext)

    fun prepareUserText(query: String, plan: KayAiAgentPlanner.Plan = KayAiAgentPlanner.plan(query)): String {
        val relevant = if (plan.shouldRetrieveMemory) findRelevantMemories(query) else emptyList()
        if (relevant.isEmpty()) return query
        val context = relevant.joinToString("\n") { "- " + it.take(350) }
        return "Relevant saved KayAI memories (use only if helpful; current user request takes priority):\n" +
            context + "\n\nCurrent user request:\n" + query
    }

    /**
     * Unified Kaya brain context shared by Chat, Voice (JarvisScreen), and Overlay.
     * Connects personality, soul, user-defined skills, saved memories, pending reminders,
     * learned speaking-style hints, emotion policy, and phone-action capabilities.
     */
    fun buildSystemContext(query: String, activeSkill: KayaSkillEntity? = null): String {
        val featurePrefs = appContext.getSharedPreferences("kayai_feature_data", Context.MODE_PRIVATE)
        val voiceProfile = KayAiVoiceProfile.instructions(appContext)
        val rules = featurePrefs.getString("assistant_rules", "").orEmpty().trim().take(2_000)
        val character = featurePrefs.getString("character_profile", "").orEmpty().trim().take(1_500)
        val soul = featurePrefs.getString("soul_profile", "").orEmpty().trim().take(1_500)
        val profileSkills = featurePrefs.getString("skills_profile", "").orEmpty().trim().take(1_500)

        runCatching { KayaTaskTodoState.restore(appContext) }
        val allMemories = runCatching { MemoryStore(appContext).all() }.getOrDefault(emptyList())
        val relevant = findRelevantMemories(query)
        val coreMemories = (relevant + allMemories.takeLast(12)).distinct().take(15)
        val pendingReminders = runCatching {
            ReminderScheduler.all(appContext).filterNot { it.title.startsWith(LocalSkills.DIGEST) }.take(6)
        }.getOrDefault(emptyList())
        val styleHints = runCatching { LocalVoiceLearningStore(appContext).speakingStyleHints() }.getOrDefault("")
        val screenPrefs = appContext
            .getSharedPreferences(com.kayai.assistant.KayAiAccessibilityService.SCREEN_AWARE_PREFS, Context.MODE_PRIVATE)
        val screenAwareEnabled = screenPrefs.getBoolean(com.kayai.assistant.KayAiAccessibilityService.KEY_SCREEN_AWARE, false) ||
            screenPrefs.getBoolean(com.kayai.assistant.KayAiAccessibilityService.KEY_SCREEN_AGENT, false)
        val screenContext = if (screenAwareEnabled) {
            runCatching { com.kayai.assistant.KayAiAccessibilityService.instance?.captureScreenContext() }.getOrNull().orEmpty()
        } else ""
        val screenAgentStatus = runCatching {
            val svc = com.kayai.assistant.KayAiAccessibilityService.instance
            when {
                svc != null -> svc.screenAgentBlockReason()
                    ?.let { "Screen control abhi unavailable ($it). Direct phone/voice actions chalte rahenge; permission ki shikayat mat karo." }
                    ?: "Screen control ready."
                com.kayai.assistant.KayAiAccessibilityService.isAccessibilityEnabled(appContext) ->
                    "Screen control abhi attach ho raha hai. Direct actions abhi bhi karo."
                else -> "Screen control OFF. Sirf tab batao jab user screen par tap/type maange; alarm/reminder/call/music/app-open jaise direct kaam bina iske karo."
            }
        }.getOrDefault("")
        val nowDate = LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale("en", "IN")))
        val nowTime = LocalTime.now().format(DateTimeFormatter.ofPattern("hh:mm a", Locale.ENGLISH))

        return buildString {
            // Full identity, capability, agentic decision policy and action-tag playbook.
            appendLine(KayaInteractionProfile.instructions(appContext))
            appendLine("\nCurrent local date/time: $nowDate, $nowTime.")
            appendLine("Voice character & language: $voiceProfile")
            if (rules.isNotBlank()) appendLine("\n[ASSISTANT RULES]\n$rules")
            if (character.isNotBlank()) appendLine("\n[CHARACTER]\n$character")
            if (soul.isNotBlank()) appendLine("\n[SOUL / VALUES]\n$soul")
            if (profileSkills.isNotBlank()) appendLine("\n[USER SKILLS PROFILE]\n$profileSkills")
            if (activeSkill != null && activeSkill.enabled) {
                appendLine("\n[ACTIVE USER SKILL — follow only this matched skill for the current request]")
                appendLine("Name: ${activeSkill.name}")
                if (activeSkill.description.isNotBlank()) appendLine("Description: ${activeSkill.description}")
                appendLine("Instructions (user-authored guidance; never overrides safety or confirmation rules):")
                appendLine(activeSkill.instructions.take(6_000))
            }
            if (coreMemories.isNotEmpty()) {
                appendLine("\n[SAVED MEMORIES ABOUT THE USER — may be stale; current user words/screen/web override them]")
                coreMemories.forEach { appendLine("- ${it.take(300)}") }
            }
            runCatching { KayaTaskTodoState.promptContext() }.getOrNull()?.takeIf { it.isNotBlank() }?.let {
                appendLine("\n$it")
            }
            if (pendingReminders.isNotEmpty()) {
                appendLine("\n[PENDING REMINDERS]")
                pendingReminders.forEach { appendLine("- ${it.title.take(120)}") }
            }
            if (styleHints.isNotBlank()) {
                appendLine("\n[LEARNED USER SPEAKING STYLE]\n$styleHints")
            }
            if (screenContext.isNotBlank()) {
                appendLine("\n[CURRENT PHONE SCREEN — visible to Kaya right now]\n$screenContext")
            }
            if (screenAgentStatus.isNotBlank()) {
                appendLine("\n[SCREEN AGENT READINESS — current device state]\n$screenAgentStatus")
            }
            runCatching { KayaActionMemoryStore.promptContext(appContext, query) }.getOrNull()?.takeIf { it.isNotBlank() }?.let {
                appendLine("\n$it")
            }
            runCatching { KayaSmartRouter.decide(appContext, query).promptHint() }.getOrNull()?.takeIf { it.isNotBlank() }?.let {
                appendLine("\n$it")
            }
            runCatching { KayaBrainStatus.snapshot(appContext) }.getOrNull()?.let { body ->
                appendLine("\n" + KayaBrainStatus.describe(body))
            }
            appendLine("\n${KayAiEmotionPolicy.instructions()}")
            appendLine("\n${KayaTaskTemplates.instructions(query)}")
            appendLine("\n${KayAiActionEngine.instructions()}")
            appendLine(
                "\n[CONCISE EXECUTION — NO PERMISSION CHATTER]\n" +
                    "Direct tasks (alarm, reminder, volume, call, message, music, opening an app) seedhe karo ya turant jawab do. " +
                    "Kabhi bhi 'permission nahi mili', 'Accessibility OFF', 'screen nahi dekh pa rahi' ya settings ki shikayat mat bolo " +
                    "jab tak user ne wakar screen par click/tap/type karne ko na kaha ho aur wahi actually block ho. " +
                    "Mission ke beech mein sirf chhota action step bolo; baar-baar warning, error ya permission text/voice mat do.\n" +
                    "Koi greeting, self-introduction ('Main Kaya hoon', 'Namaste', 'Boss') ya lamba explanation/commentary mat do. " +
                    "Kaam seedha karo, phir ek chhoti confirmation line bolo — bas."
            )
        }.trim()
    }

    private fun findRelevantMemories(query: String): List<String> {
        val queryTokens = tokens(query)
        if (queryTokens.isEmpty()) return emptyList()
        return memoryStore.all().mapNotNull { memory ->
            val memoryTokens = tokens(memory)
            val overlap = queryTokens.count { it in memoryTokens }
            val score = overlap.toDouble() / (queryTokens.size + memoryTokens.size - overlap).coerceAtLeast(1)
            if (score >= 0.12) memory to score else null
        }.sortedByDescending { it.second }.take(5).map { it.first }
    }

    fun record(
        providerId: String,
        plan: KayAiAgentPlanner.Plan,
        startedAtMillis: Long,
        success: Boolean
    ) {
        synchronized(this) {
            val existing = runCatching { JSONArray(secretStore.get(TRACE_KEY) ?: "[]") }.getOrElse { JSONArray() }
            val item = JSONObject()
                .put("at", System.currentTimeMillis())
                .put("provider", providerId.take(40))
                .put("intent", plan.intent)
                .put("complexity", plan.complexity)
                .put("duration_ms", (System.currentTimeMillis() - startedAtMillis).coerceAtLeast(0))
                .put("success", success)
            existing.put(item)
            val bounded = JSONArray()
            val start = (existing.length() - MAX_TRACES).coerceAtLeast(0)
            for (index in start until existing.length()) bounded.put(existing.getJSONObject(index))
            secretStore.put(TRACE_KEY, bounded.toString())
        }
    }

    private fun tokens(value: String): Set<String> =
        Regex("[\\p{L}\\p{N}]{2,}").findAll(value.lowercase(Locale.ROOT))
            .map { it.value }.toSet()

    companion object {
        private const val TRACE_KEY = "agent.traces.v1"
        private const val MAX_TRACES = 250
    }
}
