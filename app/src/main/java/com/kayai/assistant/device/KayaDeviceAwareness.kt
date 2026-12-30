package com.kayai.assistant.device

import android.app.ActivityManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/** Real device metrics. Every field that Android does not expose stays null + a reason. */
data class KayaDeviceSnapshot(
    val capturedAtMs: Long,
    val manufacturer: String?,
    val model: String?,
    val androidVersion: String?,
    val cpuArch: String?,
    val cpuCores: Int?,
    val cpuUsagePercent: Float?,
    val loadAverage: Float?,
    val ramTotalBytes: Long?,
    val ramAvailableBytes: Long?,
    val ramLowMemory: Boolean?,
    val batteryLevelPercent: Int?,
    val batteryCharging: Boolean?,
    val batteryPlugged: String?,
    val batteryTempC: Float?,
    val batteryHealth: String?,
    val batterySaverOn: Boolean?,
    val storageTotalBytes: Long?,
    val storageAvailableBytes: Long?,
    val networkType: String?,
    val networkValidated: Boolean?,
    val vpnActive: Boolean?,
    val brightnessPercent: Int?,
    val brightnessWriteAllowed: Boolean,
    val screenTimeoutMs: Long?,
    val screenOn: Boolean?,
    val mediaVolumePercent: Int?,
    val ringerMode: String?,
    val thermalStatus: String?,
    val usageAccessGranted: Boolean,
    val unavailable: Map<String, String>,
)

object KayaDeviceAwareness {
    suspend fun snapshot(context: Context, measureCpu: Boolean = false): KayaDeviceSnapshot =
        withContext(Dispatchers.IO) {
            val app = context.applicationContext
            val unavailable = linkedMapOf<String, String>()
            fun fail(key: String, e: Throwable) {
                unavailable[key] = e.message?.take(120) ?: e.javaClass.simpleName
            }

            val cpuUsage = if (measureCpu) {
                runCatching { measureCpuUsage() }.getOrElse { fail("cpu_usage", it); null }
            } else null

            val loadAvg = runCatching {
                val line = File("/proc/loadavg").readText().trim().split(Regex("\\s+")).firstOrNull()
                line?.toFloatOrNull()
            }.getOrElse { fail("load_average", it); null }

            val memInfo = runCatching {
                val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            }.getOrElse { fail("ram", it); null }

            val batteryIntent = runCatching {
                app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            }.getOrElse { fail("battery", it); null }
            val batteryLevel = batteryIntent?.let {
                val level = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = it.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                if (level >= 0 && scale > 0) (level * 100 / scale) else null
            }
            val batteryTempC = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                ?.takeIf { it != Int.MIN_VALUE }?.let { it / 10f }
            val batteryStatus = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val plugged = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
            val batteryHealth = batteryIntent?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)
            val powerManager = app.getSystemService(Context.POWER_SERVICE) as? PowerManager

            val storageStat = runCatching { StatFs(Environment.getDataDirectory().path) }
                .getOrElse { fail("storage", it); null }

            val connectivity = runCatching {
                val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                val network = cm.activeNetwork
                val caps = network?.let { cm.getNetworkCapabilities(it) }
                Triple(
                    when {
                        caps == null -> "unknown"
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile"
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "Bluetooth"
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                        else -> "Other"
                    },
                    caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ?: false,
                    caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ?: false,
                )
            }.getOrElse { fail("network", it); Triple(null, null, null) }

            val audioManager = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val mediaPct = runCatching {
                val max = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 0
                val cur = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                if (max > 0) (cur * 100 / max).coerceIn(0, 100) else null
            }.getOrElse { fail("audio", it); null }
            val ringerMode = runCatching {
                when (audioManager?.ringerMode) {
                    AudioManager.RINGER_MODE_SILENT -> "Silent"
                    AudioManager.RINGER_MODE_VIBRATE -> "Vibrate"
                    AudioManager.RINGER_MODE_NORMAL -> "Normal"
                    else -> "Unknown"
                }
            }.getOrElse { fail("ringer", it); null }

