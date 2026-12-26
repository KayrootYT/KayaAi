package com.kayai.assistant.voice

import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import java.io.Closeable

/**
 * Attaches Android's device-provided microphone effects to one AudioRecord session.
 * These effects are optional and vendor-dependent; callers must still run software VAD.
 */
class KayaMicrophoneEffects private constructor(
    private var noiseSuppressor: NoiseSuppressor?,
    private var automaticGainControl: AutomaticGainControl?,
    val noiseSuppressionEnabled: Boolean,
    val automaticGainControlEnabled: Boolean
) : Closeable {
    val summary: String
        get() = buildList {
            add(if (noiseSuppressionEnabled) "NS on" else "NS unavailable")
            add(if (automaticGainControlEnabled) "AGC on" else "AGC unavailable")
        }.joinToString(" · ")

    override fun close() {
        val ns = noiseSuppressor
        noiseSuppressor = null
        runCatching { ns?.setEnabled(false) }
        runCatching { ns?.release() }

        val agc = automaticGainControl
        automaticGainControl = null
        runCatching { agc?.setEnabled(false) }
        runCatching { agc?.release() }
    }

    companion object {
        fun attach(audioSessionId: Int): KayaMicrophoneEffects {
            var ns: NoiseSuppressor? = null
            var agc: AutomaticGainControl? = null
            var nsEnabled = false
            var agcEnabled = false

            if (runCatching { NoiseSuppressor.isAvailable() }.getOrDefault(false)) {
                ns = runCatching { NoiseSuppressor.create(audioSessionId) }.getOrNull()
                nsEnabled = runCatching { ns?.setEnabled(true) == 0 && ns.enabled }.getOrDefault(false)
                if (!nsEnabled) {
                    runCatching { ns?.release() }
                    ns = null
                }
            }
            if (runCatching { AutomaticGainControl.isAvailable() }.getOrDefault(false)) {
                agc = runCatching { AutomaticGainControl.create(audioSessionId) }.getOrNull()
                agcEnabled = runCatching { agc?.setEnabled(true) == 0 && agc.enabled }.getOrDefault(false)
                if (!agcEnabled) {
                    runCatching { agc?.release() }
                    agc = null
                }
            }
            return KayaMicrophoneEffects(ns, agc, nsEnabled, agcEnabled)
        }
    }
}
