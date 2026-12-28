package com.kayai.assistant.device

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kayai.assistant.KayaTheme
import com.kayai.assistant.normalizeThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun dashboardThemeMode(context: Context): String {
    val prefs = context.getSharedPreferences("kayai_appearance", Context.MODE_PRIVATE)
    return normalizeThemeMode(prefs.getString("mode", "dark"))
}

class KayaDeviceDashboardActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            KayaTheme(mode = dashboardThemeMode(this)) {
                KayaDeviceDashboardScreen()
            }
        }
    }
}

private fun Drawable.toBitmapSafe(sizePx: Int = 96): Bitmap? = runCatching {
    if (this is BitmapDrawable && bitmap != null) {
        Bitmap.createScaledBitmap(bitmap, sizePx, sizePx, true)
    } else {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bmp)
        setBounds(0, 0, sizePx, sizePx)
        draw(canvas)
        bmp
    }
}.getOrNull()

@Composable
internal fun KayaDeviceDashboardScreen() {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var snapshot by remember { mutableStateOf<KayaDeviceSnapshot?>(null) }
    var loading by remember { mutableStateOf(false) }
    var apps by remember { mutableStateOf<List<KayaInstalledApp>>(emptyList()) }
    var bankingApps by remember { mutableStateOf<List<KayaInstalledApp>>(emptyList()) }
    var recentUsage by remember { mutableStateOf<List<Pair<String, Long>>>(emptyList()) }
    var pinned by remember { mutableStateOf(KayaBankingApps.pinnedPackages(context)) }
    var appQuery by remember { mutableStateOf("") }
    var appFilter by remember { mutableStateOf("all") }
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun reload() {
        loading = true
        try {
            val snapshotResult = withContext(Dispatchers.IO) {
                runCatching { KayaDeviceAwareness.snapshot(context, measureCpu = true) }
            }
            snapshot = snapshotResult.getOrNull()
            if (snapshot == null) {
                status = "Device info load nahi hui: ${snapshotResult.exceptionOrNull()?.message ?: "unknown error"}"
            }
            val loadedApps = withContext(Dispatchers.IO) {
                runCatching { KayaInstalledAppsScanner.scan(context) }.getOrDefault(emptyList())
            }
            apps = loadedApps
            bankingApps = loadedApps.filter { KayaBankingApps.classify(it.packageName, it.label) != null }
            recentUsage = withContext(Dispatchers.IO) {
                runCatching { KayaDeviceAwareness.recentUsage(context) }.getOrDefault(emptyList())
            }
        } finally {
            loading = false
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        scope.launch { reload() }
    }
    BackHandler(enabled = true) { (context as? android.app.Activity)?.finish() }

    val issues = remember(snapshot) { snapshot?.let { KayaDeviceDiagnostics.analyze(it) } ?: emptyList() }
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { (context as? android.app.Activity)?.finish() }) { Text("‹ Back") }
                Text("KAYA • DEVICE HEALTH", color = colors.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Device Health", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(
                        snapshot?.let { "Updated ${timeFormat.format(Date(it.capturedAtMs))}" } ?: "Loading…",
                        color = colors.onSurfaceVariant,
                        fontSize = 12.sp,
                    )
                }
                Button(onClick = { status = null; scope.launch { reload() } }, enabled = !loading) {
                    Text(if (loading) "Refreshing…" else "Refresh")
                }
            }
            status?.let { Text(it, color = colors.primary, fontSize = 13.sp) }

            val snap = snapshot
            if (snap == null) {
                Text(if (loading) "Device ki jaankari load ho rahi hai…" else "Device ki jaankari load nahi hui — Refresh dabao.", color = colors.onSurfaceVariant)
            } else {
                DashboardCard("Device Overview") {
                    MetricRow("Model", listOfNotNull(snap.manufacturer, snap.model).joinToString(" "))
                    MetricRow("Android", snap.androidVersion ?: "—")
                    MetricRow("Processor", listOfNotNull(snap.cpuArch, snap.cpuCores?.let { "$it cores" }).joinToString(" • "))
                    MetricRow("CPU usage", snap.cpuUsagePercent?.let { "${"%.0f".format(Locale.US, it)}%" } ?: "Available nahi (refresh par measure hota hai)")
                    MetricRow("Load average", snap.loadAverage?.let { "%.2f".format(Locale.US, it) } ?: (snap.unavailable["load_average"] ?: "—"))
                    MetricRow("Thermal", snap.thermalStatus ?: (snap.unavailable["thermal"] ?: "—"))
                }
                DashboardCard("RAM / Memory") {
                    MetricRow("Total RAM", KayaDeviceAwareness.formatBytes(snap.ramTotalBytes))
                    MetricRow("Available RAM", KayaDeviceAwareness.formatBytes(snap.ramAvailableBytes))
                    MetricRow("Low-memory pressure", snap.ramLowMemory?.let { if (it) "Haan — system ne low-memory flag diya" else "Nahi" } ?: "—")
                }
                DashboardCard("Battery") {
                    MetricRow("Charge", snap.batteryLevelPercent?.let { "$it%" } ?: "—")
                    MetricRow("Charging", snap.batteryCharging?.let { if (it) "Haan (${snap.batteryPlugged})" else "Nahi (${snap.batteryPlugged})" } ?: "—")
                    MetricRow("Battery temperature", snap.batteryTempC?.let { "$it°C (alag metric hai, device temperature nahi)" } ?: "—")
                    MetricRow("Battery health", snap.batteryHealth ?: "—")
                    MetricRow("Battery saver", snap.batterySaverOn?.let { if (it) "ON" else "OFF" } ?: "—")
                }
                DashboardCard("Storage") {
                    MetricRow("Total (internal, app-accessible)", KayaDeviceAwareness.formatBytes(snap.storageTotalBytes))
                    MetricRow("Available", KayaDeviceAwareness.formatBytes(snap.storageAvailableBytes))
                    val total = snap.storageTotalBytes
                    val avail = snap.storageAvailableBytes
                    if (total != null && avail != null && total > 0) {
                        val pct = (avail * 100 / total).toInt()
                        MetricRow("Free space", "$pct% free" + if (pct < 12) " — kam hai, cleanup socho" else "")
                    }
                    OutlinedButton(onClick = {
                        runCatching { context.startActivity(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }, Modifier.fillMaxWidth()) { Text("Storage Settings Kholo") }
                }
                DashboardCard("Display & Audio") {
                    MetricRow("Brightness", snap.brightnessPercent?.let { "$it%" } ?: "—")
                    MetricRow("Brightness likhne ki permission", if (snap.brightnessWriteAllowed) "Mili hui hai" else "Nahi mili (button se settings khulegi)")
                    MetricRow("Screen timeout", snap.screenTimeoutMs?.let { KayaDeviceAwareness.formatDurationMs(it) } ?: "—")
                    MetricRow("Screen on/off", snap.screenOn?.let { if (it) "On" else "Off" } ?: "—")
                    MetricRow("Rotation", KayaDeviceController.rotationSummary(context))
                    MetricRow("Media volume", snap.mediaVolumePercent?.let { "$it%" } ?: "—")
                    MetricRow("Ringtone mode", snap.ringerMode ?: "—")
                    MetricRow("Bluetooth audio", KayaDeviceController.bluetoothAudioDevices(context).joinToString(", ").ifBlank { "Koi connected Bluetooth audio nahi mila" })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            val pct = snap.brightnessPercent ?: 50
                            status = KayaDeviceController.setBrightnessPercent(context, if (pct > 50) 40 else 70)
                        }, Modifier.weight(1f)) { Text("Brightness Fix") }
                        OutlinedButton(onClick = { KayaDeviceController.openDisplaySettings(context) }, Modifier.weight(1f)) { Text("Display Settings") }
                    }
                }
                DashboardCard("Network") {
                    MetricRow("Active network", snap.networkType ?: "—")
                    MetricRow("Internet validated", snap.networkValidated?.let { if (it) "Haan" else "Nahi (portal/signal issue ho sakta hai)" } ?: "—")
                    MetricRow("VPN active", snap.vpnActive?.let { if (it) "Haan" else "Nahi" } ?: "—")
                }
                if (snap.unavailable.isNotEmpty()) {
                    DashboardCard("Unavailable / Limited Data") {
                        snap.unavailable.forEach { (key, reason) -> MetricRow(key, reason) }
                    }
                }
            }

            Text("Diagnostics — Safe Suggestions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (issues.isEmpty()) {
                Text("Pehle snapshot load hone do…", color = colors.onSurfaceVariant, fontSize = 13.sp)
            } else {
                issues.forEach { issue ->
                    Surface(shape = RoundedCornerShape(16.dp), color = colors.surfaceVariant.copy(alpha = 0.55f), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "${issue.title}  •  ${issue.severity.name}",
                                fontWeight = FontWeight.SemiBold,
                                color = when (issue.severity) {
                                    KayaIssueSeverity.CRITICAL -> colors.error
                                    KayaIssueSeverity.WARNING -> colors.tertiary
                                    else -> colors.onSurface
                                },
                            )
                            Text(issue.detail, fontSize = 13.sp)
                            Text(issue.recommendation, fontSize = 13.sp, color = colors.onSurfaceVariant)
                            if (issue.settingsAction != null || issue.openBrightnessFix) {
                                OutlinedButton(onClick = {
                                    when {
                                        issue.openBrightnessFix -> {
                                            status = if (KayaDeviceController.canWriteSettings(context)) {
                                                KayaDeviceController.setBrightnessPercent(context, 40)
                                            } else {
                                                KayaDeviceController.openWriteSettings(context)
                                                "Brightness permission ke liye settings khol di hain."
                                            }
                                        }
                                        issue.settingsAction != null -> {
                                            runCatching {
                                                context.startActivity(Intent(issue.settingsAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                            }.onFailure { status = "Settings nahi khul payi: ${it.message}" }
                                        }
                                    }
                                }) { Text("Fix / Settings Kholo") }
                            }
                        }
                    }
                }
            }

            Text("Background Activity", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            DashboardCard("Recent Usage (last 24h)") {
                val snap = snapshot
                when {
                    snap == null -> Text("Loading…")
                    !snap.usageAccessGranted -> {
                        Text("Usage Access ON nahi hai, isliye recent apps ki list nahi mil sakti. Ye list bina permission ke dikhana Android mana karta hai.")
                        OutlinedButton(onClick = {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }, Modifier.fillMaxWidth()) { Text("Usage Access Settings Kholo") }
                    }
                    recentUsage.isEmpty() -> Text("Is pichle 24 ghante mein koi usage data nahi mila.")
                    else -> recentUsage.forEach { (label, ms) -> MetricRow(label, KayaDeviceAwareness.formatDurationMs(ms)) }
                }
                Text(
                    "Note: Normal app dusre apps ko force-stop ya kill nahi kar sakta — ye list sirf jaankari ke liye hai.",
                    fontSize = 12.sp, color = colors.onSurfaceVariant,
                )
            }

            Text("Banking & Payments", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            DashboardCard("Banking / UPI Apps") {
                Text(
                    "Sirf installed apps khulenge. Payment hamesha official app mein tum khud confirm karoge — Kaya PIN/OTP/CVV kabhi nahi mangegi, aur koi payment khud nahi bhejegi.",
                    fontSize = 12.sp, color = colors.onSurfaceVariant,
                )
                if (bankingApps.isEmpty()) {
                    Text("Is scan mein koi banking/UPI app nahi mila. Android visibility rules se kuch apps chhup sakte hain — ye list poori guarantee nahi hai.")
                } else {
                    val sorted = bankingApps.sortedWith(
                        compareByDescending<KayaInstalledApp> { it.packageName in pinned }.thenBy { it.label.lowercase(Locale.ROOT) }
                    )
                    sorted.forEach { app ->
                        val classified = KayaBankingApps.classify(app.packageName, app.label)
                        val category = classified?.first?.name ?: "FINANCE"
                        val verified = classified?.second == true
                        AppRow(
                            app = app,
                            badge = "$category • ${if (verified) "known package" else "category guess"}",
                            trailing = {
                                OutlinedButton(onClick = {
                                    val nowPinned = app.packageName !in pinned
                                    KayaBankingApps.setPinned(context, app.packageName, nowPinned)
                                    pinned = KayaBankingApps.pinnedPackages(context)
                                }) { Text(if (app.packageName in pinned) "Unpin" else "Pin") }
                            },
                        )
                    }
                }
                Text(
                    "Account balance/statement Kaya nahi padh sakti — bank data sirf official app mein dikhta hai, sahi suraksha ke saath.",
                    fontSize = 12.sp, color = colors.onSurfaceVariant,
                )
            }

            Text("Installed Apps", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = appQuery,
                onValueChange = { appQuery = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("App search karo") },
                singleLine = true,
            )
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("all" to "All", "user" to "User apps", "system" to "System", "banking" to "Banking").forEach { (key, label) ->
                    val selected = appFilter == key
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (selected) colors.primary.copy(alpha = 0.22f) else colors.surfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.clickable { appFilter = key },
                    ) {
                        Text(label, Modifier.padding(horizontal = 12.dp, vertical = 7.dp), fontSize = 12.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                    }
                }
            }
            val filteredApps = apps.filter { app ->
                val matchesQuery = appQuery.isBlank() ||
                    app.label.contains(appQuery, ignoreCase = true) || app.packageName.contains(appQuery, ignoreCase = true)
                val matchesFilter = when (appFilter) {
                    "user" -> !app.isSystemApp
                    "system" -> app.isSystemApp
                    "banking" -> KayaBankingApps.classify(app.packageName, app.label) != null
                    else -> true
                }
                matchesQuery && matchesFilter
            }
            Text(
                "Visible apps: ${filteredApps.size} (Android package visibility rules ke kaaran list poori guarantee nahi deti)",
                fontSize = 12.sp, color = colors.onSurfaceVariant,
            )
            filteredApps.take(60).forEach { app ->
                AppRow(app = app, badge = if (app.isSystemApp) "System" else "User") { }
            }
            if (filteredApps.size > 60) {
                Text("…aur ${filteredApps.size - 60} aur apps. Search karke filter karo.", fontSize = 12.sp, color = colors.onSurfaceVariant)
            }

            Text("Privacy & Permissions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            DashboardCard("Camera / Mic / Special Access") {
                PermissionRow(context, "Camera", android.Manifest.permission.CAMERA)
                PermissionRow(context, "Microphone", android.Manifest.permission.RECORD_AUDIO)
                PermissionRow(context, "Contacts", android.Manifest.permission.READ_CONTACTS)
                PermissionRow(context, "Notifications", android.Manifest.permission.POST_NOTIFICATIONS)
                PermissionRow(context, "Location (weather/Maps)", android.Manifest.permission.ACCESS_COARSE_LOCATION)
                MetricRow("Usage Access", if (snapshot?.usageAccessGranted == true) "ON" else "OFF (upar Recent Usage dekho)")
                MetricRow("Brightness likhna (Modify system settings)", if (snapshot?.brightnessWriteAllowed == true) "Allowed" else "Allowed nahi")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }, Modifier.weight(1f)) { Text("App Settings") }
                    OutlinedButton(onClick = {
                        status = if (KayaDeviceController.canWriteSettings(context)) {
                            "Brightness permission pehle se mili hui hai."
                        } else {
                            KayaDeviceController.openWriteSettings(context)
                            "Modify-system-settings page khol diya hai."
                        }
                    }, Modifier.weight(1f)) { Text("Brightness Access") }
                }
                Text(
                    "Camera/mic sirf tab chalte hain jab tum khud session shuru karo aur screen par indicator dikhta hai. Koi hidden recording nahi hoti.",
                    fontSize = 12.sp, color = colors.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun PermissionRow(context: Context, label: String, permission: String) {
    val granted = ContextCompatCheck(context, permission)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 13.sp)
        Text(if (granted) "Allowed" else "Not allowed", fontSize = 13.sp, color = if (granted) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error)
    }
}

