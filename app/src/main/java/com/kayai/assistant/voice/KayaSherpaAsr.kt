package com.kayai.assistant.voice

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineZipformerCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import java.io.File
import kotlin.math.abs

/**
 * Sherpa-ONNX offline ASR (k2-fsa, Apache-2.0 runtime; models carry their own licenses).
 *
 * Loads a sherpa model directory (encoder/decoder/joiner transducer, or single-file
 * Zipformer-CTC/Paraformer/Nemo/SenseVoice/Whisper ONNX + tokens.txt) and transcribes
 * 16 kHz PCM. The native sherpa-onnx-jni library comes from the sherpa-onnx-android AAR,
 * which CI downloads into app/libs at build time (not committed to git).
 *
 * This engine is for openly-licensed pretrained sherpa models (e.g. k2-fsa/icefall
 * exports on HuggingFace). It never loads proprietary hosted models by itself.
 */
class KayaSherpaAsr private constructor(
    private val recognizer: OfflineRecognizer,
) : AutoCloseable {
    var lexiconWords: Set<String> = emptySet()

    data class Detail(val text: String, val confidence: Float, val frames: Int)

    fun transcribePcm(pcm: ShortArray): Detail {
        // Match the upstream Shruti sample's digital-silence gate (abs(sample) < 1e-4
        // after PCM16 normalization) so silence never reaches Moonshine decoding.
        if (pcm.isEmpty() || pcm.all { abs(it.toInt()) < 4 }) return Detail("", 0f, 0)
        val samples = FloatArray(pcm.size) { pcm[it] / 32768f }
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples, 16_000)
            recognizer.decode(stream)
            val result = recognizer.getResult(stream)
            val text = result.text.trim()
            return Detail(
                text = text,
                confidence = if (KayaTextSanity.isPlausible(text)) 0.9f else 0.1f,
                frames = pcm.size / 160,
            )
        } finally {
            runCatching { stream.release() }
        }
    }

    override fun close() {
        runCatching { recognizer.release() }
    }

    companion object {
        /** Builds recognizer config candidates from a model directory layout. */
        fun candidateConfigs(modelDir: File): List<OfflineModelConfig> {
            val files = modelDir.listFiles()?.filter { it.isFile } ?: emptyList()
            fun pathOf(predicate: (String) -> Boolean): String? =
                files.firstOrNull { predicate(it.name.lowercase()) }?.absolutePath
            val tokens = File(modelDir, "tokens.txt").absolutePath
            val encoder = pathOf { it.contains("encoder") && it.endsWith(".onnx") }
            val decoder = pathOf { it.contains("decoder") && it.endsWith(".onnx") }
            val joiner = pathOf { it.contains("joiner") && it.endsWith(".onnx") }
            val single = files.firstOrNull {
                val n = it.name.lowercase()
                n.endsWith(".onnx") &&
                    !n.contains("encoder") && !n.contains("decoder") && !n.contains("joiner") &&
                    n !in setOf("preprocess.onnx", "encode.onnx", "uncached_decode.onnx", "cached_decode.onnx")
            }
            val configs = mutableListOf<OfflineModelConfig>()
            fun base() = OfflineModelConfig().apply {
                this.tokens = tokens
                numThreads = 2
                provider = "cpu"
            }
            val moonshinePreprocessor = File(modelDir, "preprocess.onnx")
            val moonshineEncoder = File(modelDir, "encode.onnx")
            val moonshineUncachedDecoder = File(modelDir, "uncached_decode.onnx")
            val moonshineCachedDecoder = File(modelDir, "cached_decode.onnx")
            val isMoonshinePack = moonshinePreprocessor.isFile &&
                moonshineEncoder.isFile &&
                moonshineUncachedDecoder.isFile &&
                moonshineCachedDecoder.isFile &&
                File(modelDir, "tokens.txt").isFile
            if (isMoonshinePack) {
                configs += base().apply {
                    moonshine = OfflineMoonshineModelConfig(
                        preprocessor = moonshinePreprocessor.absolutePath,
                        encoder = moonshineEncoder.absolutePath,
                        uncachedDecoder = moonshineUncachedDecoder.absolutePath,
                        cachedDecoder = moonshineCachedDecoder.absolutePath,
                    )
                }
            }
            if (!isMoonshinePack && encoder != null && decoder != null) {
                // HuggingFace sherpa Whisper exports are an encoder+decoder pair
                // with NO joiner file; transducer (zipformer) models have all three.
                val whisperPair = joiner == null || encoder.contains("whisper", ignoreCase = true)
                if (whisperPair) {
                    configs += base().apply {
                        whisper = OfflineWhisperModelConfig(encoder = encoder, decoder = decoder)
                    }
                }
                if (joiner != null) {
                    configs += base().apply {
                        transducer = OfflineTransducerModelConfig(encoder = encoder, decoder = decoder, joiner = joiner)
                        modelType = "transducer"
                    }
                }
            }
            if (!isMoonshinePack && single != null) {
                val name = single.name.lowercase()
                when {
                    "paraformer" in name -> configs += base().apply {
                        paraformer = OfflineParaformerModelConfig(model = single.absolutePath)
                        modelType = "paraformer"
                    }
                    "sensevoice" in name || "sense-voice" in name -> configs += base().apply {
                        senseVoice = OfflineSenseVoiceModelConfig(model = single.absolutePath)
                    }
                    "nemo" in name || "citrinet" in name || "parakeet" in name -> configs += base().apply {
                        nemo = OfflineNemoEncDecCtcModelConfig(model = single.absolutePath)
                    }
                    else -> {
                        configs += base().apply {
                            zipformerCtc = OfflineZipformerCtcModelConfig(model = single.absolutePath)
                        }
                        configs += base().apply {
                            paraformer = OfflineParaformerModelConfig(model = single.absolutePath)
                            modelType = "paraformer"
                        }
                    }
                }
            }
            return configs
        }

        fun load(modelDir: File): KayaSherpaAsr {
            require(File(modelDir, "tokens.txt").isFile) { "Sherpa model folder me tokens.txt nahi mila." }
            val configs = candidateConfigs(modelDir)
            require(configs.isNotEmpty()) { "Sherpa model files nahi mile (encoder/decoder/joiner.onnx ya model.onnx + tokens.txt chahiye)." }
            var lastError: Throwable? = null
            for (modelConfig in configs) {
                try {
                    val recognizer = OfflineRecognizer(
                        null,
                        OfflineRecognizerConfig(
                            featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 80),
                            modelConfig = modelConfig,
                            decodingMethod = "greedy_search",
                        ),
                    )
                    return KayaSherpaAsr(recognizer)
                } catch (failure: Throwable) {
                    lastError = failure
                }
            }
            throw IllegalStateException(
                "Sherpa model load nahi hua ($lastError). Model files sahi format me hain ya nahi check karo."
            )
        }
    }
}
