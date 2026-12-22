package com.kayai.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import com.kayai.assistant.ai.KayAiSpeechStyle
import com.kayai.assistant.ai.KayAiVoiceProfile
import kotlin.math.abs
import kotlin.math.max

/**
 * Natural speech output through the device's installed TTS engine.
 * Prefer a high-quality Hindi voice, use conversational pacing, and retain
 * the echo-aware microphone monitor for barge-in.
 */
internal class VoiceEngine(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var generation = 0
    @Volatile private var monitoring = false
    private var monitor: Thread? = null
    @Volatile private var monitorRecord: AudioRecord? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pending: Triple<Int, String, KayAiSpeechStyle>? = null
    var onBargeIn: () -> Unit = {}
    private var onFinished: () -> Unit = {}

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            main.post {
                val engine = tts ?: return@post
                if (status != TextToSpeech.SUCCESS) {
                    ttsReady = false
                    finish(generation)
                    return@post
                }
                val locale = Locale("hi", "IN")
                val languageResult = engine.setLanguage(locale)
                if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
                    languageResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                    engine.language = Locale.getDefault()
                }
                val voices = engine.voices.orEmpty()
                val preferredName = KayAiTtsVoiceSelector.select(voices.map { voice ->
                    KayAiTtsVoiceCandidate(
                        id = voice.name,
                        language = voice.locale.language,
                        quality = voice.quality,
                        latency = voice.latency,
                        requiresNetwork = voice.isNetworkConnectionRequired
                    )
                })?.id
                voices.firstOrNull { it.name == preferredName }?.let { engine.voice = it }
                // Slightly brisk, conversational pace; avoid the slow default cadence.
                engine.setSpeechRate(1.12f)
                engine.setPitch(1.02f)
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        val id = utteranceId?.toIntOrNull() ?: return
                        main.post { finish(id) }
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        val id = utteranceId?.toIntOrNull() ?: return
                        main.post { finish(id) }
                    }
                    override fun onError(utteranceId: String?, errorCode: Int) = onError(utteranceId)
                })
                ttsReady = true
                pending?.let { (id, text, style) ->
                    pending = null
                    if (id == generation) speakNow(id, text, style)
                }
            }
        }
    }

    fun chunks(text: String): List<String> =
        text.replace(Regex("[*_#`]+"), "").trim()
            .split(Regex("(?<=[.!?।])\\s+|\\n+"))
            .filter { it.isNotBlank() }.flatMap { it.chunked(350) }.take(12)

    /** Returns false only when there is no speech text to play. */
    fun speak(text: String, style: KayAiSpeechStyle = KayAiSpeechStyle.NEUTRAL, finished: () -> Unit): Boolean {
        val clean = text.replace(Regex("[*_#`]+"), "").trim().take(3900)
        if (clean.isBlank()) return false
        stop()
        val id = generation
        onFinished = finished
        startMonitor()
        if (ttsReady) speakNow(id, clean, style) else pending = Triple(id, clean, style)
        return true
    }

    private fun speakNow(id: Int, text: String, style: KayAiSpeechStyle = KayAiSpeechStyle.NEUTRAL) {
        if (id != generation) return
        val resolvedStyle = KayAiVoiceProfile.speechStyle(context, style)
        tts?.setSpeechRate(resolvedStyle.rate)
        tts?.setPitch(resolvedStyle.pitch)
        val result = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, id.toString())
            ?: TextToSpeech.ERROR
        if (result != TextToSpeech.SUCCESS) finish(id)
    }

    private fun finish(id: Int) {
        if (id != generation) return
        stopMonitor()
        onFinished()
    }

    fun stop() {
        generation++
        pending = null
        runCatching { tts?.stop() }
        stopMonitor()
    }

    fun release() {
        stop()
        tts?.shutdown()
        tts = null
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
                    loud = if (level > max(floor * 4, 1500.0)) loud + 1 else 0
                    if (loud >= 7) {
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
