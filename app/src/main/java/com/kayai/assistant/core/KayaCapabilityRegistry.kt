package com.kayai.assistant.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.kayai.assistant.KayAiAccessibilityService
import com.kayai.assistant.device.KayaScreenCapture
import com.kayai.assistant.weather.WeatherLocationService

/** Phase 1 Capability Registry: declares what is actually available on this device. */
internal object KayaCapabilityRegistry {
    enum class Capability {
        VOICE, AI_BRAIN, SCREEN_AGENT, SCREEN_AWARENESS, SCREEN_CAPTURE,
        LOCATION, WEATHER, WAKE_WORD, CONTACTS, CAMERA, SHARE_SHEET,
    }

    data class Status(val capability: Capability, val available: Boolean, val detail: String)

    fun snapshot(context: Context): List<Status> {
        val app = context.applicationContext
        val a11yEnabled = KayAiAccessibilityService.isAccessibilityEnabled(app)
        val svc = KayAiAccessibilityService.instance
        val agentSwitch = runCatching {
            app.getSharedPreferences(KayAiAccessibilityService.SCREEN_AWARE_PREFS, Context.MODE_PRIVATE)
                .getBoolean(KayAiAccessibilityService.KEY_SCREEN_AGENT, false)
        }.getOrDefault(false)
        val awarenessSwitch = runCatching {
            app.getSharedPreferences(KayAiAccessibilityService.SCREEN_AWARE_PREFS, Context.MODE_PRIVATE)
                .getBoolean(KayAiAccessibilityService.KEY_SCREEN_AWARE, false)
        }.getOrDefault(false)
        val mic = ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val location = WeatherLocationService.hasLocationPermission(app)
        val screenCapture = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R
        return listOf(
            Status(Capability.VOICE, mic, if (mic) "Microphone granted" else "Microphone permission needed"),
            Status(Capability.AI_BRAIN, true, "Existing provider / offline weather + phone bridge"),
            Status(Capability.SCREEN_AGENT, a11yEnabled && svc != null && agentSwitch,
                when {
                    !a11yEnabled -> "Android Accessibility OFF"
                    svc == null -> "Service not bound"
                    !agentSwitch -> "Screen Agent switch OFF"
                    else -> "Ready"
                }),
            Status(Capability.SCREEN_AWARENESS, a11yEnabled && svc != null && (awarenessSwitch || agentSwitch),
                if (a11yEnabled && svc != null) "Ready" else "Accessibility needed"),
            Status(Capability.SCREEN_CAPTURE, screenCapture,
                when {
                    com.kayai.assistant.device.KayaScreenCapture.isSessionActive() -> "Consent session active (stops with task)"
                    screenCapture -> "Available on consent (MediaProjection / Android 11+ screenshot)"
                    else -> "Requires Android 11+"
                }),
            Status(Capability.LOCATION, location, if (location) "Location granted" else "Permission not granted"),
            Status(Capability.WEATHER, true, "Open-Meteo + IMD keyless"),
            Status(Capability.WAKE_WORD, mic && com.kayai.assistant.voice.WakeWordService.isActive,
                when {
                    !mic -> "Microphone permission needed"
                    com.kayai.assistant.voice.WakeWordService.isActive ->
                        "On-device listener • ${com.kayai.assistant.voice.KayAiWakeWordGate.savedSensitivity(app).label}"
                    else -> "Disabled (Settings → Voice & Assistant)"
                }),
            Status(Capability.CONTACTS,
                ContextCompat.checkSelfPermission(app, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED,
                "Contacts lookup for call preparation (confirmation before call)"),
            Status(Capability.CAMERA,
                ContextCompat.checkSelfPermission(app, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
                "Explicit user-started camera session only"),
            Status(Capability.SHARE_SHEET, true, "Android share chooser (user picks target)"),
        )
    }
}
