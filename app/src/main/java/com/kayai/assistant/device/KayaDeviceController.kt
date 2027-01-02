package com.kayai.assistant.device

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast

/**
 * Executes permitted device controls. Every setter checks the special-access
 * permission first; when denied it opens the relevant system settings page and
 * says so honestly instead of pretending the change happened.
 *
 * All Toasts are posted on the main looper so calls from Dispatchers.IO never fail
 * with "Can't toast on a thread that has not called Looper.prepare()".
 */
object KayaDeviceController {
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun showToast(context: Context, message: String) {
        val app = context.applicationContext
        mainHandler.post {
            runCatching { Toast.makeText(app, message, Toast.LENGTH_SHORT).show() }
        }
    }

    fun canWriteSettings(context: Context): Boolean = Settings.System.canWrite(context.applicationContext)

    fun openWriteSettings(context: Context) {
        val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun setBrightnessPercent(context: Context, percent: Int): String {
        val pct = percent.coerceIn(0, 100)
        if (!canWriteSettings(context)) {
            openWriteSettings(context)
            return "Brightness badalne ke liye pehle \"Modify system settings\" permission do — settings khol di hain, wahan allow karke dobara bolo."
        }
        val value = (pct * 255 / 100).coerceIn(1, 255)
        return runCatching {
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
            showToast(context, "Brightness: $pct%")
            "Brightness $pct percent kar di."
        }.getOrElse { "Brightness set nahi ho payi: ${it.message}" }
    }

    fun adjustBrightness(context: Context, deltaPercent: Int): String {
        if (!canWriteSettings(context)) {
            openWriteSettings(context)
            return "Brightness badalne ke liye pehle \"Modify system settings\" permission do — settings khol di hain, wahan allow karke dobara bolo."
        }
        val current = currentBrightnessPercent(context) ?: 50
        val next = (current + deltaPercent).coerceIn(5, 100)
        val value = (next * 255 / 100).coerceIn(1, 255)
        return runCatching {
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
            showToast(context, "Brightness: $next%")
            if (deltaPercent > 0) "Brightness badha kar $next percent kar di."
            else "Brightness kam karke $next percent kar di."
        }.getOrElse { "Brightness adjust nahi ho payi: ${it.message}" }
    }

    fun setAutoBrightness(context: Context, enabled: Boolean): String {
        if (!canWriteSettings(context)) {
            openWriteSettings(context)
            return "Auto brightness badalne ke liye \"Modify system settings\" permission do — settings khol di hain."
        }
        return runCatching {
            val mode = if (enabled) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
            else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, mode)
            showToast(context, if (enabled) "Auto brightness ON" else "Auto brightness OFF")
            if (enabled) "Auto brightness ON kar di." else "Auto brightness OFF kar di."
        }.getOrElse { "Auto brightness set nahi ho payi: ${it.message}" }
    }

