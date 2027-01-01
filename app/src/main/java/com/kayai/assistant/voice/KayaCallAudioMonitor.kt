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
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    @Volatile
    var isCallAudioBusy: Boolean = isCallAudioMode(audioManager.mode)
        private set
    private var api31Registration: AutoCloseable? = null

    fun start(): Boolean {
        isCallAudioBusy = isCallAudioMode(audioManager.mode)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            api31Registration = Api31Registration(audioManager, appContext, onCallAudioBusyChanged) {
                isCallAudioBusy = it
            }
        }
        return isCallAudioBusy
    }

    override fun close() {
        runCatching { api31Registration?.close() }
        api31Registration = null
    }

    companion object {
        fun isCallAudioMode(mode: Int): Boolean =
            mode == AudioManager.MODE_IN_CALL ||
                mode == AudioManager.MODE_IN_COMMUNICATION ||
                mode == AudioManager.MODE_RINGTONE
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private class Api31Registration(
        private val audioManager: AudioManager,
        context: Context,
        onChanged: (Boolean) -> Unit,
        updateState: (Boolean) -> Unit,
    ) : AutoCloseable {
        private val listener = AudioManager.OnModeChangedListener { mode ->
            val busy = isCallAudioMode(mode)
            updateState(busy)
            onChanged(busy)
        }

        init {
            audioManager.addOnModeChangedListener(ContextCompat.getMainExecutor(context), listener)
        }

        override fun close() {
            audioManager.removeOnModeChangedListener(listener)
        }
    }
}
