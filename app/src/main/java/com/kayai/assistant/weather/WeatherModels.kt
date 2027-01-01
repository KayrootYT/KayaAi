package com.kayai.assistant.weather

import java.time.Instant

/** A resolved Indian (or global) city selected by GPS, search or favourites. */
data class WeatherLocation(
    val name: String,
    val admin1: String = "",
    val state: String = "",
    val district: String = "",
    val country: String = "India",
    val latitude: Double,
    val longitude: Double,
    val source: String = "manual", // gps | manual | favourite
) {
    val displayName: String get() = listOf(name, district.takeIf { it.isNotBlank() && !it.equals(name, true) }, state.ifBlank { admin1 })
        .filterNotNull().distinctBy { it.lowercase() }.joinToString(", ").ifBlank { "Current location" }
}

data class CurrentWeather(
    val time: String,
    val temperatureC: Double,
    val feelsLikeC: Double,
    val humidity: Int,
    val precipitationMm: Double,
    val weatherCode: Int,
    val condition: String,
    val windSpeedKmh: Double,
    val windDirectionDeg: Int,
    val windGustsKmh: Double,
    val uvIndex: Double,
    val cloudCover: Int,
    val pressureHpa: Double,
    val isDay: Boolean,
)

data class HourlyWeather(
    val time: String,
    val temperatureC: Double,
    val precipitationProbability: Int,
    val precipitationMm: Double,
    val weatherCode: Int,
    val condition: String,
)

data class DailyWeather(
    val date: String,
    val tempMaxC: Double,
    val tempMinC: Double,
    val precipitationProbability: Int,
    val precipitationSumMm: Double,
    val weatherCode: Int,
    val condition: String,
    val sunrise: String,
    val sunset: String,
    val uvIndexMax: Double,
    val windSpeedMaxKmh: Double,
)

data class AirQuality(
    val time: String,
    val usAqi: Int?,
    val pm25: Double?,
    val pm10: Double?,
    val ozone: Double?,
    val no2: Double?,
    val so2: Double?,
    val co: Double?,
) {
    val category: String get() = when {
        usAqi == null -> "Data unavailable"
        usAqi <= 50 -> "Good"
        usAqi <= 100 -> "Moderate"
        usAqi <= 150 -> "Unhealthy for sensitive groups"
        usAqi <= 200 -> "Unhealthy"
        usAqi <= 300 -> "Very unhealthy"
        else -> "Hazardous"
    }
}

/** Official IMD district-level warning decoded from the public IMD WFS bulletin. */
data class ImdWeatherAlert(
    val district: String,
    val state: String,
    val day: Int,
    val codes: List<Int>,
    val labels: List<String>,
    val text: String,
    val issuedAt: String,
) {
    val source: String get() = "IMD (mausam.imd.gov.in)"
}

data class WeatherBundle(
    val location: WeatherLocation,
    val current: CurrentWeather?,
    val hourly: List<HourlyWeather>,
    val daily: List<DailyWeather>,
    val airQuality: AirQuality?,
    val alerts: List<ImdWeatherAlert>,
    val fetchedAtEpochMs: Long,
    val isStale: Boolean = false,
    val fromCache: Boolean = false,
    val timezone: String = "Asia/Kolkata",
) {
    val sourceAttribution: String get() =
        "Forecast & AQI: Open-Meteo (CC-BY 4.0) • Warnings: India Meteorological Department (IMD)"
}

/** WMO weather interpretation codes used by Open-Meteo, in natural Hinglish. */
internal fun weatherCondition(code: Int): String = when (code) {
    0 -> "Saaf aasmaan"
    1 -> "Mostly clear"
    2 -> "Partly cloudy"
    3 -> "Badal chhaya"
    45, 48 -> "Dhundh / Fog"
    51, 53, 55 -> "Halki boondabari"
    56, 57 -> "Freezing drizzle"
    61 -> "Halki baarish"
    63 -> "Baarish"
    65 -> "Tez baarish"
    66, 67 -> "Freezing rain"
    71, 73, 75, 77 -> "Barf"
    80 -> "Halki jhadi"
    81 -> "Baarish ki jhadi"
    82 -> "Tez jhadi"
    85, 86 -> "Barf ki jhadi"
    95 -> "Aandhi / Thunderstorm"
    96, 99 -> "Thunderstorm + olay"
    else -> "Mausam update"
}

internal fun weatherIconKind(code: Int): String = when (code) {
    0, 1 -> "sun"
    2, 3 -> "cloud"
    45, 48 -> "fog"
    51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> "rain"
    71, 73, 75, 77, 85, 86 -> "snow"
    95, 96, 99 -> "storm"
    else -> "cloud"
}

/** Official IMD district-warning category codes as published on mausam.imd.gov.in WFS. */
internal val IMD_WARNING_LABELS: Map<Int, String> = mapOf(
    1 to "No Warning",
    2 to "Heavy Rain",
    3 to "Heavy Snow",
    4 to "Thunderstorm & Lightning",
    5 to "Hailstorm",
    6 to "Dust Storm",
    7 to "Dust Raising Winds",
    8 to "Strong Surface Winds",
    9 to "Heat Wave",
    10 to "Hot Day",
    11 to "Warm Night",
    12 to "Cold Wave",
    13 to "Cold Day",
    14 to "Ground Frost",
    15 to "Fog",
    16 to "Very Heavy Rain",
    17 to "Extremely Heavy Rain",
    18 to "Hot and Humid",
    41 to "Thunderstorm & Lightning",
    42 to "Thunderstorm & Lightning",
    43 to "Thunderstorm & Lightning",
    44 to "Thunderstorm & Lightning",
    45 to "Thunderstorm & Lightning",
    46 to "Thunderstorm & Lightning",
    91 to "Severe Heat Wave",
    121 to "Severe Cold Wave",
    131 to "Severe Cold Day",
    151 to "Dense Fog",
    152 to "Very Dense Fog",
)

internal fun formatIsoInstant(epochMs: Long): String =
    runCatching { Instant.ofEpochMilli(epochMs).toString() }.getOrDefault("")
