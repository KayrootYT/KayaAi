package com.kayai.assistant

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.kayai.assistant.reminders.ReminderScheduler
import com.kayai.assistant.voice.WakeWordService

/**
 * Restores the always-on "Hey Kaya" listener after a reboot or app update when the user
 * had it enabled. Maya has the same BootReceiver/WakeRearm pair; without this, Android's
 * reboot leaves background wake-word listening off until the app is opened manually.
 */
class KayaBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in HANDLED_ACTIONS) return
        if (action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            runCatching { ReminderScheduler.rescheduleAll(context) }
        }
        runCatching { com.kayai.assistant.weather.WeatherRepository.scheduleBackgroundRefresh(context) }
        val voiceState = context.getSharedPreferences("kayai_voice_state", Context.MODE_PRIVATE)
        if (!voiceState.getBoolean("enabled", false)) return
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            WakeWordService.showTapToStart(context)
            return
        }
        runCatching {
            ContextCompat.startForegroundService(
                context,
                Intent(context, WakeWordService::class.java).setAction(WakeWordService.ACTION_START)
            )
        }.onFailure { failure ->
            voiceState.edit()
                .putString("last_error", "Boot par wake word start nahi hua: ${failure.message ?: "unknown error"}")
                .apply()
        }
    }

    private companion object {
        val HANDLED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
        )
    }
}
