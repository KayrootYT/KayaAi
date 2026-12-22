package com.kayai.assistant.voice

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import com.kayai.assistant.MainActivity
import com.kayai.assistant.WakeSignal

/**
 * Always-on "Hey Kaya" listener. It runs Android's SpeechRecognizer in a loop and wakes KayAI when it hears
 * the wake phrase. Keep battery optimisation off for KayAI, otherwise the phone stops this service.
 */
class WakeWordService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var running = false
    private val wake = Regex("(hey|hi|ok|arey|are)?\\s*(kaya|kaia|kaiya|kayaa|काया|कायआ|काय|कया)|wake ?up|वेकअप|वेक अप|जाग", RegexOption.IGNORE_CASE)

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "KayAI listening", NotificationManager.IMPORTANCE_LOW)
            channel.setShowBadge(false)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { shutDown(); stopSelf(); return START_NOT_STICKY }
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("KayAI sun rahi hai")
            .setContentText("\"Hey Kaya\" ya \"Wake up\" boliye")
            .setContentIntent(open).setOngoing(true).setCategory(NotificationCompat.CATEGORY_SERVICE).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(NOTIFICATION_ID, notification)
        getSharedPreferences("kayai_voice_state", Context.MODE_PRIVATE).edit().putBoolean("enabled", true).apply()
        if (!running) { running = true; handler.post { listen() } }
        return START_STICKY
    }

    private fun listen() {
        if (!running) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { shutDown(); stopSelf(); return }
        recognizer?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) = check(results, final = true)
            override fun onPartialResults(partialResults: Bundle?) = check(partialResults, final = false)
            override fun onError(error: Int) {
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) { shutDown(); stopSelf(); return }
                handler.postDelayed({ listen() }, if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 2000 else 400)
            }
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            private fun check(bundle: Bundle?, final: Boolean) {
                val heard = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.joinToString(" ").orEmpty()
                if (wake.containsMatchIn(heard)) wakeUp() else if (final) handler.postDelayed({ listen() }, 200)
            }
        })
        r.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        )
    }

    private fun wakeUp() {
        recognizer?.destroy(); recognizer = null
        WakeSignal.requested = true
        runCatching { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
        handler.postDelayed({ listen() }, 25_000)
    }

    private fun shutDown() {
        running = false
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy(); recognizer = null
        getSharedPreferences("kayai_voice_state", Context.MODE_PRIVATE).edit().putBoolean("enabled", false).apply()
    }

    override fun onDestroy() { shutDown(); super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.kayai.assistant.voice.START"
        const val ACTION_STOP = "com.kayai.assistant.voice.STOP"
        private const val CHANNEL_ID = "kayai_listen"
        private const val NOTIFICATION_ID = 4201
    }
}
