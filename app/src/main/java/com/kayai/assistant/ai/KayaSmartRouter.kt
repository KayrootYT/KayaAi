package com.kayai.assistant.ai

import android.content.Context
import com.kayai.assistant.device.KayaInstalledAppsScanner
import com.kayai.assistant.device.KayaLocationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * Picks the simplest, fastest, lowest-friction execution route for a user request
 * instead of always opening apps or always failing on web snippets.
 *
 * Example for "temperature batao":
 *  1) background_weather (Open-Meteo live JSON API — zero app switch, instant)
 *  2) background_web (DuckDuckGo Lite search)
 *  3) native_app (installed Weather app, if any)
 *  4) browser_search (open Google search + read/vision screen)
 */
object KayaSmartRouter {
    enum class Route {
        BACKGROUND_WEATHER,
        BACKGROUND_WEB,
        NATIVE_APP,
        BROWSER_SEARCH,
        ACCESSIBILITY_UI,
        VISION_UI,
    }

    data class Strategy(
        val intent: String,
        val primary: Route,
        val fallbacks: List<Route>,
        val userForced: Boolean,
        val reason: String,
        val installedWeatherApp: String? = null,
        val learnedBest: String? = null,
    ) {
        fun promptHint(): String = buildString {
            appendLine("[SMART STRATEGY — pick the easiest route]")
            appendLine("Intent: $intent | Primary: ${primary.name} | Fallbacks: ${fallbacks.joinToString(" -> ") { it.name }}")
            appendLine("Why: $reason")
            if (!installedWeatherApp.isNullOrBlank()) appendLine("Detected weather app: $installedWeatherApp")
            if (!learnedBest.isNullOrBlank()) appendLine("Memory says best working route before: $learnedBest")
            append("Rule: Do NOT open apps unnecessarily when a verified background answer is already available above. If the primary route fails or the user explicitly asked to open an app/Google, follow the next fallback route and verify on screen (READ_SCREEN or CAPTURE_AND_ANALYZE / VISION_TAP).")
        }.trim()
    }

    fun decide(context: Context, query: String): Strategy {
        val q = query.lowercase(Locale.ROOT).trim()
        val isWeather = isWeatherQuery(q)
        val explicitBrowser = listOf(
            "google khol", "browser khol", "chrome khol", "open google", "open browser",
            "google par search", "google pe search", "google mein search", "google me search",
            "search on google", "google khol ke", "browser mein", "browser me"
        ).any { q.contains(it) }
        val explicitWeatherApp = isWeather && listOf(
            "weather app", "app khol", "app mein", "app me", "open weather", "mausam app"
        ).any { q.contains(it) }
        val isLiveWeb = KayaWebSearch.shouldSearch(q)
        val isScreenUi = listOf(
            "click", "tap", "press", "scroll", "type", "screen", "button", "daba", "dabao",
            "dekho screen", "screen par", "screen pe", "screenshot", "क्लिक", "दबाओ", "स्क्रीन"
        ).any { q.contains(it) }

        val weatherApp = if (isWeather) findWeatherAppLabel(context) else null

        if (isWeather) {
            val learned = KayaActionMemoryStore.bestStrategyFor(context, "weather")
            val failed = KayaActionMemoryStore.recentlyFailedStrategies(context, "weather")
            return when {
                explicitBrowser -> Strategy(
                    intent = "weather",
                    primary = Route.BROWSER_SEARCH,
                    fallbacks = listOf(Route.BACKGROUND_WEATHER, Route.NATIVE_APP),
                    userForced = true,
                    reason = "User explicitly asked to search in Google/browser.",
                    installedWeatherApp = weatherApp,
                    learnedBest = learned,
                )
                explicitWeatherApp -> Strategy(
                    intent = "weather",
                    primary = if (weatherApp != null) Route.NATIVE_APP else Route.BROWSER_SEARCH,
                    fallbacks = listOf(Route.BACKGROUND_WEATHER, Route.BROWSER_SEARCH),
                    userForced = true,
                    reason = if (weatherApp != null) "User explicitly asked to open Weather app." else "No Weather app found; falling back to Google/browser.",
                    installedWeatherApp = weatherApp,
                    learnedBest = learned,
                )
                else -> {
                    val ladder = mutableListOf(Route.BACKGROUND_WEATHER, Route.BACKGROUND_WEB)
                    if (weatherApp != null && "native_app" !in failed) ladder += Route.NATIVE_APP
                    ladder += Route.BROWSER_SEARCH
                    val filtered = ladder.filterNot { it.name.lowercase(Locale.ROOT) in failed && it != Route.BACKGROUND_WEATHER }
                        .ifEmpty { ladder }
                    Strategy(
                        intent = "weather",
                        primary = filtered.first(),
                        fallbacks = filtered.drop(1),
                        userForced = false,
                        reason = "Fastest zero-switch route is live background weather (Open-Meteo + web); open app/Google only if background lookup fails.",
                        installedWeatherApp = weatherApp,
                        learnedBest = learned,
                    )
                }
            }
        }

        if (isLiveWeb) {
            val learned = KayaActionMemoryStore.bestStrategyFor(context, "live_web")
            return if (explicitBrowser) {
                Strategy(
                    intent = "live_web",
                    primary = Route.BROWSER_SEARCH,
                    fallbacks = listOf(Route.BACKGROUND_WEB),
                    userForced = true,
                    reason = "User explicitly asked to open Google/browser.",
                    learnedBest = learned,
                )
            } else {
                Strategy(
                    intent = "live_web",
                    primary = Route.BACKGROUND_WEB,
                    fallbacks = listOf(Route.BROWSER_SEARCH),
                    userForced = false,
                    reason = "Background web search answers fastest without interrupting the current screen.",
                    learnedBest = learned,
                )
            }
        }

        if (isScreenUi) {
            val learned = KayaActionMemoryStore.bestStrategyFor(context, "screen_ui")
            val primary = if (learned == "vision_tap") Route.VISION_UI else Route.ACCESSIBILITY_UI
            val fallback = if (primary == Route.VISION_UI) Route.ACCESSIBILITY_UI else Route.VISION_UI
            return Strategy(
                intent = "screen_ui",
                primary = primary,
                fallbacks = listOf(fallback),
                userForced = false,
                reason = "Try structured Accessibility #ids/text first, then fall back to screenshot Vision tap (VISION_TAP / CAPTURE_AND_ANALYZE).",
                learnedBest = learned,
            )
        }

        return Strategy(
            intent = "general",
            primary = Route.ACCESSIBILITY_UI,
            fallbacks = listOf(Route.VISION_UI, Route.BACKGROUND_WEB),
            userForced = false,
            reason = "Choose the simplest direct tool (direct answer > background search > app > browser + screen vision).",
            learnedBest = KayaActionMemoryStore.bestStrategyFor(context, "general"),
        )
    }

