package com.kayai.assistant.agent

import android.content.Context
import android.content.Intent
import com.kayai.assistant.ai.FeatureAiService
import com.kayai.assistant.ai.KayaCloudStt
import com.kayai.assistant.ai.KayaVisionClient
import com.kayai.assistant.ai.KayaWebSearch
import com.kayai.assistant.data.ChatStore
import com.kayai.assistant.data.MemoryStore
import com.kayai.assistant.device.KayaBankingApps
import com.kayai.assistant.device.KayaDeviceAwareness
import com.kayai.assistant.device.KayaInstalledAppsScanner
import com.kayai.assistant.security.SecureSecretStore
import com.kayai.assistant.voice.KayaModelStore
import com.kayai.assistant.voice.KayaSpokenReply
import com.kayai.assistant.voice.LocalVoiceLearningStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/** One specialist robot in the Agent Room. */
data class KayaAgentDef(
    val id: String,
    val name: String,
    val role: String,
    val colorHex: Long,
    val keywords: List<String> = emptyList(),
)

object KayaAgents {
    val PLANNER = KayaAgentDef("planner", "Anaya (Planner)", "Task todkar agents ko kaam baant-ta hai", 0xFF6FE7FF)
    val RESEARCH = KayaAgentDef("research", "Rohan (Research)", "Internet se taaza jaankari laata hai", 0xFF9B7BFF)
    val BROWSER = KayaAgentDef("browser", "Bina (Browser)", "User-controlled browser mein website/search kholta hai", 0xFF62D6A5)
    val DEVICE = KayaAgentDef("device", "Dev (Device)", "Battery, storage, RAM, network check karta hai", 0xFF4BE3A4)
    val VISION = KayaAgentDef("vision", "Naina (Vision)", "Camera/photo dekhkar batata hai", 0xFFFFD166)
    val MEMORY = KayaAgentDef("memory", "Smriti (Memory)", "Tumhari yaadein aur pichli baatein dhoondhta hai", 0xFFFF8FB1)
    val BANKING = KayaAgentDef("banking", "Kuber (Banking)", "Bank/UPI apps dikhata hai — payment kabhi khud nahi karta", 0xFF5DA9FF)
    val APPS = KayaAgentDef("apps", "Rahul (Apps)", "Installed apps ki list laata hai", 0xFFFFB05C)
    val VOICE = KayaAgentDef("voice", "Vani (Voice)", "Final jawab awaaz mein sunata hai", 0xFFC59BFF)
    val MANAGER = KayaAgentDef("manager", "Aarav (Manager)", "Sabko manage karta hai, report leta hai, meeting bulata hai", 0xFFF2C14E)
    val TRAINER = KayaAgentDef("trainer", "Guru (Trainer)", "Improve aur train karta hai - data/model check karke sudhaar plan", 0xFF00C2A8)
    // Free agents: no fixed specialty task at all. They roam the office on their
    // own will, visit whoever is working, chat, and join meetings to listen in.
    val FREE1 = KayaAgentDef("free1", "Jugadu (Free)", "Free agent - koi fixed task nahi, naye ideas dhoondta hai", 0xFFFF4FD8)
    val FREE2 = KayaAgentDef("free2", "Raju (Free)", "Free agent - koi fixed task nahi, office mein ghumta hai", 0xFFB6FF3C)
    val FREE3 = KayaAgentDef("free3", "Babli (Free)", "Free agent - koi fixed task nahi, sabse baat karta hai", 0xFFFF7A59)
    val FREE4 = KayaAgentDef("free4", "Kanha (Free)", "Free agent - koi fixed task nahi, sunta aur jodta hai", 0xFFEAF6FF)
    val FREE5 = KayaAgentDef("free5", "Shanti (Free)", "Free agent - koi fixed task nahi, shaant baithkar sochta hai", 0xFFFF3C5F)

    val ALL: List<KayaAgentDef> = listOf(PLANNER, RESEARCH, BROWSER, DEVICE, VISION, MEMORY, BANKING, APPS, VOICE, MANAGER, TRAINER, FREE1, FREE2, FREE3, FREE4, FREE5)

    /** The five free-roaming agents with no fixed task. */
    val FREE_ROAMERS: List<KayaAgentDef> = listOf(FREE1, FREE2, FREE3, FREE4, FREE5)

    fun byId(id: String): KayaAgentDef = ALL.firstOrNull { it.id == id } ?: PLANNER
}

data class KayaAgentStep(
    val id: String,
    val title: String,
    val agent: KayaAgentDef,
    val input: String,
    val dependsOn: List<String> = emptyList(),
)

data class KayaTaskPlan(
    val task: String,
    val steps: List<KayaAgentStep>,
) {
    /** Execution layers are produced only after strict DAG validation. */
    fun layers(): List<List<KayaAgentStep>> = KayaTaskPlanPolicy.validate(this).requireValid()
}

sealed interface KayaAgentEvent {
    data class TaskStarted(val task: String) : KayaAgentEvent
    data class StepStarted(val step: KayaAgentStep) : KayaAgentEvent
    data class Handoff(
        val from: KayaAgentDef,
        val to: KayaAgentDef,
        val what: String,
        val sourceStepId: String? = null,
        val targetStepId: String? = null,
        val payloadLength: Int = what.length,
        val verified: Boolean = false,
    ) : KayaAgentEvent
    data class StepDone(val step: KayaAgentStep, val result: String, val durationMs: Long) : KayaAgentEvent
    data class StepFailed(val step: KayaAgentStep, val error: String) : KayaAgentEvent
    data class TaskDone(val summary: String) : KayaAgentEvent
    /** Agents are gathering in the Meeting Room (and walking there in the office). */
    data class MeetingStarted(val attendees: List<KayaAgentDef>) : KayaAgentEvent
    /** Meeting finished; [minutes] is the review + plan the host produced. */
    data class MeetingEnded(val minutes: String) : KayaAgentEvent
    /** Free-mode coordination chatter line shown in the office timeline. */
    data class FreeLog(val text: String) : KayaAgentEvent
}

/**
 * Multi-agent orchestrator: decomposes one user task into specialist steps,
 * runs independent steps IN PARALLEL, hands results between agents, and reports
 * a short spoken summary. Every worker calls a real service — no simulated work.
 */
object KayaAgentOrchestrator {

    /** Personal first names of all 15 agents (each name uniquely identifies one agent). */
    private val ADDRESS_TOKENS: Map<String, KayaAgentDef> = KayaAgents.ALL.associateBy {
        it.name.substringBefore(" ").lowercase(Locale.ROOT)
    }

    /** Role words only when explicitly qualified ("device agent", "manager bot"). */
    private val ROLE_TOKENS: Map<String, KayaAgentDef> = KayaAgents.ALL.associateBy { it.id }

