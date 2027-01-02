package com.kayai.assistant.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.GlassCard
import com.kayai.assistant.KayaIconBadge
import com.kayai.assistant.KayaSectionHeader
import com.kayai.assistant.KayaTopBar
import com.kayai.assistant.weather.WeatherBundle
import com.kayai.assistant.weather.WeatherLocation
import com.kayai.assistant.weather.WeatherLocationService
import com.kayai.assistant.weather.WeatherRepository
import com.kayai.assistant.weather.weatherIconKind
import com.kayai.assistant.ui.iosPressFeedback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Full Indian Weather System UI: live Open-Meteo forecast + official IMD warnings. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WeatherScreen(onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var bundle by remember { mutableStateOf<WeatherBundle?>(WeatherRepository.cached(context)) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showLocationSheet by remember { mutableStateOf(false) }
    var cityQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<WeatherLocation>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    val favourites = remember { mutableStateListOf<WeatherLocation>() }
    var isFav by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.values.any { it }) {
            scope.launch {
                loading = true
                val detected = withContext(Dispatchers.IO) { WeatherLocationService.detect(context, requestFresh = true) }
                if (detected == null) error = "Location abhi available nahi hai. City select karo."
                else {
                    WeatherLocationService.saveSelected(context, detected)
                    bundle = WeatherRepository.getWeather(context, detected, forceRefresh = true)
                    error = null
                }
                loading = false
            }
        } else {
            error = "Location permission nahi mili — neeche City select karo."
            showLocationSheet = true
        }
    }

    suspend fun refresh(location: WeatherLocation? = null, force: Boolean = true) {
        loading = true
        error = null
        val result = withContext(Dispatchers.IO) {
            WeatherRepository.scheduleBackgroundRefresh(context)
            WeatherRepository.getWeather(context, location, forceRefresh = force)
        }
        bundle = result
        if (result == null) error = "Weather data load nahi ho paaya. Internet check karke Refresh dabao, ya offline cached data dekho."
        favourites.clear()
        favourites.addAll(withContext(Dispatchers.IO) { WeatherLocationService.loadFavourites(context) })
        isFav = result?.location?.let { withContext(Dispatchers.IO) { WeatherLocationService.isFavourite(context, it) } } ?: false
        loading = false
    }

    LaunchedEffect(Unit) {
        favourites.addAll(withContext(Dispatchers.IO) { WeatherLocationService.loadFavourites(context) })
        val saved = withContext(Dispatchers.IO) { WeatherLocationService.loadSelected(context) }
        if (saved != null && saved.source != "gps") {
            refresh(saved, force = false)
        } else if (WeatherLocationService.hasLocationPermission(context)) {
            refresh(null, force = false)
            if (bundle == null) showLocationSheet = true
        } else if (saved != null) {
            refresh(saved, force = false)
        } else if (bundle == null) {
            showLocationSheet = true
        }
    }

    LaunchedEffect(cityQuery) {
        if (cityQuery.trim().length < 2) { searchResults = emptyList(); return@LaunchedEffect }
        searching = true
        val results = withContext(Dispatchers.IO) { com.kayai.assistant.weather.WeatherApiService.searchCities(cityQuery) }
        searchResults = results.take(8)
        searching = false
    }

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(4.dp))
        val locationLabel = bundle?.location?.displayName ?: "Location choose karo"
        KayaTopBar(
            title = "Indian Weather",
            subtitle = locationLabel,
            onBack = onBack,
            trailing = {
                Row {
                    Icon(
                        Icons.Outlined.Refresh, "Refresh weather",
                        tint = colors.primary,
                        modifier = Modifier.size(22.dp).iosPressFeedback()
                            .clickable { scope.launch { refresh(bundle?.location?.takeIf { it.source != "gps" }, force = true) } }
                    )
                    Spacer(Modifier.width(12.dp))
                    Icon(
                        Icons.Outlined.LocationOn, "Select city",
                        tint = colors.primary,
                        modifier = Modifier.size(22.dp).iosPressFeedback()
                            .clickable { showLocationSheet = true }
                    )
                }
            }
        )

        // Location / action strip
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            com.kayai.assistant.GlassPill(
                label = "📍 Detect location",
                accent = colors.primary,
                active = false,
                onClick = {
                    if (WeatherLocationService.hasLocationPermission(context)) {
                        scope.launch {
                            loading = true
                            val detected = withContext(Dispatchers.IO) { WeatherLocationService.detect(context, requestFresh = true) }
                            if (detected != null) {
                                WeatherLocationService.saveSelected(context, detected)
                                refresh(detected, force = true)
                            } else error = "GPS/location abhi available nahi hai."
                            loading = false
                        }
                    } else permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                },
                modifier = Modifier.weight(1f)
            )
            com.kayai.assistant.GlassPill(
                label = "🔍 City",
                accent = colors.secondary,
                active = false,
                onClick = { showLocationSheet = true },
                modifier = Modifier.weight(1f)
            )
            if (bundle != null) {
                com.kayai.assistant.GlassPill(
                    label = if (isFav) "♥" else "♡",
                    accent = Color(0xFFFF6B8A),
                    active = isFav,
                    onClick = {
                        val loc = bundle!!.location
                        scope.launch {
                            withContext(Dispatchers.IO) { WeatherLocationService.toggleFavourite(context, loc) }
                            favourites.clear()
                            favourites.addAll(withContext(Dispatchers.IO) { WeatherLocationService.loadFavourites(context) })
                            isFav = withContext(Dispatchers.IO) { WeatherLocationService.isFavourite(context, loc) }
                        }
                    }
                )
            }
        }

        if (loading) {
            GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
                Row(Modifier.fillMaxWidth().padding(28.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = colors.primary)
                    Spacer(Modifier.width(12.dp))
                    Text("Live mausam fetch kar rahi hoon…", color = colors.onSurfaceVariant, fontSize = 13.sp)
                }
            }
        }
        error?.let {
            GlassCard(Modifier.fillMaxWidth(), corner = 20.dp) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(it, color = colors.error, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { scope.launch { refresh(bundle?.location?.takeIf { it.source != "gps" }, force = true) } }) { Text("Retry") }
                }
            }
        }
        if (bundle?.isStale == true) {
            GlassCard(Modifier.fillMaxWidth(), corner = 18.dp) {
                Text(
                    "Offline / stale cached data • ${bundle?.let { updatedLabel(it.fetchedAtEpochMs) } ?: ""} • fresh data ke liye Refresh karo",
                    color = Color(0xFFFFB35C), fontSize = 11.5.sp,
                    modifier = Modifier.fillMaxWidth().padding(12.dp)
                )
            }
        }

        bundle?.let { b ->
            // Current temperature hero card
            GlassCard(Modifier.fillMaxWidth(), corner = 30.dp, strong = true) {
                Column(Modifier.fillMaxWidth().padding(18.dp)) {
                    Text(
                        "📍 ${b.location.name}",
                        color = colors.onSurface, fontSize = 22.sp, fontWeight = FontWeight.Bold
                    )
                    Text(
                        b.location.displayName + if (b.location.source == "gps") " • Current location" else "",
                        color = colors.onSurfaceVariant, fontSize = 12.sp
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        WeatherIcon(weatherIconKind(b.current?.weatherCode ?: -1), Modifier.size(76.dp))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                b.current?.temperatureC?.let { String.format(Locale.US, "%.0f°C", it) } ?: "—",
                                color = colors.onSurface, fontSize = 48.sp, fontWeight = FontWeight.Bold, lineHeight = 52.sp
                            )
                            Text(
                                b.current?.condition ?: "Data unavailable",
                                color = colors.primary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold
                            )
                            b.current?.feelsLikeC?.let {
                                if (!it.isNaN()) Text(
                                    "Feels like ${String.format(Locale.US, "%.0f°C", it)}",
                                    color = colors.onSurfaceVariant, fontSize = 12.sp
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        b.daily.firstOrNull()?.let { d ->
                            Text("High ${fmtTemp(d.tempMaxC)}  •  Low ${fmtTemp(d.tempMinC)}", color = colors.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                        Text("💧 ${b.daily.firstOrNull()?.precipitationProbability ?: 0}%", color = colors.primary, fontSize = 13.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Forecast (observed at ${b.current?.time?.takeLast(5) ?: "—"} IST) • Updated ${updatedLabel(b.fetchedAtEpochMs)}",
                        color = colors.onSurfaceVariant, fontSize = 10.5.sp
                    )
                }
            }

            // Official IMD warnings
            if (b.alerts.isNotEmpty()) {
                KayaSectionHeader("IMD Weather Warnings", "Official district-level advisories")
                b.alerts.forEach { WeatherImdAlertCard(it) }
            }

            if (b.hourly.isNotEmpty()) {
                KayaSectionHeader("Next 24 Hours", "Hourly temperature & rain probability")
                WeatherHourlyStrip(b.hourly)
            }

            if (b.daily.isNotEmpty()) {
                KayaSectionHeader("7-Day Forecast", "Asia/Kolkata • metric units")
                WeatherDailyList(b.daily)
            }

            KayaSectionHeader("Air Quality & Sun", "Live pollution and daylight")
            WeatherAirQualityCard(b.airQuality)
            Spacer(Modifier.height(10.dp))
            WeatherSunCard(b.current, b.daily.firstOrNull())
            Spacer(Modifier.height(10.dp))
            WeatherDetailCards(b)

            Text(
                b.sourceAttribution + "\nForecast is model-derived, not an IMD observation. IMD cards are official bulletins.",
                color = colors.onSurfaceVariant.copy(alpha = 0.85f),
                fontSize = 10.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)
            )
        }

        if (showLocationSheet) {
            LocationSheet(
                query = cityQuery,
                onQueryChange = { cityQuery = it },
                results = searchResults,
                searching = searching,
                favourites = favourites,
                onSelect = { loc ->
                    showLocationSheet = false
                    cityQuery = ""
                    WeatherLocationService.saveSelected(context, loc)
                    scope.launch { refresh(loc, force = true) }
                },
                onDetect = {
                    showLocationSheet = false
                    permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                },
                onDismiss = { showLocationSheet = false }
            )
        }
        Spacer(Modifier.height(18.dp))
    }
}

private fun fmtTemp(v: Double): String = if (v.isNaN()) "—" else String.format(Locale.US, "%.0f°C", v)

private fun updatedLabel(epochMs: Long): String = runCatching {
    val ist = ZoneId.of("Asia/Kolkata")
    Instant.ofEpochMilli(epochMs).atZone(ist).format(DateTimeFormatter.ofPattern("d MMM, hh:mm a", Locale.ENGLISH)) + " IST"
}.getOrDefault("just now")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LocationSheet(
    query: String,
    onQueryChange: (String) -> Unit,
    results: List<WeatherLocation>,
    searching: Boolean,
    favourites: List<WeatherLocation>,
    onSelect: (WeatherLocation) -> Unit,
    onDetect: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Text("Select Indian City", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                label = { Text("Search city (e.g. Delhi, Pune, Jaipur)") },
                leadingIcon = { Icon(Icons.Outlined.Search, null, modifier = Modifier.size(18.dp)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            com.kayai.assistant.GlassPill("📍 Use my location", accent = colors.primary, onClick = onDetect, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            if (searching) Text("Searching…", color = colors.onSurfaceVariant, fontSize = 12.sp)
            results.forEach { loc ->
                LocationRow(loc, colors.onSurface, colors.onSurfaceVariant, onSelect)
            }
            if (favourites.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("Saved Favourites", color = colors.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                favourites.forEach { loc -> LocationRow(loc, colors.onSurface, colors.onSurfaceVariant, onSelect) }
            }
        }
    }
}

@Composable
private fun LocationRow(loc: WeatherLocation, titleColor: Color, subColor: Color, onSelect: (WeatherLocation) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onSelect(loc) }
            .background(titleColor.copy(alpha = 0.03f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(if (loc.source == "favourite") Icons.Outlined.Favorite else Icons.Outlined.MyLocation, null, tint = titleColor, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(loc.name, color = titleColor, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(loc.displayName, color = subColor, fontSize = 11.sp, maxLines = 1)
        }
    }
}
