package com.kayai.assistant

import android.Manifest
import android.app.*
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.*
import android.net.Uri
import android.os.*
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.speech.*
import android.view.*
import android.widget.ImageView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.kayai.assistant.ai.FeatureAiService
import com.kayai.assistant.ai.GeminiTurn
import com.kayai.assistant.ai.KayAiEmotionEngine
import com.kayai.assistant.ai.KayAiVoiceProfile
import com.kayai.assistant.ai.KayAiSpeechStyle
import com.kayai.assistant.voice.KayAiConversationTurnController
import com.kayai.assistant.voice.KayAiLiveAudioVad
import com.kayai.assistant.voice.KayAiSttEngine
import com.kayai.assistant.voice.KayAiSttModel
import com.kayai.assistant.voice.KayAiSttModelManager
import kotlinx.coroutines.*

/** Floating character + edge glow + "Hey Kay" wake word over other apps. */
class MayaOverlayService : Service() {
    private val wm by lazy { getSystemService(WindowManager::class.java) }
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var recognizer: SpeechRecognizer? = null
    private var voiceEngine: VoiceEngine? = null
    private val sttModelManager by lazy { KayAiSttModelManager(this) }
    private var offlineVad: KayAiLiveAudioVad? = null
    private var offlineCaptureActive = false
    private var offlineModel: KayAiSttModel? = null
    private var offlineModelChecked = false
    private var offlineModelCheckInFlight = false
    private var offlineSttJob: Job? = null
    private var character: ImageView? = null
    private var glow: GlowView? = null
    private var armedUntil = 0L // until then, the next sentence is a command
    private var tappedAt = 0L
    private var failures = 0
    private var busy = false
    private val turnController = KayAiConversationTurnController()
    private var listeningTurn = turnController.beginListening()
    private var responseJob: Job? = null
    private val conversationHistory = mutableListOf<GeminiTurn>()
    private val relisten = Runnable { listen() }
    private val wake = Regex("^(?:(?:hey|hi|ok|हे|हाय|ओके)\\s*(?:kay|के|काय)(?:\\s*(?:ai|एआई))?|kay ?ai|के ?एआई)(?=[\\s,]|$)[\\s,]*", RegexOption.IGNORE_CASE)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { stopSelf(); return START_NOT_STICKY }
        if (character != null) return START_NOT_STICKY
        val channel = "maya_overlay"
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(channel, "Assistant overlay", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 2, Intent(this, javaClass).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val note = NotificationCompat.Builder(this, channel)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("KayAI sun raha hai").setContentText("\"Hey Kay\" bolo")
            .addAction(0, "Stop", stop).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 30) startForeground(7, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(7, note)
        showOverlay()
        voiceEngine = VoiceEngine(this).apply {
            onBargeIn = {
                main.post {
                    if (busy) {
                        responseJob?.cancel()
                        responseJob = null
                        turnController.interruptAndListen()
                        busy = false
                        armedUntil = SystemClock.elapsedRealtime() + 15_000L
                        glow?.on(true)
                        listen()
                    }
                }
            }
        }
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle?) {
                    failures = 0
                    val all = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().map { it.trim() }
                    heard(all.firstOrNull { wake.containsMatchIn(it) } ?: all.firstOrNull().orEmpty())
                }
                override fun onError(error: Int) {
                    if (SystemClock.elapsedRealtime() - tappedAt < 800) { later(400); return } // caused by our cancel()
                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) { stopSelf(); return }
                    val silent = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    failures = if (silent) 0 else failures + 1
                    if (SystemClock.elapsedRealtime() > armedUntil) glow?.on(false)
                    if (failures >= 10) stopSelf() else later(if (silent) 600 else 1500L * failures)
                }
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
        listen()
        return START_NOT_STICKY
    }

    private fun showOverlay() {
        val d = resources.displayMetrics.density
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        glow = GlowView(this).also {
            val p = WindowManager.LayoutParams(-1, -1, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
            p.alpha = 0.8f // Android 12+: touches pass through only at <= 0.8
            wm.addView(it, p)
        }
        val art = resources.getIdentifier("maya", "drawable", packageName)
        val view = ImageView(this).apply { setImageResource(if (art != 0) art else android.R.drawable.ic_btn_speak_now) }
        val p = WindowManager.LayoutParams((110 * d).toInt(), (220 * d).toInt(), type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
        p.gravity = Gravity.TOP or Gravity.START
        p.x = (20 * d).toInt(); p.y = (300 * d).toInt()
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        view.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = p.x; startY = p.y }
                MotionEvent.ACTION_MOVE -> {
                    p.x = startX + (e.rawX - downX).toInt(); p.y = startY + (e.rawY - downY).toInt()
                    wm.updateViewLayout(view, p)
                }
                MotionEvent.ACTION_UP -> if (kotlin.math.abs(e.rawX - downX) + kotlin.math.abs(e.rawY - downY) < 20) {
                    tappedAt = SystemClock.elapsedRealtime()
                    val interruptedSpeech = busy
                    if (interruptedSpeech) {
                        responseJob?.cancel()
                        responseJob = null
                        turnController.interruptAndListen()
                        busy = false
                        voiceEngine?.stop()
                    }
                    armedUntil = tappedAt + 10_000
                    glow?.on(true)
                    // When local VAD is already listening, keep that capture session;
                    // restarting it would race its AudioRecord worker.
                    if (!offlineCaptureActive || interruptedSpeech) {
                        recognizer?.cancel()
                        later(400)
                    }
                }
            }
            true
        }
        wm.addView(view, p)
        character = view
    }

    private fun listen() {
        if (busy || recognizer == null) return
        // Validate the selected model once off the main thread; its integrity check
        // hashes large model files and must not block the overlay UI.
        if (!offlineModelChecked) {
            if (offlineModelCheckInFlight) return
            offlineModelCheckInFlight = true
            scope.launch {
                val selected = getSharedPreferences("kayai_voice_studio", MODE_PRIVATE)
                    .getString("active_stt_model", KayAiSttModel.HINGLISH_SWIFT.id)
                    ?.let { id -> KayAiSttModel.values().firstOrNull { it.id == id } }
                    ?: KayAiSttModel.HINGLISH_SWIFT
                val installed = withContext(Dispatchers.IO) {
                    runCatching { sttModelManager.isInstalled(selected) }.getOrDefault(false)
                }
                offlineModel = selected.takeIf { installed }
                offlineModelChecked = true
                offlineModelCheckInFlight = false
                listen()
            }
            return
        }

        listeningTurn = turnController.beginListening()
        val model = offlineModel
        if (model != null) {
            try {
                if (offlineVad == null) {
                    offlineVad = KayAiLiveAudioVad(
                        context = this,
                        onUtterance = { wav ->
                            main.post {
                                if (busy || turnController.currentState() != KayAiConversationTurnController.State.LISTENING) {
                                    wav.delete()
                                    return@post
                                }
                                offlineCaptureActive = false
                                runCatching { offlineVad?.stop() }
                                offlineSttJob?.cancel()
                                offlineSttJob = scope.launch {
                                    try {
                                        val transcript = withContext(Dispatchers.IO) {
                                            KayAiSttEngine(sttModelManager, model).transcribeWav(wav)
                                        }
                                        if (transcript.isNotBlank()) heard(transcript) else later(250)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (failure: Exception) {
                                        offlineModel = null
                                        later(250) // fall back to Android speech recognition
                                    } finally {
                                        wav.delete()
                                    }
                                }
                            }
                        },
                        onError = {
                            main.post {
                                offlineCaptureActive = false
                                offlineModel = null
                                runCatching { offlineVad?.stop() }
                                offlineVad = null
                                startPlatformListening()
                            }
                        }
                    )
                }
                offlineVad?.start()
                offlineCaptureActive = true
                return
            } catch (_: Exception) {
                offlineCaptureActive = false
                offlineModel = null
                runCatching { offlineVad?.close() }
                offlineVad = null
            }
        }
        startPlatformListening()
    }

    private fun startPlatformListening() {
        if (busy) return
        recognizer?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5))
    }
    private fun later(ms: Long) { main.removeCallbacks(relisten); main.postDelayed(relisten, ms) }
    private fun done() {
        turnController.finishSpeaking()
        busy = false
        glow?.on(false)
        later(400)
    }
    private fun say(text: String, style: KayAiSpeechStyle = KayAiSpeechStyle.NEUTRAL) {
        if (!turnController.beginSpeaking()) return
        val started = voiceEngine?.speak(text.take(3900), style) { main.post { done() } } == true
        if (!started) done()
    }

    private fun heard(text: String) {
        val match = wake.find(text)
        val armed = SystemClock.elapsedRealtime() < armedUntil
        if (!armed && match == null) { later(300); return }
        val turn = listeningTurn
        if (!turnController.acceptFinalResult(turn, text)) { later(300); return }
        val command = if (match != null) text.substring(match.range.last + 1).trim() else text
        glow?.on(true)
        busy = true
        if (command.isEmpty()) { armedUntil = SystemClock.elapsedRealtime() + 15_000; say("Haan, boliye"); return }
        armedUntil = 0L
        conversationHistory.add(GeminiTurn("user", command))
        while (conversationHistory.size > 24) conversationHistory.removeAt(0)
        if (whatsapp(command)) return
        val action = PhoneActionDispatcher.execute(this, command)
        if (action.handled) {
            conversationHistory.add(GeminiTurn("model", action.message))
            say(action.message)
            return
        }
        responseJob = scope.launch {
            try {
                val raw = FeatureAiService.generateConversationResponse(this@MayaOverlayService, conversationHistory.toList())
                if (!turnController.isCurrent(turn)) return@launch
                val emotion = KayAiEmotionEngine.interpret(raw)
                val style = KayAiVoiceProfile.speechStyle(this@MayaOverlayService, emotion.style)
                conversationHistory.add(GeminiTurn("model", emotion.text))
                while (conversationHistory.size > 24) conversationHistory.removeAt(0)
                say(emotion.text, style)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (turnController.isCurrent(turn)) say("Jawab nahi mila. Internet aur API key check karo.")
            }
        }
    }

    /** Both word orders. Opens the chat with text filled; the user taps send. */
    private fun whatsapp(command: String): Boolean {
        val app = "(?:whatsapp|व्हाट्सएप|व्हाट्सऐप|वॉट्सऐप|वाट्सएप)"
        val on = "(?: (?:pe|par|पर|पे))?"
        val tail = "(?: (?:bhejo|bhej do|भेजो|भेज दो))?$"
        val option = RegexOption.IGNORE_CASE
        val m = Regex("^$app$on (.+?) (?:ko|को) (.+?)$tail", option).find(command)
            ?: Regex("^(.+?) (?:ko|को) $app$on(?: (?:karo|करो|message|मैसेज))?(?: (?:ki|कि))? (.+?)$tail", option).find(command)
            ?: return false
        val (name, message) = m.destructured
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            say("Contacts permission dijiye"); return true
        }
        val wanted = skeleton(name)
        val exact = mutableMapOf<String, Pair<String, String>>()
        val close = mutableMapOf<String, Pair<String, String>>()
        contentResolver.query(Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null)?.use {
            while (it.moveToNext()) {
                val label = it.getString(0) ?: continue
                val number = it.getString(1) ?: continue
                val key = number.filter(Char::isDigit).takeLast(10)
                if (label.equals(name, ignoreCase = true)) exact[key] = label to number
                else if (wanted.isNotEmpty() && skeleton(label).containsAll(wanted)) close[key] = label to number
            }
        }
        val found = exact.ifEmpty { close }
        if (found.size != 1) { say(if (found.isEmpty()) "$name contact nahi mila" else "$name se kai number milte hain, poora naam boliye"); return true }
        val (label, raw) = found.values.first()
        var number = raw.filter(Char::isDigit).trimStart('0')
        if (number.length == 10) number = "91$number"
        val opened = runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$number?text=${Uri.encode(message)}"))
                .setPackage("com.whatsapp").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        say(if (opened) "$label ke liye message ready hai, send dabaiye" else "WhatsApp nahi khul paya")
        return true
    }

    /** Sound-alike key so "राहुल" matches "Rahul" (Hindi transliteration needs Android 10+). */
    private fun skeleton(text: String): List<String> {
        val latin = if (Build.VERSION.SDK_INT >= 29)
            android.icu.text.Transliterator.getInstance("Any-Latin; Latin-ASCII").transliterate(text) else text
        return latin.lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() }.map {
            val w = it.replace('w', 'v')
            w.take(1) + w.drop(1).filterNot { c -> c in "aeiou" }
        }
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        turnController.stop()
        responseJob?.cancel()
        responseJob = null
        offlineSttJob?.cancel()
        offlineSttJob = null
        offlineCaptureActive = false
        runCatching { offlineVad?.close() }
        offlineVad = null
        voiceEngine?.release()
        voiceEngine = null
        scope.cancel()
        recognizer?.destroy()
        character?.let(wm::removeView)
        glow?.let(wm::removeView)
        character = null
        super.onDestroy()
    }

    private class GlowView(context: android.content.Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 24f }
        private val matrix2 = Matrix()
        private var angle = 0f
        fun on(show: Boolean) { visibility = if (show) VISIBLE else INVISIBLE; invalidate() }
        init { visibility = INVISIBLE }
        override fun onDraw(canvas: Canvas) {
            val shader = SweepGradient(width / 2f, height / 2f,
                intArrayOf(Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED, Color.CYAN), null)
            angle = (angle + 4f) % 360f
            matrix2.setRotate(angle, width / 2f, height / 2f)
            shader.setLocalMatrix(matrix2)
            paint.shader = shader
            canvas.drawRoundRect(6f, 6f, width - 6f, height - 6f, 60f, 60f, paint)
            postInvalidateOnAnimation()
        }
    }

    companion object { const val STOP = "com.kayai.assistant.OVERLAY_STOP" }
}
