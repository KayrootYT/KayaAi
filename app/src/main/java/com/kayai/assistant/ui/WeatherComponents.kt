package com.kayai.assistant.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.DeviceThermostat
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.outlined.Wind
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.GlassCard
import com.kayai.assistant.KayaRadii
import com.kayai.assistant.weather.AirQuality
import com.kayai.assistant.weather.CurrentWeather
import com.kayai.assistant.weather.DailyWeather
import com.kayai.assistant.weather.HourlyWeather
import com.kayai.assistant.weather.ImdWeatherAlert
import com.kayai.assistant.weather.WeatherBundle
import com.kayai.assistant.weather.weatherIconKind
import java.util.Locale

private fun fmt(v: Double?, digits: Int = 0, suffix: String = ""): String =
    if (v == null || v.isNaN()) "—" else String.format(Locale.US, "%.${digits}f", v) + suffix

/** Animated procedural weather symbol (sun rays / rain drops / cloud drift / lightning). */
@Composable
internal fun WeatherIcon(kind: String, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "weatherIcon")
    val phase by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(4_800, easing = LinearEasing), RepeatMode.Restart), label = "wPhase")
    val colors = MaterialTheme.colorScheme
    Canvas(modifier) {
        val c = size.minDimension / 2f
        val mid = Offset(c, c)
        when (kind) {
            "sun" -> {
                val r = c * 0.44f
                for (i in 0 until 12) {
                    val a = (i * 30f + phase * 360f) * (Math.PI / 180.0).toFloat()
                    drawLine(
                        color = Color(0xFFFFC857),
                        start = Offset(mid.x + kotlin.math.cos(a) * r * 1.25f, mid.y + kotlin.math.sin(a) * r * 1.25f),
                        end = Offset(mid.x + kotlin.math.cos(a) * r * 1.65f, mid.y + kotlin.math.sin(a) * r * 1.65f),
                        strokeWidth = 2.4f
                    )
                }
                drawCircle(Brush.radialGradient(listOf(Color(0xFFFFE08A), Color(0xFFFFB43C)), center = mid, radius = r), r, mid)
            }
            "rain", "storm", "snow" -> {
                val drift = (phase - 0.5f) * size.width * 0.12f
                drawCircle(Color(0xFFB9C9E6), c * 0.44f, Offset(c - c * 0.16f + drift, c - c * 0.10f))
                drawCircle(Color(0xFFDCE7FA), c * 0.36f, Offset(c + c * 0.22f + drift, c - c * 0.16f))
                drawCircle(Color(0xFFDCE7FA), c * 0.32f, Offset(c + drift, c - c * 0.28f))
                for (i in 0 until 4) {
                    val x = c * (0.45f + i * 0.36f)
                    val y = c + (c * 0.45f) * ((phase * 2f + i * 0.33f) % 1f)
                    if (kind == "snow") drawCircle(Color(0xFFEAF4FF), 2.8f, Offset(x, y))
                    else drawLine(Color(0xFF69C6FF), Offset(x, y), Offset(x - 3f, y + 8f), strokeWidth = 2.4f)
                }
                if (kind == "storm") {
                    drawLine(Color(0xFFFFD857), Offset(c + drift, c + c * 0.28f), Offset(c - 5f + drift, c + c * 0.58f), 2.8f)
                    drawLine(Color(0xFFFFD857), Offset(c - 5f + drift, c + c * 0.58f), Offset(c + 3f + drift, c + c * 0.58f), 2.8f)
                    drawLine(Color(0xFFFFD857), Offset(c + 3f + drift, c + c * 0.58f), Offset(c - 3f + drift, c + c * 0.88f), 2.8f)
                }
            }
            "fog" -> {
                val drift = (phase - 0.5f) * size.width * 0.12f
                drawCircle(Color(0xFFC7D4E8).copy(alpha = 0.45f), c * 0.45f, Offset(c, c * 0.75f))
                for (i in 0 until 3) {
                    val y = c * (0.95f + i * 0.32f)
                    drawLine(Color(0xFFB7C8DF), Offset(c * 0.25f + drift, y), Offset(c * 1.75f + drift, y), strokeWidth = 3f)
                }
            }
            else -> {
                val drift = (phase - 0.5f) * size.width * 0.10f
                drawCircle(Color(0xFFFFD06B), c * 0.36f, Offset(c * 0.68f, c * 0.62f))
                drawCircle(Color(0xFFDCE7FA), c * 0.42f, Offset(c + drift, c * 1.05f))
                drawCircle(Color(0xFFB9C9E6), c * 0.32f, Offset(c * 0.68f + drift, c * 1.18f))
            }
        }
        drawCircle(colors.primary.copy(alpha = 0.20f), c * 0.96f, mid, style = Stroke(1.2f))
    }
}

