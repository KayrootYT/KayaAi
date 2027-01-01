package com.kayai.assistant.weather

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * Key-less live weather API client.
 * - Open-Meteo forecast / air-quality / geocoding (metric, Asia/Kolkata).
 * - India Meteorological Department official public district-warning WFS
 *   (https://mausam.imd.gov.in/responsive/districtWiseWarningGIS.php).
 *   api.imd.gov.in requires an API key, so no private credentials are used.
 */
internal object WeatherApiService {
    private const val FORECAST = "https://api.open-meteo.com/v1/forecast"
    private const val GEOCODE = "https://geocoding-api.open-meteo.com/v1/search"
    private const val AIR_QUALITY = "https://air-quality-api.open-meteo.com/v1/air-quality"
    private const val IMD_WFS =
        "https://reactjs.imd.gov.in/geoserver/ows?service=WFS&version=1.1.0" +
        "&request=GetFeature&typename=imd%3Adistrict_warnings_india" +
        "&srsname=EPSG%3A4326&outputFormat=application%2Fjson" +
        "&propertyName=District,state,Date,updated_at,Day_1,Day1_text,Day_2,Day2_text,Day_3,Day3_text"

    fun searchCities(query: String): List<WeatherLocation> {
        val q = query.trim().take(60)
        if (q.isBlank()) return emptyList()
        val url = "$GEOCODE?name=${URLEncoder.encode(q, "UTF-8")}&count=8&language=en&format=json"
        val body = httpGet(url) ?: return emptyList()
        return parseGeocoding(body)
    }

    fun fetchForecast(location: WeatherLocation): Triple<CurrentWeather?, List<HourlyWeather>, List<DailyWeather>> {
        val url = "$FORECAST?latitude=${"%.4f".format(Locale.US, location.latitude)}" +
            "&longitude=${"%.4f".format(Locale.US, location.longitude)}" +
            "&current=temperature_2m,relative_humidity_2m,apparent_temperature,is_day,precipitation," +
            "weather_code,cloud_cover,pressure_msl,wind_speed_10m,wind_direction_10m,wind_gusts_10m,uv_index" +
            "&hourly=temperature_2m,precipitation_probability,precipitation,weather_code" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max," +
            "precipitation_sum,sunrise,sunset,uv_index_max,wind_speed_10m_max" +
            "&timezone=Asia%2FKolkata&forecast_days=16"
        val body = httpGet(url) ?: return Triple(null, emptyList(), emptyList())
        return parseForecast(body)
    }

    fun fetchAirQuality(location: WeatherLocation): AirQuality? {
        val url = "$AIR_QUALITY?latitude=${"%.4f".format(Locale.US, location.latitude)}" +
            "&longitude=${"%.4f".format(Locale.US, location.longitude)}" +
            "&current=us_aqi,pm2_5,pm10,ozone,nitrogen_dioxide,sulphur_dioxide,carbon_monoxide" +
            "&timezone=Asia%2FKolkata"
        val body = httpGet(url) ?: return null
        return parseAirQuality(body)
    }

    /** Fetches official IMD district warnings; returns empty list if unavailable. */
    fun fetchImdAlerts(location: WeatherLocation): List<ImdWeatherAlert> {
        val body = httpGet(IMD_WFS, connectMs = 8_000, readMs = 12_000) ?: return emptyList()
        return parseImdAlerts(body, location)
    }

    /** GET with bounded retry on transient network/5xx failures. Never blocks main thread. */
    private fun httpGet(urlString: String, connectMs: Int = 5_000, readMs: Int = 8_000): String? {
        repeat(2) { attempt ->
            val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectMs
                readTimeout = readMs
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "KayaAI/1.0 (Indian Weather System)")
                setRequestProperty("Accept", "application/json")
            }
            try {
                val code = conn.responseCode
                if (code in 200..299) {
                    return BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                }
                if (code < 500) return null // 4xx: no point retrying
            } catch (_: Throwable) {
                // Retry once on IOException / timeout.
            } finally {
                conn.disconnect()
            }
            if (attempt == 0) Thread.sleep(350L)
        }
        return null
    }

    internal fun parseGeocoding(json: String): List<WeatherLocation> = runCatching {
        val results = JSONObject(json).optJSONArray("results") ?: return emptyList()
        (0 until results.length()).mapNotNull { i ->
            val o = results.optJSONObject(i) ?: return@mapNotNull null
            val lat = o.optDouble("latitude", Double.NaN)
            val lon = o.optDouble("longitude", Double.NaN)
            if (lat.isNaN() || lon.isNaN()) return@mapNotNull null
            WeatherLocation(
                name = o.optString("name").ifBlank { return@mapNotNull null },
                admin1 = o.optString("admin1"),
                state = o.optString("admin1"),
                district = o.optString("admin2"),
                country = o.optString("country"),
                latitude = lat,
                longitude = lon,
                source = "manual",
            )
        }.sortedWith(compareBy<WeatherLocation> { it.country != "India" }.thenBy { -it.name.length })
    }.getOrDefault(emptyList())

    internal fun parseForecast(json: String): Triple<CurrentWeather?, List<HourlyWeather>, List<DailyWeather>> = runCatching {
        val root = JSONObject(json)
        val currentObj = root.optJSONObject("current")
        val current = currentObj?.let { c ->
            val temp = c.optDouble("temperature_2m", Double.NaN)
            if (temp.isNaN()) null else CurrentWeather(
                time = c.optString("time"),
                temperatureC = temp,
                feelsLikeC = c.optDouble("apparent_temperature", temp),
                humidity = c.optInt("relative_humidity_2m", -1),
                precipitationMm = c.optDouble("precipitation", 0.0),
                weatherCode = c.optInt("weather_code", -1),
                condition = weatherCondition(c.optInt("weather_code", -1)),
                windSpeedKmh = c.optDouble("wind_speed_10m", Double.NaN),
                windDirectionDeg = c.optInt("wind_direction_10m", -1),
                windGustsKmh = c.optDouble("wind_gusts_10m", Double.NaN),
                uvIndex = c.optDouble("uv_index", Double.NaN),
                cloudCover = c.optInt("cloud_cover", -1),
                pressureHpa = c.optDouble("pressure_msl", c.optDouble("surface_pressure", Double.NaN)),
                isDay = c.optInt("is_day", 1) == 1,
            )
        }
        val hourlyObj = root.optJSONObject("hourly")
        val hourly = hourlyObj?.let { h ->
            val times = h.optJSONArray("time") ?: return@let emptyList()
            val temps = h.optJSONArray("temperature_2m")
            val pops = h.optJSONArray("precipitation_probability")
            val precips = h.optJSONArray("precipitation")
            val codes = h.optJSONArray("weather_code")
            val nowHour = currentObj?.optString("time")?.take(13).orEmpty()
            val start = (0 until times.length()).firstOrNull { times.optString(it).startsWith(nowHour) } ?: 0
            (start until minOf(times.length(), start + 24)).mapNotNull { i ->
                val temp = temps?.optDouble(i, Double.NaN) ?: Double.NaN
                if (temp.isNaN()) return@mapNotNull null
                val code = codes?.optInt(i, -1) ?: -1
                HourlyWeather(
                    time = times.optString(i),
                    temperatureC = temp,
                    precipitationProbability = pops?.optInt(i, 0) ?: 0,
                    precipitationMm = precips?.optDouble(i, 0.0) ?: 0.0,
                    weatherCode = code,
                    condition = weatherCondition(code),
                )
            }
        }.orEmpty()
        val dailyObj = root.optJSONObject("daily")
        val daily = dailyObj?.let { d ->
            val dates = d.optJSONArray("time") ?: return@let emptyList()
            val max = d.optJSONArray("temperature_2m_max")
            val min = d.optJSONArray("temperature_2m_min")
            val pops = d.optJSONArray("precipitation_probability_max")
            val sums = d.optJSONArray("precipitation_sum")
            val codes = d.optJSONArray("weather_code")
            val sunrise = d.optJSONArray("sunrise")
            val sunset = d.optJSONArray("sunset")
            val uv = d.optJSONArray("uv_index_max")
            val wind = d.optJSONArray("wind_speed_10m_max")
            (0 until minOf(dates.length(), 16)).mapNotNull { i ->
                val hi = max?.optDouble(i, Double.NaN) ?: Double.NaN
                val lo = min?.optDouble(i, Double.NaN) ?: Double.NaN
                if (hi.isNaN() || lo.isNaN()) return@mapNotNull null
                val code = codes?.optInt(i, -1) ?: -1
                DailyWeather(
                    date = dates.optString(i),
                    tempMaxC = hi,
                    tempMinC = lo,
                    precipitationProbability = pops?.optInt(i, 0) ?: 0,
                    precipitationSumMm = sums?.optDouble(i, 0.0) ?: 0.0,
                    weatherCode = code,
                    condition = weatherCondition(code),
                    sunrise = sunrise?.optString(i).orEmpty(),
                    sunset = sunset?.optString(i).orEmpty(),
                    uvIndexMax = uv?.optDouble(i, Double.NaN) ?: Double.NaN,
                    windSpeedMaxKmh = wind?.optDouble(i, Double.NaN) ?: Double.NaN,
                )
            }
        }.orEmpty()
        Triple(current, hourly, daily)
    }.getOrDefault(Triple(null, emptyList(), emptyList()))

    internal fun parseAirQuality(json: String): AirQuality? = runCatching {
        val c = JSONObject(json).optJSONObject("current") ?: return null
        fun num(key: String): Double? {
            val v = c.optDouble(key, Double.NaN)
            return if (v.isNaN()) null else v
        }
        AirQuality(
            time = c.optString("time"),
            usAqi = num("us_aqi")?.toInt(),
            pm25 = num("pm2_5"),
            pm10 = num("pm10"),
            ozone = num("ozone"),
            no2 = num("nitrogen_dioxide"),
            so2 = num("sulphur_dioxide"),
            co = num("carbon_monoxide"),
        )
    }.getOrNull()

    /** Parses official IMD GeoJSON WFS; matches district or state from the location. */
    internal fun parseImdAlerts(json: String, location: WeatherLocation): List<ImdWeatherAlert> = runCatching {
        val features = JSONObject(json).optJSONArray("features") ?: return emptyList()
        val city = location.name.trim().lowercase()
        val district = location.district.trim().lowercase()
        val state = location.state.ifBlank { location.admin1 }.trim().lowercase()
        val alerts = mutableListOf<ImdWeatherAlert>()
        for (i in 0 until features.length()) {
            val p = features.optJSONObject(i)?.optJSONObject("properties") ?: continue
            val fDistrict = p.optString("District").trim()
            val fState = p.optString("state").trim()
            val matchesDistrict = fDistrict.lowercase().let { it == district || it == city || city in it || it in city }
            val matchesState = state.isNotBlank() && (fState.lowercase() == state || state in fState.lowercase())
            if (!matchesDistrict && !matchesState) continue
            val issued = p.optString("updated_at").ifBlank { p.optString("Date") }
            for (day in 1..3) {
                val raw = p.optString("Day_$day", "1")
                val codes = raw.split(",").mapNotNull { it.trim().toIntOrNull() }.filter { it > 1 }
                if (codes.isEmpty()) continue
                val labels = codes.mapNotNull { IMD_WARNING_LABELS[it] }.distinct()
                val text = p.optString("Day${day}_text").trim()
                alerts += ImdWeatherAlert(
                    district = fDistrict.ifBlank { location.name },
                    state = fState.ifBlank { state },
                    day = day,
                    codes = codes,
                    labels = labels,
                    text = text,
                    issuedAt = issued,
                )
            }
        }
        alerts.distinctBy { "${it.district}|${it.day}|${it.codes}" }.take(12)
    }.getOrDefault(emptyList())
}
