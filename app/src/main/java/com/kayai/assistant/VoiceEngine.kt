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
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.widget.Toast
import com.kayai.assistant.ai.KayAiEmotionEngine
import com.kayai.assistant.ai.KayAiSpeechStyle
import com.kayai.assistant.ai.KayAiVoiceProfile
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Natural speech output using Android's best installed TTS voice (preferring neural/high-quality
 * Hindi and Indian-English voices) with emotion-aware rate & pitch, sentence phrasing, and safer
 * barge-in detection.
 */
internal class VoiceEngine(private val context: Context) {
    data class InstalledVoiceOption(
        val id: String,
        val label: String,
        val language: String,
        val quality: Int,
        val requiresNetwork: Boolean
    )

    private val main = Handler(Looper.getMainLooper())
    private val prefs = context.applicationContext.getSharedPreferences(VOICE_PREFS, Context.MODE_PRIVATE)
    @Volatile private var generation = 0
    @Volatile private var monitoring = false
    @Volatile private var speechStartedAt = 0L
    private var monitor: Thread? = null
    @Volatile private var monitorRecord: AudioRecord? = null
    @Volatile private var track: AudioTrack? = null
    var onBargeIn: () -> Unit = {}
    private var onFinished: () -> Unit = {}
    @Volatile private var ttsReady = false
    @Volatile private var systemTtsRef: TextToSpeech? = null
    private val systemTts: TextToSpeech = TextToSpeech(context.applicationContext) { result ->
        ttsReady = result == TextToSpeech.SUCCESS
        if (ttsReady) {
            systemTtsRef?.let { engine ->
                runCatching {
                    engine.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    applyBestVoice(engine, preferHindi = true)
                }
            }
        }
    }

    init {
        systemTtsRef = systemTts
    }

    /** Returns installed Hindi and Indian-English voices sorted by naturalness/quality. */
    fun availableVoices(): List<InstalledVoiceOption> {
        val engine = systemTtsRef ?: return emptyList()
        if (!ttsReady) return emptyList()
        return runCatching {
            engine.voices.orEmpty()
                .filter { v ->
                    val lang = v.locale?.language.orEmpty()
                    val country = v.locale?.country.orEmpty()
                    lang.equals("hi", true) || (lang.equals("en", true) && country.equals("IN", true))
                }
                .sortedWith(
                    compareByDescending<Voice> { it.locale?.language.equals("hi", true) }
                        .thenByDescending { it.quality }
                        .thenBy { it.latency }
                        .thenBy { it.name }
                )
                .map { v ->
                    val langTag = if (v.locale?.language.equals("hi", true)) "Hindi" else "English (IN)"
                    val qualityTag = when {
                        v.quality >= Voice.QUALITY_VERY_HIGH -> "Neural / Very High"
                        v.quality >= Voice.QUALITY_HIGH -> "High"
                        v.quality >= Voice.QUALITY_NORMAL -> "Normal"
                        else -> "Basic"
                    }
                    val netTag = if (v.isNetworkConnectionRequired) " • Online" else " • Offline"
                    InstalledVoiceOption(
                        id = v.name,
                        label = "$langTag • $qualityTag$netTag (${v.name.substringAfterLast('-')})",
                        language = v.locale?.language.orEmpty(),
                        quality = v.quality,
                        requiresNetwork = v.isNetworkConnectionRequired
                    )
                }
        }.getOrDefault(emptyList())
    }

    fun isReady(): Boolean = ttsReady

