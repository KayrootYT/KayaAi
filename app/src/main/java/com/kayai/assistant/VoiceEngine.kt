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
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/** Uses the Android-installed system TTS voice; KayaAI does not download a third-party voice model. */
internal class VoiceEngine(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var generation = 0
    @Volatile private var monitoring = false
    private var monitor: Thread? = null
    @Volatile private var monitorRecord: AudioRecord? = null
    @Volatile private var track: AudioTrack? = null
    var onBargeIn: () -> Unit = {}
    private var onFinished: () -> Unit = {}
    @Volatile private var ttsReady = false
    private val systemTts = TextToSpeech(context.applicationContext) { result ->
        ttsReady = result == TextToSpeech.SUCCESS
        if (ttsReady) {
            runCatching { systemTtsRef?.language = Locale("hi", "IN") }
        }
    }
    @Volatile private var systemTtsRef: TextToSpeech? = null
    init { systemTtsRef = systemTts }

    fun chunks(text: String): List<String> =
        text.replace(Regex("[*_#`]+"), "").trim()
            .split(Regex("(?<=[.!?।,])\\s+|\\n+"))
            .filter { it.isNotBlank() }.flatMap { it.chunked(350) }.take(40)

    /** Returns false when the Android system voice is unavailable or still initializing. */
    fun speak(text: String, style: KayAiSpeechStyle = KayAiSpeechStyle.NEUTRAL, finished: () -> Unit): Boolean {
        val parts = chunks(text)
        val engine = systemTtsRef
        if (parts.isEmpty() || engine == null || !ttsReady) {
            Toast.makeText(context, "Android system voice is still starting. Try again shortly.", Toast.LENGTH_SHORT).show()
            return false
        }
        stop()
        val id = generation
        onFinished = finished
        val speed = KayAiVoiceProfile.speechStyle(context, style).rate
        runCatching {
            engine.language = Locale("hi", "IN")
            engine.setSpeechRate(speed.coerceIn(0.75f, 1.35f))
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) {
                    if (utteranceId == "kaya-$id-last") main.post { finish(id) }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    if (utteranceId == "kaya-$id-last") main.post { finish(id) }
                }
                override fun onError(utteranceId: String?, errorCode: Int) = onError(utteranceId)
            })
            startMonitor()
            parts.forEachIndexed { index, part ->
                val utteranceId = if (index == parts.lastIndex) "kaya-$id-last" else "kaya-$id-$index"
                engine.speak(part, if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,
                    android.os.Bundle(), utteranceId)
            }
            true
        }.getOrElse {
            stopMonitor()
            false
        }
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
        runCatching { systemTtsRef?.stop() }
        stopMonitor()
    }

    fun release() {
        stop()
        runCatching { systemTtsRef?.shutdown() }
        systemTtsRef = null
        ttsReady = false
    }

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
