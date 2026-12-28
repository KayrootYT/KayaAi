package com.kayai.assistant.voice

import android.content.Context
import java.io.File

/**
 * Foundations for Kaya's independent live recognition and TTS pipeline.
 * The live pipeline is intentionally single-backend: Kaya's own trained CTC model.
 * Android SpeechRecognizer is never used as a hidden fallback.
 */
/**
 * User-selectable speech-to-text backend.
 *
 * Default is Google Gemini Cloud: Kaya's own offline model is still UNDER
 * TRAINING (development), so it must never be the silent default on a fresh
 * or updated install. The own/backend options stay available in Voice Studio
 * for development/testing, clearly labelled as under training.
 */
object KayaSttBackend {
    const val PREFS = "kayai_voice_studio"
    const val KEY = "stt_backend"
    const val OWN = "own"
    const val CLOUD = "cloud"
    const val KAYA_API = "kaya_api"
    /** Downloadable sherpa-onnx Whisper Tiny Int8 offline model. */
    const val WHISPER = "whisper_offline"
    private const val KEY_DEFAULT_GOOGLE_V2 = "stt_default_google_v2"

    /** Fresh installs default to cloud STT, but an explicitly selected backend is preserved. */
    fun migratedDefault(current: String?, alreadyMigrated: Boolean): String =
        if (!alreadyMigrated) CLOUD else normalizeBackend(current)

    /** Pure selection normalization: never changes OWN into cloud based on model availability. */
    fun normalizeBackend(backend: String?): String = when (backend) {
        OWN -> OWN
        KAYA_API -> KAYA_API
        CLOUD -> CLOUD
        WHISPER -> WHISPER
        else -> CLOUD
    }

    fun read(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val alreadyMigrated = prefs.getBoolean(KEY_DEFAULT_GOOGLE_V2, false)
        val resolved = migratedDefault(prefs.getString(KEY, null), alreadyMigrated)
        if (!alreadyMigrated || prefs.getString(KEY, null) != resolved) {
            prefs.edit()
                .putString(KEY, resolved)
                .putBoolean(KEY_DEFAULT_GOOGLE_V2, true)
                .apply()
        }
        return resolved
    }

    fun isCloud(context: Context): Boolean = read(context) == CLOUD

    fun isWhisper(context: Context): Boolean = read(context) == WHISPER

    fun write(context: Context, backend: String) {
        val app = context.applicationContext
        val selected = normalizeBackend(backend)
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, selected).apply()
    }
}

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
            it.isActive && it.isTrained
        }

    fun hasUsableActiveModel(context: Context): Boolean =
        runCatching { KayaModelStore(context).loadActiveTrainedModel() }.getOrNull() != null

    /**
     * Transcribes a detected VAD utterance WAV using Kaya's active trained + verified model.
     * Returns an honest error message if no verified/quality-gated model is active.
     */
    fun transcribeWithKayaModel(context: Context, wavFile: File): Result<String> = runCatching {
        if (KayaSttBackend.isWhisper(context)) {
            val manager = KayaWhisperModelManager.get(context)
            val ready = kotlinx.coroutines.runBlocking { manager.ensureLoadedForUse() }
            require(ready) { "Offline Voice Model active nahi hai. Settings > Voice Model se download karke Apply karo." }
            val pcmBytes = wavFile.readBytes()
            val samples = ShortArray((pcmBytes.size - 44).coerceAtLeast(0) / 2) { i ->
                val lo = pcmBytes[44 + i * 2].toInt() and 0xff
                val hi = pcmBytes[45 + i * 2].toInt()
                ((hi shl 8) or lo).toShort()
            }
            val detail = manager.transcribePcm(samples)
            val text = detail.text.trim()
            require(!KayaAsrGate.isUnclear(text, detail.confidence, detail.frames)) { ERROR_UNCLEAR }
            require(KayaTextSanity.isPlausible(text)) { ERROR_UNCLEAR }
            text
        } else if (KayaSttBackend.read(context) == KayaSttBackend.KAYA_API) {
            val client = com.kayai.assistant.ai.KayaVoiceApiClient(context)
            val health = kotlinx.coroutines.runBlocking { client.health() }
            require(health.optBoolean("asr_ready", false)) { "Kaya API connected hai, lekin server par ASR model load nahi hai." }
            val text = kotlinx.coroutines.runBlocking {
                client.transcribe(wavFile.readBytes(), "audio/wav", "hi-IN", "live-utterance.wav")
            }.trim()
            require(KayaTextSanity.isPlausible(text)) { ERROR_UNCLEAR }
            text
        } else if (KayaSttBackend.isCloud(context)) {
            val key = com.kayai.assistant.security.SecureSecretStore(context).get("gemini.api_key")
                ?.takeIf { it.isNotBlank() }
                ?: error("Cloud voice ke liye Gemini API key chahiye. Settings mein Gemini key daalo.")
            val text = kotlinx.coroutines.runBlocking {
                com.kayai.assistant.ai.KayaCloudStt.transcribeBytes(wavFile.readBytes(), "audio/wav", key)
            }.trim()
            require(KayaTextSanity.isPlausible(text)) { ERROR_UNCLEAR }
            text
        } else {
            val store = KayaModelStore(context)
            val features = KayaLogMelFrontend.extract(wavFile)
            require(features.isNotEmpty()) { "Audio bahut chhota tha." }
            val sherpa = store.loadActiveSherpa()
            val onnx = if (sherpa == null) store.loadActiveOnnx() else null
            val conformer = if (onnx == null && sherpa == null) store.loadActiveConformer() else null
            when {
                sherpa != null -> {
                    val pcmBytes = wavFile.readBytes()
                    val samples = ShortArray((pcmBytes.size - 44).coerceAtLeast(0) / 2) { i ->
                        val lo = pcmBytes[44 + i * 2].toInt() and 0xff
                        val hi = pcmBytes[45 + i * 2].toInt()
                        ((hi shl 8) or lo).toShort()
                    }
                    val detail = sherpa.transcribePcm(samples)
                    val text = detail.text.trim()
                    require(!KayaAsrGate.isUnclear(text, detail.confidence, detail.frames)) { ERROR_UNCLEAR }
                    require(KayaTextSanity.isPlausible(text, sherpa.lexiconWords)) { ERROR_UNCLEAR }
                    text
                }
                onnx != null -> {
                    val detail = onnx.transcribeDetailed(features)
                    val text = detail.text.trim()
                    require(!KayaAsrGate.isUnclear(text, detail.confidence, detail.frames)) { ERROR_UNCLEAR }
                    require(KayaTextSanity.isPlausible(text, onnx.lexiconWords)) { ERROR_UNCLEAR }
                    text
                }
                conformer != null -> {
                    val detail = conformer.transcribeDetailed(features)
                    val text = detail.text.trim()
                    require(!KayaAsrGate.isUnclear(text, detail.confidence, detail.frames)) { ERROR_UNCLEAR }
                    require(KayaTextSanity.isPlausible(text, conformer.lexiconWords)) { ERROR_UNCLEAR }
                    text
                }
                else -> {
                    val model = store.loadActiveTrainedModel() ?: error(ERROR_NO_MODEL)
                    transcribeWithModel(model, wavFile)
                }
            }
        }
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
