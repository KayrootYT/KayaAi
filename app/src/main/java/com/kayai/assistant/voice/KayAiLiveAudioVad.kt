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
 * Captures 16 kHz mono PCM16 in 20 ms frames, keeps a short pre-roll, and emits one
 * utterance (WAV file or in-memory PCM) per detected speech segment. While Kaya's own TTS
 * is active, frames pass through [KayaEchoGate]: residual echo is ignored, while confirmed
 * user speech fires [onBargeIn] immediately so playback stops and the same turn continues
 * as a fresh listening turn.
 *
 * This is an energy VAD plus echo gate, not a neural/noise-robust VAD. Thresholds
 * and noise-floor learning live in [KayaVadThreshold] (pure, unit-tested): a soft
 * voice must never be learned as "noise" and lock the detector out. The platform
 * AEC is attached when the device offers it; the echo gate above it stays on top.
 */
class KayAiLiveAudioVad(
    private val context: Context,
    private val onUtterance: (File) -> Unit = {},
    private val onState: (State) -> Unit = {},
    private val onError: (String) -> Unit = {},
    private val onSpeechStart: () -> Unit = {},
    private val onPcmUtterance: ((ShortArray) -> Unit)? = null,
    private val onBargeIn: (() -> Unit)? = null,
    private val onLevel: (Float) -> Unit = {},
) {
    enum class State { IDLE, LISTENING, SPEECH, PROCESSING }

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val FRAME_SAMPLES = 320 // 20 ms
        private const val PRE_ROLL_FRAMES = 10 // 200 ms
        private const val END_SILENCE_FRAMES = 75 // 1.5 s: breathing/thinking pauses must not cut the utterance
        private const val MAX_UTTERANCE_FRAMES = 3_000 // 60 seconds
        private const val MIN_SPEECH_FRAMES = 10 // 200 ms of confirmed speech
        private const val CANDIDATE_FRAMES = 6 // 120 ms of speech-like above-floor frames
    }

    private val running = AtomicBoolean(false)
    @Volatile private var audioRecord: AudioRecord? = null
    @Volatile private var echoCanceler: KayAiAcousticEchoCanceler? = null
    @Volatile private var microphoneEffects: KayaMicrophoneEffects? = null
    @Volatile private var processing = false
    @Volatile private var worker: Thread? = null
    private val preRoll = ArrayDeque<ShortArray>()
    private val utterance = ArrayList<ShortArray>()
    private var noiseFloor = 120.0
    private var candidateRun = 0
    private var silenceFrames = 0
    private var speechFrames = 0
    private var inSpeech = false
    private val echoGate = KayaEchoGate()

    /** Enables/disables echo-gated barge-in mode while Kaya TTS is playing. */
    @Synchronized
    fun setTtsActive(active: Boolean) {
        echoGate.setTtsActive(active, android.os.SystemClock.elapsedRealtime())
        if (active) {
            processing = false
            candidateRun = 0
            // Discard any half-captured listening frame; TTS starts only after a completed turn.
            utterance.clear()
            preRoll.clear()
            inSpeech = false
            silenceFrames = 0
            speechFrames = 0
        }
    }

    @Synchronized
    fun echoFloorRms(): Double = echoGate.echoFloorRms()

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
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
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
            // Platform AEC for this capture session when the device offers it (safe
            // no-op wrapper otherwise). It only cancels playback echo; the echo gate
            // in processFrame still decides what counts as a barge-in.
            echoCanceler = runCatching { KayAiAcousticEchoCanceler.attach(audio.audioSessionId) }.getOrNull()
            microphoneEffects = runCatching { KayaMicrophoneEffects.attach(audio.audioSessionId) }.getOrNull()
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
            microphoneEffects?.close()
            microphoneEffects = null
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
            microphoneEffects?.close()
            microphoneEffects = null
            if (audioRecord === audio) audioRecord = null
            onState(State.IDLE)
        }
    }

    @Synchronized
    private fun processFrame(frame: ShortArray) {
        if (processing) {
            onLevel(0f)
            return
        }
        val rms = sqrt(frame.sumOf { it.toDouble() * it.toDouble() } / frame.size.coerceAtLeast(1))
        if (echoGate.isSpeaking()) {
            onLevel(0f)
        } else {
            onLevel((rms / 5_000.0).coerceIn(0.0, 1.0).toFloat())
        }
        val confidence = KayaSpeechConfidence.analyze(frame).confidence
        val speechLike = confidence >= KayaSpeechConfidence.MIN_CONFIDENCE
        val now = android.os.SystemClock.elapsedRealtime()
        val echoDecision = echoGate.observe(rms, now, confidence)
        if (echoDecision == KayaEchoGate.Decision.IGNORE) return
        if (echoDecision == KayaEchoGate.Decision.BARGE_IN) {
            // Confirmed user speech over TTS: accept barge-in and capture this frame as speech.
            echoGate.onBargeInAccepted()
            preRoll.clear()
            utterance.clear()
            noiseFloor = 120.0
            candidateRun = 0
            inSpeech = true
            speechFrames = 1
            silenceFrames = 0
            utterance.add(frame)
            onBargeIn?.invoke()
            onState(State.SPEECH)
            onSpeechStart()
            return
        }
        val threshold = KayaVadThreshold.activeThreshold(noiseFloor, inSpeech)
        if (!inSpeech) {
            candidateRun = if (speechLike && KayaVadThreshold.isCandidate(rms, noiseFloor)) candidateRun + 1 else 0
            // Require several speech-like frames: a transient bump or steady rumble
            // must not open a new utterance merely because its RMS crosses the floor.
            val voiced = speechLike && (rms >= threshold || candidateRun >= CANDIDATE_FRAMES)
            if (!voiced && candidateRun == 0) {
                // Learn the floor only from frames that look like background. The
                // old 5%-per-frame update absorbed soft speech into the floor and
                // raised the threshold above it forever (listener lock-out).
                noiseFloor = KayaVadThreshold.updatedFloor(noiseFloor, rms)
            }
            preRoll.addLast(frame)
            while (preRoll.size > PRE_ROLL_FRAMES) preRoll.removeFirst()
            if (voiced) {
                candidateRun = 0
                inSpeech = true
                speechFrames = 1
                silenceFrames = 0
                utterance.clear()
                // The current frame is already the last pre-roll frame; do not duplicate it.
                preRoll.forEach { utterance.add(it) }
                onState(State.SPEECH)
                onSpeechStart()
            }
            return
        }

        val voiced = speechLike && rms >= threshold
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
        candidateRun = 0
        silenceFrames = 0
        speechFrames = 0
        if (!valid) {
            processing = false
            onState(State.LISTENING)
            return
        }
        // Freeze microphone endpointing while ASR and the AI response are in flight.
        // Otherwise room noise can open a second turn and cancel the response being built.
        processing = true
        onState(State.PROCESSING)
        try {
            val totalSamples = frames.sumOf { it.size }
            val pcm = ShortArray(totalSamples)
            var cursor = 0
            frames.forEach { chunk ->
                chunk.copyInto(pcm, cursor)
                cursor += chunk.size
            }
            val sink = onPcmUtterance
            if (sink != null) {
                onLevel(0f)
                sink(pcm)
            } else {
                val file = File(context.cacheDir, "kayaai-utterance-${System.currentTimeMillis()}.wav")
                writeWav(file, frames)
                onLevel(0f)
                onUtterance(file)
            }
        } catch (t: Throwable) {
            onError(t.message ?: "Could not save detected speech.")
        }
    }

    fun setProcessing(active: Boolean) {
        synchronized(this) {
            processing = active
            if (active) {
                utterance.clear()
                preRoll.clear()
                inSpeech = false
                candidateRun = 0
                silenceFrames = 0
                speechFrames = 0
                onLevel(0f)
                onState(State.PROCESSING)
            } else if (running.get() && !echoGate.isSpeaking()) {
                // Keep the learned room noise floor across turns; only clear utterance state.
                preRoll.clear()
                utterance.clear()
                candidateRun = 0
                silenceFrames = 0
                speechFrames = 0
                inSpeech = false
                onState(State.LISTENING)
            }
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
            processing = false
            resetDetector()
        }
        onState(State.IDLE)
    }

    fun close() = stop()

    private fun resetDetector() {
        synchronized(this) {
            preRoll.clear()
            utterance.clear()
            noiseFloor = 120.0
            candidateRun = 0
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
