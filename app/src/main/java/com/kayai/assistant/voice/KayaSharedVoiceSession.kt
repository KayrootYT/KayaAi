package com.kayai.assistant.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.kayai.assistant.ai.KayaCloudStt
import com.kayai.assistant.KayaLiveSessionState
import com.kayai.assistant.ai.KayaVoiceApiClient
import com.kayai.assistant.ai.KayAiSpeechStyle
import com.kayai.assistant.security.SecureSecretStore
import com.kayai.assistant.guardian.GuardianAutoSettings
import com.kayai.assistant.guardian.GuardianModelStore
import com.kayai.assistant.guardian.GuardianProfileStore
import com.kayai.assistant.guardian.GuardianRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** Result of a single voice command execution; [null] from a responder means "ignore utterance". */
data class KayaVoiceReply(
    val speech: String,
    val style: KayAiSpeechStyle = KayAiSpeechStyle.NEUTRAL,
    val displayText: String = speech,
    val trace: String = "",
    /** False when another screen (e.g. Agent Room) is speaking the answer itself. */
    val speak: Boolean = true,
)

/**
 * Shared live voice session for Jarvis (in-app) and the Maya floating overlay.
 *
 * Owns exactly one microphone capture ([KayAiLiveAudioVad]), one own-STT model handle
 * (Kaya CTC), one own-TTS engine ([KayaOwnTtsEngine]) and the generation-guarded state
 * machine ([KayaVoiceSessionCore]).
 *
 * Interruption flow:
 *  - echo-gated VAD detects real user speech over TTS -> TTS stops immediately, AI job is
 *    cancelled, state flashes [KayaVoiceState.INTERRUPTED], then a fresh listening turn starts;
 *  - user speech while THINKING cancels the HTTP request (socket disconnect) and starts a
 *    fresh listening turn;
 *  - mic taps are debounced; taps in THINKING/SPEAKING/INTERRUPTED stop output and restart
 *    listening; taps in LISTENING stop the session;
 *  - every callback carries a turn id and stale results are dropped.
 */
