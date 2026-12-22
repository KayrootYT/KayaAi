package com.kayai.assistant.voice

import android.media.audiofx.AcousticEchoCanceler
import java.io.Closeable

/**
 * Owns Android's built-in, AudioRecord-session-bound AEC effect.
 *
 * This is a platform audio effect, not WebRTC AEC3 and not a Maya binary.
 * Availability and actual cancellation quality depend on the device audio HAL.
 */
class KayAiAcousticEchoCanceler private constructor(
    private var effect: AcousticEchoCanceler?,
    val status: String
) : Closeable {

    val isEnabled: Boolean
        get() = effect?.enabled == true

    override fun close() {
        val current = effect
        effect = null
        runCatching { current?.setEnabled(false) }
        runCatching { current?.release() }
    }

    companion object {
        fun attach(audioSessionId: Int): KayAiAcousticEchoCanceler {
            if (!AcousticEchoCanceler.isAvailable()) {
                return KayAiAcousticEchoCanceler(null, "AEC unavailable on this device; raw microphone capture")
            }
            val instance = runCatching { AcousticEchoCanceler.create(audioSessionId) }.getOrNull()
                ?: return KayAiAcousticEchoCanceler(null, "AEC could not attach to this audio session; raw microphone capture")
            val enabled = runCatching { instance.setEnabled(true) == 0 && instance.enabled }.getOrDefault(false)
            if (!enabled) {
                runCatching { instance.release() }
                return KayAiAcousticEchoCanceler(null, "AEC attachment failed; raw microphone capture")
            }
            return KayAiAcousticEchoCanceler(instance, "Android AEC enabled for this microphone session")
        }
    }
}
