package com.kayai.assistant.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.net.URI
import kotlin.coroutines.coroutineContext

data class KayaWebResult(
    val title: String,
    val url: String,
    val snippet: String,
)

/**
 * Key-less web search for Kaya (DuckDuckGo Lite HTML).
 * Used when the user asks for latest/current info or explicitly says research/search —
 * results are injected into the brain context and shown as sources in chat.
 * Pure parsing parts ([parseLiteHtml], [shouldSearch]) are JVM-testable.
 */
object KayaWebSearch {
    private val SEARCH_PREFIXES = listOf(
        "research ", "search karo", "search kar", "web par dekho", "web par dhundo", "internet par",
        "internet se dhundo", "google karo", "online dekho", "look up",
    )
    private val LATEST_KEYWORDS = listOf(
        "latest", "aaj ki khabar", "aaj ka mausam", "aaj ka rate", "aaj ka bhav", "aaj ka match",
        "aaj ka result", "aaj ka score", "aaj ka news", "breaking", "taaza", "current", "news",
        "mausam kaisa", "weather today", "stock price", "bhav", "rate kya",
        "khel ka score", "match score", "result kab", "chunav", "election result",
        "temperature", "temp kitna", "taapman", "तापमान", "garmi kitni",
        "weather", "forecast", "mausam", "मौसम", "बारिश", "बारिस", "rain today", "rain tomorrow",
        "will it rain", "humidity", "wind speed", "sunrise", "sunset",
    )

    private val TemporalFollowUp = listOf(
        "aaj", "latest", "news", "match", "score", "price", "rate", "bhav", "khabar", "result",
    )

    private val WEATHER_KEYWORDS = listOf(
        "weather", "mausam", "मौसम", "forecast", "baarish", "barish", "barsaat", "बारिश", "बारिस", "rain", "humidity",
        "temperature", "taapman", "तापमान", "garmi kitni", "thand kitni",
    )

    /**
     * Carry an unfinished live-information request across a short follow-up such as
     * "Uttarakhand" after Kaya asked where to check the weather.
     */
    fun contextualSearchQuery(previousUserTexts: List<String>, latestUserText: String): String {
        val latest = latestUserText.trim()
        if (latest.isBlank() || shouldSearch(latest)) return latest
        val priorLiveRequest = previousUserTexts.asReversed().firstOrNull { shouldSearch(it) }
            ?: return latest
        val casualChat = setOf(
            "lol", "lmao", "haha", "hahaha", "hehe", "ok", "okay", "haan", "han", "acha", "accha",
            "theek", "thik", "thanks", "thank", "shukriya", "hmm", "hmmm", "suno", "arre", "arey",
            "kya", "kya hua", "good", "nice", "cool", "great", "hi", "hello", "hey", "bye",
        )
        val normalizedLatest = latest.lowercase().trim().trimEnd('.', '!', '?', '।', ',')
        val followUpCue = Regex("\\b(yahan|wahan|mein|me|ka|ki|kitna|kitni|kya|kaisa|kaisi|how|what|will|aaj|kal|abhi|batao|bata|batado|bataye|bataiye|uttarakhand|tell)\\b")
        val weatherFollowUp = normalizedLatest !in casualChat &&
            latest.split(Regex("\\s+")).size <= 7 &&
            (WEATHER_KEYWORDS.any { priorLiveRequest.lowercase().contains(it) } ||
                TemporalFollowUp.any { normalised -> priorLiveRequest.lowercase().contains(normalised) }) &&
            followUpCue.containsMatchIn(normalizedLatest)
        return if (weatherFollowUp) "$priorLiveRequest; location/context: $latest" else latest
    }

    fun shouldSearch(query: String): Boolean {
        val text = query.trim().lowercase()
        if (text.isEmpty()) return false
        if (SEARCH_PREFIXES.any { text.startsWith(it) }) return true
        // Weather is inherently time- and location-sensitive. Match common Hindi/Hinglish
        // phrasing instead of requiring one exact phrase such as "weather today".
        if (WEATHER_KEYWORDS.any { text.contains(it) }) return true
        return LATEST_KEYWORDS.any { text.contains(it) }
    }

    /** Parses DuckDuckGo Lite HTML into results. Best-effort regex over result anchors/snippets. */
    fun parseLiteHtml(html: String): List<KayaWebResult> {
        val linkPattern = Regex(
            """<a[^>]*\bhref=["'](?://duckduckgo\.com/l/\?uddg=([^&"']+)[^"']*|([^"']+))["'][^>]*class=['"][^'"]*result-link[^'"]*['"][^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        val snippetPattern = Regex(
            """<td[^>]*class=['"][^'"]*result-snippet[^'"]*['"][^>]*>(.*?)</td>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        val snippets = snippetPattern.findAll(html).map { cleanHtml(it.groupValues[1]) }.toList()
        val results = mutableListOf<KayaWebResult>()
        linkPattern.findAll(html).forEachIndexed { index, match ->
            val encoded = match.groupValues[1]
            val direct = match.groupValues[2]
            val url = when {
                encoded.isNotBlank() -> runCatching { java.net.URLDecoder.decode(encoded, "UTF-8") }.getOrDefault(encoded)
                direct.startsWith("http") -> direct
                direct.startsWith("//duckduckgo.com/l/?uddg=") ->
                    runCatching { java.net.URLDecoder.decode(direct.substringAfter("uddg=").substringBefore("&"), "UTF-8") }.getOrDefault(direct)
                else -> direct
            }
            val title = cleanHtml(match.groupValues[3])
            val safeUrl = runCatching {
                URI(url).takeIf { it.scheme.equals("http", true) || it.scheme.equals("https", true) }
                    ?.takeIf { it.host?.isNotBlank() == true && it.userInfo == null }?.toString()
            }.getOrNull()
            if (title.isNotBlank() && safeUrl != null) {
                results += KayaWebResult(title, safeUrl, snippets.getOrElse(index) { "" })
            }
        }
        return results.distinctBy { it.url }.take(6)
    }

    fun cleanHtml(html: String): String = html
        .replace(Regex("<[^>]+>"), " ")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#x27;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace(Regex("\\s+"), " ")
        .trim()

    fun formatForBrain(results: List<KayaWebResult>): String {
        if (results.isEmpty()) return ""
        return buildString {
            appendLine("[WEB SEARCH RESULTS — use only these facts for current/latest details; if the answer is not here, say you could not confirm]")
            results.forEachIndexed { i, r ->
                appendLine("${i + 1}. ${r.title} — ${r.url}")
                if (r.snippet.isNotBlank()) appendLine("   ${r.snippet.take(300)}")
            }
        }
    }

    suspend fun search(query: String, maxResults: Int = 5): List<KayaWebResult> = withContext(Dispatchers.IO) {
        val encodedQuery = URLEncoder.encode(query.trim().take(300), "UTF-8")
        val connection = (URL("https://lite.duckduckgo.com/lite/?q=$encodedQuery")).openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.connectTimeout = 15_000
        connection.readTimeout = 20_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 KayaAI/1.0")
        connection.setRequestProperty("Accept-Language", "en-IN,en;q=0.9,hi;q=0.8")
        val cancelHook = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause != null) runCatching { connection.disconnect() }
        }
        try {
            coroutineContext.ensureActive()
            val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
                ?: return@withContext emptyList()
            val html = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            coroutineContext.ensureActive()
            parseLiteHtml(html).take(maxResults.coerceIn(1, 8))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            emptyList()
        } finally {
            cancelHook?.dispose()
            connection.disconnect()
        }
    }
}
