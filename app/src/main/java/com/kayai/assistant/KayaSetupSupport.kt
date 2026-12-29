package com.kayai.assistant

import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.SystemClock
import android.provider.Settings

/** Shared constants for the first-run setup flow. */
internal object KayaOnboarding {
    const val PREFS = "kayai_onboarding"
    const val KEY_COMPLETE = "complete"
    const val KEY_VERSION = "version"
    const val VERSION = 4
    const val EXTRA_OPEN_VOICE = "kaya_open_voice"

    fun isComplete(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_COMPLETE, false) && prefs.getInt(KEY_VERSION, 0) >= VERSION
    }

    fun markComplete(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_COMPLETE, true)
            .putInt(KEY_VERSION, VERSION)
            .apply()
    }

    fun reset(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_COMPLETE, false)
            .putInt(KEY_VERSION, 0)
            .apply()
    }
}

/**
 * Device-aware instructions for the Accessibility setup screen. Samsung's One UI
 * keeps accessibility services under "Installed apps", while stock Android lists
 * them under "Downloaded apps / Downloaded services". The wording is intentionally
 * guidance only; the app still deep-links to the system settings screen.
 */
internal enum class KayaAccessGuide {
    ANDROID,
    SAMSUNG;

    companion object {
        fun current(): KayaAccessGuide = select(Build.MANUFACTURER, Build.BRAND)

        fun select(manufacturer: String, brand: String): KayaAccessGuide =
            if (manufacturer.equals("samsung", true) || brand.equals("samsung", true)) SAMSUNG else ANDROID
    }

    fun pathLabel(): String = when (this) {
        SAMSUNG -> "Settings → Accessibility → Installed apps → KayaAi → On"
        ANDROID -> "Settings → Accessibility → Downloaded apps → KayaAi → On"
    }

    fun hint(): String = when (this) {
        SAMSUNG -> "Samsung phone par: Settings → Accessibility → Installed apps → KayaAi → switch On karo."
        ANDROID -> "Settings → Accessibility → Downloaded apps → KayaAi → switch On karo."
    }
}

/**
 * Joins the gap between returning from Android Settings and the AccessibilityService
 * actually binding. A single Start tap can resume at most once even when Android
 * delivers several service callbacks, and a timeout prevents an endless spinner.
 */
internal class KayaControlsWait(var deadline: Long = 0L) {
    enum class Result { IDLE, ENABLE, WAIT, READY, TIMEOUT }

    fun begin(now: Long) {
        deadline = now + RECONNECT_MS
    }

    fun clear() {
        deadline = 0L
    }

    fun advance(now: Long, connected: Boolean, enabled: Boolean): Result {
        val result = when {
            deadline == 0L -> Result.IDLE
            !enabled -> Result.ENABLE
            now >= deadline -> Result.TIMEOUT
            connected -> Result.READY
            else -> Result.WAIT
        }
        if (result != Result.WAIT) deadline = 0L
        return result
    }

    companion object {
        const val RECONNECT_MS = 5_000L
    }
}

/** Small Android-side checks used by onboarding and the Voice shortcuts. */
internal object KayaAccessState {
    fun serviceComponent(context: Context): ComponentName =
        ComponentName(context, KayAiAccessibilityService::class.java)

    fun isAccessibilityEnabled(context: Context): Boolean {
        val enabled = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull().orEmpty()
        if (enabled.isBlank()) return false
        val expected = serviceComponent(context)
        return enabled.split(':').any { raw ->
            ComponentName.unflattenFromString(raw.trim()) == expected
        }
    }

    fun isAccessibilityConnected(): Boolean = KayAiAccessibilityService.instance != null

    fun openAccessibilitySettings(context: Context) {
        val component = serviceComponent(context)
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .putExtra(":settings:fragment_args_key", component.flattenToString())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    fun openVoiceFromShortcut(context: Context) {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(KayaOnboarding.EXTRA_OPEN_VOICE, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        runCatching { context.startActivity(intent) }
    }

    fun uptime(): Long = SystemClock.uptimeMillis()
}

/** Adds the same Quick Settings tile and home-screen widget shortcuts Joyride offers. */
internal object KayaShortcuts {
    fun requestAddTile(context: Context, onResult: (String) -> Unit) {
        if (Build.VERSION.SDK_INT < 33) {
            onResult("Notification panel edit karke \"Kaya Voice\" tile add karo.")
            return
        }
        val manager = context.getSystemService(StatusBarManager::class.java)
        if (manager == null) {
            onResult("Quick Settings edit karke Kaya Voice add karo.")
            return
        }
        val component = ComponentName(context, KayaTileService::class.java)
        val icon = Icon.createWithResource(context, R.drawable.ic_kaya_notify)
        manager.requestAddTileService(
            component,
            context.getString(R.string.kaya_tile_label),
            icon,
            context.mainExecutor,
        ) { result ->
            when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                    onResult("Kaya Voice Quick Settings me add ho gaya ✓")
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                    onResult("Kaya Voice pehle se Quick Settings me hai.")
                else -> onResult("Quick Settings edit karke Kaya Voice add karo.")
            }
        }
    }

    fun requestPinWidget(context: Context, onResult: (String) -> Unit) {
        val manager = AppWidgetManager.getInstance(context)
        if (!manager.isRequestPinAppWidgetSupported) {
            onResult("Home screen par long-press karke Widgets → KayaAi me se \"Ask Kaya\" add karo.")
            return
        }
        val provider = ComponentName(context, KayaAskWidget::class.java)
        val requested = runCatching { manager.requestPinAppWidget(provider, null, null) }.getOrDefault(false)
        if (!requested) {
            onResult("Home screen par long-press karke Widgets → KayaAi me se \"Ask Kaya\" add karo.")
        }
    }
}

/**
 * Tracks the in-app KayaSharedVoiceSession so opening another app (YouTube, Maps, etc.)
 * can continue the same live turn in the background instead of stopping the microphone
 * and starting a second competing session.
 */
internal object KayaLiveSessionState {
    @Volatile var inAppLive: Boolean = false
    @Volatile var session: com.kayai.assistant.voice.KayaSharedVoiceSession? = null
}