    fun isWeatherQuery(query: String): Boolean {
        val q = query.lowercase(Locale.ROOT)
        return listOf(
            "temperature", "temp ", "temp?", "taapman", "तापमान", "weather", "mausam", "मौसम",
            "forecast", "baarish", "barish", "barsaat", "बारिश", "rain today", "rain tomorrow",
            "will it rain", "humidity", "garmi kitni", "thand kitni", "kitna degree", "degree hai",
            "aqi", "air quality", "pollution", "प्रदूषण", "bahar jaana", "baahar jaana", "ghar se bahar",
            "chhatri", "umbrella", "7 din", "agale din", "warning", "alert"
        ).any { q.contains(it) } || q.trim() == "temp"
    }

    private fun findWeatherAppLabel(context: Context): String? = runCatching {
        val apps = KayaInstalledAppsScanner.scan(context, query = "weather")
        apps.firstOrNull { it.hasLaunchIntent }?.label
            ?: KayaInstalledAppsScanner.scan(context, query = "mausam").firstOrNull { it.hasLaunchIntent }?.label
    }.getOrNull()

    /**
     * Extracts a likely city/place name from a Hindi/Hinglish/English weather query.
     * Returns null when the user didn't specify a place (e.g. "temperature batao").
     */
    fun extractCity(query: String): String? {
        val clean = query.replace(Regex("[?!.,।]+"), " ").replace(Regex("\\s+"), " ").trim()
        val patterns = listOf(
            Regex("""(?:weather|temperature|temp|mausam|forecast|taapman)\s+(?:in|at|of|for|mein|me|ka|ki)\s+([A-Za-z][A-Za-z\s]{1,30})""", RegexOption.IGNORE_CASE),
            Regex("""^([A-Za-z][A-Za-z\s]{1,28}?)\s+(?:ka|ki|mein|me|weather|temperature|temp|mausam)\b""", RegexOption.IGNORE_CASE),
        )
        val stopWords = setOf(
            "aaj", "abhi", "kal", "today", "tomorrow", "now", "current", "local", "live",
            "batao", "bata", "batado", "kya", "kitna", "kitni", "kaisa", "kaisi", "hai", "ha",
            "mere", "mera", "yahan", "yaha", "wahan", "waha", "city", "phone", "please", "mujhe",
            "temperature", "temp", "weather", "mausam", "forecast", "taapman", "google", "app", "show"
        )
        for (pattern in patterns) {
            val match = pattern.find(clean)?.groupValues?.getOrNull(1)?.trim() ?: continue
            val words = match.split(Regex("\\s+")).filter { it.lowercase(Locale.ROOT) !in stopWords }
            if (words.isNotEmpty()) {
                val candidate = words.take(3).joinToString(" ").trim()
                if (candidate.length >= 2) return candidate
            }
        }
        return null
    }

