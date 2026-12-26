package com.kayai.assistant.voice

import android.media.audiofx.NoiseSuppressor
import java.io.Closeable

/**
 * Attaches Android's device-provided microphone noise suppressor to one AudioRecord
 * session. Availability and quality are device/HAL dependent; confidence VAD remains
 * active even when the platform effect is missing.
 */
class KayaMicrophoneEffects private constructor(
    private var noiseSuppressor: NoiseSuppressor?,
    val noiseSuppressionEnabled: Boolean
) : Closeable {
    val summary: String
        get() = if (noiseSuppressionEnabled) "Android Noise Suppression on" else "Android Noise Suppression unavailable"

    override fun close() {
        val ns = noiseSuppressor
        noiseSuppressor = null
        runCatching { ns?.setEnabled(false) }
        runCatching { ns?.release() }
    }

    companion object {
        fun attach(audioSessionId: Int): KayaMicrophoneEffects {
            if (!runCatching { NoiseSuppressor.isAvailable() }.getOrDefault(false)) {
                return KayaMicrophoneEffects(null, false)
            }
            val instance = runCatching { NoiseSuppressor.create(audioSessionId) }.getOrNull()
                ?: return KayaMicrophoneEffects(null, false)
            val enabled = runCatching { instance.setEnabled(true) == 0 && instance.enabled }.getOrDefault(false)
            if (!enabled) {
                runCatching { instance.release() }
                return KayaMicrophoneEffects(null, false)
            }
            return KayaMicrophoneEffects(instance, true)
        }
    }
}
