package com.kayai.assistant.weather

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.HandlerThread
import androidx.core.content.ContextCompat
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** One-shot Indian location resolution and saved city/favourite management. */
internal object WeatherLocationService {
    private const val PREFS = "kayai_weather_prefs"
    private const val KEY_FAVOURITES = "favourite_cities"
    private const val KEY_SELECTED = "selected_city"

    fun hasLocationPermission(context: Context): Boolean {
        val app = context.applicationContext
        return ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }

    /** Uses last-known fix first; optionally requests one fresh single-shot GPS/network fix. */
    @SuppressLint("MissingPermission")
    fun detect(context: Context, requestFresh: Boolean = false): WeatherLocation? {
        val app = context.applicationContext
        if (!hasLocationPermission(app)) return null
        val manager = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        val last = providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        var fix = last
        val old = last == null || System.currentTimeMillis() - last.time > 10 * 60 * 1_000L
        if ((requestFresh || old) && providers.isNotEmpty()) {
            val fresh = singleFix(manager, providers)
            if (fresh != null && (last == null || fresh.time >= last.time)) fix = fresh
        }
        val point = fix ?: return null
        val place = reverseGeocode(app, point.latitude, point.longitude)
            ?: onlineReverseGeocode(point.latitude, point.longitude)
        // Lookup fail ho (jaise internet band), to paas ki pichhli jagah ka naam.
        val previous = loadSelected(app)?.takeIf {
            !it.name.startsWith("Lat ") && kotlin.math.abs(it.latitude - point.latitude) < 0.05 &&
                kotlin.math.abs(it.longitude - point.longitude) < 0.05
        }
        if (place == null && previous != null) {
            return previous.copy(latitude = point.latitude, longitude = point.longitude, source = "gps")
        }
        return WeatherLocation(
            // Naam na mile to galat sheher nahi, seedha coordinates dikhate hain.
            name = place?.first ?: String.format(Locale.US, "Lat %.2f, Lon %.2f", point.latitude, point.longitude),
            district = place?.second.orEmpty(),
            state = place?.third.orEmpty(),
            latitude = point.latitude,
            longitude = point.longitude,
            source = "gps",
        )
    }

    /** Manual/favourite sheher pehle; GPS wali jagah har baar dobara check hoti hai. */
    fun resolve(context: Context): WeatherLocation? {
        val saved = loadSelected(context)
        if (saved != null && saved.source != "gps") return saved
        val detected = detect(context) ?: return saved
        saveSelected(context, detected)
        return detected
    }

    @SuppressLint("MissingPermission")
    private fun singleFix(manager: LocationManager, providers: List<String>): Location? {
        val latch = CountDownLatch(1)
        var best: Location? = null
        val thread = HandlerThread("KayaWeatherFix").apply { start() }
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                synchronized(this) {
                    val currentBest = best
                    if (currentBest == null || location.accuracy < currentBest.accuracy) best = location
                }
                latch.countDown()
            }
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
        }
        try {
            providers.forEach { provider ->
                runCatching { manager.requestSingleUpdate(provider, listener, thread.looper) }
            }
            latch.await(5, TimeUnit.SECONDS)
        } finally {
            runCatching { manager.removeUpdates(listener) }
            thread.quitSafely()
        }
        return best
    }

    private fun reverseGeocode(context: Context, lat: Double, lon: Double): Triple<String, String, String>? =
        runCatching {
            if (!Geocoder.isPresent()) return null
            val list = Geocoder(context, Locale("en", "IN")).getFromLocation(lat, lon, 5).orEmpty()
            val name = list.firstNotNullOfOrNull { it.locality?.takeIf(String::isNotBlank) }
                ?: list.firstNotNullOfOrNull { it.subLocality?.takeIf(String::isNotBlank) }
                ?: list.firstNotNullOfOrNull { it.subAdminArea?.takeIf(String::isNotBlank) }
                ?: list.firstNotNullOfOrNull { it.adminArea?.takeIf(String::isNotBlank) }
                ?: return null
            Triple(name, list.first().subAdminArea.orEmpty(), list.first().adminArea.orEmpty())
        }.getOrNull()

    /** Phone ka Geocoder fail ho to free BigDataCloud lookup (coordinates wahan jaate hain). */
    private fun onlineReverseGeocode(lat: Double, lon: Double): Triple<String, String, String>? =
        runCatching {
            val url = java.net.URL(
                "https://api.bigdatacloud.net/data/reverse-geocode-client" +
                    "?latitude=$lat&longitude=$lon&localityLanguage=en"
            )
            val connection = url.openConnection() as java.net.HttpURLConnection
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            try {
                val json = org.json.JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                val name = json.optString("city").ifBlank { json.optString("locality") }
                    .ifBlank { json.optString("principalSubdivision") }
                if (name.isBlank()) null else Triple(name, "", json.optString("principalSubdivision"))
            } finally {
                connection.disconnect()
            }
        }.getOrNull()

    fun loadSelected(context: Context): WeatherLocation? {
        val app = context.applicationContext
        val raw = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SELECTED, "").orEmpty()
        return runCatching { if (raw.isBlank()) null else org.json.JSONObject(raw).toLocation() }.getOrNull()
    }

    fun saveSelected(context: Context, location: WeatherLocation) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_SELECTED, location.toJson().toString()).apply()
    }

    fun loadFavourites(context: Context): List<WeatherLocation> {
        val app = context.applicationContext
        val raw = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_FAVOURITES, "[]").orEmpty()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            (0 until arr.length()).mapNotNull { runCatching { arr.getJSONObject(it).toLocation() }.getOrNull() }
        }.getOrDefault(emptyList())
    }

    fun toggleFavourite(context: Context, location: WeatherLocation): List<WeatherLocation> {
        val current = loadFavourites(context).toMutableList()
        val exists = current.any { it.name.equals(location.name, true) && it.state.equals(location.state, true) }
        if (exists) current.removeAll { it.name.equals(location.name, true) && it.state.equals(location.state, true) }
        else current.add(0, location.copy(source = "favourite"))
        val trimmed = current.take(12)
        val arr = org.json.JSONArray()
        trimmed.forEach { arr.put(it.toJson()) }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_FAVOURITES, arr.toString()).apply()
        return trimmed
    }

    fun isFavourite(context: Context, location: WeatherLocation): Boolean =
        loadFavourites(context).any { it.name.equals(location.name, true) && it.state.equals(location.state, true) }

    private fun WeatherLocation.toJson() = org.json.JSONObject()
        .put("name", name).put("admin1", admin1).put("state", state).put("district", district)
        .put("country", country).put("latitude", latitude).put("longitude", longitude).put("source", source)

    private fun org.json.JSONObject.toLocation() = WeatherLocation(
        name = optString("name"),
        admin1 = optString("admin1"),
        state = optString("state"),
        district = optString("district"),
        country = optString("country", "India"),
        latitude = optDouble("latitude"),
        longitude = optDouble("longitude"),
        source = optString("source", "manual"),
    )
}