@Composable
internal fun WeatherStat(title: String, value: String, icon: ImageVector, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    GlassCard(modifier, corner = 20.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = colors.primary, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text(title, color = colors.onSurfaceVariant, fontSize = 10.5.sp, maxLines = 1)
            }
            Spacer(Modifier.height(5.dp))
            Text(value, color = colors.onSurface, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
internal fun WeatherHourlyStrip(hourly: List<HourlyWeather>) {
    val colors = MaterialTheme.colorScheme
    androidx.compose.foundation.lazy.LazyRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(hourly.size) { i ->
            val h = hourly[i]
            Box(
                Modifier.size(width = 66.dp, height = 102.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(colors.surfaceVariant.copy(alpha = 0.45f))
                    .border(1.dp, colors.outline.copy(alpha = 0.22f), RoundedCornerShape(20.dp))
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (i == 0) "Now" else h.time.takeLast(5),
                        color = colors.onSurfaceVariant, fontSize = 10.sp, fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(3.dp))
                    WeatherIcon(weatherIconKind(h.weatherCode), Modifier.size(28.dp))
                    Spacer(Modifier.height(3.dp))
                    Text(fmt(h.temperatureC, 0, "°"), color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "💧${h.precipitationProbability}%",
                        color = colors.primary.copy(alpha = 0.85f), fontSize = 9.5.sp
                    )
                }
            }
        }
    }
}

@Composable
internal fun WeatherDailyList(daily: List<DailyWeather>) {
    val colors = MaterialTheme.colorScheme
    GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            daily.take(7).forEachIndexed { i, d ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        when (i) { 0 -> "Aaj"; 1 -> "Kal"; else -> d.date.takeLast(5) },
                        color = if (i == 0) colors.primary else colors.onSurface,
                        fontSize = 13.sp,
                        fontWeight = if (i == 0) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.weight(1.1f)
                    )
                    WeatherIcon(weatherIconKind(d.weatherCode), Modifier.size(26.dp))
                    Text(
                        d.condition,
                        color = colors.onSurfaceVariant,
                        fontSize = 11.sp,
                        maxLines = 1,
                        modifier = Modifier.weight(1.4f).padding(horizontal = 6.dp)
                    )
                    Text(
                        "💧${d.precipitationProbability}%",
                        color = colors.primary,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(0.7f)
                    )
                    Row(Modifier.weight(1.2f), horizontalArrangement = Arrangement.End) {
                        Text(fmt(d.tempMaxC, 0, "°"), color = colors.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(" / ", color = colors.onSurfaceVariant, fontSize = 11.sp)
                        Text(fmt(d.tempMinC, 0, "°"), color = colors.onSurfaceVariant, fontSize = 12.sp)
                    }
                }
                if (i < minOf(6, daily.lastIndex)) {
                    androidx.compose.material3.HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
                }
            }
        }
    }
}

@Composable
internal fun WeatherAirQualityCard(aqi: AirQuality?) {
    val colors = MaterialTheme.colorScheme
    val barColor = when {
        aqi?.usAqi == null -> colors.onSurfaceVariant
        aqi.usAqi <= 50 -> Color(0xFF4BE3A4)
        aqi.usAqi <= 100 -> Color(0xFFFFD166)
        aqi.usAqi <= 200 -> Color(0xFFFF9F5A)
        else -> Color(0xFFFF6B81)
    }
    GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Air, null, tint = barColor, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Air Quality (AQI)", color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                Text(
                    aqi?.usAqi?.toString() ?: "—",
                    color = barColor, fontSize = 20.sp, fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.height(5.dp))
            Text(aqi?.category.orEmpty(), color = barColor, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(99.dp)).background(colors.surfaceVariant)) {
                val frac = (aqi?.usAqi ?: 0).coerceIn(0, 300) / 300f
                Box(Modifier.fillMaxWidth(frac.coerceAtLeast(0.02f)).height(7.dp).clip(RoundedCornerShape(99.dp)).background(barColor))
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "PM2.5 ${fmt(aqi?.pm25, 1)} µg/m³  •  PM10 ${fmt(aqi?.pm10, 1)} µg/m³  •  O₃ ${fmt(aqi?.ozone, 1)} µg/m³",
                color = colors.onSurfaceVariant, fontSize = 11.sp
            )
        }
    }
}