    fun setAutoRotate(context: Context, enabled: Boolean): String {
        if (!canWriteSettings(context)) {
            openWriteSettings(context)
            return "Auto-rotate badalne ke liye \"Modify system settings\" permission do — settings khol di hain."
        }
        return runCatching {
            Settings.System.putInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (enabled) 1 else 0)
            showToast(context, if (enabled) "Auto-rotate ON" else "Auto-rotate OFF")
            if (enabled) "Auto-rotate ON kar diya." else "Auto-rotate OFF kar diya."
        }.getOrElse { "Auto-rotate set nahi ho paya: ${it.message}" }
    }

    fun setScreenTimeoutMs(context: Context, timeoutMs: Long): String {
        if (!canWriteSettings(context)) {
            openWriteSettings(context)
            return "Screen timeout badalne ke liye pehle \"Modify system settings\" permission do — settings khol di hain."
        }
        return runCatching {
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, timeoutMs.toInt())
            val label = if (timeoutMs >= 60_000) "${timeoutMs / 60_000} minute" else "${timeoutMs / 1000} second"
            showToast(context, "Screen timeout: $label")
            "Screen timeout $label kar diya."
        }.getOrElse { "Screen timeout set nahi ho paya: ${it.message}" }
    }

    fun currentBrightnessPercent(context: Context): Int? = runCatching {
        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
    }.getOrNull()?.let { (it * 100 / 255).coerceIn(0, 100) }

    fun rotationSummary(context: Context): String {
        val auto = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION)
        }.getOrDefault(0)
        val userRotation = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.USER_ROTATION)
        }.getOrDefault(0)
        return if (auto == 1) "Auto-rotate ON hai." else "Auto-rotate OFF hai (rotation: $userRotation)."
    }

    fun openDisplaySettings(context: Context): Boolean =
        openSettings(context, Settings.ACTION_DISPLAY_SETTINGS)

    fun openSettings(context: Context, action: String): Boolean {
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    /** Opens an Android 10+ quick bottom-sheet panel, falling back to the standard Settings screen. */
    fun openQuickPanel(context: Context, kind: String, label: String): String {
        val panelAction = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            when (kind) {
                "wifi_panel" -> Settings.Panel.ACTION_WIFI
                "internet_panel" -> Settings.Panel.ACTION_INTERNET_CONNECTIVITY
                "volume_panel" -> Settings.Panel.ACTION_VOLUME
                else -> null
            }
        } else null
        if (panelAction != null && openSettings(context, panelAction)) {
            return "$label khol diya hai — wahan se seedha toggle kar lo."
        }
        val fallbackAction = when (kind) {
            "wifi_panel" -> Settings.ACTION_WIFI_SETTINGS
            "internet_panel" -> Settings.ACTION_DATA_ROAMING_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "hotspot" -> Settings.ACTION_WIRELESS_SETTINGS
            "airplane" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "dnd" -> Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "volume_panel" -> Settings.ACTION_SOUND_SETTINGS
            "battery_saver" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "date" -> Settings.ACTION_DATE_SETTINGS
            "alarms" -> android.provider.AlarmClock.ACTION_SHOW_ALARMS
            else -> Settings.ACTION_SETTINGS
        }
        return if (openSettings(context, fallbackAction) || openSettings(context, Settings.ACTION_SETTINGS)) {
            "$label khol diye hain."
        } else {
            "$label nahi khul paya."
        }
    }

    private fun toAndroidStream(stream: KayaDeviceCommands.VolumeStream): Int = when (stream) {
        KayaDeviceCommands.VolumeStream.MEDIA -> AudioManager.STREAM_MUSIC
        KayaDeviceCommands.VolumeStream.RING -> AudioManager.STREAM_RING
        KayaDeviceCommands.VolumeStream.NOTIFICATION -> AudioManager.STREAM_NOTIFICATION
        KayaDeviceCommands.VolumeStream.ALARM -> AudioManager.STREAM_ALARM
    }

    fun setVolumePercent(context: Context, stream: KayaDeviceCommands.VolumeStream, percent: Int): String {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return "Audio system nahi mila."
        val androidStream = toAndroidStream(stream)
        val max = audio.getStreamMaxVolume(androidStream)
        if (max <= 0) return "Ye volume stream is device par available nahi hai."
        val pct = percent.coerceIn(0, 100)
        val level = (max * pct + 50) / 100
        return runCatching {
            audio.setStreamVolume(androidStream, level, AudioManager.FLAG_SHOW_UI)
            val label = stream.name.lowercase()
            showToast(context, "Volume ($label): $pct%")
            "$label volume $pct percent kar diya."
        }.getOrElse { "Volume set nahi ho paya: ${it.message}" }
    }

    /** Steps volume up/down by ~20% (at least 2 ticks) so every voice command makes an obvious change. */
    fun adjustVolumeStep(context: Context, stream: KayaDeviceCommands.VolumeStream, deltaPercent: Int): String {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return "Audio system nahi mila."
        val androidStream = toAndroidStream(stream)
        val max = audio.getStreamMaxVolume(androidStream)
        if (max <= 0) return "Ye volume stream is device par available nahi hai."
        val current = audio.getStreamVolume(androidStream)
        val step = (max * kotlin.math.abs(deltaPercent) / 100).coerceAtLeast(2)
        val next = (if (deltaPercent >= 0) current + step else current - step).coerceIn(0, max)
        val pct = (next * 100 / max).coerceIn(0, 100)
        return runCatching {
            audio.setStreamVolume(androidStream, next, AudioManager.FLAG_SHOW_UI)
            val label = stream.name.lowercase()
            showToast(context, "Volume ($label): $pct%")
            if (deltaPercent >= 0) "$label volume badha kar $pct percent kar diya."
            else "$label volume kam karke $pct percent kar diya."
        }.getOrElse { "Volume adjust nahi ho paya: ${it.message}" }
    }

    fun setSilent(context: Context, silent: Boolean): String =
        setRingerMode(context, if (silent) AudioManager.RINGER_MODE_SILENT else AudioManager.RINGER_MODE_NORMAL)

    fun setRingerMode(context: Context, mode: Int): String {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return "Audio system nahi mila."
        if (mode == AudioManager.RINGER_MODE_SILENT) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (nm != null && !nm.isNotificationPolicyAccessGranted) {
                openSettings(context, Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                return "Silent mode ke liye Do Not Disturb access chahiye — settings khol di hain, allow karke dobara bolo."
            }
        }
        return runCatching {
            audio.ringerMode = mode
            val msg = when (mode) {
                AudioManager.RINGER_MODE_SILENT -> "Phone silent kar diya."
                AudioManager.RINGER_MODE_VIBRATE -> "Phone vibrate mode par kar diya."
                else -> "Phone normal sound mode par wapas kar diya."
            }
            showToast(context, msg)
            msg
        }.getOrElse { "Ringtone mode set nahi ho paya: ${it.message}" }
    }

    fun dispatchMediaKey(context: Context, command: String): String {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return "Audio system nahi mila."
        val keyCode = when (command) {
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        return runCatching {
            val now = SystemClock.uptimeMillis()
            audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
            when (command) {
                "next" -> "Agla gaana chala diya."
                "previous" -> "Pichhla gaana chala diya."
                "pause" -> "Music pause kar diya."
                "play" -> "Music play kar diya."
                else -> "Media play/pause kar diya."
            }
        }.getOrElse { "Media control fail hua: ${it.message}" }
    }

    /** Connected Bluetooth audio output names (needs BLUETOOTH_CONNECT on Android 12+). */
    fun bluetoothAudioDevices(context: Context): List<String> = runCatching {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return emptyList()
        @Suppress("DEPRECATION")
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).mapNotNull { device ->
            when (device.type) {
                android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> device.productName?.toString() ?: "Bluetooth audio"
                android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> device.productName?.toString() ?: "Bluetooth headset"
                else -> null
            }
        }
    }.getOrDefault(emptyList())
}
