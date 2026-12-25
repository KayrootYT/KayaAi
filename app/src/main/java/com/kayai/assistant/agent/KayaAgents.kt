package com.kayai.assistant.agent

import android.content.Context
import com.kayai.assistant.ai.KayaCloudStt
import com.kayai.assistant.ai.KayaVisionClient
import com.kayai.assistant.ai.KayaWebSearch
import com.kayai.assistant.data.ChatStore
import com.kayai.assistant.data.MemoryStore
import com.kayai.assistant.device.KayaBankingApps
import com.kayai.assistant.device.KayaDeviceAwareness
import com.kayai.assistant.device.KayaInstalledAppsScanner
import com.kayai.assistant.security.SecureSecretStore
import com.kayai.assistant.voice.KayaOwnTtsEngine
import kotlinx.coroutines.Dispatchers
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
    val PLANNER = KayaAgentDef("planner", "Planner Bot", "Task todkar agents ko kaam baant-ta hai", 0xFF6FE7FF)
    val RESEARCH = KayaAgentDef("research", "Research Bot", "Internet se taaza jaankari laata hai", 0xFF9B7BFF)
    val DEVICE = KayaAgentDef("device", "Device Bot", "Battery, storage, RAM, network check karta hai", 0xFF4BE3A4)
    val VISION = KayaAgentDef("vision", "Vision Bot", "Camera/photo dekhkar batata hai", 0xFFFFD166)
    val MEMORY = KayaAgentDef("memory", "Memory Bot", "Tumhari yaadein aur pichli baatein dhoondhta hai", 0xFFFF8FB1)
    val BANKING = KayaAgentDef("banking", "Banking Bot", "Bank/UPI apps dikhata hai — payment kabhi khud nahi karta", 0xFF5DA9FF)
    val APPS = KayaAgentDef("apps", "Apps Bot", "Installed apps ki list laata hai", 0xFFFFB05C)
    val VOICE = KayaAgentDef("voice", "Voice Bot", "Final jawab awaaz mein sunata hai", 0xFFC59BFF)

    val ALL: List<KayaAgentDef> = listOf(PLANNER, RESEARCH, DEVICE, VISION, MEMORY, BANKING, APPS, VOICE)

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
    /** Execution layers: step depth = 1 + max(depth of dependencies). Same layer = parallel. */
    fun layers(): List<List<KayaAgentStep>> {
        val byId = steps.associateBy { it.id }
        val depth = mutableMapOf<String, Int>()
        fun depthOf(id: String, visiting: MutableSet<String>): Int {
            depth[id]?.let { return it }
            if (id in visiting) return 0
            visiting.add(id)
            val deps = byId[id]?.dependsOn.orEmpty()
            val d = if (deps.isEmpty()) 0 else 1 + deps.maxOf { depthOf(it, visiting) }
            visiting.remove(id)
            depth[id] = d
            return d
        }
        steps.forEach { depthOf(it.id, mutableSetOf()) }
        return steps.groupBy { depth[it.id] ?: 0 }.toSortedMap().values.toList()
    }
}

sealed interface KayaAgentEvent {
    data class TaskStarted(val task: String) : KayaAgentEvent
    data class StepStarted(val step: KayaAgentStep) : KayaAgentEvent
    data class Handoff(val from: KayaAgentDef, val to: KayaAgentDef, val what: String) : KayaAgentEvent
    data class StepDone(val step: KayaAgentStep, val result: String, val durationMs: Long) : KayaAgentEvent
    data class StepFailed(val step: KayaAgentStep, val error: String) : KayaAgentEvent
    data class TaskDone(val summary: String) : KayaAgentEvent
}

/**
 * Multi-agent orchestrator: decomposes one user task into specialist steps,
 * runs independent steps IN PARALLEL, hands results between agents, and reports
 * a short spoken summary. Every worker calls a real service — no simulated work.
 */
object KayaAgentOrchestrator {

