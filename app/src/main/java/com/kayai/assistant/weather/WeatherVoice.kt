package com.kayai.assistant.weather

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Converts live verified [WeatherBundle] data into short, natural Hindi / Hinglish /
 * English spoken answers. Answers the actual question instead of reading a report
 * and never invents numbers.
 */
internal object WeatherVoice {
    suspend fun answer(context: android.content.Context, query: String): String = withContext(Dispatchers.IO) {
        val q = query.lowercase(Locale.ROOT)
        val requestedCity = extractCityName(q)
        val location = if (!requestedCity.isNullOrBlank()) {
            WeatherApiService.searchCities(requestedCity).firstOrNull { it.country.equals("India", true) }
                ?: WeatherApiService.searchCities(requestedCity).firstOrNull()
        } else null
        val bundle = WeatherRepository.getWeather(context, location)
            ?: return@withContext "Mausam data abhi available nahi hai. City bata kar dobara poochho ya internet check karo."
        val stalePrefix = if (bundle.isStale) "Purana cached data: " else ""
        val place = bundle.location.name

        val cur = bundle.current
        val today = bundle.daily.firstOrNull()
        val tomorrow = bundle.daily.getOrNull(1)
        val aqi = bundle.airQuality

        fun fmt(v: Double?, suffix: String = "") =
            if (v == null || v.isNaN()) null else String.format(Locale.US, "%.0f", v) + suffix

        when {
            "aqi" in q || "air quality" in q || "pollution" in q || "प्रदूषण" in q -> {
                val a = aqi?.usAqi
                if (a == null) "$place ka abhi AQI data nahi mila."
                else "$place ka AQI $a — ${aqi.category}." +
                    (aqi.pm25?.let { String.format(Locale.US, " PM2.5 %.0f µg/m³.", it) } ?: "") +
                    " (Open-Meteo)"
            }
            "agale 7" in q || "7 din" in q || "next 7" in q || "week" in q || "सप्ताह" in q -> {
                val days = bundle.daily.take(7)
                if (days.isEmpty()) "$place ka 7-din ka forecast abhi nahi mila."
                else buildString {
                    append("$place ka agale 7 din: ")
                    days.forEachIndexed { i, d ->
                        append(if (i == 0) "aaj " else if (i == 1) "kal " else "${d.date.takeLast(5)} ")
                        append("${fmt(d.tempMaxC)}/${fmt(d.tempMinC)}°C")
                        if (d.precipitationProbability >= 40) append(" baarish ${d.precipitationProbability}%")
                        append("; ")
                    }
                    append("(Open-Meteo)")
                }
            }
            "kal" in q || "tomorrow" in q || "कल" in q -> {
                if (tomorrow == null) "$place ka kal ka forecast abhi nahi mila."
                else "$place mein kal ${tomorrow.condition.toLowerCase(Locale.ROOT)}, " +
                    "taapman ${fmt(tomorrow.tempMinC)} se ${fmt(tomorrow.tempMaxC)}°C, " +
                    "baarish ki sambhavna ${tomorrow.precipitationProbability}%." +
                    (if (tomorrow.precipitationProbability >= 60) " Chhatri saath rakhna." else "") +
                    " (Open-Meteo)"
            }
            "bahar" in q || "jaana sahi" in q || "go out" in q || "outing" in q -> {
                val rain = today?.precipitationProbability ?: 0
                val a = aqi?.usAqi ?: 0
                val alert = bundle.alerts.firstOrNull()
                when {
                    alert != null -> "$place ke liye IMD alert: ${alert.labels.joinToString(", ")}. Bahar jaane se pehle caution karo."
                    rain >= 60 -> "$place mein aaj baarish ki sambhavna $rain% hai — chhatri lekar nikalna."
                    a >= 200 -> "$place ka AQI $a hai (${aqi!!.category}) — bahar kam nikalna."
                    else -> "$place mein aaj mausam theek hai, ${cur?.condition?.lowercase(Locale.ROOT) ?: "saaf"}; " +
                        "baarish ${rain}%, AQI ${if (a > 0) a.toString() else "available nahi"}."
                }
            }
            "baarish" in q || "rain" in q || "बारिश" in q || "बारिस" in q -> {
                val p = today?.precipitationProbability ?: 0
                val mm = today?.precipitationSumMm ?: 0.0
                "$place mein aaj baarish ki sambhavna $p%" +
                    (if (mm > 0.1) String.format(Locale.US, " aur total %.1f mm", mm) else "") +
                    "." + if (p >= 60) " Baarish padne ke aasaar hain." else " (Open-Meteo)"
            }
            "alert" in q || "warning" in q || "चेतावनी" in q -> {
                val alert = bundle.alerts.firstOrNull()
                if (alert == null) "$place ke liye abhi koi IMD weather warning nahi dikhi."
                else "IMD warning ($place, ${alert.district}): ${alert.labels.joinToString(", ")}." +
                    (if (alert.text.isNotBlank()) " ${alert.text.take(140)}" else "") + " Source: IMD."
            }
            "temp" in q || "taapman" in q || "तापमान" in q || "degree" in q -> {
                if (cur == null) "$place ka current taapman abhi nahi mila."
                else "$place mein abhi ${fmt(cur.temperatureC, "°C")}" +
                    (if (!cur.feelsLikeC.isNaN()) ", feels like ${fmt(cur.feelsLikeC, "°C")}" else "") +
                    ", ${cur.condition.toLowerCase(Locale.ROOT)}. (Open-Meteo)"
            }
            else -> {
                if (cur == null) "$place ka mausam abhi available nahi hai."
                else buildString {
                    append("$place mein abhi ${fmt(cur.temperatureC, "°C")}, ${cur.condition.toLowerCase(Locale.ROOT)}")
                    if (!cur.feelsLikeC.isNaN()) append(" (feels like ${fmt(cur.feelsLikeC, "°C")})")
                    if (today != null) append(", aaj ${fmt(today.tempMinC)}–${fmt(today.tempMaxC)}°C, baarish ${today.precipitationProbability}%")
                    bundle.alerts.firstOrNull()?.let { append(". IMD alert: ${it.labels.firstOrNull().orEmpty()}") }
                    append(". (Open-Meteo")
                    if (bundle.alerts.isNotEmpty()) append(" + IMD")
                    append(")")
                }
            }
        }.let { stalePrefix + it }
    }