class KayaSharedVoiceSession(
    context: Context,
    private val onState: (KayaVoiceState) -> Unit,
    private val onRecognized: (String) -> Unit = {},
    private val onReply: (KayaVoiceReply) -> Unit = {},
    private val onError: (String?) -> Unit = {},
    private val onUnclear: () -> Unit = {},
    private val onIdleTimeout: () -> Unit = {},
    private val onTranscriptionError: (String) -> Unit = {},
    private val onLevel: (Float) -> Unit = {},
    private val onSpeechDetected: () -> Unit = {},
    private val onSpeakerIdentified: (String?, String?) -> Unit = { _, _ -> },
    private val responder: suspend (String) -> KayaVoiceReply?,
) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val core = KayaVoiceSessionCore()
    private val tapPolicy = KayaMicTapPolicy()
    private val tts = KayaOwnTtsEngine(app)

    @Volatile private var active = false
        set(value) {
            if (field != value) openSessions.addAndGet(if (value) 1 else -1)
            field = value
        }
    @Volatile private var released = false
    @Volatile private var activeJob: Job? = null
    @Volatile private var transcriptionJob: Job? = null
    private var startingJob: Job? = null
    private var activeModel: KayaAcousticModel? = null
    @Volatile private var activeConformer: KayaConformerAsr? = null
    @Volatile private var activeOnnx: KayaOnnxAsr? = null
    @Volatile private var activeSherpa: KayaSherpaAsr? = null
    @Volatile private var useWhisperModel: Boolean = false
    @Volatile private var cloudSttKey: String? = null
    @Volatile private var kayaApiSttEnabled: Boolean = false
    private var vad: KayAiLiveAudioVad? = null
    private var pendingManual: Pair<String, String?>? = null

    private var listeningTimeoutRunnable: Runnable? = null
    private var callAudioMonitor: KayaCallAudioMonitor? = null
    @Volatile private var callAudioPaused = false
    @Volatile private var captureConfigurationReady = false

    private fun ensureCallAudioMonitor(): Boolean {
        if (callAudioMonitor != null) return callAudioMonitor?.isCallAudioBusy != true
        val monitor = KayaCallAudioMonitor(app) { busy ->
            if (!active || released) return@KayaCallAudioMonitor
            if (busy) pauseForCallAudio() else resumeAfterCallAudio()
        }
        callAudioMonitor = monitor
        val busy = monitor.start()
        if (busy) {
            monitor.close()
            callAudioMonitor = null
        }
        return !busy
    }

    private fun pauseForCallAudio() {
        if (!active || released || callAudioPaused) return
        callAudioPaused = true
        cancelListeningTimeout()
        main.removeCallbacks(relistenRunnable)
        activeJob?.cancel()
        activeJob = null
        transcriptionJob?.cancel()
        transcriptionJob = null
        tts.stop()
        val capture = vad
        vad = null
        runCatching { capture?.stop() }
        core.stop()
        KayaVoiceAmplitude.publish(0f)
        KayaLiveSessionState.micLevel = 0f
        onState(KayaVoiceState.IDLE)
    }

    private fun resumeAfterCallAudio() {
        if (!active || released || !callAudioPaused) return
        callAudioPaused = false
        if (captureConfigurationReady && vad == null) beginCapture(activeModel)
    }

    private fun armListeningTimeout(turn: KayaVoiceTurn?) {
        listeningTimeoutRunnable?.let { main.removeCallbacks(it) }
        if (turn == null) return
        val runnable = Runnable {
            if (!active || released) return@Runnable
            if (core.onListeningTimeout(turn)) {
                // No speech for a long while: stop waiting (screen no longer sticks on LISTENING).
                onState(KayaVoiceState.IDLE)
                onIdleTimeout()
            }
        }
        listeningTimeoutRunnable = runnable
        main.postDelayed(runnable, LISTENING_TIMEOUT_MS)
    }

    private fun cancelListeningTimeout() {
        listeningTimeoutRunnable?.let { main.removeCallbacks(it) }
        listeningTimeoutRunnable = null
    }

    private val relistenRunnable = Runnable {
        if (!active || released) return@Runnable
        if (core.state() == KayaVoiceState.INTERRUPTED) {
            val turn = core.listenAfterInterrupt()
            onState(KayaVoiceState.LISTENING)
            armListeningTimeout(turn)
        }
    }

    @Volatile private var lastProgressSpeechAt = 0L

    /** Short throttled step narration during an autonomous screen mission. */
    fun speakProgress(text: String) {
        if (!active || released || text.isBlank()) return
        // Never narrate permission/settings/warning/retry chatter mid-task; only
        // real affirmative actions ("khol rahi hoon", "tap kar rahi hoon", ...).
        val lower = text.lowercase()
        if (listOf(
                "permission", "accessibility", "blocked", "error", "fail", "wait",
                "off hai", "nahi mila", "nahi hua", "nahi ho", "mat karo", "settings",
                "soch rahi", "confirmation chahiye", "agla"
            ).any { it in lower }
        ) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastProgressSpeechAt < 2_400L) return
        lastProgressSpeechAt = now
        runCatching {
            tts.stop()
            tts.speak(text.take(90), KayAiSpeechStyle.NEUTRAL, finished = {}, failed = {})
        }
    }

    fun isActive(): Boolean = active

    fun state(): KayaVoiceState = core.state()

    /**
     * Opens the microphone and loads the verified active Kaya model off the main thread.
     * Shows an explicit error (never falls back to Android SpeechRecognizer) when the
     * microphone permission or trained model is missing.
     */
    fun start(): Boolean {
        if (released) return false
        if (active) {
            if (callAudioPaused) return true
            // Capture is running but the turn timed out to IDLE: open a fresh listening turn.
            if (core.state() == KayaVoiceState.IDLE || core.state() == KayaVoiceState.ERROR) {
                core.clearError()
                val turn = core.startListening()
                onState(KayaVoiceState.LISTENING)
                armListeningTimeout(turn)
            }
            return true
        }
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            failSession("Microphone permission chahiye.")
            return false
        }
        // Never open the microphone or speak over an active phone call.
        val inCall = runCatching {
            val tm = app.getSystemService(Context.TELEPHONY_SERVICE) as? android.telephony.TelephonyManager
            tm?.callState != android.telephony.TelephonyManager.CALL_STATE_IDLE
        }.getOrDefault(false)
        // Observe live call/audio-mode changes without requesting READ_PHONE_STATE.
        if (!ensureCallAudioMonitor()) {
            failSession("Phone call ya voice call chal rahi hai — Kaya mic call khatam hone par resume hogi.")
            return false
        }
        // Retain the legacy telephony check as an additional initial guard.
        val inCall = runCatching {
            val tm = app.getSystemService(Context.TELEPHONY_SERVICE) as? android.telephony.TelephonyManager
            tm?.callState != android.telephony.TelephonyManager.CALL_STATE_IDLE
        }.getOrDefault(false)
        if (inCall) {
            callAudioMonitor?.close()
            callAudioMonitor = null
            failSession("Phone call chal raha hai — Kaya mic abhi band rahegi.")
            return false
        }
        captureConfigurationReady = false
        callAudioPaused = false
        active = true
        core.clearError()
        startingJob?.cancel()
        startingJob = scope.launch {
            useWhisperModel = false
            if (KayaSttBackend.read(app) == KayaSttBackend.KAYA_API) {
                val health = withContext(Dispatchers.IO) {
                    try {
                        Result.success(KayaVoiceApiClient(app).health())
                    } catch (failure: Throwable) {
                        Result.failure<org.json.JSONObject>(failure)
                    }
                }
                if (!active || released) return@launch
                val result = health.getOrNull()
                if (result == null) {
                    failSession(health.exceptionOrNull()?.message ?: "Kaya API connect nahi hua.")
                } else if (!result.optBoolean("asr_ready", false)) {
                    failSession("Kaya API connected hai, lekin server par ASR model load nahi hai.")
                } else {
                    cloudSttKey = null
                    kayaApiSttEnabled = true
                    beginCapture(null)
                }
                return@launch
            }
            kayaApiSttEnabled = false
            if (KayaSttBackend.isCloud(app)) {
                val key = withContext(Dispatchers.IO) {
                    runCatching { SecureSecretStore(app).get("gemini.api_key") }.getOrNull()
                }?.takeIf { it.isNotBlank() }
                if (!active || released) return@launch
                if (key == null) {
                    failSession("Cloud voice ke liye Gemini API key chahiye. Settings mein Gemini key daalo, ya apna model train karke Activate karo.")
                } else {
                    cloudSttKey = key
                    beginCapture(null)
                }
                return@launch
            }
            cloudSttKey = null
            if (KayaSttBackend.isWhisper(app)) {
                val ready = withContext(Dispatchers.IO) {
                    runCatching { KayaWhisperModelManager.get(app).ensureLoadedForUse() }.getOrDefault(false)
                }
                if (!active || released) return@launch
                if (!ready) {
                    failSession("Offline Voice Model active nahi hai. Settings > Voice Model se Whisper Tiny download karke Apply karo.")
                } else {
                    useWhisperModel = true
                    beginCapture(null)
                }
                return@launch
            }
            val ownUsable = withContext(Dispatchers.IO) {
                runCatching { com.kayai.assistant.voice.KayaModelStore(app).hasUsableActiveModel() }.getOrDefault(false)
            }
            if (!active || released) return@launch
            if (!ownUsable) {
                failSession("Apna (inbuilt) model Under Training hai - trained + activate kiya hua model nahi mila, isliye ye abhi DISABLED hai. Pehle My Models mein trained model Activate karo, ya Voice Studio > Online AI Models mein Google Gemini Cloud ko khud select karo. Automatic cloud fallback nahi hoga.")
                return@launch
            }
            val sherpaResult = withContext(Dispatchers.IO) {
                runCatching { KayaModelStore(app).loadActiveSherpa() }.getOrNull()
            }
            if (!active || released) return@launch
            if (sherpaResult != null) {
                activeSherpa = sherpaResult
                beginCapture(null)
                return@launch
            }
            val onnxResult = withContext(Dispatchers.IO) {
                runCatching { KayaModelStore(app).loadActiveOnnx() }.getOrNull()
            }
            if (!active || released) return@launch
            if (onnxResult != null) {
                activeOnnx = onnxResult
                beginCapture(null)
                return@launch
            }
            val conformerResult = withContext(Dispatchers.IO) {
                runCatching { KayaModelStore(app).loadActiveConformer() }.getOrNull()
            }
            if (!active || released) return@launch
            if (conformerResult != null) {
                activeConformer = conformerResult
                beginCapture(null)
                return@launch
            }
            val modelResult = withContext(Dispatchers.IO) {
                runCatching {
                    KayaModelStore(app).loadActiveTrainedModel()
                        ?: error(KayaLiveRecognitionRouter.ERROR_NO_MODEL)
                }
            }
            if (!active || released) return@launch
            modelResult.onSuccess { model -> beginCapture(model) }
                .onFailure { error -> failSession(error.message ?: "Kaya model load nahi hua.") }
        }
        return true
    }

    private fun beginCapture(model: KayaAcousticModel?) {
        if (!active || released) return
        activeModel = model
        captureConfigurationReady = true
        if (callAudioMonitor?.isCallAudioBusy == true) {
            callAudioPaused = true
            return
        }
        callAudioPaused = false
        val capture = KayAiLiveAudioVad(
            context = app,
            onState = {},
            onError = { message ->
                main.post { if (active && !released) failSession("Microphone error: $message") }
            },
            onSpeechStart = { handleSpeechStart() },
            onPcmUtterance = { pcm -> main.post { handleUtterance(pcm) } },
            onBargeIn = { interruptForNewSpeech() },
            onLevel = { level ->
                KayaVoiceAmplitude.publish(level)
                KayaLiveSessionState.micLevel = level.coerceIn(0f, 1f)
                main.post { if (!released) onLevel(level) }
            },
        )
        vad = capture
        val started = runCatching { capture.start() }
        if (started.isFailure) {
            vad = null
            failSession(started.exceptionOrNull()?.message ?: "Microphone start nahi hua.")
            return
        }
        val listenTurn = core.startListening()
        onState(KayaVoiceState.LISTENING)
        armListeningTimeout(listenTurn)
        val manual = pendingManual
        pendingManual = null
        if (manual != null) runManualOnMain(manual.first, manual.second)
    }

    /** Debounced mic tap shared by Jarvis UI and overlay orb. */
    fun onMicTap(): KayaMicTapAction {
        if (released) return KayaMicTapAction.IGNORED
        val action = tapPolicy.decide(core.state(), SystemClock.elapsedRealtime())
        when (action) {
            KayaMicTapAction.START_LISTENING -> start()
            KayaMicTapAction.STOP -> stop()
            KayaMicTapAction.INTERRUPT_AND_LISTEN -> interruptAndListen()
            KayaMicTapAction.IGNORED -> Unit
        }
        return action
    }

    /** Stops current output/thinking and immediately opens a fresh listening turn. */
    fun interruptAndListen() {
        if (released) return
        when (core.state()) {
            KayaVoiceState.IDLE, KayaVoiceState.ERROR -> start()
            KayaVoiceState.LISTENING -> Unit
            KayaVoiceState.INTERRUPTED -> {
                main.removeCallbacks(relistenRunnable)
                relistenRunnable.run()
            }
            KayaVoiceState.THINKING, KayaVoiceState.SPEAKING -> interruptForNewSpeech()
        }
    }

    /** Submits a typed/preset command through the same session; starts the mic if needed. */
    fun submitManual(command: String, label: String? = null): Boolean {
        if (command.isBlank() || released) return false
        if (!active || vad == null) {
            pendingManual = command to label
            val ok = start()
            if (!ok) pendingManual = null
            return ok
        }
        runManualOnMain(command, label)
        return true
    }

    private fun runManualOnMain(command: String, label: String?) {
        if (!active || released) return
        cancelListeningTimeout()
        main.removeCallbacks(relistenRunnable)
        activeJob?.cancel()
        activeJob = null
        transcriptionJob?.cancel()
        transcriptionJob = null
        tts.stop()
        runCatching { vad?.setTtsActive(false) }
        runCatching { vad?.setProcessing(false) }
        core.interrupt()
        val turn = core.listenAfterInterrupt()
        if (!core.acceptFinalTranscript(turn, command)) return
        onRecognized(label ?: command)
        onState(KayaVoiceState.THINKING)
        executeCommand(turn, command)
    }

    @Synchronized
    private fun interruptForNewSpeech() {
        if (released) return
        cancelListeningTimeout()
        val state = core.state()
        if (state != KayaVoiceState.THINKING && state != KayaVoiceState.SPEAKING) return
        activeJob?.cancel()
        activeJob = null
        transcriptionJob?.cancel()
        transcriptionJob = null
        tts.stop()
        runCatching { vad?.setTtsActive(false) }
        runCatching { vad?.setProcessing(false) }
        core.interrupt()
        main.post {
            if (!active || released) return@post
            if (core.state() == KayaVoiceState.INTERRUPTED) {
                onState(KayaVoiceState.INTERRUPTED)
                main.removeCallbacks(relistenRunnable)
                main.postDelayed(relistenRunnable, RELISTEN_DELAY_MS)
            }
        }
    }

    private fun handleSpeechStart() {
        if (!active || released) return
        val state = core.state()
        if (state == KayaVoiceState.THINKING || state == KayaVoiceState.SPEAKING) {
            interruptForNewSpeech()
        } else if (state == KayaVoiceState.LISTENING) {
            armListeningTimeout(core.currentTurn())
            main.post { if (active && !released) onSpeechDetected() }
        } else if ((state == KayaVoiceState.IDLE || state == KayaVoiceState.ERROR) && vad != null) {
            // Capture is still running after the 25 s listening timeout moved the
            // core to IDLE. Fresh speech must revive a listening turn here instead
            // of being silently dropped until the next mic tap.
            core.clearError()
            val turn = core.startListening()
            main.post {
                if (active && !released) {
                    onState(KayaVoiceState.LISTENING)
                    onSpeechDetected()
                }
            }
            armListeningTimeout(turn)
        }
    }

    private fun handleUtterance(pcm: ShortArray) {
        if (!active || released) return
        var state = core.state()
        if (state == KayaVoiceState.THINKING || state == KayaVoiceState.SPEAKING) {
            interruptForNewSpeech()
            main.removeCallbacks(relistenRunnable)
            val newTurn = core.listenAfterInterrupt()
            onState(KayaVoiceState.LISTENING)
            armListeningTimeout(newTurn)
        } else if (state == KayaVoiceState.INTERRUPTED) {
            main.removeCallbacks(relistenRunnable)
            val newTurn = core.listenAfterInterrupt()
            onState(KayaVoiceState.LISTENING)
            armListeningTimeout(newTurn)
        } else if ((state == KayaVoiceState.IDLE || state == KayaVoiceState.ERROR) && vad != null) {
            // Same revival as handleSpeechStart: the mic never stopped after a
            // listening timeout, so a completed utterance opens a fresh turn.
            core.clearError()
            val newTurn = core.startListening()
            onState(KayaVoiceState.LISTENING)
            armListeningTimeout(newTurn)
        }
        state = core.state()
        if (state != KayaVoiceState.LISTENING) return
        val turn = core.currentTurn() ?: return
        val model = activeModel
        val conformer = activeConformer
        val onnxModel = activeOnnx
        val sherpaModel = activeSherpa
        val whisperModel = useWhisperModel
        val cloudKey = cloudSttKey
        val useKayaApi = kayaApiSttEnabled
        if (model == null && cloudKey == null && !useKayaApi && conformer == null && onnxModel == null && sherpaModel == null && !whisperModel) return
        // Show THINKING while transcription runs (cloud can take seconds) instead of
        // the screen sitting on LISTENING with no feedback. Core state stays LISTENING
        // until a transcript is accepted, so turn guards still work.
        cancelListeningTimeout()
        onState(KayaVoiceState.THINKING)
        transcriptionJob = scope.launch {
            // Reuse this exact live 16 kHz mono utterance for speaker ID; no second
            // recording, manual Identify button, or audio upload is involved.
            // Guardian only runs when a model is installed AND at least one profile is enrolled;
            // otherwise the UI must not show a misleading "unknown voice" status.
            val guardianModel = GuardianAutoSettings.selectedModel(app)
            val guardianActive = GuardianAutoSettings.isEnabled(app) && runCatching {
                GuardianModelStore(app).isInstalled(guardianModel) &&
                    GuardianProfileStore(app).list(guardianModel.id).isNotEmpty()
            }.getOrDefault(false)
            val speakerResult = if (!guardianActive) null else withContext(Dispatchers.Default) {
                try {
                    val enrolled = GuardianProfileStore(app).list(guardianModel.id)
                    if (enrolled.isEmpty()) return@withContext null
                    val audio = FloatArray(pcm.size) { index -> pcm[index].toFloat() / 32768f }
                    GuardianRuntime.engine(app, guardianModel).identify(audio, enrolled)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null // Guardian unavailable must never break ordinary ASR.
                }
            }
            if (!active || released || !core.isCurrent(turn) || core.state() != KayaVoiceState.LISTENING) return@launch
            if (!guardianActive) {
                onSpeakerIdentified("", null)
            } else if (speakerResult != null && speakerResult.accepted && !speakerResult.tie) {
                onSpeakerIdentified(speakerResult.best.profile.name, speakerResult.best.profile.role)
            } else {
                onSpeakerIdentified(null, null)
            }
            val detailResult = withContext(Dispatchers.Default) {
                runCatching {
                    when {
                        useKayaApi -> {
                            val wav = KayaCloudStt.buildWav(pcm)
                            val apiText = withTimeoutOrNull(CLOUD_STT_TIMEOUT_MS) {
                                KayaVoiceApiClient(app).transcribe(wav, "audio/wav", "hi-IN", "live-utterance.wav")
                            }?.trim() ?: error("Kaya API STT timeout hua.")
                            KayaAcousticModel.Detail(
                                text = apiText,
                                confidence = if (KayaTextSanity.isPlausible(apiText)) 0.9f else 0.1f,
                                frames = pcm.size / 160,
                            )
                        }
                        cloudKey != null -> {
                            val cloudText = withTimeoutOrNull(CLOUD_STT_TIMEOUT_MS) {
                                KayaCloudStt.transcribePcm(pcm, cloudKey) { partial ->
                                    val clean = partial.trim()
                                    if (clean.isNotEmpty()) {
                                        main.post {
                                            if (active && !released && core.isCurrent(turn) &&
                                                core.state() == KayaVoiceState.LISTENING
                                            ) onRecognized(clean)
                                        }
                                    }
                                }
                            }?.trim() ?: error("Cloud sunne mein time lag gaya (internet/model check karo).")
                            KayaAcousticModel.Detail(
                                text = cloudText,
                                confidence = if (KayaTextSanity.isPlausible(cloudText)) 0.9f else 0.1f,
                                frames = pcm.size / 160,
                            )
                        }
                        whisperModel -> {
                            KayaWhisperModelManager.get(app).transcribePcm(pcm)
                                .let { KayaAcousticModel.Detail(it.text, it.confidence, it.frames) }
                        }
                        sherpaModel != null -> {
                            sherpaModel.transcribePcm(pcm).let { KayaAcousticModel.Detail(it.text, it.confidence, it.frames) }
                        }
                        onnxModel != null -> {
                            val features = KayaLogMelFrontend.extractFromPcm16(pcm)
                            if (features.isEmpty()) KayaAcousticModel.Detail("", 0f, 0)
                            else onnxModel.transcribeDetailed(features).let { KayaAcousticModel.Detail(it.text, it.confidence, it.frames) }
                        }
                        conformer != null -> {
                            val features = KayaLogMelFrontend.extractFromPcm16(pcm)
                            if (features.isEmpty()) KayaAcousticModel.Detail("", 0f, 0)
                            else conformer.transcribeDetailed(features).let { KayaAcousticModel.Detail(it.text, it.confidence, it.frames) }
                        }
                        else -> model?.let { KayaLiveRecognitionRouter.transcribePcm16(it, pcm) }
                            ?: KayaAcousticModel.Detail("", 0f, 0)
                    }
                }
            }
            if (!active || released || !core.isCurrent(turn) || core.state() != KayaVoiceState.LISTENING) {
                return@launch
            }
            val detail = detailResult.getOrNull()
            if (detail == null) {
                runCatching { vad?.setProcessing(false) }
                onTranscriptionError(
                    detailResult.exceptionOrNull()?.message?.take(160) ?: "Awaaz sunne mein dikkat hui."
                )
                onState(KayaVoiceState.LISTENING)
                armListeningTimeout(turn)
                return@launch
            }
            val text = detail.text.trim()
            // Reject silence/noise/low-confidence CTC junk so only complete utterances count,
            // but tell the UI instead of silently ignoring the user.
            if (KayaAsrGate.isUnclear(text, detail.confidence, detail.frames) ||
                !KayaTextSanity.isPlausible(text, model?.lexiconWords ?: conformer?.lexiconWords ?: onnxModel?.lexiconWords ?: sherpaModel?.lexiconWords ?: emptySet())
            ) {
                // Low confidence OR character-soup output from a weak model: never act on it.
                runCatching { vad?.setProcessing(false) }
                onUnclear()
                onState(KayaVoiceState.LISTENING)
                armListeningTimeout(turn)
                return@launch
            }
            if (!core.acceptFinalTranscript(turn, text)) {
                runCatching { vad?.setProcessing(false) }
                return@launch
            }
            onRecognized(text)
            onState(KayaVoiceState.THINKING)
            executeCommand(turn, text)
        }.also { job -> job.invokeOnCompletion { if (transcriptionJob === job) transcriptionJob = null } }
    }

    private fun executeCommand(turn: KayaVoiceTurn, command: String) {
        activeJob?.cancel()
        activeJob = scope.launch {
            try {
                // A spoken stop/cancel is a voice-session control command, not a prompt
                // for the AI provider. Return directly to listening without speaking
                // another response or invoking phone actions/tools.
                if (com.kayai.assistant.ai.KayaAgentLoop.isInterruptCommand(command)) {
                    runCatching { com.kayai.assistant.ai.KayaScreenTaskState.cancel() }
                    runCatching { com.kayai.assistant.ai.KayaScreenTaskState.persist(app) }
                    com.kayai.assistant.ai.KayaAgentNarration.clear()
                    runCatching { vad?.setProcessing(false) }
                    core.interrupt()
                    val listenTurn = core.listenAfterInterrupt()
                    onState(KayaVoiceState.LISTENING)
                    armListeningTimeout(listenTurn)
                    return@launch
                }
                val reply = try {
                    withTimeout(COMMAND_TIMEOUT_MS) { responder(command) }
                } catch (timeout: TimeoutCancellationException) {
                    if (active && !released && core.isCurrent(turn) && core.state() == KayaVoiceState.THINKING) {
                        failSession("AI jawab dene mein bahut der laga. Dobara mic tap karke try karo.")
                    }
                    return@launch
                }
                if (!active || released || !core.isCurrent(turn) || core.state() != KayaVoiceState.THINKING) {
                    return@launch
                }
                if (reply == null) {
                    // Responder ignored the utterance (e.g. wake phrase not armed): resume listening.
                    runCatching { vad?.setProcessing(false) }
                    core.interrupt()
                    if (active && !released && core.state() == KayaVoiceState.INTERRUPTED) {
                        val newTurn = core.listenAfterInterrupt()
                        onState(KayaVoiceState.LISTENING)
                        armListeningTimeout(newTurn)
                    }
                    return@launch
                }
                val speech = reply.speech.trim().ifBlank { reply.displayText.trim() }
                if (speech.isBlank()) {
                    failSession("AI reply khali tha.")
                    return@launch
                }
                val resolved = if (reply.speech.isBlank()) reply.copy(speech = speech) else reply
                onReply(resolved)
                if (!core.acceptAiResult(turn, speech)) return@launch
                if (!resolved.speak) {
                    runCatching { vad?.setProcessing(false) }
                    core.finishSpeaking(turn)
                    onState(KayaVoiceState.IDLE)
                    return@launch
                }
                val voicePrefs = app.getSharedPreferences(KayaOwnTtsEngine.VOICE_PREFS, Context.MODE_PRIVATE)
                val selectedBackend = KayaOwnTtsEngine.resolveBackend(voicePrefs)
                if (!KayaOwnTtsEngine.isBackendEnabled(voicePrefs, selectedBackend)) {
                    runCatching { vad?.setProcessing(false) }
                    core.finishSpeaking(turn)
                    onState(KayaVoiceState.IDLE)
                    return@launch
                }
                // A call may have started while the brain was thinking: never talk over it.
                // Use explicit call state values for robustness; CI test env may return non-IDLE
                // falsely. Only treat ringing/offhook as "call active".
                val callStarted = runCatching {
                    val tm = app.getSystemService(Context.TELEPHONY_SERVICE) as? android.telephony.TelephonyManager
                    val state = tm?.callState
                    state == android.telephony.TelephonyManager.CALL_STATE_RINGING ||
                        state == android.telephony.TelephonyManager.CALL_STATE_OFFHOOK
                }.getOrDefault(false)
                if (callStarted) {
                    runCatching { vad?.setProcessing(false) }
                    core.finishSpeaking(turn)
                    onState(KayaVoiceState.IDLE)
                    return@launch
                }
                onState(KayaVoiceState.SPEAKING)
                runCatching { vad?.setTtsActive(true) }
                val started = tts.speak(
                    resolved.speech,
                    resolved.style,
                    applyProfileOffset = true,
                    finished = { main.post { onTtsFinished(turn) } },
                    failed = { message ->
                        main.post {
                            if (active && !released && core.isCurrent(turn)) {
                                // Restore the previously working installed voice if the
                                // selected engine fails; do not switch to the Shruti model.
                                tts.stop()
                                scope.launch {
                                    val fallbackSpoken = KayaSpokenReply.speakDeviceOnly(app, resolved.speech, resolved.style)
                                    main.post {
                                        if (!active || released || !core.isCurrent(turn)) return@post
                                        runCatching { vad?.setTtsActive(false) }
                                        if (fallbackSpoken) onTtsFinished(turn)
                                        else failSession("Purani installed voice bhi start nahi hui: $message")
                                    }
                                }
                            }
                        }
                    }
                )
                if (!started) {
                    runCatching { vad?.setTtsActive(false) }
                    scope.launch {
                        val fallbackSpoken = KayaSpokenReply.speakDeviceOnly(app, resolved.speech, resolved.style)
                        if (!active || released || !core.isCurrent(turn)) return@launch
                        if (fallbackSpoken) onTtsFinished(turn)
                        else failSession("Purani installed voice start nahi hui.")
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Throwable) {
                if (active && !released && core.isCurrent(turn) && core.state() == KayaVoiceState.THINKING) {
                    failSession(e.message ?: "Jawab nahi mila.")
                }
            }
        }
    }

    private fun onTtsFinished(turn: KayaVoiceTurn) {
        if (released) return
        if (!core.finishSpeaking(turn)) return
        runCatching { vad?.setTtsActive(false) }
        runCatching { vad?.setProcessing(false) }
        if (!active) {
            onState(KayaVoiceState.IDLE)
            return
        }
        val listenTurn = core.startListening()
        onState(KayaVoiceState.LISTENING)
        armListeningTimeout(listenTurn)
    }

    fun stop() {
        if (released) return
        active = false
        callAudioMonitor?.close()
        callAudioMonitor = null
        callAudioPaused = false
        captureConfigurationReady = false
        KayaVoiceAmplitude.publish(0f)
        KayaLiveSessionState.micLevel = 0f
        startingJob?.cancel()
        startingJob = null
        pendingManual = null
        cancelListeningTimeout()
        main.removeCallbacks(relistenRunnable)
        activeJob?.cancel()
        activeJob = null
        transcriptionJob?.cancel()
        transcriptionJob = null
        tts.stop()
        val capture = vad
        vad = null
        runCatching { capture?.stop() }
        activeModel = null
        activeConformer = null
        activeOnnx = null
        activeSherpa = null
        useWhisperModel = false
        cloudSttKey = null
        kayaApiSttEnabled = false
        core.stop()
        onState(KayaVoiceState.IDLE)
    }

    private fun failSession(message: String?) {
        active = false
        callAudioMonitor?.close()
        callAudioMonitor = null
        callAudioPaused = false
        captureConfigurationReady = false
        KayaVoiceAmplitude.publish(0f)
        KayaLiveSessionState.micLevel = 0f
        startingJob?.cancel()
        startingJob = null
        pendingManual = null
        cancelListeningTimeout()
        main.removeCallbacks(relistenRunnable)
        activeJob?.cancel()
        activeJob = null
        transcriptionJob?.cancel()
        transcriptionJob = null
        tts.stop()
        val capture = vad
        vad = null
        runCatching { capture?.stop() }
        activeModel = null
        activeConformer = null
        activeOnnx = null
        runCatching { activeSherpa?.close() }
        activeSherpa = null
        useWhisperModel = false
        cloudSttKey = null
        kayaApiSttEnabled = false
        core.fail()
        runCatching { com.kayai.assistant.ai.KayaScreenTaskState.finish(false); com.kayai.assistant.ai.KayaScreenTaskState.persist(app) }
        onState(KayaVoiceState.ERROR)
        val raw = message.orEmpty()
        val friendly = when {
            raw.contains("503") || raw.contains("high demand", ignoreCase = true) || raw.contains("overloaded", ignoreCase = true) ->
                "AI provider abhi busy hai. Thoda ruk kar mic tap karo ya dobara bolo."
            raw.contains("429") || raw.contains("quota", ignoreCase = true) || raw.contains("rate limit", ignoreCase = true) ->
                "Voice API limit ya quota abhi reachable nahi hai. Thoda ruk kar dobara try karo."
            else -> raw.ifBlank { "Voice session error." }
        }
        onError(friendly)
    }

    fun release() {
        if (released) return
        stop()
        released = true
        tts.release()
        scope.cancel()
    }

    companion object {
        private val openSessions = java.util.concurrent.atomic.AtomicInteger(0)

        /** True while any live voice session holds the microphone. */
        fun isAnySessionOpen(): Boolean = openSessions.get() > 0

        private const val RELISTEN_DELAY_MS = 140L
        private const val LISTENING_TIMEOUT_MS = 60_000L
        private const val CLOUD_STT_TIMEOUT_MS = 45_000L
        private const val COMMAND_TIMEOUT_MS = 260_000L
    }
}
