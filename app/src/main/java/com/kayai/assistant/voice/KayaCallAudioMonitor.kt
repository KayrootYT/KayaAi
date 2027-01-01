package com.kayai.assistant.voice

import android.content.Context
import android.media.AudioManager
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat

/**
 * Observes Android's global audio mode without requesting READ_PHONE_STATE.
 * API 31+ delivers live mode changes; older Android versions get an initial mode check only.
 */
class KayaCallAudioMonitor(
    context: Context,
    private val onCallAudioBusyChanged: (Boolean) -> Unit,
) : AutoCloseable {
    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    @Volatile
    var isCallAudioBusy: Boolean = isCallAudioMode(audioManager.mode)
        private set

    @RequiresApi(Build.VERSION_CODES.S)
    private val listener = AudioManager.OnModeChangedListener { mode ->
        val busy = isCallAudioMode(mode)
        if (busy != isCallAudioBusy) {
            isCallAudioBusy = busy
            onCallAudioBusyChanged(busy)
        }
    }

    fun start(): Boolean {
        isCallAudioBusy = isCallAudioMode(audioManager.mode)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audioManager.addOnModeChangedListener(ContextCompat.getMainExecutor(audioManagerContext), listener)
        }
        return isCallAudioBusy
    }

    private val audioManagerContext: Context = context.applicationContext

    override fun close() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { audioManager.removeOnModeChangedListener(listener) }
        }
    }

    companion object {
        fun isCallAudioMode(mode: Int): Boolean =
            mode == AudioManager.MODE_IN_CALL ||
                mode == AudioManager.MODE_IN_COMMUNICATION ||
                mode == AudioManager.MODE_RINGTONE
    }
}