    /** Cleans markdown, URLs, emojis, symbols and internal directives so speech sounds human. */
    fun normalizeForSpeech(raw: String): String =
        KayAiEmotionEngine.interpret(raw).text
            .replace(Regex("""\[\[KAYA_[^\]]{0,200}\]\]""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("```[\\s\\S]*?```"), " code ")
            .replace(Regex("\\[([^\\]]+)\\]\\([^)]*\\)")) { match -> match.groupValues.getOrElse(1) { "" } }
            .replace(Regex("https?://\\S+"), " ")
            .replace(Regex("(?m)^\\s*[-*•]\\s+"), " ")
            .replace(Regex("[*_#`~>|]+"), " ")
            .replace("…", "...")
            .replace("—", ", ")
            .replace("–", ", ")
            .replace("&", " aur ")
            .replace("%", " percent ")
            .replace("₹", " rupees ")
            .replace("+", " plus ")
            .replace(Regex("[\\uD83C-\\uDBFF\\uDC00-\\uDFFF]+"), " ") // strip emojis
            .replace(Regex("\\n+"), ". ")
            .replace(Regex("\\s+"), " ")
            .replace(Regex("(?:\\s*\\.){2,}$"), "...")
            .trim()

    /** Splits at natural sentence and ellipsis boundaries for expressive pauses. */
    fun chunks(text: String): List<String> =
        normalizeForSpeech(text)
            .split(Regex("(?<=[.!?।])\\s+|(?<=\\.\\.\\.)\\s+"))
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .flatMap { sentence -> if (sentence.length <= 360) listOf(sentence) else sentence.chunked(360) }
            .take(40)

    private data class SpeechUnit(
        val text: String,
        val pauseAfterMs: Long,
        val rateMultiplier: Float,
        val pitchMultiplier: Float
    )

    /** Breaks long sentences at commas and shapes pitch/rate per phrase like natural spoken Hindi. */
    private fun speechUnits(parts: List<String>): List<SpeechUnit> {
        val units = mutableListOf<SpeechUnit>()
        parts.forEachIndexed { index, part ->
            val trimmed = part.trim()
            if (trimmed.isEmpty()) return@forEachIndexed
            val question = trimmed.endsWith("?") || trimmed.endsWith("؟")
            val exclaim = trimmed.endsWith("!")
            val trailingEllipsis = trimmed.endsWith("...")
            val sentenceRate = when {
                trailingEllipsis -> 0.91f
                question -> 0.97f
                exclaim -> 1.025f
                else -> 1f
            }
            val sentencePitch = when {
                trailingEllipsis -> 0.975f
                question -> 1.035f
                exclaim -> 1.02f
                else -> 1f
            }
            // Tiny deterministic variation avoids the flat monotone TTS sound.
            val wave = ((index % 4) - 1.5f)
            val clausePitch = sentencePitch * (1f + wave * 0.006f)
            val clauses = if (trimmed.length > 110) {
                val split = trimmed.split(Regex("(?<=[,;:])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
                val grouped = mutableListOf<String>()
                val current = StringBuilder()
                split.forEach { clause ->
                    if (current.isEmpty()) {
                        current.append(clause)
                    } else if (current.length + clause.length < 95) {
                        current.append(' ').append(clause)
                    } else {
                        grouped.add(current.toString())
                        current.setLength(0)
                        current.append(clause)
                    }
                }
                if (current.isNotEmpty()) grouped.add(current.toString())
                grouped.ifEmpty { listOf(trimmed) }
            } else listOf(trimmed)
            clauses.forEachIndexed { clauseIndex, clause ->
                val isLastClause = clauseIndex == clauses.lastIndex
                val pause = when {
                    !isLastClause -> 85L
                    index == parts.lastIndex -> 0L
                    trailingEllipsis -> 420L
                    question || exclaim -> 270L
                    else -> 190L
                }
                units += SpeechUnit(
                    text = clause,
                    pauseAfterMs = pause,
                    rateMultiplier = sentenceRate * (1f + wave * 0.004f) * if (!isLastClause) 1.012f else 1f,
                    pitchMultiplier = clausePitch * if (!isLastClause) 1.012f else 1f
                )
            }
        }
        return units.take(60)
    }

    private fun detectPreferHindi(text: String): Boolean {
        val devanagari = text.count { it.code in 0x0900..0x097F }
        if (devanagari >= 2) return true
        val lower = text.lowercase()
        val hinglishHints = listOf(
            "hai", "hoon", "hun", "nahi", "haan", "theek", "karo", "khol", "bhej", "yaar",
            "aaj", "kal", "mera", "meri", "tum", "aap", "main", "kya", "kyun", "acha", "achha", "bhai", "chalo"
        )
        return hinglishHints.any { Regex("\\b$it\\b").containsMatchIn(lower) }
    }

    private fun applyBestVoice(engine: TextToSpeech, preferHindi: Boolean) {
        val allowNetwork = prefs.getBoolean(KEY_ALLOW_NETWORK_VOICE, true)
        val preferredId = prefs.getString(KEY_VOICE_ID, "").orEmpty().takeIf { it.isNotBlank() }
        val voices = runCatching { engine.voices.orEmpty().toList() }.getOrDefault(emptyList())
        val targetLang = if (preferHindi) "hi" else "en"
        val candidates = voices.map { v ->
            KayAiTtsVoiceCandidate(
                id = v.name,
                language = v.locale?.language.orEmpty(),
                quality = v.quality,
                latency = v.latency,
                requiresNetwork = v.isNetworkConnectionRequired
            )
        }
        val selected = KayAiTtsVoiceSelector.selectPreferred(
            candidates = candidates,
            languagePrefix = targetLang,
            preferredId = if (preferHindi) preferredId else null,
            allowNetwork = allowNetwork
        )
        val chosenVoice = selected?.let { pick -> voices.firstOrNull { it.name == pick.id } }
        if (chosenVoice != null) {
            runCatching {
                engine.voice = chosenVoice
                engine.language = chosenVoice.locale
            }
        } else {
            val fallback = if (preferHindi) Locale("hi", "IN") else Locale("en", "IN")
            runCatching {
                val res = engine.setLanguage(fallback)
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    engine.language = Locale("hi", "IN")
                }
            }
        }
    }

    /**
     * Speaks text with natural rate, pitch, voice selection, and sentence pacing.
     * Pass [applyProfileOffset] = false when the caller already ran KayAiVoiceProfile.speechStyle().
     */
    fun speak(
        text: String,
        style: KayAiSpeechStyle = KayAiSpeechStyle.NEUTRAL,
        applyProfileOffset: Boolean = true,
        finished: () -> Unit
    ): Boolean {
        val parts = chunks(text)
        val engine = systemTtsRef
        if (parts.isEmpty() || engine == null || !ttsReady) {
            if (!ttsReady) {
                Toast.makeText(context, "Voice engine abhi start ho raha hai. Ek second mein phir try karo.", Toast.LENGTH_SHORT).show()
            }
            return false
        }
        stop()
        val id = generation
        onFinished = finished
        val resolved = if (applyProfileOffset) KayAiVoiceProfile.speechStyle(context, style) else style
        val userRate = prefs.getFloat(KEY_BASE_RATE, DEFAULT_BASE_RATE).coerceIn(0.80f, 1.25f)
        val userPitch = prefs.getFloat(KEY_BASE_PITCH, DEFAULT_BASE_PITCH).coerceIn(0.85f, 1.20f)
        // Map emotion multiplier around KayAiSpeechStyle.NEUTRAL (1.12 rate, 1.02 pitch) onto calmer human defaults.
        val rate = (userRate * (resolved.rate / KayAiSpeechStyle.NEUTRAL.rate)).coerceIn(0.78f, 1.32f)
        val pitch = (userPitch * (resolved.pitch / KayAiSpeechStyle.NEUTRAL.pitch)).coerceIn(0.82f, 1.25f)
        val preferHindi = detectPreferHindi(parts.joinToString(" "))
        speechStartedAt = System.currentTimeMillis()
        return runCatching {
            applyBestVoice(engine, preferHindi)
            engine.setSpeechRate(rate)
            engine.setPitch(pitch)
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
            val units = speechUnits(parts)
            if (units.isEmpty()) {
                stopMonitor()
                return false
            }
            units.forEachIndexed { index, unit ->
                val isLast = index == units.lastIndex
                val utteranceId = if (isLast) "kaya-$id-last" else "kaya-$id-$index"
                val queueMode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                engine.setSpeechRate((rate * unit.rateMultiplier).coerceIn(0.72f, 1.38f))
                engine.setPitch((pitch * unit.pitchMultiplier).coerceIn(0.78f, 1.30f))
                engine.speak(unit.text, queueMode, Bundle(), utteranceId)
                if (!isLast && unit.pauseAfterMs > 0L) {
                    engine.playSilentUtterance(unit.pauseAfterMs, TextToSpeech.QUEUE_ADD, "kaya-$id-pause-$index")
                }
            }
            true
        }.getOrElse {
            stopMonitor()
            false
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
        val minBuffer = AudioRecord.getMinBufferSize(
            rate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) return
        val record = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                max(minBuffer, frame * 4)
            )
        }.getOrNull() ?: return
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return
        }
        val echoCanceler = if (AcousticEchoCanceler.isAvailable()) {
            runCatching { AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull()
        } else null
        val noiseSuppressor = if (NoiseSuppressor.isAvailable()) {
            runCatching { NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull()
        } else null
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
                    // Briefly let playback/echo cancellation settle, but keep interruption responsive.
                    if (System.currentTimeMillis() - speechStartedAt < 450L) continue
                    var sum = 0L
                    for (i in 0 until n) sum += abs(buffer[i].toInt())
                    val level = sum.toDouble() / n
                    if (seen < 15) {
                        floor = (floor * seen + level) / (seen + 1)
                        seen++
                        continue
                    }
                    // Use an adaptive noise floor with a lower absolute gate so normal,
                    // close-range speech can interrupt TTS without requiring a shout.
                    // Cap the adaptive gate because the baseline can contain residual TTS echo.
                    val speechGate = max(1200.0, (floor * 1.6).coerceAtMost(4200.0))
                    loud = if (level > speechGate) loud + 1 else (loud - 1).coerceAtLeast(0)
                    if (loud >= 4) {
                        monitoring = false
                        main.post {
                            if (id == generation) {
                                stop()
                                onBargeIn()
                            }
                        }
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

    companion object {
        const val VOICE_PREFS = "kayai_voice_studio"
        const val KEY_VOICE_ID = "tts_voice_id"
        const val KEY_ALLOW_NETWORK_VOICE = "tts_allow_network"
        const val KEY_BASE_RATE = "tts_base_rate"
        const val KEY_BASE_PITCH = "tts_base_pitch"
        const val DEFAULT_BASE_RATE = 0.94f
        const val DEFAULT_BASE_PITCH = 1.03f
    }
}