    /** Extracts a city name from common Hindi/Hinglish/English weather phrasings. */
    internal fun extractCityName(query: String): String? {
        // Common Indian city shortcuts like "Delhi ka weather"
        val known = listOf("Delhi", "Mumbai", "Bengaluru", "Bangalore", "Hyderabad", "Chennai", "Kolkata", "Pune", "Jaipur", "Lucknow", "Ahmedabad", "Kochi", "Chandigarh", "Patna", "Bhopal", "Indore", "Nagpur", "Surat", "Guwahati", "Dehradun", "Shimla", "Srinagar")
        val canonical = known.firstOrNull { Regex("""\b${Regex.escape(it)}\b""", RegexOption.IGNORE_CASE).containsMatchIn(query) }
        if (canonical != null) return canonical
        // Title-case any other extracted city so lowercase-normalised callers stay readable.
        return firstPatternCity(query)?.split(' ')?.joinToString(" ") { word ->
            word.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
        }
    }

    private fun firstPatternCity(query: String): String? {
        val stop = setOf("aaj", "kal", "agale", "next", "today", "tomorrow", "area", "mere", "mera", "kaisa", "hogi", "hai", "batao", "bataiye")
        val patterns = listOf(
            Regex("""(?:weather|mausam|temperature|temp|forecast|aqi|baarish|rain)\s+(?:in|at|of|for|mein|me|ka|ki)\s+([A-Za-z][A-Za-z\s]{1,28})""", RegexOption.IGNORE_CASE),
            Regex("""^([A-Za-z][A-Za-z\s]{1,28}?)\s+(?:ka|ki|mein|me|weather|mausam|temperature|forecast|baarish|rain)\b""", RegexOption.IGNORE_CASE),
            Regex("""\b(?:kal|aaj|tomorrow|today)\s+([A-Za-z][A-Za-z\s]{1,24}?)\s+(?:mein|me|ka|ki)\b""", RegexOption.IGNORE_CASE),
        )
        for (regex in patterns) {
            val match = regex.find(query)?.groupValues?.get(1)?.trim().orEmpty()
                .split(Regex("\\s+")).takeWhile { it.lowercase() !in stop }.joinToString(" ").trim()
            if (match.length >= 2) return match
        }
        return null
    }
}
