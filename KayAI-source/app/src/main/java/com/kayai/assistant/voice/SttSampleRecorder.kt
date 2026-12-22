package com.kayai.assistant.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Captures mono 16 kHz PCM16 audio into a standard WAV file for labeled STT data.
 * Android's session-bound acoustic echo canceller is attached when the device exposes it.
 * No speech recognition, network upload, or model training occurs here.
 */
class SttSampleRecorder(private val context: Context) {
    companion object {
        const val SAMPLE_RATE = 16_000
        private const val MAX_PCM_BYTES = 250L * 1024L * 1024L - 44L
    }

    private val running = AtomicBoolean(false)
    @Volatile private var failure: Throwable? = null
    @Volatile var echoCancellationStatus: String = "AEC not initialized"
        private set
    private var recorder: AudioRecord? = null
    private var echoCanceler: KayAiAcousticEchoCanceler? = null
    private var writer: Thread? = null
    private var captureFile: File? = null

    @Synchronized
    fun start() {
        check(!running.get()) { "A recording is already active." }
        check(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            "Microphone permission is required."
        }
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        check(minBuffer > 0) { "This device cannot initialize 16 kHz audio capture." }
        // VOICE_COMMUNICATION exposes the session to Android's communication audio effects.
        val audio = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuffer * 2, 4096)
        )
        check(audio.state == AudioRecord.STATE_INITIALIZED) {
            audio.release()
            "Microphone recorder could not be initialized."
        }
        val file = File(context.cacheDir, "kayai-stt-${System.currentTimeMillis()}.wav")
        RandomAccessFile(file, "rw").use { raf -> raf.setLength(0); raf.write(ByteArray(44)) }
        failure = null
        captureFile = file
        recorder = audio
        echoCanceler = KayAiAcousticEchoCanceler.attach(audio.audioSessionId).also {
            echoCancellationStatus = it.status
        }
        running.set(true)
        try {
            audio.startRecording()
        } catch (t: Throwable) {
            running.set(false)
            recorder = null
            echoCanceler?.close()
            echoCanceler = null
            audio.release()
            file.delete()
            throw t
        }
        writer = Thread({
            var written = 0L
            try {
                FileOutputStream(file, true).use { output ->
                    val buffer = ByteArray(4096)
                    while (running.get()) {
                        val count = audio.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                        if (count > 0) {
                            written += count
                            check(written <= MAX_PCM_BYTES) { "Recording reached the 250 MB sample limit." }
                            output.write(buffer, 0, count)
                        } else if (count < 0 && running.get()) {
                            error("Audio capture failed with code $count.")
                        }
                    }
                    output.flush()
                }
            } catch (t: Throwable) {
                failure = t
                running.set(false)
            }
        }, "KayAI-STT-Recorder").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop(): File {
        check(captureFile != null) { "No STT recording is active." }
        running.set(false)
        val audio = recorder
        recorder = null
        runCatching { if (audio?.recordingState == AudioRecord.RECORDSTATE_RECORDING) audio.stop() }
        echoCanceler?.close()
        echoCanceler = null
        runCatching { audio?.release() }
        writer?.join(5_000)
        check(writer?.isAlive != true) { "Audio writer did not stop safely; retry after closing Voice Studio." }
        writer = null
        failure?.let { captureFile?.delete(); captureFile = null; throw IllegalStateException(it.message ?: "Audio capture failed.", it) }
        val file = captureFile ?: error("Recording file is unavailable.")
        val dataBytes = file.length() - 44L
        check(dataBytes >= 320L) { file.delete(); captureFile = null; "Recording was too short or empty." }
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.writeBytes("RIFF")
            writeLeInt(raf, (file.length() - 8L).toInt())
            raf.writeBytes("WAVE")
            raf.writeBytes("fmt ")
            writeLeInt(raf, 16)
            writeLeShort(raf, 1)
            writeLeShort(raf, 1)
            writeLeInt(raf, SAMPLE_RATE)
            writeLeInt(raf, SAMPLE_RATE * 2)
            writeLeShort(raf, 2)
            writeLeShort(raf, 16)
            raf.writeBytes("data")
            writeLeInt(raf, dataBytes.toInt())
        }
        captureFile = null
        return file
    }

    @Synchronized
    fun cancel() {
        running.set(false)
        val audio = recorder
        recorder = null
        runCatching { if (audio?.recordingState == AudioRecord.RECORDSTATE_RECORDING) audio.stop() }
        echoCanceler?.close()
        echoCanceler = null
        runCatching { audio?.release() }
        runCatching { writer?.join(2_000) }
        writer = null
        captureFile?.delete()
        captureFile = null
    }

    private fun writeLeInt(raf: RandomAccessFile, value: Int) {
        raf.write(value and 0xff)
        raf.write((value ushr 8) and 0xff)
        raf.write((value ushr 16) and 0xff)
        raf.write((value ushr 24) and 0xff)
    }

    private fun writeLeShort(raf: RandomAccessFile, value: Int) {
        raf.write(value and 0xff)
        raf.write((value ushr 8) and 0xff)
    }
}
