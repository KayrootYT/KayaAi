package com.kayai.assistant.ai

import android.content.Context
import com.kayai.assistant.data.MemoryStore
import com.kayai.assistant.security.SecureSecretStore
import org.json.JSONArray
import org.json.JSONObject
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

    fun plan(query: String): Plan {
        val value = query.lowercase(Locale.ROOT)
        val intent = when {
            Regex("\\b(open|launch|start|call|dial|alarm|remind|settings|wifi|bluetooth)\\b").containsMatchIn(value) ||
                listOf("खोलो", "खोल दो", "याद दिला", "कॉल करो").any(value::contains) -> "device_action"
            Regex("\\b(code|debug|compile|function|class|kotlin|python|error|stacktrace)\\b").containsMatchIn(value) -> "coding"
            Regex("\\b(calculate|solve|equation|math|sum|multiply|divide)\\b").containsMatchIn(value) -> "math"
            Regex("\\b(search|research|latest|news|compare|sources|website)\\b").containsMatchIn(value) -> "research"
            else -> "conversation"
        }
        val complexity = when {
            value.length > 700 || Regex("\\b(analyze|architecture|step by step|deeply|comprehensive)\\b").containsMatchIn(value) -> "high"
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
        if (!plan.shouldRetrieveMemory) return query
        val queryTokens = tokens(query)
        if (queryTokens.isEmpty()) return query
        val relevant = memoryStore.all().mapNotNull { memory ->
            val memoryTokens = tokens(memory)
            val overlap = queryTokens.count { it in memoryTokens }
            val score = overlap.toDouble() / (queryTokens.size + memoryTokens.size - overlap).coerceAtLeast(1)
            if (score >= 0.12) memory to score else null
        }.sortedByDescending { it.second }.take(3).map { it.first }
        if (relevant.isEmpty()) return query
        val context = relevant.joinToString("\n") { "- " + it.take(350) }
        return "Relevant saved KayAI memories (use only if helpful; current user request takes priority):\n" +
            context + "\n\nCurrent user request:\n" + query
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
