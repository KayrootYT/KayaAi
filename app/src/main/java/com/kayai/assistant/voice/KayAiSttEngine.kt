package com.kayai.assistant.voice

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import java.io.File

/**
 * On-device, offline inference using sherpa-onnx. Audio never leaves the device.
 * Input accepts mono 16 kHz PCM16 WAV, including files with extra RIFF chunks.
 */
class KayAiSttEngine(
    private val modelManager: KayAiSttModelManager,
    private val model: KayAiSttModel,
) {
    fun transcribeWav(wavFile: File): String {
        check(modelManager.isInstalled(model)) { "Download the selected STT model first." }
        val samples = KayAiPcmWavReader.read(wavFile)
        require(samples.size >= 1_600) { "Speak for at least 100 ms before transcribing." }
        val dir = modelManager.modelDirectory(model)
        val config = when (model.family) {
            KayAiSttModel.Family.NEMO_CTC -> {
                val modelFile = File(dir, "model.int8.onnx")
                val tokens = File(dir, "tokens.txt")
                OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = SttSampleRecorder.SAMPLE_RATE, featureDim = 80),
                    modelConfig = OfflineModelConfig(
                        nemo = OfflineNemoEncDecCtcModelConfig(model = modelFile.absolutePath),
                        tokens = tokens.absolutePath,
                        numThreads = 2,
                        provider = "cpu",
                    ),
                )
            }
            KayAiSttModel.Family.WHISPER -> {
                val encoder = File(dir, "encoder.int8.onnx")
                val decoder = File(dir, "decoder.int8.onnx")
                val tokens = File(dir, "tokens.txt")
                OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = SttSampleRecorder.SAMPLE_RATE, featureDim = 80),
                    modelConfig = OfflineModelConfig(
                        whisper = OfflineWhisperModelConfig(
                            encoder = encoder.absolutePath,
                            decoder = decoder.absolutePath,
                            language = "hi",
                            task = "transcribe",
                        ),
                        tokens = tokens.absolutePath,
                        numThreads = 2,
                        provider = "cpu",
                        modelType = "whisper",
                    ),
                )
            }
        }
        synchronized(Cache) {
            val recognizer = Cache.loaded?.takeIf { it.first == model }?.second ?: run {
                Cache.loaded?.second?.release()
                Cache.loaded = null
                OfflineRecognizer(config = config).also { Cache.loaded = model to it }
            }
            val stream = recognizer.createStream()
            try {
                stream.acceptWaveform(samples, SttSampleRecorder.SAMPLE_RATE)
                recognizer.decode(stream)
                return recognizer.getResult(stream).text.trim()
            } finally {
                stream.release()
            }
        }
    }

    private object Cache { var loaded: Pair<KayAiSttModel, OfflineRecognizer>? = null }
}

/**
 * RIFF/WAVE reader that walks chunk headers instead of assuming a fixed 44-byte
 * header. This handles optional LIST/JUNK chunks and odd-sized chunks with padding.
 */
internal object KayAiPcmWavReader {
    private const val MAX_WAV_BYTES = 28_800_000L // 15 minutes at 16 kHz mono PCM16

    fun read(file: File): FloatArray {
        require(file.isFile && file.length() >= 12L) { "Recorded WAV file is missing or invalid." }
        require(file.length() <= MAX_WAV_BYTES + 65_536L) {
            "Recording is too long for this on-device transcription pass."
        }

        java.io.RandomAccessFile(file, "r").use { raf ->
            fun readAscii(count: Int): String {
                val bytes = ByteArray(count)
                raf.readFully(bytes)
                return String(bytes, Charsets.US_ASCII)
            }
            fun readU16(): Int {
                val low = raf.read()
                val high = raf.read()
                require(low >= 0 && high >= 0) { "WAV header is truncated." }
                return low or (high shl 8)
            }
            fun readU32(): Long {
                val low = readU16().toLong()
                val high = readU16().toLong()
                return low or (high shl 16)
            }

            require(readAscii(4) == "RIFF") { "Unsupported WAV container; expected RIFF." }
            val riffSize = readU32()
            require(readAscii(4) == "WAVE") { "Unsupported audio container; expected WAVE." }
            val riffEnd = 8L + riffSize
            require(riffEnd >= 12L && riffEnd <= raf.length()) {
                "WAV container size is invalid or the file is truncated."
            }

            var formatFound = false
            var audioFormat = -1
            var channels = -1
            var sampleRate = -1L
            var bitsPerSample = -1
            var dataOffset = -1L
            var dataSize = -1L

            while (raf.filePointer + 8L <= riffEnd) {
                val chunkId = readAscii(4)
                val chunkSize = readU32()
                val chunkStart = raf.filePointer
                val chunkEnd = chunkStart + chunkSize
                require(chunkEnd <= riffEnd && chunkEnd <= raf.length()) { "WAV chunk is truncated." }

                when (chunkId) {
                    "fmt " -> {
                        require(chunkSize >= 16L) { "WAV format chunk is too short." }
                        audioFormat = readU16()
                        channels = readU16()
                        sampleRate = readU32()
                        readU32() // byte rate
                        readU16() // block alignment
                        bitsPerSample = readU16()
                        formatFound = true
                    }
                    "data" -> {
                        dataOffset = chunkStart
                        dataSize = chunkSize
                    }
                }

                // RIFF chunks are word-aligned; odd chunk sizes include one pad byte.
                raf.seek(chunkEnd + (chunkSize and 1L))
                if (formatFound && dataOffset >= 0L) break
            }

            require(formatFound && dataOffset >= 0L && dataSize > 0L) {
                "WAV must contain both format and audio data chunks."
            }
            require(audioFormat == 1 && channels == 1 && sampleRate == 16_000L && bitsPerSample == 16) {
                "STT requires 16 kHz mono PCM16 WAV audio."
            }
            require(dataSize <= MAX_WAV_BYTES && dataSize % 2L == 0L) {
                "WAV PCM16 payload is invalid or too large."
            }

            raf.seek(dataOffset)
            val bytes = ByteArray(dataSize.toInt())
            raf.readFully(bytes)
            return FloatArray(bytes.size / 2) { index ->
                val sample = (bytes[index * 2].toInt() and 0xff) or (bytes[index * 2 + 1].toInt() shl 8)
                sample.toShort() / 32768.0f
            }
        }
    }
}
