package com.kayai.assistant.voice

import android.content.Context
import java.io.File

/**
 * Foundations for Kaya's independent live recognition, offline TTS, and wake-word pipeline.
 * Clearly separates Kaya's own trained model from Android's system SpeechRecognizer.
 */
enum class LiveSpeechBackend(val title: String, val isKayaOwned: Boolean) {
    KAYA_MODEL("Kaya Own CTC Model (On-Device)", true),
    ANDROID_SYSTEM("Android System Speech (Platform)", false)
}

object KayaLiveRecognitionRouter {
    private const val PREFS = "kayai_voice_studio"
    private const val KEY_BACKEND = "live_speech_backend"

    fun selectedBackend(context: Context): LiveSpeechBackend {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_BACKEND, LiveSpeechBackend.ANDROID_SYSTEM.name)
        return runCatching { LiveSpeechBackend.valueOf(raw!!) }.getOrDefault(LiveSpeechBackend.ANDROID_SYSTEM)
    }

    fun setSelectedBackend(context: Context, backend: LiveSpeechBackend) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_BACKEND, backend.name).apply()
    }

    /**
     * Transcribes a detected VAD utterance WAV using Kaya's active trained model.
     * Returns an honest error message if no verified trained model is active.
     */
    fun transcribeWithKayaModel(context: Context, wavFile: File): Result<String> = runCatching {
        val store = KayaModelStore(context)
        val model = store.loadActiveTrainedModel()
            ?: error("Koi trained Kaya model active nahi hai. Pehle Training Center mein model train karke My Models mein activate karo.")
        val features = KayaLogMelFrontend.extract(wavFile)
        require(features.isNotEmpty()) { "Audio bahut chhota tha." }
        model.transcribe(features)
    }
}

/** Foundation wrapper for Kaya's own rule-based offline formant TTS (no external weights). */
object KayaOwnTtsFoundation {
    fun synthesizePcm16(text: String, pitch: Float = 168f, speed: Float = 1.0f): ShortArray {
        val synth = com.kayai.assistant.FormantSynth().apply {
            this.pitch = pitch
            this.speed = speed
        }
        return synth.synth(text)
    }
}