@Composable
internal fun WeatherImdAlertCard(alert: ImdWeatherAlert) {
    val colors = MaterialTheme.colorScheme
    val severe = alert.codes.any { it in listOf(9, 91, 12, 121, 16, 17, 4, 41, 42, 43, 44, 45, 46) }
    val accent = if (severe) Color(0xFFFF6B7A) else Color(0xFFFFB35C)
    GlassCard(Modifier.fillMaxWidth(), corner = 22.dp) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(accent))
                Spacer(Modifier.width(8.dp))
                Text(
                    "IMD Weather Warning • ${if (alert.day == 1) "Today" else if (alert.day == 2) "Tomorrow" else "Day ${alert.day}"}",
                    color = accent, fontSize = 12.sp, fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "${alert.district}${alert.state.takeIf { it.isNotBlank() }?.let { ", $it" } ?: ""}: ${alert.labels.joinToString(", ").ifBlank { "Official advisory" }}",
                color = colors.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold
            )
            if (alert.text.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(alert.text.take(320), color = colors.onSurfaceVariant, fontSize = 11.5.sp, lineHeight = 16.sp)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Source: India Meteorological Department (mausam.imd.gov.in)${alert.issuedAt.takeIf { it.isNotBlank() }?.let { " • $it" } ?: ""}",
                color = colors.onSurfaceVariant.copy(alpha = 0.8f), fontSize = 10.sp
            )
        }
    }
}

@Composable
internal fun WeatherSunCard(current: CurrentWeather?, today: DailyWeather?) {
    val colors = MaterialTheme.colorScheme
    GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Outlined.WbSunny, null, tint = Color(0xFFFFC857), modifier = Modifier.size(20.dp))
                Text("Sunrise", color = colors.onSurfaceVariant, fontSize = 10.5.sp)
                Text(today?.sunrise?.takeLast(5) ?: "—", color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Outlined.Cloud, null, tint = Color(0xFF9B8CFF), modifier = Modifier.size(20.dp))
                Text("Sunset", color = colors.onSurfaceVariant, fontSize = 10.5.sp)
                Text(today?.sunset?.takeLast(5) ?: "—", color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Outlined.DeviceThermostat, null, tint = colors.primary, modifier = Modifier.size(20.dp))
                Text("UV Index", color = colors.onSurfaceVariant, fontSize = 10.5.sp)
                Text(fmt(current?.uvIndex, 1), color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
internal fun WeatherDetailCards(bundle: WeatherBundle) {
    val c = bundle.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WeatherStat("Humidity", c?.humidity?.let { "$it%" } ?: "—", Icons.Outlined.WaterDrop, Modifier.weight(1f))
        WeatherStat("Rain chance", bundle.daily.firstOrNull()?.precipitationProbability?.let { "$it%" } ?: "—", Icons.Outlined.WaterDrop, Modifier.weight(1f))
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WeatherStat("Wind", fmt(c?.windSpeedKmh, 1, " km/h"), Icons.Outlined.Air, Modifier.weight(1f))
        WeatherStat("Gusts", fmt(c?.windGustsKmh, 1, " km/h"), Icons.Outlined.Air, Modifier.weight(1f))
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WeatherStat("Pressure", fmt(c?.pressureHpa, 0, " hPa"), Icons.Outlined.Compress, Modifier.weight(1f))
        WeatherStat("Cloud cover", c?.cloudCover?.let { "$it%" } ?: "—", Icons.Outlined.Cloud, Modifier.weight(1f))
    }
}
