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
import android.widget.Toast
import com.kayai.assistant.ai.KayAiSpeechStyle
import com.kayai.assistant.ai.KayAiVoiceProfile
import com.kayai.assistant.voice.KayAiNeuralVoice
import kotlin.math.abs
import kotlin.math.max

/** Speaks with KayAI's own on-device neural voice, sentence by sentence, with barge-in. */
internal class VoiceEngine(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var generation = 0
    @Volatile private var monitoring = false
    private var monitor: Thread? = null
    @Volatile private var monitorRecord: AudioRecord? = null
    @Volatile private var track: AudioTrack? = null
    var onBargeIn: () -> Unit = {}
    private var onFinished: () -> Unit = {}

    fun chunks(text: String): List<String> =
        text.replace(Regex("[*_#`]+"), "").trim()
            .split(Regex("(?<=[.!?।,])\\s+|\\n+"))
            .filter { it.isNotBlank() }.flatMap { it.chunked(350) }.take(40)

    /** Returns false when nothing can be spoken. */
    fun speak(text: String, style: KayAiSpeechStyle = KayAiSpeechStyle.NEUTRAL, finished: () -> Unit): Boolean {
        val parts = chunks(text)
        if (parts.isEmpty()) return false
        stop()
        if (!KayAiNeuralVoice.isInstalled(context)) {
            Toast.makeText(context, "Voice Studio me KayAI voice download karein", Toast.LENGTH_LONG).show()
            return false
        }
        val id = generation
        onFinished = finished
        val speed = KayAiVoiceProfile.speechStyle(context, style).rate
        startMonitor()
        Thread {
            runCatching {
                val tts = KayAiNeuralVoice.engine(context)
                for (part in parts) {
                    if (id != generation) break
                    val audio = tts.generate(text = part, sid = 0, speed = speed)
                    if (id != generation) break
                    play(id, audio.samples, audio.sampleRate)
                }
            }
            main.post { finish(id) }
        }.start()
        return true
    }

    private fun play(id: Int, samples: FloatArray, rate: Int) {
        if (samples.isEmpty()) return
        val pcm = ShortArray(samples.size) { (samples[it].coerceIn(-1f, 1f) * 32767).toInt().toShort() }
        val player = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
        try {
            player.write(pcm, 0, pcm.size)
            track = player
            if (id != generation) return
            player.play()
            val deadline = System.currentTimeMillis() + pcm.size * 1000L / rate + 500
            while (id == generation && player.playbackHeadPosition < pcm.size &&
                System.currentTimeMillis() < deadline) Thread.sleep(20)
        } finally {
            if (track === player) track = null
            player.release()
        }
    }

    private fun finish(id: Int) {
        if (id != generation) return
        stopMonitor()
        onFinished()
    }

    fun stop() {
        generation++
        runCatching { track?.pause(); track?.flush() }
        stopMonitor()
    }

    fun release() = stop()

    @SuppressLint("MissingPermission")
    private fun startMonitor() {
        if (monitoring) return
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        val rate = 16_000
        val frame = rate / 25
        val minBuffer = AudioRecord.getMinBufferSize(rate, android.media.AudioFormat.CHANNEL_IN_MONO,
            android.media.AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) return
        val record = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate,
                android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT,
                max(minBuffer, frame * 4))
        }.getOrNull() ?: return
        if (record.state != AudioRecord.STATE_INITIALIZED) { record.release(); return }
        val echoCanceler = if (AcousticEchoCanceler.isAvailable())
            runCatching { AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull() else null
        val noiseSuppressor = if (NoiseSuppressor.isAvailable())
            runCatching { NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull() else null
        monitorRecord = record
        monitoring = true
        val id = generation
        monitor = Thread {
            val buffer = ShortArray(frame)
            var floor = 0.0
            var seen = 0
            var loud = 0
            try {
                record.startRecording()
                while (monitoring && id == generation) {
                    val n = record.read(buffer, 0, frame)
                    if (n <= 0) {
                        if (!monitoring || id != generation) break
                        continue
                    }
                    var sum = 0L
                    for (i in 0 until n) sum += abs(buffer[i].toInt())
                    val level = sum.toDouble() / n
                    if (seen < 12) { floor = (floor * seen + level) / (seen + 1); seen++; continue }
                    loud = if (level > max(floor * 2.5, 900.0)) loud + 1 else 0
                    if (loud >= 5) {
                        monitoring = false
                        main.post { if (id == generation) { stop(); onBargeIn() } }
                    }
                }
            } finally {
                runCatching { if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop() }
                runCatching { echoCanceler?.enabled = false }
                runCatching { echoCanceler?.release() }
                runCatching { noiseSuppressor?.enabled = false }
                runCatching { noiseSuppressor?.release() }
                runCatching { record.release() }
                if (monitorRecord === record) monitorRecord = null
            }
        }.apply { isDaemon = true; start() }
    }

    private fun stopMonitor() {
        monitoring = false
        val activeRecord = monitorRecord
        if (activeRecord != null) {
            runCatching { if (activeRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) activeRecord.stop() }
        }
        val activeThread = monitor
        if (activeThread != null && activeThread !== Thread.currentThread()) {
            runCatching { activeThread.join(500) }
        }
        if (activeThread?.isAlive != true) monitor = null
    }
}
