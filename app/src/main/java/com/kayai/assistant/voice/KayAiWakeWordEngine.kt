package com.kayai.assistant.voice

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import java.io.File

/**
 * Streaming Sherpa-ONNX keyword spotter for the English GigaSpeech KWS model.
 *
 * The keywords file MUST contain model-tokenized BPE pieces, not ordinary text.
 * Generate and validate that file with sherpa-onnx-cli text2token before wiring
 * this engine into the always-on service. This guard prevents silently treating
 * "HEY KAYA" as a valid token sequence.
 *
 * Audio input is 16 kHz mono PCM converted to FloatArray in [-1, 1].
 * Call process() from a single audio worker thread.
 */
class KayAiWakeWordEngine(
    modelDirectory: File,
    keywordsFile: File,
    numThreads: Int = 1,
) : AutoCloseable {
    private val spotter: KeywordSpotter
    private val stream: OnlineStream
    private var closed = false

    init {
        require(modelDirectory.isDirectory) {
            "Wake-word model directory is missing."
        }
        require(keywordsFile.isFile && keywordsFile.length() > 0L) {
            "A validated, BPE-tokenized wake-word keywords file is required."
        }

        val encoder = File(modelDirectory, "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx")
        val decoder = File(modelDirectory, "decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx")
        val joiner = File(modelDirectory, "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx")
        val tokens = File(modelDirectory, "tokens.txt")
        listOf(encoder, decoder, joiner, tokens).forEach { file ->
            require(file.isFile && file.length() > 0L) {
                "Wake-word model file is missing: ${file.name}"
            }
        }

        spotter = KeywordSpotter(
            config = KeywordSpotterConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = encoder.absolutePath,
                        decoder = decoder.absolutePath,
                        joiner = joiner.absolutePath,
                    ),
                    tokens = tokens.absolutePath,
                    numThreads = numThreads.coerceAtLeast(1),
                    modelType = "zipformer2",
                ),
                maxActivePaths = 4,
                keywordsFile = keywordsFile.absolutePath,
                keywordsScore = 1.5f,
                keywordsThreshold = 0.35f,
                numTrailingBlanks = 2,
            )
        )
        stream = spotter.createStream()
    }

    /**
     * Feed one or more 16 kHz mono audio samples and return a detected keyword,
     * or null when no complete keyword has been recognized yet.
     */
    fun process(samples: FloatArray): String? {
        check(!closed) { "Wake-word engine is closed." }
        if (samples.isEmpty()) return null

        stream.acceptWaveform(samples, sampleRate = SAMPLE_RATE)
        var detected: String? = null
        while (spotter.isReady(stream)) {
            spotter.decode(stream)
            val keyword = spotter.getResult(stream).keyword
            if (keyword.isNotBlank()) {
                detected = keyword
                // Sherpa requires resetting the stream immediately after a hit.
                spotter.reset(stream)
                break
            }
        }
        return detected
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { stream.release() }
        runCatching { spotter.release() }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
    }
}