    fun plan(task: String): KayaTaskPlan {
        val t = task.lowercase(Locale.ROOT)
        fun has(vararg words: String) = words.any { it in t }
        val steps = mutableListOf<KayaAgentStep>()
        steps += KayaAgentStep("plan", "Task ko todna aur agents baantna", KayaAgents.PLANNER, task)

        if (has("khabar", "news", "latest", "mausam", "weather", "score", "research", "search", "internet par", "taaza", "aaj ka")) {
            steps += KayaAgentStep("research", "Web par taaza jaankari dhoondna", KayaAgents.RESEARCH, task, listOf("plan"))
        }
        if (has("battery", "storage", "ram", "device", "phone ki jaankari", "phone health", "temperature", "garam", "network", "internet connectivity")) {
            steps += KayaAgentStep("device", "Device ki asal jaankari lena", KayaAgents.DEVICE, task, listOf("plan"))
        }
        if (has("dekho", "dikhao", "kaisa lag", "photo", "camera me kya", "haath me kya", "label padho", "tasveer")) {
            steps += KayaAgentStep("vision", "Camera/photo frame dekhna", KayaAgents.VISION, task, listOf("plan"))
        }
        if (has("yaad", "memory", "pehle bataya", "pichli baat", "interview ka kya")) {
            steps += KayaAgentStep("memory", "Saved yaadein dhoondna", KayaAgents.MEMORY, task, listOf("plan"))
        }
        if (has("banking", "bank app", "upi app", "phonepe", "paytm", "google pay", "gpay", "bhim", "payment app")) {
            steps += KayaAgentStep("banking", "Banking/UPI apps dikhana", KayaAgents.BANKING, task, listOf("plan"))
        }
        if (has("installed app", "apps ki list", "kaunse app", "app dikhao")) {
            steps += KayaAgentStep("apps", "Installed apps ki list lana", KayaAgents.APPS, task, listOf("plan"))
        }

        val workerIds = steps.map { it.id }.filter { it != "plan" }
        steps += KayaAgentStep(
            "voice", "Final jawab awaaz mein sunana", KayaAgents.VOICE, task,
            dependsOn = workerIds.ifEmpty { listOf("plan") },
        )
        return KayaTaskPlan(task = task, steps = steps)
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
                val jobs = layer.map { step ->
                    async(Dispatchers.IO) {
                        // Handoffs from each dependency to this agent.
                        step.dependsOn.forEach { depId ->
                            val depStep = plan.steps.first { it.id == depId }
                            val passed = results[depId]?.take(90).orEmpty()
                            onEvent(KayaAgentEvent.Handoff(depStep.agent, step.agent, passed))
                        }
                        onEvent(KayaAgentEvent.StepStarted(step))
                        val startedAt = System.currentTimeMillis()
                        try {
                            val result = runStep(app, step, task, imageJpeg, speakAnswer, results)
                            results[step.id] = result
                            onEvent(KayaAgentEvent.StepDone(step, result, System.currentTimeMillis() - startedAt))
                            result
                        } catch (e: Exception) {
                            val msg = e.message?.take(180) ?: e.javaClass.simpleName
                            results[step.id] = "Kaam nahi ho paya: $msg"
                            onEvent(KayaAgentEvent.StepFailed(step, msg))
                            msg
                        }
                    }
                }
                jobs.awaitAll()
            }
        }

        val summary = buildString {
            plan.steps.filter { it.id != "voice" }.forEach { step ->
                append("${step.agent.name}: ${results[step.id].orEmpty().take(240)}\n")
            }
        }.trim()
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
        return when (step.agent.id) {
        KayaAgents.PLANNER.id -> {
            val plan = plan(originalTask)
            "Task ${plan.steps.size} hisso mein toda gaya: " +
                plan.steps.filter { it.id != "plan" }.joinToString(", ") { "${it.agent.name} (${it.title})" } +
                " — ye kaam parallel chal sakta hai jahan mumkin ho."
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
            val textToSpeak = results.entries
                .filter { it.key != "voice" }
                .joinToString("\n") { (id, value) -> "${KayaAgents.byId(id).name}: ${value.take(200)}" }
                .ifBlank { "Ho gaya." }
                .take(900)
            val engine = KayaOwnTtsEngine(context)
            try {
                withTimeoutOrNull(45_000L) {
                    suspendCancellableCoroutine { cont ->
                        val started = engine.speak(textToSpeak, finished = {
                            if (cont.isActive) cont.resume(Unit)
                        }, failed = {
                            if (cont.isActive) cont.resume(Unit)
                        })
                        if (!started && cont.isActive) cont.resume(Unit)
                        cont.invokeOnCancellation { engine.stop() }
                    }
                }
                "Jawab awaaz mein suna diya."
            } finally {
                engine.release()
            }
        }
        else -> "Is task ke liye koi specialist agent nahi mila."
        }
    }
}
