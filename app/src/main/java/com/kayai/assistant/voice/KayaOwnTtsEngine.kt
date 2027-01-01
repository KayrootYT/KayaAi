package com.kayai.assistant.voice

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import com.kayai.assistant.FormantSynth
import com.kayai.assistant.ai.KayaCloudTts
import com.kayai.assistant.ai.KayaSarvamTts
import com.kayai.assistant.ai.KayaVoiceApiClient
import com.kayai.assistant.ai.KayAiSpeechStyle
import com.kayai.assistant.ai.KayAiVoiceProfile
import com.kayai.assistant.security.SecureSecretStore
import kotlinx.coroutines.runBlocking
import kotlin.math.max

/**
 * Kaya's own offline TTS engine (no Android TextToSpeech, no network voice, no model file).
 *
 * - Sentence/clause planner ([KayaSpeechText]) shapes pauses, rate and pitch per punctuation.
 * - Pure-Kotlin formant synthesizer ([FormantSynth]) produces 16 kHz mono PCM16 on a worker.
 * - [AudioTrack] streams PCM with assistant usage + transient audio focus.
 * - [stop] bumps the generation, flushes the track and interrupts the worker for instant
 *   barge-in; stale completion callbacks are dropped.
 *
 * Voice quality: formant vocoder + neural-prosody layer ([KayaNeuralVoiceStore]) trained
 * from the user's own labeled samples (speaker pitch/rate/tract + prosody MLP). Without a
 * trained voice it uses a default female profile; it is still synthetic, not a cloned human voice.
 */
