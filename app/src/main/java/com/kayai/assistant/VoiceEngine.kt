package com.kayai.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * KayAI voice output: text -> FormantSynth (our own synthesizer) -> AudioTrack,
 * with an echo-cancelled mic monitor (energy VAD) that detects the user interrupting (barge-in).
 */
internal class VoiceEngine(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val synth = FormantSynth()
    @Volatile private var generation = 0
    @Volatile private var track: AudioTrack? = null
    @Volatile private var monitoring = false
    private var monitor: Thread? = null
    var onBargeIn: () -> Unit = {}
    private var onFinished: () -> Unit = {}

    fun chunks(text: String): List<String> =
        text.replace(Regex("[*_#`]+"), "").trim().split(Regex("(?<=[.!?।])\\s+|\\n+"))
            .filter { it.isNotBlank() }.flatMap { it.chunked(300) }.take(12)

    /** Returns false when there is nothing to say, so the caller can fall back to listening. */
    fun speak(text: String, finished: () -> Unit): Boolean {
        val parts = chunks(text)
        if (parts.isEmpty()) return false
        stopPlayback()
        val gen = ++generation
        onFinished = finished
        startMonitor()
        Thread {
            val rate = 16_000
            val bufferBytes = max(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), rate)
            val audio = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(bufferBytes).setTransferMode(AudioTrack.MODE_STREAM).build()
            track = audio
            var written = 0
            try {
                audio.play()
                for (part in parts) {
                    if (gen != generation) break
                    val pcm = synth.synth(part)
                    var o = 0
                    while (o < pcm.size && gen == generation) {
                        val n = min(1600, pcm.size - o)
                        audio.write(pcm, o, n); o += n; written += n
                    }
                }
                while (gen == generation && audio.playbackHeadPosition < written) Thread.sleep(20)
            } catch (_: Exception) {
            } finally {
                runCatching { audio.stop() }
                audio.release()
                if (track === audio) track = null
            }
            main.post { if (gen == generation) { stopMonitor(); onFinished() } }
        }.apply { isDaemon = true; start() }
        return true
    }

    private fun stopPlayback() {
        track?.let { runCatching { it.pause(); it.flush() } }
    }

    fun stop() {
        generation++
        stopMonitor()
        stopPlayback()
    }

    fun release() = stop()

    @SuppressLint("MissingPermission")
    private fun startMonitor() {
        if (monitoring) return
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        val rate = 16_000
        val frame = rate / 25
        val minBuffer = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) return
        val record = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, max(minBuffer, frame * 4))
        }.getOrNull() ?: return
        if (record.state != AudioRecord.STATE_INITIALIZED) { record.release(); return }
        if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(record.audioSessionId)?.enabled = true
        if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(record.audioSessionId)?.enabled = true
        monitoring = true
        val gen = generation
        monitor = Thread {
            val buffer = ShortArray(frame)
            var floor = 0.0
            var seen = 0
            var loud = 0
            try {
                record.startRecording()
                while (monitoring && gen == generation) {
                    val n = record.read(buffer, 0, frame)
                    if (n <= 0) continue
                    var sum = 0L
                    for (i in 0 until n) sum += abs(buffer[i].toInt())
                    val level = sum.toDouble() / n
                    if (seen < 12) { floor = (floor * seen + level) / (seen + 1); seen++; continue }
                    loud = if (level > max(floor * 4, 1500.0)) loud + 1 else 0
                    if (loud >= 7) {
                        monitoring = false
                        main.post { if (gen == generation) { stop(); onBargeIn() } }
                    }
                }
            } finally {
                runCatching { record.stop() }
                record.release()
            }
        }.apply { isDaemon = true; start() }
    }

    private fun stopMonitor() {
        monitoring = false
    }
}
