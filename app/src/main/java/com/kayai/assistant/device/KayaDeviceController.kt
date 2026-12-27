package com.kayai.assistant.device

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.widget.Toast
import android.provider.Settings

/**
 * Executes permitted device controls. Every setter checks the special-access
 * permission first; when denied it opens the relevant system settings page and
 * says so honestly instead of pretending the change happened.
 */
object KayaDeviceController {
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
            Toast.makeText(context.applicationContext, "Brightness: $pct%", Toast.LENGTH_SHORT).show()
            "Brightness $pct percent kar di."
        }.getOrElse { "Brightness set nahi ho payi: ${it.message}" }
    }

    fun setScreenTimeoutMs(context: Context, timeoutMs: Long): String {
        if (!canWriteSettings(context)) {
            openWriteSettings(context)
            return "Screen timeout badalne ke liye pehle \"Modify system settings\" permission do — settings khol di hain."
        }
        return runCatching {
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, timeoutMs.toInt())
            val label = if (timeoutMs >= 60_000) "${timeoutMs / 60_000} minute" else "${timeoutMs / 1000} second"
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

    fun setVolumePercent(context: Context, stream: KayaDeviceCommands.VolumeStream, percent: Int): String {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return "Audio system nahi mila."
        val androidStream = when (stream) {
            KayaDeviceCommands.VolumeStream.MEDIA -> AudioManager.STREAM_MUSIC
            KayaDeviceCommands.VolumeStream.RING -> AudioManager.STREAM_RING
            KayaDeviceCommands.VolumeStream.NOTIFICATION -> AudioManager.STREAM_NOTIFICATION
            KayaDeviceCommands.VolumeStream.ALARM -> AudioManager.STREAM_ALARM
        }
        val max = audio.getStreamMaxVolume(androidStream)
        if (max <= 0) return "Ye volume stream is device par available nahi hai."
        val pct = percent.coerceIn(0, 100)
        val level = (max * pct + 50) / 100
        return runCatching {
            audio.setStreamVolume(androidStream, level, AudioManager.FLAG_SHOW_UI)
            Toast.makeText(context.applicationContext, "Volume: $pct%", Toast.LENGTH_SHORT).show()
            "${stream.name.lowercase()} volume $pct percent kar diya."
        }.getOrElse { "Volume set nahi ho paya: ${it.message}" }
    }

    fun setSilent(context: Context, silent: Boolean): String {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return "Audio system nahi mila."
        return runCatching {
            audio.ringerMode = if (silent) AudioManager.RINGER_MODE_SILENT else AudioManager.RINGER_MODE_NORMAL
            if (silent) "Phone silent kar diya." else "Phone normal sound par wapas kar diya."
        }.getOrElse { "Ringtone mode set nahi ho paya: ${it.message}" }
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
