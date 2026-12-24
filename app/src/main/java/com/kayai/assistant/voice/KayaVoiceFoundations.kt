package com.kayai.assistant.voice

import android.content.Context
import java.io.File

/**
 * Foundations for Kaya's independent live recognition and TTS pipeline.
 * The live pipeline is intentionally single-backend: Kaya's own trained CTC model.
 * Android SpeechRecognizer is never used as a hidden fallback.
 */
object KayaLiveRecognitionRouter {
    // Live pipeline is single-backend: Kaya's own trained CTC model. Clear any legacy
    // Android-system preference from old installs so it can never be used as a fallback.
    init {
        // no-op; kept for binary compatibility with older preference keys
    }

    fun clearLegacyBackendPreference(context: Context) {
        context.applicationContext.getSharedPreferences("kayai_voice_studio", Context.MODE_PRIVATE)
            .edit().remove("live_speech_backend").apply()
    }

    fun activeModelInfo(context: Context): KayaModelStore.ModelInfo? =
        KayaModelStore(context).listModels().firstOrNull {
            it.isActive && it.isTrained && it.isComplete
        }

    fun hasUsableActiveModel(context: Context): Boolean {
        val store = KayaModelStore(context)
        val info = activeModelInfo(context) ?: return false
        return store.verifyIntegrity(info.id)
    }

    /**
     * Transcribes a detected VAD utterance WAV using Kaya's active trained + verified model.
     * Returns an honest error message if no verified/quality-gated model is active.
     */
    fun transcribeWithKayaModel(context: Context, wavFile: File): Result<String> = runCatching {
        val model = KayaModelStore(context).loadActiveTrainedModel()
            ?: error(ERROR_NO_MODEL)
        transcribeWithModel(model, wavFile)
    }

    fun transcribeWithModel(model: KayaAcousticModel, wavFile: File): String {
        val features = KayaLogMelFrontend.extract(wavFile)
        require(features.isNotEmpty()) { "Audio bahut chhota tha." }
        val detail = model.transcribeDetailed(features)
        val text = detail.text.trim()
        require(!KayaAsrGate.isUnclear(text, detail.confidence, detail.frames)) { ERROR_UNCLEAR }
        require(KayaTextSanity.isPlausible(text, model.lexiconWords)) { ERROR_UNCLEAR }
        return text
    }

    /**
     * Streaming-friendly entry point: transcribes an in-memory 16 kHz mono PCM16 utterance
     * with an already verified model, avoiding repeated model I/O per turn.
     */
    fun transcribePcm16(model: KayaAcousticModel, samples: ShortArray): KayaAcousticModel.Detail {
        val features = KayaLogMelFrontend.extractFromPcm16(samples)
        if (features.isEmpty()) return KayaAcousticModel.Detail("", 0f, 0)
        return model.transcribeDetailed(features)
    }

    const val ERROR_UNCLEAR =
        "Model ko awaaz clear nahi mili (abhi sahi se train nahi hai). Training Center mein saaf samples se dobara train karo, phir My Models mein Activate karo."

    const val ERROR_NO_MODEL =
        "Koi trained aur verified Kaya model active nahi hai. Pehle Training Center mein model train karke My Models mein activate karo."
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
