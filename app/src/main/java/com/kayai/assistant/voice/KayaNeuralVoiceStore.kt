package com.kayai.assistant.voice

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android persistence + dataset training for Kaya's neural-prosody voice.
 *
 * Training reads the user's labeled dataset (same store as STT), decodes each
 * audio/video sample to 16 kHz PCM, tracks pitch, and trains:
 *  - a speaker profile (median/range F0, tract scale, speaking rate), and
 *  - a small prosody MLP (text features -> pitch/duration offsets).
 * Saved under filesDir/kaya_neural_voice/. No network, no system TTS.
 *
 * This is a speaker-adapted prosody model on top of the formant vocoder — it will
 * sound closer to the trained speaker's pitch/rate, but it is NOT a cloned human
 * voice and needs several clean samples to be useful.
 */
class KayaNeuralVoiceStore(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.filesDir, "kaya_neural_voice").apply { mkdirs() }
    private val profileFile = File(root, "voice_profile.json")
    private val mlpFile = File(root, "prosody_mlp.txt")

    data class LoadedVoice(val profile: KayaSpeakerVoiceProfile, val mlp: KayaProsodyMlp?)

    fun hasTrainedVoice(): Boolean = profileFile.isFile && mlpFile.isFile && load() != null

    fun load(): LoadedVoice? {
        if (!profileFile.isFile) return null
        val profile = runCatching {
            val j = JSONObject(profileFile.readText(Charsets.UTF_8))
            KayaSpeakerVoiceProfile(
                medianF0Hz = j.optDouble("medianF0Hz", Double.NaN).toFloat(),
                f0LowHz = j.optDouble("f0LowHz", Double.NaN).toFloat(),
                f0HighHz = j.optDouble("f0HighHz", Double.NaN).toFloat(),
                tractScale = j.optDouble("tractScale", 1.0).toFloat(),
                msPerChar = j.optDouble("msPerChar", 42.0).toFloat(),
                voicedFrameFraction = j.optDouble("voicedFrameFraction", 0.0).toFloat(),
                trainingSamples = j.optInt("trainingSamples", 0),
                trainedAtMs = j.optLong("trainedAtMs", 0L),
            )
        }.getOrNull() ?: return null
        if (!profile.isSane()) return null
        val mlp = if (mlpFile.isFile) {
            runCatching { KayaProsodyMlp.decode(mlpFile.readText(Charsets.UTF_8).trim()) }.getOrNull()
        } else null
        return LoadedVoice(profile, mlp)
    }

    fun describe(): String {
        val loaded = load() ?: return "Neural voice trained nahi hai — default profile use ho rahi hai."
        val p = loaded.profile
        val mlpNote = if (loaded.mlp != null) "prosody MLP trained (${loaded.mlp.trainingSteps} steps)" else "prosody MLP nahi mila"
        return "Trained voice: median pitch ${p.medianF0Hz.toInt()} Hz (range ${p.f0LowHz.toInt()}–${p.f0HighHz.toInt()} Hz), " +
            "rate ${p.msPerChar.toInt()} ms/char, ${p.trainingSamples} samples, $mlpNote."
    }

    fun save(result: KayaNeuralVoiceTrainResult) {
        val p = result.profile
        val json = JSONObject()
            .put("medianF0Hz", p.medianF0Hz.toDouble())
            .put("f0LowHz", p.f0LowHz.toDouble())
            .put("f0HighHz", p.f0HighHz.toDouble())
            .put("tractScale", p.tractScale.toDouble())
            .put("msPerChar", p.msPerChar.toDouble())
            .put("voicedFrameFraction", p.voicedFrameFraction.toDouble())
            .put("trainingSamples", p.trainingSamples)
            .put("trainedAtMs", p.trainedAtMs)
            .put("samplesUsed", result.samplesUsed)
            .put("samplesRejected", result.samplesRejected)
            .put("voicedFrames", result.voicedFrames)
            .put("initialLoss", if (result.initialLoss.isFinite()) result.initialLoss.toDouble() else JSONObject.NULL)
            .put("finalLoss", if (result.finalLoss.isFinite()) result.finalLoss.toDouble() else JSONObject.NULL)
        val tmp = File(root, "voice_profile.json.tmp")
        tmp.writeText(json.toString(2), Charsets.UTF_8)
        if (profileFile.exists()) profileFile.delete()
        check(tmp.renameTo(profileFile)) { "Neural voice profile save nahi hua." }
        val mlpTmp = File(root, "prosody_mlp.txt.tmp")
        mlpTmp.writeText(result.mlp.encode(), Charsets.UTF_8)
        if (mlpFile.exists()) mlpFile.delete()
        check(mlpTmp.renameTo(mlpFile)) { "Prosody model save nahi hua." }
    }

    fun deleteTrainedVoice() {
        profileFile.delete()
        mlpFile.delete()
    }

    /**
     * Trains from the labeled dataset. Blocking — call on Dispatchers.IO.
     * [onProgress] receives (status, fraction 0..1).
     */
    fun trainFromDataset(
        store: LocalVoiceLearningStore,
        cancelled: AtomicBoolean,
        onProgress: (status: String, fraction: Float) -> Unit,
    ): KayaNeuralVoiceTrainResult {
        val samples = store.listSamples()
        val pcmSamples = mutableListOf<KayaPcmSample>()
        val tempWav = File(app.cacheDir, "kaya-neural-train.wav")
        try {
            samples.forEachIndexed { index, sample ->
                if (cancelled.get()) error("Neural voice training cancelled by user.")
                onProgress(
                    "Samples decode ho rahe hain ${index + 1}/${samples.size}…",
                    if (samples.isEmpty()) 0f else index.toFloat() / samples.size * 0.3f,
                )
                val transcript = KayaDatasetPolicy.sanitizeTranscript(sample.transcript)
                if (KayaDatasetPolicy.validateTranscript(transcript) != null) return@forEachIndexed
                val source = store.sampleFile(sample.name) ?: return@forEachIndexed
                if (!KayaMediaAudioDecoder.decodeFileToWav(source, tempWav)) return@forEachIndexed
                val fullPcm = runCatching { KayaLogMelFrontend.readPcm16(tempWav) }.getOrNull() ?: return@forEachIndexed
                // Pitch/profile training needs only ~20s per sample; slicing long recordings
                // keeps autocorrelation pitch tracking fast instead of hanging on 3 minutes.
                val pcm = if (fullPcm.size > 320_000) fullPcm.copyOf(320_000) else fullPcm
                pcmSamples += KayaPcmSample(pcm, transcript, sample.language)
            }
        } finally {
            tempWav.delete()
        }
        if (cancelled.get()) error("Neural voice training cancelled by user.")
        // Wrap core trainer progress (0.3..1.0 range) and cancellation between epochs is
        // handled by the small epoch count; check cancel again afterwards before saving.
        val result = KayaNeuralVoiceTrainerCore.train(pcmSamples) { status, fraction ->
            if (cancelled.get()) error("Neural voice training cancelled by user.")
            onProgress(status, 0.3f + 0.7f * fraction)
        }
        if (cancelled.get()) error("Neural voice training cancelled by user.")
        require(result.isTrained) { "Neural voice training complete nahi hua (koi valid step nahi mila)." }
        save(result)
        return result
    }

    companion object {
        /** Process-wide cached load so speak() never does file I/O per sentence. */
        @Volatile private var cached: LoadedVoice? = null
        @Volatile private var cachedAtMs: Long = 0L

        fun loadCached(context: Context): LoadedVoice? {
            val now = System.currentTimeMillis()
            cached?.let { if (now - cachedAtMs < 30_000L) return it }
            val loaded = KayaNeuralVoiceStore(context).load()
            cached = loaded
            cachedAtMs = now
            return loaded
        }

        fun invalidateCache() {
            cached = null
            cachedAtMs = 0L
        }
    }
}
