package com.kayai.assistant.ai

import android.content.Context
import com.kayai.assistant.device.KayaScreenAgentPolicy
import com.kayai.assistant.security.SecureSecretStore
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Encrypted, bounded memory of recent action outcomes, screen observations, and
 * which strategy worked best (e.g. background_weather vs native_app vs browser_search,
 * accessibility_click vs vision_tap).
 *
 * - Stored via [SecureSecretStore] (Android Keystore-backed encryption).
 * - Sensitive/banking packages and secret-like strings are never recorded.
 * - Read by [KayaSmartRouter] and [KayAiAgentRuntime] so Kaya learns the easiest
 *   working route over time.
 */
object KayaActionMemoryStore {
    private const val STORE_KEY = "action.memory.v1"
    private const val MAX_ENTRIES = 60

    data class Entry(
        val at: Long,
        val intent: String,
        val strategy: String,
        val app: String,
        val ok: Boolean,
        val durationMs: Long,
        val summary: String,
    )

    private val lock = Any()

    fun record(
        context: Context,
        intent: String,
        strategy: String,
        ok: Boolean,
        summary: String,
        app: String = "",
        durationMs: Long = 0L,
    ) {
        val cleanIntent = intent.trim().lowercase(Locale.ROOT).take(48)
        val cleanStrategy = strategy.trim().lowercase(Locale.ROOT).take(36)
        if (cleanIntent.isBlank() || cleanStrategy.isBlank()) return
        if (app.isNotBlank() && KayaScreenAgentPolicy.isSensitiveApp(app)) return
        val safeSummary = sanitize(summary).take(220)
        if (safeSummary.isBlank()) return

        synchronized(lock) {
            runCatching {
                val secrets = SecureSecretStore(context.applicationContext)
                val existing = runCatching { JSONArray(secrets.get(STORE_KEY) ?: "[]") }.getOrElse { JSONArray() }
                val item = JSONObject()
                    .put("at", System.currentTimeMillis())
                    .put("intent", cleanIntent)
                    .put("strategy", cleanStrategy)
                    .put("app", app.take(100))
                    .put("ok", ok)
                    .put("duration_ms", durationMs.coerceAtLeast(0L))
                    .put("summary", safeSummary)
                val next = JSONArray()
                next.put(item)
                for (i in 0 until existing.length()) {
                    if (next.length() >= MAX_ENTRIES) break
                    existing.optJSONObject(i)?.let { next.put(it) }
                }
                secrets.put(STORE_KEY, next.toString())
            }
        }
    }

    fun recent(context: Context, limit: Int = 20): List<Entry> = synchronized(lock) {
        runCatching {
            val secrets = SecureSecretStore(context.applicationContext)
            val array = JSONArray(secrets.get(STORE_KEY) ?: "[]")
            buildList {
                for (i in 0 until minOf(array.length(), limit.coerceIn(1, MAX_ENTRIES))) {
                    val obj = array.optJSONObject(i) ?: continue
                    val intent = obj.optString("intent")
                    val strategy = obj.optString("strategy")
                    if (intent.isBlank() || strategy.isBlank()) continue
                    add(
                        Entry(
                            at = obj.optLong("at"),
                            intent = intent,
                            strategy = strategy,
                            app = obj.optString("app"),
                            ok = obj.optBoolean("ok"),
                            durationMs = obj.optLong("duration_ms"),
                            summary = obj.optString("summary"),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    /** Returns the highest-scoring strategy seen for [intent], or null if no success yet. */
    fun bestStrategyFor(context: Context, intent: String): String? {
        val target = intent.trim().lowercase(Locale.ROOT)
        val entries = recent(context, MAX_ENTRIES).filter { it.intent == target }
        if (entries.isEmpty()) return null
        val grouped = entries.groupBy { it.strategy }
        return grouped.mapNotNull { (strategy, list) ->
            val successes = list.count { it.ok }
            if (successes == 0) return@mapNotNull null
            val rate = successes.toDouble() / list.size
            val avgMs = list.filter { it.ok && it.durationMs > 0 }.map { it.durationMs }.average()
                .takeIf { !it.isNaN() } ?: 4_000.0
            val score = rate * 10.0 - (avgMs / 10_000.0).coerceAtMost(3.0)
            strategy to score
        }.maxByOrNull { it.second }?.first
    }

    /** Strategies that failed most recently for [intent] with no newer success. */
    fun recentlyFailedStrategies(context: Context, intent: String, windowMs: Long = 30 * 60_000L): Set<String> {
        val target = intent.trim().lowercase(Locale.ROOT)
        val cutoff = System.currentTimeMillis() - windowMs
        val grouped = recent(context, MAX_ENTRIES)
            .filter { it.intent == target && it.at >= cutoff }
            .groupBy { it.strategy }
        return grouped.filterValues { list ->
            val latest = list.maxByOrNull { it.at }
            latest != null && !latest.ok
        }.keys
    }

    /** Compact prompt section so Kaya remembers recent actions, screen reads, and working routes. */
    fun promptContext(context: Context, query: String): String {
        val all = recent(context, 30)
        if (all.isEmpty()) return ""
        val qTokens = tokens(query)
        val matched = if (qTokens.isNotEmpty()) {
            all.filter { entry ->
                val eTokens = tokens("${entry.intent} ${entry.strategy} ${entry.summary} ${entry.app}")
                qTokens.any { it in eTokens }
            }.take(4)
        } else emptyList()
        val picked = (matched + all.take(4)).distinctBy { it.at to it.summary }.take(6)
        if (picked.isEmpty()) return ""
        return buildString {
            appendLine("[ACTION & SCREEN MEMORY — recent verified outcomes & learned routes]")
            picked.forEach { entry ->
                val status = if (entry.ok) "OK" else "FAIL"
                val appPart = if (entry.app.isNotBlank()) " (${entry.app.substringAfterLast('.')})" else ""
                val timePart = if (entry.durationMs > 0) " ${entry.durationMs}ms" else ""
                appendLine("- [$status] ${entry.intent} via ${entry.strategy}$appPart$timePart: ${entry.summary}")
            }
        }.trim()
    }

    private fun sanitize(raw: String): String = raw
        .replace(Regex("\\s+"), " ")
        .replace(Regex("""\b(?:\d[ -]?){4,}\b"""), "[number hidden]")
        .replace(Regex("""\b(?:otp|one[- ]time password|cvv|pin|password|passcode)\b""", RegexOption.IGNORE_CASE), "[secret hidden]")
        .trim()

    private fun tokens(value: String): Set<String> =
        Regex("[\\p{L}\\p{N}]{2,}").findAll(value.lowercase(Locale.ROOT))
            .map { it.value }.toSet()
}