    /**
     * Key-less real-time weather lookup using Open-Meteo (geocoding + current forecast).
     * Never invents data; returns empty string on any failure or missing location.
     */
    suspend fun fetchLiveWeatherSummary(context: Context, query: String): String = withContext(Dispatchers.IO) {
        // Keyless Indian Weather System (Open-Meteo + IMD) answers directly.
        com.kayai.assistant.weather.WeatherVoice.answer(context, query).also {
            if (it.isNotBlank()) return@withContext it
        }
        val started = System.currentTimeMillis()
        try {
            val city = extractCity(query)
            val target: Triple<Double, Double, String>? = if (!city.isNullOrBlank()) {
                geocodeCity(city)
            } else {
                KayaLocationContext.coordinates(context)?.let { (lat, lon, locality) ->
                    Triple(lat, lon, locality?.takeIf { it.isNotBlank() } ?: "current location")
                }
            }
            if (target == null) return@withContext ""
            val (lat, lon, label) = target
            val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m" +
                "&timezone=auto"
            val json = httpGet(url) ?: return@withContext ""
            val current = JSONObject(json).optJSONObject("current") ?: return@withContext ""
            val temp = current.optDouble("temperature_2m", Double.NaN)
            if (temp.isNaN()) return@withContext ""
            val feels = current.optDouble("apparent_temperature", Double.NaN)
            val humidity = current.optInt("relative_humidity_2m", -1)
            val wind = current.optDouble("wind_speed_10m", Double.NaN)
            val condition = weatherCodeLabel(current.optInt("weather_code", -1))
            val summary = buildString {
                append("Verified live weather (Open-Meteo) for ").append(label).append(": ")
                append(String.format(Locale.US, "%.1f°C", temp))
                if (!feels.isNaN()) append(String.format(Locale.US, " (feels like %.1f°C)", feels))
                if (condition.isNotBlank()) append(", ").append(condition)
                if (humidity >= 0) append(", Humidity ").append(humidity).append("%")
                if (!wind.isNaN()) append(String.format(Locale.US, ", Wind %.1f km/h", wind))
            }
            KayaActionMemoryStore.record(
                context = context,
                intent = "weather",
                strategy = "background_weather",
                ok = true,
                summary = summary,
                durationMs = System.currentTimeMillis() - started,
            )
            summary
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            KayaActionMemoryStore.record(
                context = context,
                intent = "weather",
                strategy = "background_weather",
                ok = false,
                summary = "Open-Meteo lookup failed; fallback to web/app/browser.",
                durationMs = System.currentTimeMillis() - started,
            )
            ""
        }
    }

    private fun geocodeCity(city: String): Triple<Double, Double, String>? {
        val encoded = URLEncoder.encode(city.trim().take(60), "UTF-8")
        val body = httpGet("https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=en&format=json")
            ?: return null
        val first = JSONObject(body).optJSONArray("results")?.optJSONObject(0) ?: return null
        val lat = first.optDouble("latitude", Double.NaN)
        val lon = first.optDouble("longitude", Double.NaN)
        if (lat.isNaN() || lon.isNaN()) return null
        val name = first.optString("name").ifBlank { city }
        val region = first.optString("admin1").takeIf { it.isNotBlank() && !it.equals(name, true) }
        val label = if (region != null) "$name, $region" else name
        return Triple(lat, lon, label)
    }

    private fun httpGet(urlString: String): String? {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 4_500
            readTimeout = 6_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "KayaAI/1.0")
        }
        return try {
            if (conn.responseCode !in 200..299) null
            else BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
        } catch (_: Throwable) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun weatherCodeLabel(code: Int): String = when (code) {
        0 -> "Clear sky"
        1 -> "Mainly clear"
        2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Foggy"
        51, 53, 55 -> "Drizzle"
        56, 57 -> "Freezing drizzle"
        61, 63, 65 -> "Rain"
        66, 67 -> "Freezing rain"
        71, 73, 75, 77 -> "Snow"
        80, 81, 82 -> "Rain showers"
        85, 86 -> "Snow showers"
        95 -> "Thunderstorm"
        96, 99 -> "Thunderstorm with hail"
        else -> ""
    }
}