    /**
     * Distinct agents addressed by personal name (or "role + agent/bot") in
     * [task], in mention order. Plain role words like "banking" or "device" do
     * NOT hijack ordinary commands such as "mera banking app kholo".
     */
    fun matchedAgents(task: String): List<KayaAgentDef> {
        val tokens = task.lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotEmpty() }
        val seen = linkedSetOf<KayaAgentDef>()
        tokens.forEach { token -> ADDRESS_TOKENS[token]?.let { seen += it } }
        for (i in tokens.indices) {
            if (i + 1 < tokens.size && (tokens[i + 1] == "agent" || tokens[i + 1] == "bot")) {
                ROLE_TOKENS[tokens[i]]?.let { seen += it }
            }
        }
        return seen.toList()
    }

    /** The single addressed agent, or null when none/multiple are named. */
    fun addressedAgent(task: String): KayaAgentDef? = matchedAgents(task).singleOrNull()

    /** True when the user asks ALL agents to respond/speak together. */
    fun isGroupAddress(task: String): Boolean {
        val t = task.lowercase(Locale.ROOT)
        if ("agent room" in t) return false
        val phrases = listOf(
            "sab bolo", "sab bolein", "sab bole", "sab baat", "sabko baat", "sabse baat",
            "sabko bulao", "sab ko bulao", "sab ek sath", "sab ek saath", "sab saath bolo",
            "sab milkar", "sab mil kar", "sab mil ke bolo", "sab agent", "sabhi agent",
            "sabko bolo", "sab jawab", "sabko pukaro", "sab response", "ek saath bolo",
            "ek sath bolo", "sabko bol", "sab reply",
        )
        if (phrases.any { it in t }) return true
        val tokens = t.split(Regex("[^\\p{L}\\p{N}]+"))
        return "sabko" in tokens || "sabhi" in tokens
    }

    private fun addressedPlan(task: String, target: KayaAgentDef): KayaTaskPlan {
        val steps = mutableListOf<KayaAgentStep>()
        steps += KayaAgentStep("managerplan", "Manager: aaj ka plan aur assignment banana", KayaAgents.MANAGER, task)
        steps += KayaAgentStep("plan", "Task ko todna aur agents baantna", KayaAgents.PLANNER, task, dependsOn = listOf("managerplan"))
        steps += KayaAgentStep(
            "addressed", "${target.name}: naam se pukara gaya - tumhara kaam", target, task,
            dependsOn = listOf("plan"),
        )
        steps += KayaAgentStep("voice", "Final jawab awaaz mein sunana", KayaAgents.VOICE, task, dependsOn = listOf("addressed"))
        return KayaTaskPlan(task = task, steps = steps)
    }

    private fun groupPlan(task: String): KayaTaskPlan {
        val steps = mutableListOf<KayaAgentStep>()
        steps += KayaAgentStep("managerplan", "Manager: aaj ka plan aur assignment banana", KayaAgents.MANAGER, task)
        steps += KayaAgentStep("plan", "Task ko todna aur agents baantna", KayaAgents.PLANNER, task, dependsOn = listOf("managerplan"))
        KayaAgents.ALL.forEach { agent ->
            steps += KayaAgentStep(
                "greet-${agent.id}", "${agent.name} ek saath jawab de raha hai", agent, task,
                dependsOn = listOf("plan"),
            )
        }
        steps += KayaAgentStep(
            "voice", "Final jawab awaaz mein sunana", KayaAgents.VOICE, task,
            dependsOn = KayaAgents.ALL.map { "greet-${it.id}" },
        )
        return KayaTaskPlan(task = task, steps = steps)
    }

    private fun buildPlan(task: String): KayaTaskPlan {
        if (isGroupAddress(task)) return groupPlan(task)
        matchedAgents(task).singleOrNull()?.let { return addressedPlan(task, it) }
        val t = task.lowercase(Locale.ROOT)
        fun has(vararg words: String) = words.any { it in t }
        val steps = mutableListOf<KayaAgentStep>()
        steps += KayaAgentStep("managerplan", "Manager: aaj ka plan aur assignment banana", KayaAgents.MANAGER, task)
        steps += KayaAgentStep("plan", "Task ko todna aur agents baantna", KayaAgents.PLANNER, task, dependsOn = listOf("managerplan"))

        if (has("khabar", "news", "latest", "mausam", "weather", "score", "research", "search", "internet par", "taaza", "aaj ka")) {
            steps += KayaAgentStep("research", "Web par taaza jaankari dhoondna", KayaAgents.RESEARCH, task, listOf("plan"))
        }
        if (has("browser", "website", "web page", "webpage", "open site", "open website", "browse", "google search", "search on google")) {
            steps += KayaAgentStep("browser", "Browser mein website ya search kholna", KayaAgents.BROWSER, task, listOf("plan"))
        }
        if (has("battery", "storage", "ram", "device", "phone ki jaankari", "phone health", "temperature", "garam", "network", "internet connectivity", "improve", "sudhaar", "behtar banao")) {
            steps += KayaAgentStep("device", "Device ki asal jaankari lena", KayaAgents.DEVICE, task, listOf("plan"))
        }
        if (has("dekho", "dikhao", "kaisa lag", "photo", "camera me kya", "haath me kya", "label padho", "tasveer")) {
            steps += KayaAgentStep("vision", "Camera/photo frame dekhna", KayaAgents.VISION, task, listOf("plan"))
        }
        if (has("yaad", "memory", "pehle bataya", "pichli baat", "interview ka kya", "improve", "sudhaar", "behtar banao")) {
            steps += KayaAgentStep("memory", "Saved yaadein dhoondna", KayaAgents.MEMORY, task, listOf("plan"))
        }
        if (has("banking", "bank app", "upi app", "phonepe", "paytm", "google pay", "gpay", "bhim", "payment app")) {
            steps += KayaAgentStep("banking", "Banking/UPI apps dikhana", KayaAgents.BANKING, task, listOf("plan"))
        }
        if (has("installed app", "apps ki list", "kaunse app", "app dikhao")) {
            steps += KayaAgentStep("apps", "Installed apps ki list lana", KayaAgents.APPS, task, listOf("plan"))
        }

        val workerIds = steps.map { it.id }.filter { it != "plan" && it != "managerplan" }
        // Multi-agent work gets a mid-task Meeting Room review: every worker
        // reports what it did, failures get a sudhaar plan, and only then does
        // the Voice Bot speak the final summary. A task that explicitly says
        // "meeting" gets one even with a single worker.
        val wantMeeting = workerIds.size >= 2 || has("meeting", "train", "training", "improve", "sudhaar", "manager")
        val voiceDeps = mutableListOf<String>()
        if (wantMeeting) {
            val meetingDeps = workerIds.ifEmpty { listOf("plan") }
            steps += KayaAgentStep(
                "meeting", "Manager meeting: sab milkar review aur plan", KayaAgents.MANAGER, task,
                dependsOn = meetingDeps,
            )
            steps += KayaAgentStep(
                "trainer", "Trainer: improve aur training plan banana", KayaAgents.TRAINER, task,
                dependsOn = listOf("meeting"),
            )
            voiceDeps += meetingDeps
            voiceDeps += "meeting"
            voiceDeps += "trainer"
        } else {
            voiceDeps += workerIds.ifEmpty { listOf("plan") }
        }
        steps += KayaAgentStep(
            "voice", "Final jawab awaaz mein sunana", KayaAgents.VOICE, task,
            dependsOn = voiceDeps,
        )
        return KayaTaskPlan(task = task, steps = steps)
    }

    /** Public planning boundary: reject malformed, cyclic or oversized plans before execution. */
    fun plan(task: String): KayaTaskPlan {
        val candidate = buildPlan(task)
        KayaTaskPlanPolicy.validate(candidate).requireValid()
        return candidate
    }

    suspend fun execute(
        context: Context,
        task: String,
        imageJpeg: ByteArray? = null,
        speakAnswer: Boolean = true,
        onEvent: (KayaAgentEvent) -> Unit,
    ): String {
        val app = context.applicationContext
        val plan = plan(task)
        onEvent(KayaAgentEvent.TaskStarted(task))
        val results = mutableMapOf<String, String>()

        coroutineScope {
            for (layer in plan.layers()) {
                val meetingStep = layer.firstOrNull { it.id == "meeting" }
                if (meetingStep != null) {
                    val attendees = listOf(KayaAgents.MANAGER, KayaAgents.PLANNER) +
                        plan.steps.filter { it.id in meetingStep.dependsOn && it.id != "plan" && it.id != "managerplan" }.map { it.agent } +
                        KayaAgents.FREE_ROAMERS
                    onEvent(KayaAgentEvent.MeetingStarted(attendees.distinctBy { it.id }))
                    // Visible pacing: agents walk into the Meeting Room and sit down first.
                    delay(3_000L)
                }
                val completed = KayaAgentParallelRunner.run(layer) { step ->
                        // A worker must never run on fabricated/failed prerequisite output.
                        val blockedBy = KayaAgentExecutionPolicy.failedDependencies(step, results)
                        if (blockedBy.isNotEmpty()) {
                            val reason = "Pichhle agent ka step fail hua: ${blockedBy.joinToString(", ")}"
                            onEvent(KayaAgentEvent.StepFailed(step, reason))
                            step.id to KayaAgentExecutionPolicy.failureResult(reason)
                        } else {
                            // Handoffs carry only verified prerequisite results.
                            step.dependsOn.forEach { depId ->
                                val depStep = plan.steps.first { it.id == depId }
                                val payload = results[depId].orEmpty()
                                val passed = payload.take(90)
                                onEvent(
                                    KayaAgentEvent.Handoff(
                                        from = depStep.agent,
                                        to = step.agent,
                                        what = passed,
                                        sourceStepId = depId,
                                        targetStepId = step.id,
                                        payloadLength = payload.length,
                                        verified = true,
                                    )
                                )
                            }
                            onEvent(KayaAgentEvent.StepStarted(step))
                            val startedAt = System.currentTimeMillis()
                            var attempt = 1
                            var result: String? = null
                            var lastError: String? = null
                            while (result == null && lastError == null) {
                                try {
                                    result = KayaAgentParallelRunner.runBounded { runStep(app, step, task, imageJpeg, speakAnswer, results) }
                                } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                                    lastError = "Agent timeout: ${KayaAgentExecutionPolicy.STEP_TIMEOUT_MS / 1000}s limit exceeded"
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    val msg = e.message?.take(180) ?: e.javaClass.simpleName
                                    if (KayaAgentExecutionPolicy.shouldRetry(step.agent.id, attempt)) {
                                        onEvent(
                                            KayaAgentEvent.FreeLog(
                                                "${step.agent.name}: read-only step attempt $attempt failed; " +
                                                    "ek safe retry kar raha hoon ($msg)."
                                            )
                                        )
                                        attempt++
                                        delay(350L)
                                    } else {
                                        lastError = msg
                                    }
                                }
                            }
                            if (lastError != null) {
                                onEvent(KayaAgentEvent.StepFailed(step, lastError!!))
                                step.id to KayaAgentExecutionPolicy.failureResult(lastError!!)
                            } else {
                                val completedResult = result.orEmpty()
                                onEvent(
                                    KayaAgentEvent.StepDone(
                                        step, completedResult, System.currentTimeMillis() - startedAt
                                    )
                                )
                                step.id to completedResult
                            }
                        }
                }
                completed.forEach { (id, result) -> results[id] = result }
                if (meetingStep != null) {
                    // Visible pacing: discussion stays on screen before anyone leaves.
                    delay(5_000L)
                    onEvent(KayaAgentEvent.MeetingEnded(results["meeting"].orEmpty()))
                }
            }
        }

        val summary = buildString {
            plan.steps.filter { it.id != "voice" }.forEach { step ->
                append("${step.agent.name}: ${results[step.id].orEmpty().take(240)}\n")
            }
        }.trim()
        val completedCount = plan.steps.count { step ->
            val result = results[step.id]
            result != null && !KayaAgentExecutionPolicy.isFailure(result)
        }
        KayaTaskHistory.record(app, task, summary, completedCount, plan.steps.size)
        onEvent(KayaAgentEvent.TaskDone(summary))
        return summary
    }

    private suspend fun runStep(
        context: Context,
        step: KayaAgentStep,
        originalTask: String,
        imageJpeg: ByteArray?,
        speakAnswer: Boolean,
        results: Map<String, String>,
    ): String {
        if (step.id == "managerplan") {
            return managerPlan(context, originalTask)
        }
        if (step.id == "meeting") {
            return meetingMinutes(context, originalTask, results)
        }
        if (step.id == "addressed") {
            return addressedPerform(context, step, originalTask, imageJpeg, results)
        }
        if (step.id.startsWith("greet-")) {
            return greetingFor(context, step.agent, originalTask, results)
        }
        return when (step.agent.id) {
        KayaAgents.PLANNER.id -> {
            val plan = plan(originalTask)
            "Task ${plan.steps.size} hisso mein toda gaya: " +
                plan.steps.filter { it.id != "plan" }.joinToString(", ") { "${it.agent.name} (${it.title})" } +
                " — ye kaam parallel chal sakta hai jahan mumkin ho."
        }
        KayaAgents.BROWSER.id -> {
            val rawTarget = Regex("https?://\\S+|(?:[a-zA-Z0-9-]+\\.)+[a-zA-Z]{2,}(?:/\\S*)?")
                .find(originalTask)?.value
                ?: originalTask.substringAfter("browser", originalTask)
                    .substringAfter("website", originalTask)
                    .substringAfter("browse", originalTask)
                    .trim()
                    .ifBlank { originalTask }
            val target = KayaBrowserUrlPolicy.resolve(rawTarget)
                ?: return "Browser URL ya search query valid nahi hai."
            val launch = Intent(context, KayaBrowserAgentActivity::class.java)
                .putExtra(KayaBrowserAgentActivity.EXTRA_URL, target)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launch)
            "Browser workspace khol diya. Page read, tabs aur form fill user ke control mein rahenge; form submit ya download bina confirmation nahi hoga."
        }
        KayaAgents.RESEARCH.id -> {
            val found = KayaWebSearch.search(originalTask, maxResults = 4)
            if (found.isEmpty()) "Web par iske baare mein kuch khaas nahi mila."
            else found.joinToString("\n") { "• ${it.title} — ${it.snippet.take(160)} (${it.url})" }
        }
        KayaAgents.DEVICE.id -> {
            val snap = KayaDeviceAwareness.snapshot(context, measureCpu = false)
            buildString {
                append("Battery ${snap.batteryLevelPercent ?: "?"}%")
                append(", storage free ${KayaDeviceAwareness.formatBytes(snap.storageAvailableBytes)}")
                append(", RAM free ${KayaDeviceAwareness.formatBytes(snap.ramAvailableBytes)}")
                append(", network ${snap.networkType ?: "?"}")
                snap.batteryTempC?.let { append(", battery temperature ${it}°C") }
                snap.thermalStatus?.let { append(", thermal $it") }
            }
        }
        KayaAgents.VISION.id -> {
            val frame = imageJpeg
                ?: return "Camera frame abhi nahi mila — pehle photo select karo ya Live Video screen se frame bhejo. Bina dekhe main andaza nahi lagaungi."
            val key = withContext(Dispatchers.IO) {
                runCatching { SecureSecretStore(context).get("gemini.api_key") }.getOrNull()
            } ?: return "Vision ke liye Gemini key chahiye — Settings mein key daalo."
            val prefs = context.getSharedPreferences("kayai_ai_settings", Context.MODE_PRIVATE)
            val preferred = prefs.getString("model_id.gemini", KayaCloudStt.DEFAULT_MODEL) ?: KayaCloudStt.DEFAULT_MODEL
            KayaVisionClient.analyzeImage(frame, originalTask, key, preferred)
        }
        KayaAgents.MEMORY.id -> {
            val memories = withContext(Dispatchers.IO) {
                runCatching { MemoryStore(context).all() }.getOrDefault(emptyList())
            }
            val chatCount = withContext(Dispatchers.IO) {
                runCatching { ChatStore(context).load().size }.getOrDefault(0)
            }
            val tokens = originalTask.lowercase(Locale.ROOT).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }
            val relevant = memories.filter { mem -> tokens.any { it in mem.lowercase(Locale.ROOT) } }.take(3)
            if (relevant.isEmpty()) {
                "Saved yaadein: ${memories.size} notes (chat mein $chatCount messages). Is sawal se match koi khaas yaad nahi mili — jo yaad nahi, wo banao nahi jaayegi."
            } else {
                "Mili hui yaadein:\n" + relevant.joinToString("\n") { "• ${it.take(200)}" }
            }
        }
        KayaAgents.BANKING.id -> {
            val banking = withContext(Dispatchers.IO) {
                runCatching { KayaInstalledAppsScanner.scan(context, bankOnly = true) }.getOrDefault(emptyList())
            }
            if (banking.isEmpty()) {
                return "Koi banking/UPI app installed nahi mila (Android visibility se kuch chhup sakte hain)."
            }
            val lowerTask = originalTask.lowercase(Locale.ROOT)
            val named = listOf("phonepe", "paytm", "google pay", "gpay", "bhim").firstOrNull { it in lowerTask }
            if (named != null) {
                val match = banking.firstOrNull { app ->
                    val hay = (app.label + " " + app.packageName).lowercase(Locale.ROOT)
                    named.split(" ").all { it in hay } || named in hay
                }
                if (match != null) {
                    val opened = KayaInstalledAppsScanner.launchApp(context, match.packageName)
                    return if (opened) {
                        "${match.label} khol diya hai. Payment ho to app mein khud check karke confirm karna — PIN/OTP kabhi mat dena. Main payment khud nahi karungi."
                    } else "${match.label} khul nahi paya."
                }
                return "Is naam ka banking app installed nahi mila."
            }
            "Mile banking/UPI apps: " + banking.take(6).joinToString(", ") { it.label } +
                ". Kisi ko kholne ke liye naam lekar bolo (jaise \"PhonePe kholo\") — payment hamesha tum khud app mein confirm karoge."
        }
        KayaAgents.APPS.id -> {
            val apps = withContext(Dispatchers.IO) {
                runCatching { KayaInstalledAppsScanner.scan(context) }.getOrDefault(emptyList())
            }
            if (apps.isEmpty()) "Installed apps ki list nahi mil payi (visibility limits)."
            else "Kul ${apps.size} visible apps mile. Pehle kuch: " + apps.take(8).joinToString(", ") { it.label }
        }
        KayaAgents.VOICE.id -> {
            if (!speakAnswer) return "Awaaz band thi, isliye jawab sirf likha gaya (upar dekho)."
            val addressed = KayaAgentOrchestrator.addressedAgent(originalTask)
            val groupLines = results.entries.filter { it.key.startsWith("greet-") }
            val textToSpeak = when {
                addressed != null && results["addressed"] != null ->
                    "${addressed.name.substringBefore(" ")} ka jawab: ${results["addressed"]!!.take(650)}"
                groupLines.isNotEmpty() ->
                    groupLines.sortedBy { it.key }.joinToString(". ") { (_, value) -> value.take(140) }
                        .ifBlank { "Sab agents yahan hain." }
                        .take(1_500)
                else -> results.entries
                    .filter { it.key != "voice" }
                    .joinToString("\n") { (id, value) -> "${KayaAgents.byId(id).name}: ${value.take(200)}" }
                    .ifBlank { "Ho gaya." }
                    .take(1_500)
            }
            val spoken = KayaSpokenReply.speak(context, textToSpeak)
            if (spoken) {
                "Jawab awaaz mein suna diya."
            } else {
                "Awaaz bilkul nahi nikli (Google awaaz fail + device awaaz bhi fail) - jawab screen aur terminal mein likha hai. Voice Studio > Test Voice se awaaz check karo."
            }
        }
        KayaAgents.TRAINER.id -> trainerReport(context, originalTask, results)
        KayaAgents.MANAGER.id -> managerPlan(context, originalTask)
        else -> "Is task ke liye koi specialist agent nahi mila."
        }
    }

    /**
     * Manager Bot ka day-plan: asal phone/memory haal dekhkar aaj ka kaam,
     * assignment aur reporting rule tay karna. Plan memory mein save hota hai
     * taaki Manager agli meeting mein iski progress review kar sake.
     */
    private suspend fun managerPlan(context: Context, task: String): String {
        val lines = mutableListOf<String>()
        lines += "Manager plan (aaj ka kaam) - ${task.take(140)}"
        runCatching { KayaDeviceAwareness.snapshot(context, measureCpu = false) }.getOrNull()?.let { snap ->
            lines += "Phone status check kiya: battery ${snap.batteryLevelPercent ?: "?"}%, storage free ${KayaDeviceAwareness.formatBytes(snap.storageAvailableBytes)}, network ${snap.networkType ?: "?"}."
        }
        val memoryCount = runCatching { MemoryStore(context).all().size }.getOrDefault(0)
        lines += "Memory check: $memoryCount saved notes pehle se hain (purani meeting/report yahin milengi)."
        lines += "Assignment: ${KayaAgents.MANAGER.name} ne ${KayaAgents.PLANNER.name} ko task toda diya hai; specialists apne-apne rooms mein kaam karenge; har agent khatam karke Manager ko Meeting Room mein report karega - kya hua, kya baaki hai. ${KayaAgents.TRAINER.name} baad mein improvement/training plan dega."
        lines += "Manager rule: jo hissa fail ho use chhupana nahi - meeting mein saaf report, phir sudhaar plan. Bina asal kaam ke koi agent 'ho gaya' nahi bolega."
        val text = lines.joinToString("\n").take(1_200)
        runCatching {
            MemoryStore(context).add("Manager plan (${task.take(60)}): " + lines.drop(1).joinToString(" | ").take(340))
        }
        return text
    }

    /**
     * Trainer Bot ki asal report: training dataset (samples/transcripts/speakers),
     * active model ki haalat aur is task ke fail hisso ko dekhkar improve/training
     * ka plan banana. Training khud phone par nahi hoti (PC/GPU pipeline scripts
     * se hoti hai) - Trainer ye saaf batata hai aur taiyaari ka hisaab deta hai.
     * Plan memory mein save hota hai; Manager agli meeting mein review karega.
     */
    private suspend fun trainerReport(context: Context, task: String, results: Map<String, String>): String {
        val samples = withContext(Dispatchers.IO) {
            runCatching { LocalVoiceLearningStore(context).listSamples() }.getOrDefault(emptyList())
        }
        val withTranscript = samples.count { it.transcript.isNotBlank() }
        val speakers = samples.map { it.speakerId.trim() }.filter { it.isNotBlank() }.distinct().size
        val byLang = samples.groupingBy { it.language.lowercase(Locale.ROOT) }.eachCount()
        val models = withContext(Dispatchers.IO) {
            runCatching { KayaModelStore(context).listModels() }.getOrDefault(emptyList())
        }
        val activeTrained = models.firstOrNull { it.isActive && it.isTrained }
        val failures = results.entries
            .filter { it.key != "voice" && it.key != "trainer" && it.value.startsWith("Kaam nahi ho paya") }
            .map { KayaAgents.byId(it.key).name }

        val lines = mutableListOf<String>()
        lines += "Trainer report - improve aur training plan:"
        val langText = if (byLang.isEmpty()) "koi sample nahi" else byLang.entries.joinToString(", ") { (k, v) -> "$k $v" }
        lines += "Dataset check: kul ${samples.size} samples, $withTranscript par sahi transcript hai, $speakers speakers, languages: $langText."
        if (activeTrained != null) {
            val cer = activeTrained.validationCer.takeIf { it.isFinite() }?.let { "%.1f".format(it * 100) + "%" } ?: "?"
            val wer = activeTrained.validationWer.takeIf { it.isFinite() }?.let { "%.1f".format(it * 100) + "%" } ?: "?"
            val gate = activeTrained.qualityRejectionReason ?: "quality gate pass hai"
            lines += "Active model: ${activeTrained.id} (trained, ${activeTrained.trainingSteps} steps, validation CER $cer, WER $wer) - $gate."
        } else {
            lines += "Abhi koi trained model active nahi hai (models mile: ${models.size}) - isliye own-offline awaaz pehchan kamzor hogi."
        }
        if (failures.isEmpty()) {
            lines += "Is task mein sab hisse chale - koi fail hissa nahi mila, isliye improvement ka focus dataset/model quality par rahega."
        } else {
            lines += "Weak areas (fail hue hisse): ${failures.joinToString(", ")} - inhi scenarios ke samples aur practice sabse pehle chahiye."
        }
        if (samples.isEmpty()) {
            lines += "Plan 1: Pehle Voice Studio > Language Training mein samples jodo (saaf audio + sahi transcript har sample par)."
        } else {
            if (withTranscript < samples.size) {
                lines += "Plan 1: ${samples.size - withTranscript} samples par transcript nahi hai - labels bharo, bina label training nahi hogi."
            }
            if (samples.size < 50) {
                lines += "Plan 2: Aur samples collect karo (filhaal ${samples.size} hain) - zyada saaf Hinglish samples se model ki accuracy badhegi."
            }
        }
        if (activeTrained == null) {
            lines += "Plan 3: PC/GPU par training/train_asr.py se model train karke yahan import + Activate karo. Training phone par nahi hoti - ye imaandari se bata raha hoon."
        } else if (activeTrained.validationCer.isFinite() && activeTrained.validationCer > 0.30f) {
            lines += "Plan 3: Active model ka CER zyada hai - zyada saaf samples ke saath dobara train karke naya model Activate karo."
        }
        if (failures.isNotEmpty()) {
            lines += "Plan 4: Fail hue hisso (${failures.joinToString(", ")}) ke liye khaas samples jodo aur dobara test karo; Manager agli meeting mein progress review karega."
        }
        lines += "Ye trainer plan memory mein save kar raha hoon taaki agli meeting mein is par kaam hua ya nahi, Manager check kar sake."
        val text = lines.joinToString("\n").take(1_400)
        runCatching {
            MemoryStore(context).add("Trainer plan (${task.take(60)}): " + lines.drop(1).joinToString(" | ").take(340))
        }
        return text
    }

    /**
     * One named agent performs the task himself (user addressed him by name in
     * text or voice). Specialists run their real branch via delegation; the
     * Manager runs his plan/meeting, Vani answers in person, and free agents
     * do a small real check of their own choosing.
     */
    private suspend fun addressedPerform(
        context: Context,
        step: KayaAgentStep,
        originalTask: String,
        imageJpeg: ByteArray?,
        results: Map<String, String>,
    ): String {
        val agent = step.agent
        if (agent.id == KayaAgents.PLANNER.id) {
            return results["plan"]?.take(450)
                ?: "Main Anaya hoon - task todkar agents ko kaam baantti hoon, batao kya karana hai."
        }
        if (agent.id == KayaAgents.VOICE.id) {
            return "Main Vani hoon - tumne mujhe naam se pukara, main yahin hoon. Jo bolna hai bolo, main sunungi aur jawab dungi."
        }
        if (KayaAgents.FREE_ROAMERS.any { it.id == agent.id }) {
            return freeAgentAction(context, agent)
        }
        if (agent.id == KayaAgents.MANAGER.id && "meeting" in originalTask.lowercase(Locale.ROOT)) {
            return meetingMinutes(context, originalTask, results)
        }
        return runStep(context, step.copy(id = "addressed-run"), originalTask, imageJpeg, false, results)
    }

    /** A free agent's own small real check (no fixed task - apni marzi ka kaam). */
    private suspend fun freeAgentAction(context: Context, agent: KayaAgentDef): String = when (agent.id) {
        KayaAgents.FREE1.id -> freeTrainerLite(context)
        KayaAgents.FREE2.id -> {
            val snap = KayaDeviceAwareness.snapshot(context, measureCpu = false)
            "Maine phone check kiya: battery ${snap.batteryLevelPercent ?: "?"}%, storage free ${KayaDeviceAwareness.formatBytes(snap.storageAvailableBytes)} - ghumte-ghumte ye bhi dekh liya."
        }
        KayaAgents.FREE3.id -> {
            val found = withContext(Dispatchers.IO) { KayaWebSearch.search("aaj ki mukhya khabar", maxResults = 2) }
            val top = found.firstOrNull()
            if (top != null) "Internet par taaza khabar mili: ${top.title} - ${top.snippet.take(110)}"
            else "Internet par is waqt kuch khaas nahi mila, phir bhi ghoom kar aayi hoon."
        }
        KayaAgents.FREE4.id -> {
            val count = withContext(Dispatchers.IO) { runCatching { MemoryStore(context).all().size }.getOrDefault(0) }
            "Maine yaadien gini: $count saved notes hain - sab sun kar jodne ka kaam mera hi hai."
        }
        else -> {
            val count = withContext(Dispatchers.IO) {
                runCatching { KayaInstalledAppsScanner.scan(context).size }.getOrDefault(0)
            }
            "Maine apps gin liye: $count visible apps hain. Shaanti se sab dekh liya."
        }
    }

    /** One agent's own line in a group (sab-ek-saath) response. */
    private suspend fun greetingFor(
        context: Context,
        agent: KayaAgentDef,
        task: String,
        results: Map<String, String>,
    ): String = when (agent.id) {
        KayaAgents.MANAGER.id ->
            results["managerplan"]?.lines()?.firstOrNull()?.take(160)
                ?: "Main ${agent.name} hoon - sab agents ko manage karta hoon, sab yahan hain!"
        KayaAgents.PLANNER.id ->
            results["plan"]?.take(160) ?: "Main ${agent.name} hoon - task todkar sabko kaam baantna mera kaam hai."
        KayaAgents.RESEARCH.id -> {
            val found = withContext(Dispatchers.IO) { KayaWebSearch.search("aaj ki mukhya khabar", maxResults = 1) }
            val top = found.firstOrNull()
            if (top != null) "Taaza khabar: ${top.title}" else "Internet abhi nahi mila - khabar ke liye net chahiye hoga."
        }
        KayaAgents.DEVICE.id -> {
            val snap = KayaDeviceAwareness.snapshot(context, measureCpu = false)
            "Phone: battery ${snap.batteryLevelPercent ?: "?"}%, storage free ${KayaDeviceAwareness.formatBytes(snap.storageAvailableBytes)}, network ${snap.networkType ?: "?"}."
        }
        KayaAgents.VISION.id ->
            "Camera free time mein band rehta hai (privacy) - photo bhejo to main dekhkar jawab dungi."
        KayaAgents.MEMORY.id -> {
            val count = withContext(Dispatchers.IO) { runCatching { MemoryStore(context).all().size }.getOrDefault(0) }
            "Mere paas $count saved yaadein hain - jo bataya tha wo bhoolti nahi hoon."
        }
        KayaAgents.BANKING.id -> {
            val banking = withContext(Dispatchers.IO) {
                runCatching { KayaInstalledAppsScanner.scan(context, bankOnly = true) }.getOrDefault(emptyList())
            }
            if (banking.isEmpty()) "Koi banking/UPI app installed nahi mila."
            else "Banking/UPI apps mile: " + banking.take(3).joinToString(", ") { it.label } + " - payment hamesha tum khud app mein karoge."
        }
        KayaAgents.APPS.id -> {
            val count = withContext(Dispatchers.IO) {
                runCatching { KayaInstalledAppsScanner.scan(context).size }.getOrDefault(0)
            }
            "Phone mein $count visible apps hain."
        }
        KayaAgents.VOICE.id ->
            "Main Vani hoon - sabki awaaz ek saath sunane ke liye taiyaar hoon, final jawab main dungi."
        KayaAgents.TRAINER.id -> freeTrainerLite(context)
        else -> {
            val freeIndex = KayaAgents.FREE_ROAMERS.indexOfFirst { it.id == agent.id }
            val line = if (freeIndex >= 0) FREE_ROAM_LINES[freeIndex % FREE_ROAM_LINES.size]
                else "Main ${agent.name} hoon, free hoon - bolo kya help karun."
            line
        }
    }

    /**
     * Meeting Room review hosted by the Planner Bot: every worker reports in its
     * own words what it actually did (real results only), failures get an explicit
     * sudhaar/next-step plan, and the minutes are saved to memory so the next
     * task's Memory Bot can find them. No invented progress is ever minuted.
     */
    private suspend fun meetingMinutes(context: Context, task: String, results: Map<String, String>): String {
        val lines = mutableListOf<String>()
        lines += "Meeting Room minutes — topic: ${task.take(120)}"
        lines += "${KayaAgents.MANAGER.name} (host): Sab apne-apne hisse ki report do — kya hua, kya baaki hai, agla plan kya hai?"
        val failures = mutableListOf<String>()
        results.entries.forEach { (id, result) ->
            if (id == "voice" || id == "meeting") return@forEach
            val agent = KayaAgents.byId(id)
            if (result.startsWith("Kaam nahi ho paya")) {
                failures += agent.name
                lines += "${agent.name} bola: mera hissa fail hua ($result) — isey dobara sahi tareeke se karna hoga, andaza bilkul nahi lagana hai."
            } else {
                lines += "${agent.name} bola: ${result.take(150)}"
            }
        }
        runCatching { KayaDeviceAwareness.snapshot(context, measureCpu = false) }.getOrNull()?.let { snap ->
            lines += "${KayaAgents.MANAGER.name} ne phone bhi check kiya: battery ${snap.batteryLevelPercent ?: "?"}%, storage free ${KayaDeviceAwareness.formatBytes(snap.storageAvailableBytes)}."
        }
        val memoryCount = runCatching { MemoryStore(context).all().size }.getOrDefault(0)
        lines += "${KayaAgents.MEMORY.name} bola: filhaal $memoryCount saved yaadein hain — ye meeting minutes bhi save ho rahe hain taaki agli baar kaam aayein."
        if (results.values.any { "frame abhi nahi mila" in it }) {
            lines += "Sudhaar plan (Vision): pehle photo select karo ya Live Video se frame bhejo, tab ${KayaAgents.VISION.name} asal mein dekh payega — bina frame ke andaza nahi lagayenge."
        }
        if (failures.isEmpty()) {
            lines += "Agla plan: sab hisse ho gaye — ${KayaAgents.TRAINER.name} improvement notes dega, phir ${KayaAgents.VOICE.name} final summary sunayega aur mili hui jaankari user ke sawal se jodkar jawab hoga."
        } else {
            lines += "Sudhaar plan: ${failures.joinToString(", ")} ke fail hisso ko dobara sahi tareeke se try karo (sahi model/backend select karke), phir ${KayaAgents.TRAINER.name} us par training/improvement plan banayega aur ${KayaAgents.MANAGER.name} agli meeting mein uski progress review karega. Jab tak hissa asal mein na ho, user ko saaf batao ki wo hissa nahi ho paya."
        }
        val minutes = lines.joinToString("\n").take(1_400)
        runCatching {
            MemoryStore(context).add("Meeting (${task.take(60)}): " + lines.drop(2).joinToString(" | ").take(360))
        }
        return minutes
    }

    /**
     * Manual Meeting Room session (no full task): Planner, Device, Memory aur
     * Voice agents asal phone/memory data ke saath baithte hain, review aur
     * sudhaar-plan banate hain, minutes memory mein save karte hain, aur Voice
     * Bot plan suna sakta hai. Sab reports asal checks se aati hain.
     */
    suspend fun runMeeting(
        context: Context,
        topic: String,
        speakAnswer: Boolean = true,
        onEvent: (KayaAgentEvent) -> Unit,
    ): String {
        val app = context.applicationContext
        val cleanTopic = topic.ifBlank { "assistant ko improve karna hai" }
        onEvent(KayaAgentEvent.TaskStarted("Meeting: $cleanTopic"))
        val results = mutableMapOf<String, String>()

        suspend fun runWorker(step: KayaAgentStep): String {
            val blockedBy = KayaAgentExecutionPolicy.failedDependencies(step, results)
            if (blockedBy.isNotEmpty()) {
                val reason = "Pichhle agent ka step fail hua: ${blockedBy.joinToString(", ")}"
                val failure = KayaAgentExecutionPolicy.failureResult(reason)
                results[step.id] = failure
                onEvent(KayaAgentEvent.StepFailed(step, reason))
                return failure
            }

            onEvent(KayaAgentEvent.StepStarted(step))
            val startedAt = System.currentTimeMillis()
            return try {
                val result = KayaAgentParallelRunner.runBounded { runStep(app, step, cleanTopic, null, speakAnswer, results) }
                results[step.id] = result
                onEvent(KayaAgentEvent.StepDone(step, result, System.currentTimeMillis() - startedAt))
                result
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                val msg = "Agent timeout: ${KayaAgentExecutionPolicy.STEP_TIMEOUT_MS / 1000}s limit exceeded"
                val failure = KayaAgentExecutionPolicy.failureResult(msg)
                results[step.id] = failure
                onEvent(KayaAgentEvent.StepFailed(step, msg))
                failure
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message?.take(180) ?: e.javaClass.simpleName
                val failure = KayaAgentExecutionPolicy.failureResult(msg)
                results[step.id] = failure
                onEvent(KayaAgentEvent.StepFailed(step, msg))
                failure
            }
        }

        runWorker(KayaAgentStep("managerplan", "Manager: aaj ka plan aur assignment banana", KayaAgents.MANAGER, cleanTopic))
        onEvent(KayaAgentEvent.Handoff(KayaAgents.MANAGER, KayaAgents.PLANNER, "Manager ne aaj ka plan Planner ko de diya - assignment mil gaya"))
        delay(2_600L)
        runWorker(KayaAgentStep("plan", "Task ko todna aur agents baantna", KayaAgents.PLANNER, cleanTopic, dependsOn = listOf("managerplan")))
        runWorker(KayaAgentStep("device", "Device ki asal jaankari lena", KayaAgents.DEVICE, cleanTopic))
        runWorker(KayaAgentStep("memory", "Saved yaadein dhoondna", KayaAgents.MEMORY, cleanTopic))
        runWorker(KayaAgentStep("trainer", "Trainer: improve aur training plan banana", KayaAgents.TRAINER, cleanTopic, dependsOn = listOf("device", "memory")))

        val attendees = listOf(KayaAgents.MANAGER, KayaAgents.PLANNER, KayaAgents.DEVICE, KayaAgents.MEMORY, KayaAgents.TRAINER, KayaAgents.VOICE) + KayaAgents.FREE_ROAMERS
        onEvent(KayaAgentEvent.MeetingStarted(attendees))
        delay(3_000L)
        val meetingStep = KayaAgentStep(
            "meeting", "Manager meeting: sab milkar review aur plan", KayaAgents.MANAGER, cleanTopic,
            dependsOn = listOf("plan", "device", "memory", "trainer"),
        )
        val minutes = runWorker(meetingStep)
        delay(5_000L)
        onEvent(KayaAgentEvent.MeetingEnded(minutes))

        if (speakAnswer) {
            runWorker(KayaAgentStep("voice", "Final jawab awaaz mein sunana", KayaAgents.VOICE, cleanTopic, dependsOn = listOf("meeting")))
        }
        onEvent(KayaAgentEvent.TaskDone(minutes.take(600)))
        return minutes
    }

    /** What free agents say when they drop by another agent's room. */
    val FREE_ROAM_LINES: List<String> = listOf(
        "Namaste! Mera koi fixed task nahi hai - bas office ghum raha hoon, koi help chahiye to batao.",
        "Aaj free hoon - meeting mein aana hai kya? Main bhi sunna chahta hoon aaj kya plan ban raha hai.",
        "Internet par kuch naya chal raha hai kya? Batao, saath mein dekhte hain.",
        "Manager ne koi naya kaam diya kya aaj? Main free hoon, chaaho to help kar dunga.",
        "Bas ghum raha tha - tumhare room mein aana achha laga. Tumhara kaam kaisa chal raha hai?",
    )

    /** Free-time activities an agent can pick on its own. Vision stays log-only (privacy). */
    val FREE_ACTIVITY_IDS: List<String> = listOf("device", "research", "memory", "trainer", "banking", "apps", "vision")

    fun freeActivityForRound(round: Int): String =
        FREE_ACTIVITY_IDS[((round % FREE_ACTIVITY_IDS.size) + FREE_ACTIVITY_IDS.size) % FREE_ACTIVITY_IDS.size]

    /** Maps a main-brain free-time suggestion to a real activity, or null to keep the rotation. */
    fun brainSuggestionActivity(suggestion: String): String? {
        val t = suggestion.lowercase(Locale.ROOT)
        return when {
            "khabar" in t || "news" in t || "mausam" in t || "internet" in t -> "research"
            "camera" in t || "photo" in t || "vision" in t || "tasveer" in t -> "vision"
            "train" in t || "improve" in t || "sudhaar" in t || "model" in t || "dataset" in t -> "trainer"
            "battery" in t || "storage" in t || "device" in t || "phone" in t -> "device"
            "yaad" in t || "memory" in t -> "memory"
            "bank" in t || "upi" in t -> "banking"
            "app" in t -> "apps"
            else -> null
        }
    }

    private suspend fun freeTrainerLite(context: Context): String {
        val samples = withContext(Dispatchers.IO) {
            runCatching { LocalVoiceLearningStore(context).listSamples() }.getOrDefault(emptyList())
        }
        val models = withContext(Dispatchers.IO) {
            runCatching { KayaModelStore(context).listModels() }.getOrDefault(emptyList())
        }
        val active = models.firstOrNull { it.isActive && it.isTrained }
        val withTranscript = samples.count { it.transcript.isNotBlank() }
        return "Dataset check: ${samples.size} samples, $withTranscript par transcript; active trained model: " +
            "${active?.id ?: "koi nahi"} - aur saaf samples jodenge to improve hoga."
    }

    private fun freeTargetResponse(activityId: String): String = when (activityId) {
        "research" -> "Ye jaankari useful hai - main isey apni agli report mein Manager ko dunga."
        "device" -> "Phone ki haalat dekh kar achha laga, dhyaan rahega."
        "memory" -> "Purani baatein review karna achhi aadat hai - yaadein save rahenge."
        "trainer" -> "Improvement plan note kar liya - agli meeting mein Manager progress dekhega."
        "banking" -> "Banking apps sirf list mein dikhe hain - payment free time mein kabhi nahi hoga, sirf tum khud app mein karoge."
        "apps" -> "App list saaf dikhi, kuch aur saaf karne ki zaroorat nahi lagi."
        "vision" -> "Camera band hi rehta hai free time mein - bilkul sahi hai."
        else -> "Theek hai, coordinate karte hain."
    }

    /**
     * FREE MODE - the user stops assigning tasks and simply lets the agents be
     * free, like people in an office. While the Agent Room stays open, agents
     * leave their desks, visit each other across the connected rooms, pick
     * their own activities (all connected to the main brain: the Manager asks
     * Kaya's brain what to do next, and every ~4th round follows its
     * suggestion), use real internet/device/memory checks, spontaneously
     * gather in the Meeting Room for coordination, and report to the Manager.
     * Everything is visible in the office and the timeline; nothing happens
     * silently in the background. Camera stays off unless the user explicitly
     * starts a photo/live session (privacy rule).
     */
    suspend fun runFreeSession(
        context: Context,
        onEvent: (KayaAgentEvent) -> Unit,
        isActive: () -> Boolean,
    ) {
        val app = context.applicationContext
        val recent = mutableListOf<String>()
        fun log(text: String) {
            recent += text
            if (recent.size > 24) recent.removeAt(0)
            onEvent(KayaAgentEvent.FreeLog(text))
        }
        onEvent(KayaAgentEvent.TaskStarted("Free Mode: agents free hain"))
        log("${KayaAgents.MANAGER.name}: Free time shuru - sab agents free hain, table se uthkar jo chahein karein. Internet access hai, sab main brain (Kaya) se jude hain. Safety rules waise hi hain: banking mein payment kabhi khud nahi, camera free time mein band.")
        val researchTopics = listOf("aaj ki mukhya khabar", "technology ki taaza khabar", "aaj ka mausam kaisa hai")
        var researchRound = 0
        var brainWarned = false
        val freeResults = mutableMapOf<String, String>()
        var round = 0
        while (isActive()) {
            var activityId = freeActivityForRound(round)
            if (round > 0 && round % 4 == 0 && isActive()) {
                val prompt = "Tum KayaAI ke ${KayaAgents.MANAGER.name} ho aur saara main brain tum hi ho. Tumhare agents free time mein hain, office mein ghum sakte hain, internet bhi hai. Pichhli free activities: " +
                    recent.takeLast(6).joinToString(" | ") +
                    ". Agli free activity batao: kaun agent kya kare aur kyun - 1-2 line Hinglish mein, sirf ek chhota suggestion."
                val brainText = withContext(Dispatchers.IO) {
                    runCatching { FeatureAiService.converse(app, prompt, persistToChatStore = false).text }.getOrNull()
                }
                if (brainText != null) {
                    log("Main brain (Manager): ${brainText.take(220)}")
                    brainSuggestionActivity(brainText)?.let { suggested ->
                        if (suggested in FREE_ACTIVITY_IDS) activityId = suggested
                    }
                } else if (!brainWarned) {
                    brainWarned = true
                    log("Main brain abhi reachable nahi hai (API key/internet check karo) - free activities rule-based rotation se chal rahi hain, saare checks asal hain.")
                }
            }
            if (!isActive()) break

            var actor: KayaAgentDef = KayaAgents.DEVICE
            var visitTarget: KayaAgentDef? = null
            if (round % 4 == 3) {
                // Pure roam round: a free agent (no fixed task) goes visiting
                // whoever is working - manager, specialists, anyone - and chats.
                val roamer = KayaAgents.FREE_ROAMERS[(round / 4) % KayaAgents.FREE_ROAMERS.size]
                actor = roamer
                val candidates = KayaAgents.ALL.filter { it.id != roamer.id }
                val target = candidates[(round * 2 + 1) % candidates.size]
                onEvent(KayaAgentEvent.Handoff(roamer, target, "Free agent ghumne aaya hai - koi fixed task nahi"))
                log("${roamer.name} -> ${target.name} ke room gaya (free roam - koi fixed task nahi, apni marzi se ghum raha hai)")
                delay(2_900L)
                if (isActive()) {
                    log("${roamer.name} bola: ${FREE_ROAM_LINES[(round / 4) % FREE_ROAM_LINES.size]}")
                    val targetReport = freeResults[target.id]
                    log(
                        if (targetReport != null) "${target.name} bola: ${targetReport.replace("\n", " | ").take(120)}"
                        else "${target.name} bola: main apne hisse mein hoon - free time mein milna achha laga, jab kaam ho bata dena."
                    )
                }
            } else {
            val spec: Triple<KayaAgentDef, String, String> = when (activityId) {
                "research" -> Triple(
                    KayaAgents.RESEARCH, "Free time: internet par taaza jaankari",
                    researchTopics[researchRound++ % researchTopics.size],
                )
                "memory" -> Triple(KayaAgents.MEMORY, "Free time: yaadein review karna", "free time mein purani yaadein review karo")
                "trainer" -> Triple(KayaAgents.TRAINER, "Free time: dataset aur model check", "free time mein improve aur train ki taiyaari check karo")
                "banking" -> Triple(KayaAgents.BANKING, "Free time: banking apps check karna", "banking apps dikhao")
                "apps" -> Triple(KayaAgents.APPS, "Free time: installed apps review karna", "installed apps ki list dikhao")
                "vision" -> Triple(KayaAgents.VISION, "Free time: Vision check", "free time")
                else -> Triple(KayaAgents.DEVICE, "Free time: phone health check karna", "free time mein phone ki jaankari check karo")
            }
            actor = spec.first
            val title = spec.second
            val topic = spec.third

            val coordinateVisit = round % 3 == 2
            val wanderVisit = !coordinateVisit && round % 2 == 1
            if (coordinateVisit || wanderVisit) {
                val candidates = KayaAgents.ALL.filter { it.id != actor.id }
                visitTarget = candidates[round % candidates.size]
                onEvent(
                    KayaAgentEvent.Handoff(
                        actor, visitTarget,
                        if (coordinateVisit) "Free time mein coordinate karne ja raha hai" else "Free time mein ghumne ja raha hai",
                    )
                )
                log(
                    if (coordinateVisit) "${actor.name} -> ${visitTarget.name} ke paas gaya (free-time coordination)"
                    else "${actor.name} office mein ghumte hue ${visitTarget.name} ke room gaya"
                )
                delay(2_900L)
                if (wanderVisit) {
                    log("${visitTarget.name} bola: Namaste! Free time mein office mein ghumna achha lagta hai - sab apne rooms mein baithe hain.")
                }
            }
            if (!isActive()) break

            if (activityId == "vision") {
                freeResults["vision"] = "Camera band raha (privacy) - user session ke bina koi frame nahi liya."
                log("${KayaAgents.VISION.name}: free time mein camera band rahega - photo sirf tumhare kehne par khulegi (privacy rule).")
            } else {
                val step = KayaAgentStep("free-$activityId", title, actor, topic)
                onEvent(KayaAgentEvent.StepStarted(step))
                val startedAt = System.currentTimeMillis()
                try {
                    val result = if (activityId == "trainer") {
                        freeTrainerLite(app)
                    } else {
                        withContext(Dispatchers.IO) { runStep(app, step, topic, null, false, freeResults) }
                    }
                    freeResults[activityId] = result
                    onEvent(KayaAgentEvent.StepDone(step, result, System.currentTimeMillis() - startedAt))
                    log("${actor.name} bola: ${result.take(160)}")
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = e.message?.take(180) ?: e.javaClass.simpleName
                    freeResults[activityId] = "Kaam nahi ho paya: $msg"
                    onEvent(KayaAgentEvent.StepFailed(step, msg))
                    log("${actor.name} bola: mera free-time kaam fail hua ($msg) - Manager ko report karunga.")
                }
                if (visitTarget != null && coordinateVisit) {
                    log("${visitTarget.name} bola: ${freeTargetResponse(activityId)}")
                }
            }

            }
            if (round > 0 && round % 6 == 5 && isActive()) {
                val attendees = listOf(
                    KayaAgents.MANAGER, KayaAgents.PLANNER, actor,
                    visitTarget ?: KayaAgents.TRAINER,
                    KayaAgents.FREE_ROAMERS[round % KayaAgents.FREE_ROAMERS.size],
                ).distinctBy { it.id }
                onEvent(KayaAgentEvent.MeetingStarted(attendees))
                log("${KayaAgents.MANAGER.name}: free agents, chhoti si meeting kar lete hain - sab apni report do.")
                delay(9_000L)
                val minutes = meetingMinutes(app, "Free time coordination review", freeResults)
                onEvent(KayaAgentEvent.MeetingEnded(minutes))
                log("${KayaAgents.MANAGER.name}: meeting khatam - minutes save ho gaye. Agla free plan: sab apne hisse ki taiyaari rakhenge.")
            }
            if (!isActive()) break
            delay(6_500L)
            round++
        }
    }
}
