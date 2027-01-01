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
        if (requestFresh && providers.isNotEmpty()) {
            val fresh = singleFix(manager, providers)
            if (fresh != null && (last == null || fresh.time >= last.time)) fix = fresh
        }
        val point = fix ?: return null
        val place = reverseGeocode(app, point.latitude, point.longitude)
        return WeatherLocation(
            name = place?.first?.ifBlank { "Current location" } ?: nearestIndianCity(point.latitude, point.longitude).name,
            district = place?.second.orEmpty(),
            state = place?.third.orEmpty(),
            latitude = point.latitude,
            longitude = point.longitude,
            source = "gps",
        )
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
            val addr = Geocoder(context, Locale("en", "IN")).getFromLocation(lat, lon, 1)?.firstOrNull() ?: return null
            Triple(
                addr.locality ?: addr.subAdminArea ?: addr.adminArea.orEmpty(),
                addr.subAdminArea.orEmpty(),
                addr.adminArea.orEmpty(),
            )
        }.getOrNull()

    /** Small offline reference used only to label coordinates when Geocoder is unavailable. */
    private val INDIAN_CITIES = listOf(
        WeatherLocation("Delhi", state = "Delhi", latitude = 28.6139, longitude = 77.2090),
        WeatherLocation("Mumbai", state = "Maharashtra", latitude = 19.0760, longitude = 72.8777),
        WeatherLocation("Bengaluru", state = "Karnataka", latitude = 12.9716, longitude = 77.5946),
        WeatherLocation("Hyderabad", state = "Telangana", latitude = 17.3850, longitude = 78.4867),
        WeatherLocation("Chennai", state = "Tamil Nadu", latitude = 13.0827, longitude = 80.2707),
        WeatherLocation("Kolkata", state = "West Bengal", latitude = 22.5726, longitude = 88.3639),
        WeatherLocation("Pune", state = "Maharashtra", latitude = 18.5204, longitude = 73.8567),
        WeatherLocation("Jaipur", state = "Rajasthan", latitude = 26.9124, longitude = 75.7873),
        WeatherLocation("Lucknow", state = "Uttar Pradesh", latitude = 26.8467, longitude = 80.9462),
        WeatherLocation("Ahmedabad", state = "Gujarat", latitude = 23.0225, longitude = 72.5714),
    )

    private fun nearestIndianCity(lat: Double, lon: Double): WeatherLocation =
        INDIAN_CITIES.minByOrNull { (lat - it.latitude) * (lat - it.latitude) + (lon - it.longitude) * (lon - it.longitude) }
            ?: INDIAN_CITIES.first()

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