            val brightness = runCatching {
                Settings.System.getInt(app.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
            }.getOrElse { fail("brightness", it); null }
            val screenTimeout = runCatching {
                Settings.System.getInt(app.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT).toLong()
            }.getOrElse { null }
            val screenOn = runCatching { powerManager?.isInteractive }.getOrElse { fail("screen_state", it); null }

            val thermal = runCatching {
                if (Build.VERSION.SDK_INT >= 29) {
                    when (powerManager?.currentThermalStatus) {
                        PowerManager.THERMAL_STATUS_NONE -> "None"
                        PowerManager.THERMAL_STATUS_LIGHT -> "Light"
                        PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
                        PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
                        PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
                        PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency"
                        PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown"
                        else -> "Unknown"
                    }
                } else null
            }.getOrElse { fail("thermal", it); null }
            if (thermal == null && "thermal" !in unavailable && Build.VERSION.SDK_INT < 29) {
                unavailable["thermal"] = "Thermal status API Android 10+ par hai (is device par nahi mila)"
            }
            if (cpuUsage == null && !measureCpu) unavailable["cpu_usage"] = "Refresh par measure hota hai (battery bachane ke liye auto-sample nahi)"
            if (loadAvg == null && "load_average" !in unavailable) unavailable["load_average"] = "/proc/loadavg padh nahi paya"

            KayaDeviceSnapshot(
                capturedAtMs = System.currentTimeMillis(),
                manufacturer = Build.MANUFACTURER,
                model = Build.MODEL,
                androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                cpuArch = Build.SUPPORTED_ABIS.firstOrNull(),
                cpuCores = Runtime.getRuntime().availableProcessors(),
                cpuUsagePercent = cpuUsage,
                loadAverage = loadAvg,
                ramTotalBytes = memInfo?.totalMem,
                ramAvailableBytes = memInfo?.availMem,
                ramLowMemory = memInfo?.lowMemory,
                batteryLevelPercent = batteryLevel,
                batteryCharging = batteryStatus == BatteryManager.BATTERY_STATUS_CHARGING ||
                    batteryStatus == BatteryManager.BATTERY_STATUS_FULL,
                batteryPlugged = when (plugged) {
                    0 -> "Battery"
                    BatteryManager.BATTERY_PLUGGED_AC -> "AC charger"
                    BatteryManager.BATTERY_PLUGGED_USB -> "USB"
                    BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
                    else -> "Charger"
                },
                batteryTempC = batteryTempC,
                batteryHealth = when (batteryHealth) {
                    BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
                    BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
                    BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
                    BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
                    else -> "Unknown"
                },
                batterySaverOn = runCatching { powerManager?.isPowerSaveMode }.getOrNull(),
                storageTotalBytes = storageStat?.let { it.blockSizeLong * it.blockCountLong },
                storageAvailableBytes = storageStat?.let { it.blockSizeLong * it.availableBlocksLong },
                networkType = connectivity.first,
                networkValidated = connectivity.second,
                vpnActive = connectivity.third,
                brightnessPercent = brightness?.let { (it * 100 / 255).coerceIn(0, 100) },
                brightnessWriteAllowed = Settings.System.canWrite(app),
                screenTimeoutMs = screenTimeout,
                screenOn = screenOn,
                mediaVolumePercent = mediaPct,
                ringerMode = ringerMode,
                thermalStatus = thermal,
                usageAccessGranted = hasUsageAccess(app),
                unavailable = unavailable,
            )
        }

    /** CPU usage from two /proc/stat samples (real measurement, ~600 ms apart). */
    fun measureCpuUsage(): Float? {
        val first = readProcStat()
        if (first == null) return null
        Thread.sleep(600)
        val second = readProcStat() ?: return null
        val idleDiff = (second.idle + second.iowait) - (first.idle + first.iowait)
        val totalDiff = second.total - first.total
        if (totalDiff <= 0) return null
        return ((totalDiff - idleDiff) * 100f / totalDiff).coerceIn(0f, 100f)
    }

    private data class ProcStat(val idle: Long, val iowait: Long, val total: Long)

    private fun readProcStat(): ProcStat? = runCatching {
        val line = File("/proc/stat").readLines().firstOrNull { it.startsWith("cpu ") } ?: return null
        val parts = line.trim().split(Regex("\\s+")).drop(1).map { it.toLong() }
        // user nice system idle iowait irq softirq steal ...
        val idle = parts.getOrElse(3) { 0L }
        val iowait = parts.getOrElse(4) { 0L }
        ProcStat(idle, iowait, parts.sum())
    }.getOrNull()

    @Suppress("DEPRECATION")
    fun hasUsageAccess(context: Context): Boolean = runCatching {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager
        val mode = if (android.os.Build.VERSION.SDK_INT >= 29) {
            appOps.unsafeCheckOpNoThrow(
                android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                context.packageName,
            )
        } else {
            appOps.checkOpNoThrow(
                android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                context.packageName,
            )
        }
        mode == android.app.AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    /** Recently used apps (last 24h) — only with Usage Access; empty when not granted. */
    fun recentUsage(context: Context, limit: Int = 8): List<Pair<String, Long>> {
        if (!hasUsageAccess(context)) return emptyList()
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return emptyList()
        val now = System.currentTimeMillis()
        val stats = runCatching { usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 24 * 3600_000L, now) }
            .getOrDefault(emptyList())
        val pm = context.packageManager
        return stats
            .sortedByDescending { it.totalTimeInForeground }
            .take(limit * 2)
            .mapNotNull { stat ->
                if (stat.packageName == context.packageName) return@mapNotNull null
                val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(stat.packageName, 0)).toString() }
                    .getOrDefault(stat.packageName)
                label to stat.totalTimeInForeground
            }
            .distinctBy { it.first }
            .take(limit)
    }

    fun formatBytes(bytes: Long?): String {
        if (bytes == null || bytes < 0) return "—"
        val units = listOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return if (unit == 0) "$bytes B" else String.format(java.util.Locale.US, if (value >= 10) "%.0f %s" else "%.1f %s", value, units[unit])
    }

    fun formatDurationMs(ms: Long): String = when {
        ms < 60_000 -> "${ms / 1000}s"
        ms < 3_600_000 -> "${ms / 60_000} min"
        else -> "${ms / 3_600_000}h ${(ms % 3_600_000) / 60_000}m"
    }
}
