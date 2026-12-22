package com.kayai.assistant.voice

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import java.io.File
import java.io.RandomAccessFile

/**
 * On-device, offline inference using sherpa-onnx. Audio never leaves the device.
 * Input currently accepts the PCM16 WAV format produced by SttSampleRecorder.
 */
class KayAiSttEngine(
    private val modelManager: KayAiSttModelManager,
    private val model: KayAiSttModel,
) {
    fun transcribeWav(wavFile: File): String {
        check(modelManager.isInstalled(model)) { "Download the selected STT model first." }
        val samples = readPcm16MonoWav(wavFile)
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
        val recognizer = OfflineRecognizer(config = config)
        try {
            val stream = recognizer.createStream()
            try {
                stream.acceptWaveform(samples, SttSampleRecorder.SAMPLE_RATE)
                recognizer.decode(stream)
                return recognizer.getResult(stream).text.trim()
            } finally {
                stream.release()
            }
        } finally {
            recognizer.release()
        }
    }

    private fun readPcm16MonoWav(file: File): FloatArray {
        require(file.isFile && file.length() >= 44L) { "Recorded WAV file is missing or invalid." }
        require(file.length() <= MAX_WAV_BYTES) { "Recording is too long for this on-device transcription pass." }
        RandomAccessFile(file, "r").use { raf ->
            val header = ByteArray(44)
            raf.readFully(header)
            fun u16(offset: Int) = (header[offset].toInt() and 0xff) or ((header[offset + 1].toInt() and 0xff) shl 8)
            fun u32(offset: Int) = u16(offset).toLong() or (u16(offset + 2).toLong() shl 16)
            require(String(header, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(header, 8, 4, Charsets.US_ASCII) == "WAVE" &&
                String(header, 12, 4, Charsets.US_ASCII) == "fmt " &&
                String(header, 36, 4, Charsets.US_ASCII) == "data"
            ) { "Unsupported WAV header. Record audio inside KayAI Voice Studio." }
            require(u16(20) == 1 && u16(22) == 1 && u32(24) == 16_000L && u16(34) == 16) {
                "STT requires 16 kHz mono PCM16 WAV audio."
            }
            val dataBytes = u32(40).toInt()
            require(dataBytes > 0 && dataBytes <= file.length() - 44L) { "WAV audio payload is invalid." }
            require(dataBytes % 2 == 0) { "WAV PCM16 payload is not aligned." }
            val bytes = ByteArray(dataBytes)
            raf.seek(44)
            raf.readFully(bytes)
            return FloatArray(dataBytes / 2) { index ->
                val sample = (bytes[index * 2].toInt() and 0xff) or (bytes[index * 2 + 1].toInt() shl 8)
                sample.toShort() / 32768.0f
            }
        }
    }

    companion object {
        private const val MAX_WAV_BYTES = 28_800_000L // 15 minutes at 16 kHz mono PCM16
    }
}
