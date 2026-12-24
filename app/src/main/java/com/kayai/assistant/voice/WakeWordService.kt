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
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.kayai.assistant.MainActivity
import com.kayai.assistant.ai.KayaBackendClient
import com.kayai.assistant.ai.KayaCloudStt
import com.kayai.assistant.security.SecureSecretStore
import com.kayai.assistant.WakeSignal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Always-on "Hey Kaya" listener powered only by Kaya's own VAD + active trained CTC model.
 * Android SpeechRecognizer is not used and never acts as a fallback: if no verified active
 * model is available the service stops with an explicit message.
 */
class WakeWordService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wakeWordGate = KayAiWakeWordGate()
    private var vad: KayAiLiveAudioVad? = null
    private var model: KayaAcousticModel? = null
    @Volatile private var cloudKey: String? = null
    @Volatile private var backendUrl: String? = null
    @Volatile private var backendToken: String? = null
    @Volatile private var conformer: KayaConformerAsr? = null
    private var running = false
    private var busy = false

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "KayAI listening", NotificationManager.IMPORTANCE_LOW)
            channel.setShowBadge(false)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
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
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID, notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        getSharedPreferences("kayai_voice_state", Context.MODE_PRIVATE)
            .edit().putBoolean("enabled", true).remove("last_error").apply()

        if (running) return START_STICKY
        running = true
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            reportErrorAndStop("Wake word ke liye microphone permission chahiye.")
            return START_NOT_STICKY
        }
        scope.launch {
            if (KayaSttBackend.isBackend(this@WakeWordService)) {
                val backendResult = withContext(Dispatchers.IO) {
                    runCatching {
                        val prefs = getSharedPreferences(KayaSttBackend.PREFS, Context.MODE_PRIVATE)
                        val url = prefs.getString(KayaBackendClient.BASE_URL_PREF, "").orEmpty().takeIf { it.isNotBlank() }
                            ?: error("Kaya Backend URL set nahi hai. Online AI Models tab mein URL daalo.")
                        val token = SecureSecretStore(this@WakeWordService).get(KayaBackendClient.TOKEN_SECRET)?.takeIf { it.isNotBlank() }
                            ?: error("Kaya Backend token saved nahi hai. Online AI Models tab mein token daalo.")
                        url to token
                    }
                }
                if (!running) return@launch
                backendResult.onSuccess { (url, token) ->
                    backendUrl = url
                    backendToken = token
                    beginCapture(null)
                }.onFailure { reportErrorAndStop(it.message ?: "Kaya Backend connect nahi hua.") }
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
        model = activeModel
        busy = false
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
        if (!running || busy) return
        val activeModel = model
        val activeConformer = conformer
        val key = cloudKey
        val bUrl = backendUrl
        val bToken = backendToken
        if (activeModel == null && key == null && bUrl == null && activeConformer == null) return
        busy = true
        scope.launch {
            val detail = withContext(Dispatchers.Default) {
                runCatching {
                    if (bUrl != null && bToken != null) {
                        val backendText = kotlinx.coroutines.runBlocking {
                            KayaBackendClient.transcribePcm(pcm, bUrl, bToken)
                        }.trim()
                        KayaAcousticModel.Detail(
                            backendText,
                            if (KayaTextSanity.isPlausible(backendText)) 0.9f else 0.1f,
                            pcm.size / 160,
                        )
                    } else if (key != null) {
                        val cloudText = kotlinx.coroutines.runBlocking { KayaCloudStt.transcribePcm(pcm, key) }.trim()
                        KayaAcousticModel.Detail(
                            cloudText,
                            if (KayaTextSanity.isPlausible(cloudText)) 0.9f else 0.1f,
                            pcm.size / 160,
                        )
                    } else if (activeConformer != null) {
                        val features = KayaLogMelFrontend.extractFromPcm16(pcm)
                        if (features.isEmpty()) KayaAcousticModel.Detail("", 0f, 0)
                        else activeConformer.transcribeDetailed(features)
                    } else {
                        KayaLiveRecognitionRouter.transcribePcm16(activeModel!!, pcm)
                    }
                }.getOrNull()
            }
            busy = false
            if (!running) return@launch
            val text = detail?.text?.trim().orEmpty()
            if (detail == null || KayaAsrGate.isUnclear(text, detail.confidence, detail.frames) ||
                !KayaTextSanity.isPlausible(text, activeModel?.lexiconWords ?: activeConformer?.lexiconWords ?: emptySet())
            ) return@launch
            if (wakeWordGate.shouldActivate(text, SystemClock.elapsedRealtime())) wakeUp()
        }
    }

    private fun wakeUp() {
        busy = true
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
        handler.postDelayed({
            if (running) {
                val activeModel = model
                if (activeModel != null) beginCapture(activeModel)
            }
        }, RESTART_DELAY_MS)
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
        busy = false
        handler.removeCallbacksAndMessages(null)
        val capture = vad
        vad = null
        runCatching { capture?.stop() }
        model = null
        cloudKey = null
        backendUrl = null
        backendToken = null
        conformer = null
        getSharedPreferences("kayai_voice_state", Context.MODE_PRIVATE)
            .edit().putBoolean("enabled", false).apply()
    }

    override fun onDestroy() {
        shutDown()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.kayai.assistant.voice.START"
        const val ACTION_STOP = "com.kayai.assistant.voice.STOP"
        private const val CHANNEL_ID = "kayai_listen"
        private const val NOTIFICATION_ID = 4201
        private const val RESTART_DELAY_MS = 25_000L
    }
}
