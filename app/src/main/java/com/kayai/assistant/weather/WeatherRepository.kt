package com.kayai.assistant.weather

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Single source of truth for Indian weather: location resolution, keyless Open-Meteo +
 * official IMD warnings, persistent cache with stale fallback, and periodic background refresh.
 * All network and storage work happens on Dispatchers.IO.
 */
object WeatherRepository {
    private const val PREFS = "kayai_weather_cache"
    private const val KEY_BUNDLE = "last_bundle"
    const val CACHE_TTL_MS = 15 * 60 * 1_000L
    private const val REFRESH_JOB_ID = 84721

    @Volatile private var memoryCache: WeatherBundle? = null

    suspend fun getWeather(
        context: Context,
        requested: WeatherLocation? = null,
        forceRefresh: Boolean = false,
        includeImd: Boolean = true,
    ): WeatherBundle? = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val location = requested ?: WeatherLocationService.loadSelected(app)
            ?: WeatherLocationService.detect(app, requestFresh = false)
        if (location == null) {
            return@withContext cached(app)?.let { it.copy(isStale = true, fromCache = true) }
        }
        val cachedNow = cached(app)
        if (!forceRefresh && cachedNow != null && !cachedNow.isStale && samePlace(cachedNow.location, location)) {
            return@withContext cachedNow
        }
        val forecastDeferred = async { WeatherApiService.fetchForecast(location) }
        val aqiDeferred = async { WeatherApiService.fetchAirQuality(location) }
        val imdDeferred = if (includeImd) async { WeatherApiService.fetchImdAlerts(location) } else null
        val (current, hourly, daily) = forecastDeferred.await()
        val aqi = aqiDeferred.await()
        val alerts = imdDeferred?.await().orEmpty()
        if (current == null && daily.isEmpty()) {
            return@withContext cachedNow?.let { it.copy(isStale = true, fromCache = true) }
        }
        val bundle = WeatherBundle(
            location = location,
            current = current,
            hourly = hourly,
            daily = daily,
            airQuality = aqi,
            alerts = alerts,
            fetchedAtEpochMs = System.currentTimeMillis(),
            isStale = false,
            fromCache = false,
        )
        save(app, bundle)
        bundle
    }

    /** Loads cache without network; marks stale when older than [CACHE_TTL_MS]. */
    fun cached(context: Context): WeatherBundle? {
        memoryCache?.let { return markStale(it) }
        val raw = runCatching {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_BUNDLE, "").orEmpty()
        }.getOrDefault("")
        if (raw.isBlank()) return null
        val parsed = runCatching { deserialize(JSONObject(raw)) }.getOrNull()
        if (parsed != null) memoryCache = parsed
        return parsed?.let { markStale(it) }
    }

    fun save(context: Context, bundle: WeatherBundle) {
        memoryCache = bundle
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_BUNDLE, serialize(bundle).toString()).apply()
        }
    }

    fun clearCache(context: Context) {
        memoryCache = null
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_BUNDLE).apply()
    }

    fun isFresh(bundle: WeatherBundle): Boolean =
        System.currentTimeMillis() - bundle.fetchedAtEpochMs <= CACHE_TTL_MS

    private fun markStale(bundle: WeatherBundle): WeatherBundle =
        bundle.copy(isStale = !isFresh(bundle), fromCache = true)

    private fun samePlace(a: WeatherLocation, b: WeatherLocation): Boolean =
        kotlin.math.abs(a.latitude - b.latitude) < 0.15 && kotlin.math.abs(a.longitude - b.longitude) < 0.15

    /** Schedules a bounded periodic background refresh via the platform JobScheduler. */
    fun scheduleBackgroundRefresh(context: Context) {
        val app = context.applicationContext
        val scheduler = app.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        if (scheduler.allPendingJobs.any { it.id == REFRESH_JOB_ID }) return
        val job = JobInfo.Builder(
            REFRESH_JOB_ID,
            ComponentName(app, WeatherRefreshJobService::class.java)
        )
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(30 * 60 * 1_000L)
            .setPersisted(true)
            .build()
        runCatching { scheduler.schedule(job) }
    }

    // ---------------- JSON cache serialization ----------------

    internal fun serialize(b: WeatherBundle): JSONObject {
        val loc = JSONObject()
            .put("name", b.location.name).put("admin1", b.location.admin1).put("state", b.location.state)
            .put("district", b.location.district).put("country", b.location.country)
            .put("latitude", b.location.latitude).put("longitude", b.location.longitude)
            .put("source", b.location.source)
        val cur = b.current?.let { c ->
            JSONObject()
                .put("time", c.time).put("temperatureC", c.temperatureC).put("feelsLikeC", c.feelsLikeC)
                .put("humidity", c.humidity).put("precipitationMm", c.precipitationMm)
                .put("weatherCode", c.weatherCode).put("condition", c.condition)
                .put("windSpeedKmh", c.windSpeedKmh).put("windDirectionDeg", c.windDirectionDeg)
                .put("windGustsKmh", c.windGustsKmh).put("uvIndex", c.uvIndex)
                .put("cloudCover", c.cloudCover).put("pressureHpa", c.pressureHpa).put("isDay", c.isDay)
        }
        val hourly = JSONArray().apply {
            b.hourly.forEach { h ->
                put(JSONObject().put("time", h.time).put("temperatureC", h.temperatureC)
                    .put("precipitationProbability", h.precipitationProbability)
                    .put("precipitationMm", h.precipitationMm).put("weatherCode", h.weatherCode)
                    .put("condition", h.condition))
            }
        }
        val daily = JSONArray().apply {
            b.daily.forEach { d ->
                put(JSONObject().put("date", d.date).put("tempMaxC", d.tempMaxC).put("tempMinC", d.tempMinC)
                    .put("precipitationProbability", d.precipitationProbability)
                    .put("precipitationSumMm", d.precipitationSumMm).put("weatherCode", d.weatherCode)
                    .put("condition", d.condition).put("sunrise", d.sunrise).put("sunset", d.sunset)
                    .put("uvIndexMax", d.uvIndexMax).put("windSpeedMaxKmh", d.windSpeedMaxKmh))
            }
        }
        val aqi = b.airQuality?.let { a ->
            JSONObject().put("time", a.time).put("usAqi", a.usAqi).put("pm25", a.pm25)
                .put("pm10", a.pm10).put("ozone", a.ozone).put("no2", a.no2).put("so2", a.so2).put("co", a.co)
        }
        val alerts = JSONArray().apply {
            b.alerts.forEach { al ->
                put(JSONObject().put("district", al.district).put("state", al.state).put("day", al.day)
                    .put("codes", JSONArray(al.codes)).put("labels", JSONArray(al.labels))
                    .put("text", al.text).put("issuedAt", al.issuedAt))
            }
        }
        return JSONObject()
            .put("location", loc).put("current", cur).put("hourly", hourly).put("daily", daily)
            .put("airQuality", aqi).put("alerts", alerts)
            .put("fetchedAtEpochMs", b.fetchedAtEpochMs).put("timezone", b.timezone)
    }

    internal fun deserialize(o: JSONObject): WeatherBundle {
        val l = o.optJSONObject("location") ?: throw IllegalArgumentException("missing location")
        val c = o.optJSONObject("current")?.let { cur ->
            CurrentWeather(
                time = cur.optString("time"), temperatureC = cur.optDouble("temperatureC"),
                feelsLikeC = cur.optDouble("feelsLikeC"), humidity = cur.optInt("humidity"),
                precipitationMm = cur.optDouble("precipitationMm"), weatherCode = cur.optInt("weatherCode"),
                condition = cur.optString("condition"),
                windSpeedKmh = cur.optDouble("windSpeedKmh"), windDirectionDeg = cur.optInt("windDirectionDeg"),
                windGustsKmh = cur.optDouble("windGustsKmh"), uvIndex = cur.optDouble("uvIndex"),
                cloudCover = cur.optInt("cloudCover"), pressureHpa = cur.optDouble("pressureHpa"),
                isDay = cur.optBoolean("isDay", true),
            )
        }
        val hourly = o.optJSONArray("hourly")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val h = arr.optJSONObject(i) ?: return@mapNotNull null
                HourlyWeather(h.optString("time"), h.optDouble("temperatureC"),
                    h.optInt("precipitationProbability"), h.optDouble("precipitationMm"),
                    h.optInt("weatherCode"), h.optString("condition"))
            }
        }.orEmpty()
        val daily = o.optJSONArray("daily")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val d = arr.optJSONObject(i) ?: return@mapNotNull null
                DailyWeather(d.optString("date"), d.optDouble("tempMaxC"), d.optDouble("tempMinC"),
                    d.optInt("precipitationProbability"), d.optDouble("precipitationSumMm"),
                    d.optInt("weatherCode"), d.optString("condition"), d.optString("sunrise"),
                    d.optString("sunset"), d.optDouble("uvIndexMax"), d.optDouble("windSpeedMaxKmh"))
            }
        }.orEmpty()
        val aqi = o.optJSONObject("airQuality")?.let { a ->
            AirQuality(a.optString("time"), a.optIntOrNull("usAqi"), a.optDoubleOrNull("pm25"),
                a.optDoubleOrNull("pm10"), a.optDoubleOrNull("ozone"), a.optDoubleOrNull("no2"),
                a.optDoubleOrNull("so2"), a.optDoubleOrNull("co"))
        }
        val alerts = o.optJSONArray("alerts")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val al = arr.optJSONObject(i) ?: return@mapNotNull null
                val codes = al.optJSONArray("codes")?.let { ca -> (0 until ca.length()).map { ca.optInt(it) } }.orEmpty()
                val labels = al.optJSONArray("labels")?.let { la -> (0 until la.length()).map { la.optString(it) } }.orEmpty()
                ImdWeatherAlert(al.optString("district"), al.optString("state"), al.optInt("day"),
                    codes, labels, al.optString("text"), al.optString("issuedAt"))
            }
        }.orEmpty()
        return WeatherBundle(
            location = WeatherLocation(
                name = l.optString("name"), admin1 = l.optString("admin1"), state = l.optString("state"),
                district = l.optString("district"), country = l.optString("country", "India"),
                latitude = l.optDouble("latitude"), longitude = l.optDouble("longitude"),
                source = l.optString("source"),
            ),
            current = c, hourly = hourly, daily = daily, airQuality = aqi, alerts = alerts,
            fetchedAtEpochMs = o.optLong("fetchedAtEpochMs"),
            timezone = o.optString("timezone", "Asia/Kolkata"),
        )
    }

    private fun JSONObject.optIntOrNull(key: String): Int? =
        if (isNull(key)) null else runCatching { getInt(key) }.getOrNull()

    private fun JSONObject.optDoubleOrNull(key: String): Double? {
        if (isNull(key)) return null
        val v = optDouble(key, Double.NaN)
        return if (v.isNaN()) null else v
    }
}

/** Platform JobScheduler refresh so cached weather stays fresh in the background. */
class WeatherRefreshJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { WeatherRepository.getWeather(this@WeatherRefreshJobService, forceRefresh = true) }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = true
}