private fun ContextCompatCheck(context: Context, permission: String): Boolean =
    androidx.core.content.ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

@Composable
private fun DashboardCard(title: String, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, Modifier.weight(0.42f), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(0.58f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun AppRow(
    app: KayaInstalledApp,
    badge: String,
    trailing: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val iconBitmap = remember(app.packageName) {
        runCatching {
            val drawable = context.packageManager.getApplicationIcon(app.packageName)
            drawable.toBitmapSafe(96)
        }.getOrNull()
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surface.copy(alpha = 0.75f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (iconBitmap != null) {
                    Image(iconBitmap.asImageBitmap(), contentDescription = null, modifier = Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)))
                } else {
                    Box(Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)).background(colors.surfaceVariant), contentAlignment = Alignment.Center) {
                        Text(app.label.take(1).uppercase(), fontWeight = FontWeight.Bold)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(app.label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1)
                    Text(
                        "${app.packageName} • v${app.versionName ?: "?"} • $badge",
                        fontSize = 11.sp,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                    )
                }
                trailing()
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val opened = KayaInstalledAppsScanner.launchApp(context, app.packageName)
                        if (!opened) {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }
                    },
                    enabled = app.hasLaunchIntent,
                    modifier = Modifier.weight(1f),
                ) { Text("Kholo") }
                OutlinedButton(
                    onClick = { KayaInstalledAppsScanner.openAppDetails(context, app.packageName) },
                    modifier = Modifier.weight(1f),
                ) { Text("Details") }
                OutlinedButton(
                    onClick = { KayaInstalledAppsScanner.requestUninstall(context, app.packageName) },
                    modifier = Modifier.weight(1f),
                ) { Text("Uninstall") }
            }
        }
    }
}