class KayaOwnTtsEngine(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(VOICE_PREFS, Context.MODE_PRIVATE)
    private val audioManager = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()

    private var generation = 0L
    private var playing = false
    private var activeTrack: AudioTrack? = null
    private var worker: Thread? = null
    private var focusRequest: AudioFocusRequest? = null
    private var focusGeneration: Long? = null

    private val audioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    fun isReady(): Boolean = true

    fun isSpeaking(): Boolean = synchronized(lock) { playing }

    /** Speaks text with sentence-level prosody and streaming AudioTrack playback. */
    fun speak(
        text: String,
        style: KayAiSpeechStyle = KayAiSpeechStyle.NEUTRAL,
        applyProfileOffset: Boolean = true,
        finished: () -> Unit,
        failed: (String) -> Unit = {}
    ): Boolean {
        val resolved = if (applyProfileOffset) KayAiVoiceProfile.speechStyle(app, style) else style
        // Map emotion multipliers around the neutral baseline so default voice stays natural.
        val relativeStyle = resolved.copy(
            rate = (resolved.rate / KayAiSpeechStyle.NEUTRAL.rate).let { if (it.isFinite()) it else 1f }
                .coerceIn(0.72f, 1.38f),
            pitch = (resolved.pitch / KayAiSpeechStyle.NEUTRAL.pitch).let { if (it.isFinite()) it else 1f }
                .coerceIn(0.75f, 1.32f),
        )
        val baseRate = prefs.getFloat(KEY_BASE_RATE, DEFAULT_BASE_RATE).coerceIn(0.80f, 1.25f)
        val basePitch = prefs.getFloat(KEY_BASE_PITCH, DEFAULT_BASE_PITCH).coerceIn(0.85f, 1.20f)
        val units = KayaSpeechText.plan(text.take(3_900), relativeStyle, baseRate, basePitch)
        if (units.isEmpty()) return false

        val backend = resolveBackend(prefs)
        if (!isBackendEnabled(prefs, backend)) return false
        // Android's installed voice is selected explicitly as the simplest
        // reliable engine. KayaSpokenReply will route to it after this signal.
        if (backend == VALUE_DEVICE) return false
        if (backend == VALUE_CLOUD && isCloudQuotaCooling(app)) {
            // The previous request already received HTTP 429. Avoid another
            // slow network attempt; the caller will use device TTS fallback.
            return false
        }
        val cloudVoice = prefs.getString(KEY_CLOUD_VOICE, DEFAULT_CLOUD_VOICE) ?: DEFAULT_CLOUD_VOICE
        val trackRate = when (backend) {
            VALUE_CLOUD -> KayaCloudTts.SAMPLE_RATE
            VALUE_SARVAM -> KayaSarvamTts.SAMPLE_RATE
            VALUE_BACKEND -> 22_050
            else -> SAMPLE_RATE
        }
        val track = createTrack(trackRate) ?: return false
        stopInternal()
        val myGen: Long
        synchronized(lock) {
            generation += 1
            myGen = generation
            activeTrack = track
            playing = true
        }
        requestFocus(myGen)
        runCatching { track.play() }.onFailure {
            releaseTrack(track)
            synchronized(lock) { if (generation == myGen) { playing = false; activeTrack = null } }
            abandonFocus(myGen)
            return false
        }
        val thread = Thread({
            var completed = false
            try {
                // Cached trained voice (speaker profile + prosody MLP), loaded off the main thread.
                val neural = runCatching { KayaNeuralVoiceStore.loadCached(app) }.getOrNull()
                // Training Voice is a separate engine. Before its neural profile
                // exists, keep it usable with the base formant synthesizer; after
                // training, the profile/MLP is picked up automatically below.
                val useKayaApi = backend == VALUE_BACKEND
                val cloudKey = if (backend == VALUE_CLOUD) {
                    runCatching { SecureSecretStore(app).get("gemini.api_key") }.getOrNull()?.takeIf { it.isNotBlank() }
                } else null
                val sarvamKey = if (backend == VALUE_SARVAM) {
                    runCatching { SecureSecretStore(app).get("sarvam.api_key") }.getOrNull()?.takeIf { it.isNotBlank() }
                } else null
                val sarvamSpeaker = prefs.getString(KEY_SARVAM_VOICE, DEFAULT_SARVAM_VOICE) ?: DEFAULT_SARVAM_VOICE
                val profile = neural?.profile
                val basePitchHz = profile?.medianF0Hz ?: DEFAULT_SYNTH_PITCH
                if (backend == VALUE_SARVAM) {
                    val key = sarvamKey ?: error("Sarvam API key saved nahi hai.")
                    val fullText = units.joinToString(" ") { it.text }.take(2_500)
                    val audio = runBlocking { KayaSarvamTts.synthesize(fullText, key, sarvamSpeaker) }
                    val pcm = KayaCloudTts.resamplePcm16(audio.pcm, audio.sampleRate, trackRate)
                    if (!writePcm(track, pcm, myGen)) return@Thread
                } else for (unit in units) {
                    if (!isActive(myGen)) return@Thread
                    val synth = FormantSynth(SAMPLE_RATE).apply {
                        pitch = basePitchHz * unit.pitchMultiplier
                        speed = unit.rateMultiplier.coerceIn(0.55f, 1.35f)
                    }
                    val pcm = when {
                        useKayaApi -> {
                            val wavBytes = runBlocking {
                                KayaVoiceApiClient(app).synthesize(unit.text, "hi-IN", cloudVoice, "natural")
                            }
                            val parsed = parseBackendWav(wavBytes)
                            KayaCloudTts.resamplePcm16(parsed.first, parsed.second, trackRate)
                                .also { require(it.size >= 160) { "Kaya Backend ne valid audio nahi diya." } }
                        }
                        backend == VALUE_CLOUD -> {
                            val key = cloudKey ?: error("Cloud TTS ke liye Gemini API key missing hai.")
                            val audio = runBlocking { KayaCloudTts.synthesize(unit.text, cloudVoice, key) }
                            require(audio.pcm.size >= 160) { "Cloud TTS audio bahut chhota hai." }
                            KayaCloudTts.resamplePcm16(audio.pcm, audio.sampleRate, trackRate)
                        }
                        else -> {
                            val ownPcm = runCatching {
                                synth.synthNeural(unit.text, profile, neural?.mlp)
                            }.getOrElse { synth.synth(unit.text) }
                            // FormantSynth always emits 16 kHz PCM. Keep it at 16 kHz;
                            // never feed it into a 22.05/24 kHz AudioTrack unconverted.
                            KayaCloudTts.resamplePcm16(ownPcm, SAMPLE_RATE, trackRate)
                        }
                    }
                    if (!writePcm(track, pcm, myGen)) return@Thread
                    if (unit.pauseAfterMs > 0 && !sleepWhileActive(unit.pauseAfterMs.toLong(), myGen)) return@Thread
                }
                if (isActive(myGen)) {
                    // In MODE_STREAM, stop() lets already-written audio finish before halting.
                    runCatching { track.stop() }
                    completed = true
                }
            } catch (failure: Throwable) {
                completed = false
                val message = failure.message?.takeIf { it.isNotBlank() } ?: "Kaya voice playback fail hua."
                if (
                    backend == VALUE_CLOUD &&
                    (message.contains("429") || message.contains("quota", ignoreCase = true) ||
                        message.contains("rate limit", ignoreCase = true))
                ) {
                    // Do not hit an exhausted Gemini TTS quota on every sentence.
                    // Callers can immediately use the local Android TTS fallback.
                    prefs.edit()
                        .putLong(KEY_CLOUD_QUOTA_UNTIL, System.currentTimeMillis() + CLOUD_QUOTA_COOLDOWN_MS)
                        .apply()
                }
                main.post { if (isActive(myGen)) failed(message) }
            } finally {
                releaseTrack(track)
                abandonFocus(myGen)
                val shouldNotify = synchronized(lock) {
                    if (generation == myGen && playing) {
                        playing = false
                        activeTrack = null
                        worker = null
                        true
                    } else {
                        if (generation == myGen) {
                            playing = false
                            activeTrack = null
                            worker = null
                        }
                        completed && generation == myGen
                    }
                }
                if (completed && shouldNotify) {
                    main.post { finished() }
                }
            }
        }, "KayaOwnTts").apply { isDaemon = true }
        synchronized(lock) {
            if (generation == myGen) worker = thread else return false
        }
        thread.start()
        return true
    }

    private fun isActive(id: Long): Boolean = synchronized(lock) { playing && generation == id }

    private fun writePcm(track: AudioTrack, pcm: ShortArray, id: Long): Boolean {
        if (pcm.isEmpty()) return true
        var offset = 0
        while (offset < pcm.size) {
            if (!isActive(id)) return false
            val count = minOf(512, pcm.size - offset)
            val written = runCatching {
                track.write(pcm, offset, count, AudioTrack.WRITE_BLOCKING)
            }.getOrDefault(-1)
            if (written <= 0) return false
            offset += written
        }
        return isActive(id)
    }

    private fun sleepWhileActive(ms: Long, id: Long): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            if (!isActive(id)) return false
            val remaining = end - System.currentTimeMillis()
            if (remaining <= 0) break
            if (runCatching { Thread.sleep(minOf(remaining, 25L)) }.isFailure) return false
        }
        return isActive(id)
    }

    fun stop() {
        val id: Long
        val track: AudioTrack?
        val thread: Thread?
        val oldGeneration: Long
        synchronized(lock) {
            oldGeneration = generation
            generation += 1
            id = generation
            playing = false
            track = activeTrack
            activeTrack = null
            thread = worker
            worker = null
        }
        if (track != null) {
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.stop() }
            releaseTrack(track)
        }
        thread?.interrupt()
        abandonFocus(oldGeneration)
    }

    private fun stopInternal() = stop()

    fun release() = stop()

    private fun createTrack(sampleRate: Int = SAMPLE_RATE): AudioTrack? {
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) return null
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(audioAttributes)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(max(minBuffer * 2, 8_192))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return null
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            releaseTrack(track)
            return null
        }
        return track
    }

    private fun releaseTrack(track: AudioTrack?) {
        if (track == null) return
        runCatching { track.pause() }
        runCatching { track.flush() }
        runCatching { track.release() }
    }

    private fun requestFocus(ownerGeneration: Long) {
        val manager = audioManager ?: return
        if (focusRequest != null) {
            synchronized(lock) { focusGeneration = ownerGeneration }
            return
        }
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(audioAttributes)
            .setAcceptsDelayedFocusGain(false)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener { focus ->
                // Another app (call, navigation, media) took focus: stop speaking promptly
                // instead of talking over it or getting stuck in SPEAKING state.
                if (focus != AudioManager.AUDIOFOCUS_GAIN &&
                    focus != AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                ) {
                    stop()
                }
            }
            .build()
        runCatching { manager.requestAudioFocus(request) }
        synchronized(lock) {
            focusRequest = request
            focusGeneration = ownerGeneration
        }
    }

    private fun abandonFocus(ownerGeneration: Long) {
        val request = synchronized(lock) {
            if (focusGeneration != ownerGeneration) return
            val current = focusRequest
            focusRequest = null
            focusGeneration = null
            current
        }
        if (request != null) runCatching { audioManager?.abandonAudioFocusRequest(request) }
    }

    private fun parseBackendWav(wav: ByteArray): Pair<ShortArray, Int> {
        require(wav.size >= 44) { "Backend audio bahut chhota hai." }
        fun leInt(offset: Int): Int =
            (wav[offset].toInt() and 0xff) or
                ((wav[offset + 1].toInt() and 0xff) shl 8) or
                ((wav[offset + 2].toInt() and 0xff) shl 16) or
                ((wav[offset + 3].toInt() and 0xff) shl 24)
        val rate = leInt(24).coerceIn(8_000, 48_000)
        var dataOffset = 44
        var i = 12
        while (i + 8 <= wav.size) {
            val id = String(wav, i, 4, Charsets.US_ASCII)
            val size = leInt(i + 4)
            if (id == "data") {
                dataOffset = i + 8
                break
            }
            i += 8 + size + (size % 2)
        }
        val pcmBytes = wav.copyOfRange(dataOffset.coerceAtMost(wav.size), wav.size)
        return KayaCloudTts.bytesToPcm16(pcmBytes) to rate
    }

    companion object {
        const val VOICE_PREFS = "kayai_voice_studio"
        const val KEY_VOICE_ID = "tts_voice_id"
        const val KEY_ALLOW_NETWORK_VOICE = "tts_allow_network"
        const val KEY_BASE_RATE = "tts_base_rate"
        const val KEY_BASE_PITCH = "tts_base_pitch"
        const val KEY_BACKEND = "tts_backend"
        const val KEY_BACKEND_ENABLED = "tts_backend_enabled"
        private const val KEY_TTS_RESTORE_PREVIOUS_V1 = "tts_restore_previous_v1"

        /** Restore the pre-Shruti installed voice when an earlier rollout forced Kaya Own. */
        fun migratedDefault(current: String?, alreadyMigrated: Boolean): String {
            if (alreadyMigrated) return current ?: VALUE_DEVICE
            return when (current) {
                null, VALUE_OWN -> VALUE_DEVICE
                else -> current
            }
        }

        /** Keep the previously selected backend; never force a newly introduced TTS engine. */
        fun resolveBackend(prefs: SharedPreferences): String {
            val migrated = prefs.getBoolean(KEY_TTS_RESTORE_PREVIOUS_V1, false)
            val current = prefs.getString(KEY_BACKEND, null)
            val resolved = migratedDefault(current, migrated)
            if (!migrated) {
                prefs.edit()
                    .putString(KEY_BACKEND, resolved)
                    .putBoolean(KEY_TTS_RESTORE_PREVIOUS_V1, true)
                    .putBoolean(KEY_BACKEND_ENABLED, true)
                    .apply()
            }
            return resolved
        }

        fun isBackendEnabled(prefs: SharedPreferences, backend: String = resolveBackend(prefs)): Boolean =
            prefs.getBoolean(KEY_BACKEND_ENABLED, backend == VALUE_DEVICE)

        fun setBackendEnabled(prefs: SharedPreferences, enabled: Boolean) {
            prefs.edit().putBoolean(KEY_BACKEND_ENABLED, enabled).apply()
        }
        fun isCloudQuotaCooling(context: Context): Boolean =
            context.applicationContext.getSharedPreferences(VOICE_PREFS, Context.MODE_PRIVATE)
                .getLong(KEY_CLOUD_QUOTA_UNTIL, 0L) > System.currentTimeMillis()

        const val VALUE_OWN = "own"
        const val VALUE_CLOUD = "cloud"
        const val VALUE_SARVAM = "sarvam"
        const val VALUE_BACKEND = "backend"
        const val VALUE_DEVICE = "device"
        const val KEY_CLOUD_VOICE = "tts_cloud_voice"
        const val DEFAULT_CLOUD_VOICE = "Kore"
        const val KEY_SARVAM_VOICE = "tts_sarvam_voice"
        const val DEFAULT_SARVAM_VOICE = "simran_enhi_companion"
        private const val KEY_CLOUD_QUOTA_UNTIL = "tts_cloud_quota_until"
        private const val CLOUD_QUOTA_COOLDOWN_MS = 10 * 60 * 1000L
        const val DEFAULT_BASE_RATE = 0.94f
        const val DEFAULT_BASE_PITCH = 1.03f
        private const val SAMPLE_RATE = 16_000
        private const val DEFAULT_SYNTH_PITCH = 118f
    }
}
