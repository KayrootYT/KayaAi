package com.kayai.assistant.device

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.LocationManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** Best-effort current location context. It never requests location silently. */
object KayaLocationContext {
    @Suppress("DEPRECATION")
    suspend fun coordinates(context: Context): Triple<Double, Double, String?>? = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val allowed = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!allowed) return@withContext null
        runCatching {
            val manager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val location = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
                .mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
                .maxByOrNull { it.time } ?: return@runCatching null
            val place = runCatching {
                if (Geocoder.isPresent()) {
                    Geocoder(app, Locale("en", "IN"))
                        .getFromLocation(location.latitude, location.longitude, 1)
                        ?.firstOrNull()?.locality
                } else null
            }.getOrNull()
            Triple(location.latitude, location.longitude, place)
        }.getOrNull()
    }

    suspend fun describe(context: Context): String {
        val coords = coordinates(context) ?: return ""
        val (lat, lon, place) = coords
        return buildString {
            if (!place.isNullOrBlank()) append(place).append(", ")
            append("coordinates ").append("%.4f".format(Locale.US, lat))
            append(",").append("%.4f".format(Locale.US, lon))
        }
    }
}
