package com.kayai.assistant.voice

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.kayai.assistant.MainActivity
import com.kayai.assistant.ai.KayaCloudStt
import com.kayai.assistant.ai.KayaVoiceApiClient
import com.kayai.assistant.security.SecureSecretStore
import com.kayai.assistant.WakeSignal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Always-on "Hey Kaya" listener powered only by Kaya's own VAD + active trained CTC model.
 * Android SpeechRecognizer is not used and never acts as a fallback: if no verified active
 * model is available the service stops with an explicit message.
 */
class WakeWordService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var wakeWordGate: KayAiWakeWordGate
    private var vad: KayAiLiveAudioVad? = null
    private var model: KayaAcousticModel? = null
    @Volatile private var cloudKey: String? = null
    @Volatile private var kayaApiEnabled: Boolean = false
    @Volatile private var conformer: KayaConformerAsr? = null
    @Volatile private var onnxModel: KayaOnnxAsr? = null
    @Volatile private var sherpaModel: KayaSherpaAsr? = null
    @Volatile private var whisperModel: Boolean = false
    private var running = false
    private val busy = AtomicBoolean(false)
    private var callAudioMonitor: KayaCallAudioMonitor? = null
    @Volatile private var pausedForCallAudio = false

    private fun pauseForCallAudio() {
        if (!running) return
        pausedForCallAudio = true
        // Do not clear busy while an in-flight ASR job is still running; its finally block
        // releases the gate so resumed capture cannot run two wake transcriptions at once.
        val capture = vad
        vad = null
        runCatching { capture?.stop() }
    }

    override fun onCreate() {
        super.onCreate()
        wakeWordGate = KayAiWakeWordGate.forContext(this)
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "KayAI listening", NotificationManager.IMPORTANCE_LOW)
            channel.setShowBadge(false)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            getSharedPreferences("kayai_voice_state", Context.MODE_PRIVATE)
                .edit().putBoolean("enabled", false).apply()
            shutDown()
            stopSelf()
            return START_NOT_STICKY
        }
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("KayaAi sun rahi hai")
            .setContentText("\"Hey Kaya\" boliye (Kaya own model)")
            .setContentIntent(open)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    NOTIFICATION_ID, notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (failure: Exception) {
            showTapToStart(this)
            stopSelf()
            return START_NOT_STICKY
        }
        getSharedPreferences("kayai_voice_state", Context.MODE_PRIVATE)
            .edit().putBoolean("enabled", true).remove("last_error").apply()

        if (running) return START_STICKY
        running = true
        isActive = true
        callAudioMonitor?.close()
        callAudioMonitor = KayaCallAudioMonitor(this) { callBusy ->
            handler.post {
                if (!running) return@post
                if (callBusy) pauseForCallAudio()
                else if (pausedForCallAudio) resumeWhenMicFree()
            }
        }.also { monitor ->
            pausedForCallAudio = monitor.start()
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            reportErrorAndStop("Wake word ke liye microphone permission chahiye.")
            return START_NOT_STICKY
        }
        scope.launch {
            whisperModel = false
            if (KayaSttBackend.read(this@WakeWordService) == KayaSttBackend.KAYA_API) {
                val health = withContext(Dispatchers.IO) {
                    try {
                        Result.success(KayaVoiceApiClient(this@WakeWordService).health())
                    } catch (failure: Throwable) {
                        Result.failure<org.json.JSONObject>(failure)
                    }
                }
                if (!running) return@launch
                if (health.getOrNull()?.optBoolean("asr_ready", false) != true) {
                    reportErrorAndStop(health.exceptionOrNull()?.message ?: "Kaya API connected hai, lekin server par ASR model load nahi hai.")
                } else {
                    kayaApiEnabled = true
                    beginCapture(null)
                }
                return@launch
            }
            if (KayaSttBackend.isWhisper(this@WakeWordService)) {
                val ready = withContext(Dispatchers.IO) {
                    runCatching { KayaWhisperModelManager.get(this@WakeWordService).ensureLoadedForUse() }
                        .getOrDefault(false)
                }
                if (!running) return@launch
                if (!ready) {
                    reportErrorAndStop("Offline Voice Model active nahi hai. Settings > Voice Model se download karke Apply karo.")
                } else {
                    whisperModel = true
                    beginCapture(null)
                }
                return@launch
            }
            if (KayaSttBackend.isCloud(this@WakeWordService)) {
                val key = withContext(Dispatchers.IO) {
                    runCatching { SecureSecretStore(this@WakeWordService).get("gemini.api_key") }.getOrNull()
                }?.takeIf { it.isNotBlank() }
                if (!running) return@launch
                if (key == null) {
                    reportErrorAndStop("Cloud wake voice ke liye Gemini API key chahiye. Settings mein key daalo.")
                } else {
                    cloudKey = key
                    beginCapture(null)
                }
                return@launch
            }
            val sherpaLoaded = withContext(Dispatchers.IO) {
                runCatching { KayaModelStore(this@WakeWordService).loadActiveSherpa() }.getOrNull()
            }
            if (!running) return@launch
            if (sherpaLoaded != null) {
                sherpaModel = sherpaLoaded
                beginCapture(null)
                return@launch
            }
            val onnxLoaded = withContext(Dispatchers.IO) {
                runCatching { KayaModelStore(this@WakeWordService).loadActiveOnnx() }.getOrNull()
            }
            if (!running) return@launch
            if (onnxLoaded != null) {
                onnxModel = onnxLoaded
                beginCapture(null)
                return@launch
            }
            val conformerModel = withContext(Dispatchers.IO) {
                runCatching { KayaModelStore(this@WakeWordService).loadActiveConformer() }.getOrNull()
            }
            if (!running) return@launch
            if (conformerModel != null) {
                conformer = conformerModel
                beginCapture(null)
                return@launch
            }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    KayaModelStore(this@WakeWordService).loadActiveTrainedModel()
                        ?: error(KayaLiveRecognitionRouter.ERROR_NO_MODEL)
                }
            }
            if (!running) return@launch
            result.onSuccess { beginCapture(it) }
                .onFailure { reportErrorAndStop(it.message ?: "Wake word model load nahi hua.") }
        }
        return START_STICKY
    }

    private fun beginCapture(activeModel: KayaAcousticModel?) {
        if (!running) return
        if (callAudioMonitor?.isCallAudioBusy == true) {
            pausedForCallAudio = true
            return
        }
        pausedForCallAudio = false
        model = activeModel
        busy.set(false)
        val capture = KayAiLiveAudioVad(
            context = this,
            onState = {},
            onPcmUtterance = { pcm -> handleUtterance(pcm) },
            onError = { message -> handler.post { if (running) reportErrorAndStop("Wake word mic error: $message") } },
        )
        vad = capture
        runCatching { capture.start() }.onFailure {
            reportErrorAndStop(it.message ?: "Wake word microphone start nahi hua.")
        }
    }

    private fun handleUtterance(pcm: ShortArray) {
        if (!running || callAudioMonitor?.isCallAudioBusy == true || !busy.compareAndSet(false, true)) return
        val activeModel = model
        val activeConformer = conformer
        val activeOnnx = onnxModel
        val activeSherpa = sherpaModel
        val useWhisper = whisperModel
        val key = cloudKey
        val useKayaApi = kayaApiEnabled
        if (activeModel == null && key == null && !useKayaApi && activeConformer == null && activeOnnx == null && activeSherpa == null && !useWhisper) {
            busy.set(false)
            return
        }
        scope.launch {
            try {
                val detail = withContext(Dispatchers.Default) {
                    runCatching {
                    if (useKayaApi) {
                        val wav = KayaCloudStt.buildWav(pcm)
                        val apiText = withTimeoutOrNull(30_000L) {
                            KayaVoiceApiClient(this@WakeWordService).transcribe(wav, "audio/wav", "hi-IN", "wake.wav")
                        }?.trim().orEmpty()
                        KayaAcousticModel.Detail(
                            apiText,
                            if (KayaTextSanity.isPlausible(apiText)) 0.9f else 0.1f,
                            pcm.size / 160,
                        )
                    } else if (key != null) {
                        val cloudText = withTimeoutOrNull(30_000L) {
                            KayaCloudStt.transcribePcm(pcm, key)
                        }?.trim().orEmpty()
                        KayaAcousticModel.Detail(
                            cloudText,
                            if (KayaTextSanity.isPlausible(cloudText)) 0.9f else 0.1f,
                            pcm.size / 160,
                        )
                    } else if (useWhisper) {
                        KayaWhisperModelManager.get(this@WakeWordService).transcribePcm(pcm)
                            .let { KayaAcousticModel.Detail(it.text, it.confidence, it.frames) }
                    } else if (activeSherpa != null) {
                        activeSherpa.transcribePcm(pcm).let { KayaAcousticModel.Detail(it.text, it.confidence, it.frames) }
                    } else if (activeOnnx != null) {
                        val features = KayaLogMelFrontend.extractFromPcm16(pcm)
                        if (features.isEmpty()) KayaAcousticModel.Detail("", 0f, 0)
                        else activeOnnx.transcribeDetailed(features).let { KayaAcousticModel.Detail(it.text, it.confidence, it.frames) }
                    } else if (activeConformer != null) {
                        val features = KayaLogMelFrontend.extractFromPcm16(pcm)
                        if (features.isEmpty()) KayaAcousticModel.Detail("", 0f, 0)
                        else activeConformer.transcribeDetailed(features).let { KayaAcousticModel.Detail(it.text, it.confidence, it.frames) }
                    } else if (activeModel != null) {
                        KayaLiveRecognitionRouter.transcribePcm16(activeModel, pcm)
                    } else {
                        KayaAcousticModel.Detail("", 0f, 0)
                    }
                    }.getOrNull()
                }
                if (!running || callAudioMonitor?.isCallAudioBusy == true) return@launch
                val text = detail?.text?.trim().orEmpty()
                if (detail == null || KayaAsrGate.isUnclear(text, detail.confidence, detail.frames) ||
                    !KayaTextSanity.isPlausible(text, activeModel?.lexiconWords ?: activeConformer?.lexiconWords ?: activeOnnx?.lexiconWords ?: activeSherpa?.lexiconWords ?: emptySet())
                ) return@launch
                if (wakeWordGate.shouldActivate(text, SystemClock.elapsedRealtime())) wakeUp()
            } finally {
                busy.set(false)
            }
        }
    }

    private fun wakeUp() {
        busy.set(true)
        val capture = vad
        vad = null
        runCatching { capture?.stop() }
        WakeSignal.requested = true
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }
        if (!Settings.canDrawOverlays(this)) showWakeDetected()
        handler.postDelayed(::resumeWhenMicFree, RESUME_GRACE_MS)
    }

    /** Listens again as soon as no live session is using the microphone. */
    private fun resumeWhenMicFree() {
        if (!running) return
        if (callAudioMonitor?.isCallAudioBusy == true) {
            pausedForCallAudio = true
            return
        }
        if (KayaSharedVoiceSession.isAnySessionOpen()) {
            handler.postDelayed(::resumeWhenMicFree, RESUME_POLL_MS)
            return
        }
        // Restart in whichever backend was active.
        val anyMode = model != null || conformer != null || onnxModel != null || sherpaModel != null ||
            cloudKey != null || kayaApiEnabled || whisperModel
        if (anyMode) beginCapture(model)
    }

    private fun showWakeDetected() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(ALERT_CHANNEL_ID, "KayAI alerts", NotificationManager.IMPORTANCE_HIGH)
        )
        val open = PendingIntent.getActivity(
            this, 2,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Kaya ne suna")
            .setContentText("Kholne ke liye tap karein")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(ALERT_TIMEOUT_MS)
            .build()
        runCatching { manager.notify(ALERT_NOTIFICATION_ID, notification) }
    }

    private fun reportErrorAndStop(message: String) {
        getSharedPreferences("kayai_voice_state", Context.MODE_PRIVATE)
            .edit().putBoolean("enabled", false).putString("last_error", message).apply()
        runCatching { Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show() }
        shutDown()
        stopSelf()
    }

    private fun shutDown() {
        running = false
        isActive = false
        callAudioMonitor?.close()
        callAudioMonitor = null
        pausedForCallAudio = false
        busy.set(false)
        handler.removeCallbacksAndMessages(null)
        val capture = vad
        vad = null
        runCatching { capture?.stop() }
        model = null
        cloudKey = null
        kayaApiEnabled = false
        conformer = null
        onnxModel = null
        sherpaModel = null
        whisperModel = false
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    override fun onDestroy() {
        shutDown()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile var isActive: Boolean = false
        const val ACTION_START = "com.kayai.assistant.voice.START"
        const val ACTION_STOP = "com.kayai.assistant.voice.STOP"
        private const val CHANNEL_ID = "kayai_listen"
        private const val NOTIFICATION_ID = 4201
        private const val RESUME_GRACE_MS = 8_000L
        private const val RESUME_POLL_MS = 2_000L
        private const val ALERT_TIMEOUT_MS = 25_000L
        private const val ALERT_CHANNEL_ID = "kayai_alerts"
        private const val ALERT_NOTIFICATION_ID = 4202
        private const val RESTART_NOTIFICATION_ID = 4203

        /** Microphone services cannot start from the background; a notification tap can start one. */
        fun showTapToStart(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(ALERT_CHANNEL_ID, "KayAI alerts", NotificationManager.IMPORTANCE_HIGH)
            )
            val start = PendingIntent.getForegroundService(
                context, 3,
                Intent(context, WakeWordService::class.java).setAction(ACTION_START),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Hey Kaya band hai")
                .setContentText("Dobara chalu karne ke liye tap karein")
                .setContentIntent(start)
                .setAutoCancel(true)
                .build()
            runCatching { manager.notify(RESTART_NOTIFICATION_ID, notification) }
        }
    }
}
