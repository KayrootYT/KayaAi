package com.kayai.assistant.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import java.io.File
import java.io.RandomAccessFile
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * Screen-scoped live microphone capture with frame-based energy VAD.
 *
 * Captures 16 kHz mono PCM16 in 20 ms frames, keeps a short pre-roll,
 * and emits one WAV per detected utterance after trailing silence.
 * This is a lightweight baseline VAD; it is not a neural/noise-robust VAD.
 */
class KayAiLiveAudioVad(
    private val context: Context,
    private val onUtterance: (File) -> Unit,
    private val onState: (State) -> Unit = {},
    private val onError: (String) -> Unit = {},
) {
    enum class State { IDLE, LISTENING, SPEECH, PROCESSING }

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val FRAME_SAMPLES = 320 // 20 ms
        private const val PRE_ROLL_FRAMES = 10 // 200 ms
        private const val END_SILENCE_FRAMES = 25 // 500 ms
        private const val MAX_UTTERANCE_FRAMES = 1_500 // 30 seconds
        private const val MIN_SPEECH_FRAMES = 8 // 160 ms
    }

    private val running = AtomicBoolean(false)
    @Volatile private var audioRecord: AudioRecord? = null
    @Volatile private var echoCanceler: KayAiAcousticEchoCanceler? = null
    @Volatile private var worker: Thread? = null
    private val preRoll = ArrayDeque<ShortArray>()
    private val utterance = ArrayList<ShortArray>()
    private var noiseFloor = 180.0
    private var silenceFrames = 0
    private var speechFrames = 0
    private var inSpeech = false

    fun start() {
        check(!running.get()) { "Live audio capture is already running." }
        check(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            "Microphone permission is required."
        }
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        check(minBuffer > 0) { "16 kHz microphone capture is unavailable on this device." }
        val audio = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuffer * 2, FRAME_SAMPLES * 2 * 8)
        )
        check(audio.state == AudioRecord.STATE_INITIALIZED) {
            audio.release()
            "Could not initialize the microphone."
        }
        audioRecord = audio
        resetDetector()
        try {
            audio.startRecording()
            check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Microphone did not enter recording state." }
            // Attach Android AEC to this exact AudioRecord session. Device support is optional.
            echoCanceler = KayAiAcousticEchoCanceler.attach(audio.audioSessionId)
            running.set(true)
            onState(State.LISTENING)
            worker = Thread({ captureLoop(audio) }, "KayaAi-Live-VAD").apply {
                isDaemon = true
                start()
            }
        } catch (t: Throwable) {
            running.set(false)
            audioRecord = null
            echoCanceler?.close()
            echoCanceler = null
            runCatching { audio.stop() }
            audio.release()
            throw t
        }
    }

    private fun captureLoop(audio: AudioRecord) {
        val frame = ShortArray(FRAME_SAMPLES)
        var frameFill = 0
        try {
            while (running.get()) {
                // AudioRecord may return fewer samples than requested. Accumulate them
                // so VAD timing and RMS thresholds always operate on true 20 ms frames.
                val count = audio.read(frame, frameFill, frame.size - frameFill, AudioRecord.READ_BLOCKING)
                if (count < 0) {
                    if (running.get()) throw IllegalStateException("Microphone read failed: $count")
                    break
                }
                if (count == 0) continue
                frameFill += count
                if (frameFill == FRAME_SAMPLES) {
                    processFrame(frame.copyOf())
                    frameFill = 0
                }
            }
        } catch (t: Throwable) {
            if (running.get()) onError(t.message ?: "Live microphone capture failed.")
        } finally {
            running.set(false)
            runCatching { if (audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) audio.stop() }
            runCatching { audio.release() }
            echoCanceler?.close()
            echoCanceler = null
            if (audioRecord === audio) audioRecord = null
            onState(State.IDLE)
        }
    }

    @Synchronized
    private fun processFrame(frame: ShortArray) {
        val rms = sqrt(frame.sumOf { it.toDouble() * it.toDouble() } / frame.size.coerceAtLeast(1))
        val threshold = maxOf(520.0, noiseFloor * 2.7)
        val voiced = rms >= threshold

        if (!inSpeech) {
            if (!voiced) {
                noiseFloor = (noiseFloor * 0.95) + (rms * 0.05)
            }
            preRoll.addLast(frame)
            while (preRoll.size > PRE_ROLL_FRAMES) preRoll.removeFirst()
            if (voiced) {
                inSpeech = true
                speechFrames = 1
                silenceFrames = 0
                utterance.clear()
                // The current frame is already the last pre-roll frame; do not duplicate it.
                preRoll.forEach { utterance.add(it) }
                onState(State.SPEECH)
            }
            return
        }

        utterance.add(frame)
        if (voiced) {
            speechFrames++
            silenceFrames = 0
        } else {
            silenceFrames++
        }

        if (silenceFrames >= END_SILENCE_FRAMES || utterance.size >= MAX_UTTERANCE_FRAMES) {
            finishUtterance()
        }
    }

    @Synchronized
    private fun finishUtterance() {
        val frames = utterance.toList()
        val valid = speechFrames >= MIN_SPEECH_FRAMES
        utterance.clear()
        preRoll.clear()
        inSpeech = false
        silenceFrames = 0
        speechFrames = 0
        onState(State.LISTENING)
        if (!valid) return
        try {
            val file = File(context.cacheDir, "kayaai-utterance-${System.currentTimeMillis()}.wav")
            writeWav(file, frames)
            onUtterance(file)
        } catch (t: Throwable) {
            onError(t.message ?: "Could not save detected speech.")
        }
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        val audio = audioRecord
        runCatching { if (audio?.recordingState == AudioRecord.RECORDSTATE_RECORDING) audio.stop() }
        worker?.join(3_000)
        check(worker?.isAlive != true) { "Microphone capture is still stopping; try again." }
        worker = null
        audioRecord = null
        synchronized(this) {
            // Preserve the user's final phrase if they press Stop before the silence timer fires.
            if (inSpeech) finishUtterance()
            preRoll.clear()
            resetDetector()
        }
        onState(State.IDLE)
    }

    fun close() = stop()

    private fun resetDetector() {
        synchronized(this) {
            preRoll.clear()
            utterance.clear()
            noiseFloor = 180.0
            silenceFrames = 0
            speechFrames = 0
            inSpeech = false
        }
    }

    private fun writeWav(file: File, frames: List<ShortArray>) {
        val sampleCount = frames.sumOf { it.size }
        val dataBytes = sampleCount * 2
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(0)
            raf.writeBytes("RIFF")
            writeLeInt(raf, 36 + dataBytes)
            raf.writeBytes("WAVEfmt ")
            writeLeInt(raf, 16)
            writeLeShort(raf, 1)
            writeLeShort(raf, 1)
            writeLeInt(raf, SAMPLE_RATE)
            writeLeInt(raf, SAMPLE_RATE * 2)
            writeLeShort(raf, 2)
            writeLeShort(raf, 16)
            raf.writeBytes("data")
            writeLeInt(raf, dataBytes)
            frames.forEach { samples ->
                samples.forEach { sample -> writeLeShort(raf, sample.toInt()) }
            }
        }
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
