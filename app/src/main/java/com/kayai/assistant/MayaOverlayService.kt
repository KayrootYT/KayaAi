package com.kayai.assistant

import android.animation.ValueAnimator
import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.*
import android.os.*
import android.speech.*
import android.text.TextUtils
import android.util.TypedValue
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.kayai.assistant.ai.FeatureAiService
import com.kayai.assistant.ai.KayAiEmotion
import com.kayai.assistant.ai.KayAiEmotionEngine
import com.kayai.assistant.ai.KayAiSpeechStyle
import com.kayai.assistant.data.ChatStore
import com.kayai.assistant.data.StoredMessage
import com.kayai.assistant.voice.KayAiConversationTurnController
import kotlinx.coroutines.*
import kotlin.math.abs

/**
 * Floating animated Kaya orb + edge glow + live status caption + background "Hey Kaya" wake listener.
 * Automatically activates when the user backgrounds the app (when enabled & permissions granted).
 */
class MayaOverlayService : Service() {
    private val wm by lazy { getSystemService(WindowManager::class.java) }
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var recognizer: SpeechRecognizer? = null
    private var voiceEngine: VoiceEngine? = null
    private var container: LinearLayout? = null
    private var orbView: KayaOrbView? = null
    private var captionView: TextView? = null
    private var glow: GlowView? = null
    private var orbParams: WindowManager.LayoutParams? = null
    private var armedUntil = 0L
    private var tappedAt = 0L
    private var failures = 0
    private var busy = false
    private val turnController = KayAiConversationTurnController()
    private var listeningTurn = turnController.beginListening()
    private var responseJob: Job? = null
    private val relisten = Runnable { listen() }
    private val hideCaption = Runnable { captionView?.visibility = View.GONE }
    private val wake = Regex(
        "^(?:(?:hey|hi|ok|हे|हाय|ओके)\\s*(?:kaya|kay|काया|के|काय)(?:\\s*(?:ai|एआई))?|kaya ?ai|kay ?ai|काया ?एआई|के ?एआई|काया)(?=[\\s,]|$)[\\s,]*",
        RegexOption.IGNORE_CASE
    )

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (container != null) return START_NOT_STICKY
        isRunning = true

        val channel = "maya_overlay"
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(channel, "Kaya background overlay", NotificationManager.IMPORTANCE_LOW))
        }
        val stop = PendingIntent.getService(this, 2, Intent(this, javaClass).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val openApp = PendingIntent.getActivity(
            this, 3, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val note = NotificationCompat.Builder(this, channel)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Kaya sun rahi hai")
            .setContentText("\"Hey Kaya\" bolo ya orb tap karo")
            .setContentIntent(openApp)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .build()

        runCatching {
            if (Build.VERSION.SDK_INT >= 30) startForeground(7, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(7, note)
        }.onFailure {
            stopSelf()
            return START_NOT_STICKY
        }

        if (runCatching { showOverlay() }.isFailure) {
            stopSelf()
            return START_NOT_STICKY
        }

        voiceEngine = VoiceEngine(this).apply {
            onBargeIn = {
                main.post {
                    if (busy) {
                        responseJob?.cancel()
                        responseJob = null
                        turnController.interruptAndListen()
                        busy = false
                        armedUntil = SystemClock.elapsedRealtime() + 15_000L
                        setVisualState(OverlayState.LISTENING, "Haan, sun rahi hoon...")
                        listen()
                    }
                }
            }
        }

        recognizer = if (SpeechRecognizer.isRecognitionAvailable(this)) {
            SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onResults(results: Bundle?) {
                        failures = 0
                        val all = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().map { it.trim() }
                        heard(all.firstOrNull { wake.containsMatchIn(it) } ?: all.firstOrNull().orEmpty())
                    }

                    override fun onError(error: Int) {
                        if (SystemClock.elapsedRealtime() - tappedAt < 800) {
                            later(400)
                            return
                        }
                        if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                            stopSelf()
                            return
                        }
                        val silent = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                        val busyErr = error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                        failures = if (silent || busyErr) 0 else failures + 1
                        if (SystemClock.elapsedRealtime() > armedUntil && !busy) {
                            setVisualState(OverlayState.IDLE, null)
                        }
                        if (failures >= 10) stopSelf()
                        else later(
                            when {
                                busyErr -> 1000L
                                silent -> 600L
                                else -> 1500L * failures
                            }
                        )
                    }

                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {
                        orbView?.setLevel((rmsdB / 10f).coerceIn(0f, 1f))
                    }
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() { orbView?.setLevel(0f) }
                    override fun onPartialResults(partialResults: Bundle?) {
                        if (SystemClock.elapsedRealtime() < armedUntil) {
                            partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { showCaption(it, keepOpen = true) }
                        }
                    }
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
        } else null

        listen()
        return START_NOT_STICKY
    }

    private fun emotionColor(emotion: KayAiEmotion): Int = when (emotion) {
        KayAiEmotion.JOY, KayAiEmotion.EXCITEMENT -> Color.parseColor("#FFD166")
        KayAiEmotion.ANGER -> Color.parseColor("#FF5C6C")
        KayAiEmotion.FRUSTRATION -> Color.parseColor("#FF8C5A")
        KayAiEmotion.JEALOUS -> Color.parseColor("#FF4FA3")
        KayAiEmotion.NARAZ -> Color.parseColor("#B07CFF")
        KayAiEmotion.SADNESS -> Color.parseColor("#5DA9FF")
        KayAiEmotion.AFFECTION, KayAiEmotion.CARING, KayAiEmotion.SHY -> Color.parseColor("#FF8FB1")
        KayAiEmotion.PLAYFUL, KayAiEmotion.TEASING -> Color.parseColor("#C59BFF")
        KayAiEmotion.NEUTRAL -> Color.parseColor("#6FE7FF")
    }

    private fun setVisualState(state: OverlayState, caption: String?, accentColor: Int? = null) {
        val color = accentColor ?: when (state) {
            OverlayState.IDLE -> Color.parseColor("#6FE7FF")
            OverlayState.LISTENING -> Color.parseColor("#4CE1FF")
            OverlayState.THINKING -> Color.parseColor("#FFC46B")
            OverlayState.SPEAKING -> Color.parseColor("#C59BFF")
        }
        orbView?.setState(state, color)
        glow?.setAccent(color)
        glow?.on(state != OverlayState.IDLE)
        if (!caption.isNullOrBlank()) showCaption(caption, keepOpen = state != OverlayState.IDLE)
        else if (state == OverlayState.IDLE) {
            main.removeCallbacks(hideCaption)
            main.postDelayed(hideCaption, 1800L)
        }
    }

    private fun showCaption(text: String, keepOpen: Boolean) {
        captionView?.apply {
            this.text = text.take(90)
            visibility = View.VISIBLE
        }
        main.removeCallbacks(hideCaption)
        if (!keepOpen) main.postDelayed(hideCaption, 3000L)
    }

    private fun showOverlay() {
        val d = resources.displayMetrics.density
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        glow = GlowView(this).also {
            val gp = WindowManager.LayoutParams(
                -1, -1, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )
            gp.alpha = 0.72f
            wm.addView(it, gp)
        }

        val orbSize = (62 * d).toInt()
        val orb = KayaOrbView(this).apply {
            layoutParams = LinearLayout.LayoutParams(orbSize, orbSize)
        }
        val caption = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding((12 * d).toInt(), (7 * d).toInt(), (12 * d).toInt(), (7 * d).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = 18 * d
                setColor(Color.argb(215, 13, 22, 48))
                setStroke((1 * d).toInt(), Color.argb(110, 111, 231, 255))
            }
            maxWidth = (200 * d).toInt()
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = (8 * d).toInt() }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(orb)
            addView(caption)
        }

        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.TOP or Gravity.START
        p.x = (14 * d).toInt()
        p.y = (resources.displayMetrics.heightPixels * 0.34f).toInt()

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        row.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = p.x; startY = p.y
                }
                MotionEvent.ACTION_MOVE -> {
                    p.x = startX + (e.rawX - downX).toInt()
                    p.y = (startY + (e.rawY - downY).toInt()).coerceIn((40 * d).toInt(), resources.displayMetrics.heightPixels - (120 * d).toInt())
                    runCatching { wm.updateViewLayout(row, p) }
                }
                MotionEvent.ACTION_UP -> {
                    val moved = abs(e.rawX - downX) + abs(e.rawY - downY)
                    if (moved < 20) {
                        tappedAt = SystemClock.elapsedRealtime()
                        if (busy) {
                            responseJob?.cancel()
                            responseJob = null
                            turnController.interruptAndListen()
                            busy = false
                            voiceEngine?.stop()
                        }
                        armedUntil = tappedAt + 12_000L
                        setVisualState(OverlayState.LISTENING, "Boliye, sun rahi hoon...")
                        recognizer?.cancel()
                        later(350)
                    } else {
                        // Smooth snap to nearest screen edge so Kaya never blocks the center.
                        val screenW = resources.displayMetrics.widthPixels
                        val targetX = if (p.x + orbSize / 2 < screenW / 2) (10 * d).toInt()
                        else (screenW - orbSize - (10 * d).toInt()).coerceAtLeast(0)
                        ValueAnimator.ofInt(p.x, targetX).apply {
                            duration = 220L
                            interpolator = DecelerateInterpolator()
                            addUpdateListener { anim ->
                                p.x = anim.animatedValue as Int
                                runCatching { wm.updateViewLayout(row, p) }
                            }
                            start()
                        }
                    }
                }
            }
            true
        }

        wm.addView(row, p)
        container = row
        orbView = orb
        captionView = caption
        orbParams = p
    }

    private fun listen() {
        if (busy || recognizer == null) return
        listeningTurn = turnController.beginListening()
        runCatching {
            recognizer?.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            )
        }
    }

    private fun later(ms: Long) {
        main.removeCallbacks(relisten)
        main.postDelayed(relisten, ms)
    }

    private fun done() {
        turnController.finishSpeaking()
        busy = false
        setVisualState(OverlayState.IDLE, null)
        later(400)
    }

    private fun say(text: String, style: KayAiSpeechStyle = KayAiSpeechStyle.NEUTRAL) {
        if (!turnController.beginSpeaking()) return
        val mood = KayAiEmotionEngine.displayLabel(style.emotion)
        val preview = if (style.emotion == KayAiEmotion.NEUTRAL) text.take(55) else "$mood • ${text.take(45)}"
        setVisualState(OverlayState.SPEAKING, preview, emotionColor(style.emotion))
        val started = voiceEngine?.speak(text.take(3900), style, applyProfileOffset = true) { main.post { done() } } == true
        if (!started) done()
    }

    private fun heard(text: String) {
        val match = wake.find(text)
        val armed = SystemClock.elapsedRealtime() < armedUntil
        if (!armed && match == null) {
            later(300)
            return
        }
        val turn = listeningTurn
        if (!turnController.acceptFinalResult(turn, text)) {
            later(300)
            return
        }
        val command = if (match != null) text.substring(match.range.last + 1).trim() else text
        busy = true
        if (command.isEmpty()) {
            armedUntil = SystemClock.elapsedRealtime() + 15_000L
            say("Haan bolo na, sun rahi hoon!")
            return
        }
        armedUntil = 0L
        setVisualState(OverlayState.THINKING, "Soch rahi hoon...")
        val action = PhoneActionDispatcher.execute(this, command)
        if (action.handled) {
            val now = System.currentTimeMillis()
            runCatching {
                val store = ChatStore(this)
                store.append(StoredMessage(now, command, true, now))
                store.append(StoredMessage(now + 1, action.message, false, now + 1))
            }
            if (PhoneControl.hasPendingConfirmation()) armedUntil = SystemClock.elapsedRealtime() + 25_000L
            say(action.message)
            return
        }
        responseJob = scope.launch {
            try {
                val result = FeatureAiService.converse(this@MayaOverlayService, command, persistToChatStore = true)
                if (!turnController.isCurrent(turn)) return@launch
                if (PhoneControl.hasPendingConfirmation()) armedUntil = SystemClock.elapsedRealtime() + 25_000L
                say(result.text, result.style)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (turnController.isCurrent(turn)) say("Jawab nahi mila, internet aur API key check kar lo.")
            }
        }
    }

    override fun onDestroy() {
        isRunning = false
        main.removeCallbacksAndMessages(null)
        turnController.stop()
        responseJob?.cancel()
        responseJob = null
        voiceEngine?.release()
        voiceEngine = null
        scope.cancel()
        recognizer?.destroy()
        container?.let { runCatching { wm.removeView(it) } }
        glow?.let { runCatching { wm.removeView(it) } }
        container = null
        orbView = null
        captionView = null
        glow = null
        super.onDestroy()
    }

    private enum class OverlayState { IDLE, LISTENING, THINKING, SPEAKING }

    private class KayaOrbView(context: android.content.Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private var state = OverlayState.IDLE
        private var accent = Color.parseColor("#6FE7FF")
        private var angle = 0f
        private var pulse = 0f
        private var level = 0f

        fun setState(newState: OverlayState, color: Int) {
            state = newState
            accent = color
            invalidate()
        }

        fun setLevel(rms: Float) {
            level = rms
            if (state == OverlayState.LISTENING) invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(width, height) / 2f
            pulse = (pulse + 0.08f) % (Math.PI.toFloat() * 2f)
            val wave = kotlin.math.sin(pulse)
            val speed = when (state) {
                OverlayState.IDLE -> 1.2f
                OverlayState.LISTENING -> 3.0f
                OverlayState.THINKING -> 5.0f
                OverlayState.SPEAKING -> 3.5f
            }
            angle = (angle + speed) % 360f

            // Outer glow
            paint.shader = RadialGradient(
                cx, cy, r,
                intArrayOf(Color.argb(if (state == OverlayState.IDLE) 110 else 170, Color.red(accent), Color.green(accent), Color.blue(accent)), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r, paint)

            // Core bubble
            val coreR = r * (0.50f + 0.05f * wave + 0.08f * level)
            paint.shader = RadialGradient(
                cx - coreR * 0.2f, cy - coreR * 0.2f, coreR * 1.15f,
                intArrayOf(Color.WHITE, accent, Color.parseColor("#111B36")),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, coreR, paint)

            // Orbit arc
            paint.shader = null
            ringPaint.color = accent
            ringPaint.strokeWidth = r * 0.07f
            val d = r * 0.72f
            canvas.drawArc(cx - d, cy - d, cx + d, cy + d, angle, if (state == OverlayState.THINKING) 140f else 220f, false, ringPaint)

            if (state != OverlayState.IDLE || abs(wave) > 0.01f) {
                postInvalidateOnAnimation()
            }
        }
    }

    private class GlowView(context: android.content.Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 20f }
        private val matrix2 = Matrix()
        private var angle = 0f
        private var accent = Color.CYAN

        fun setAccent(color: Int) { accent = color }
        fun on(show: Boolean) {
            visibility = if (show) VISIBLE else INVISIBLE
            invalidate()
        }

        init { visibility = INVISIBLE }

        override fun onDraw(canvas: Canvas) {
            val shader = SweepGradient(
                width / 2f, height / 2f,
                intArrayOf(accent, Color.parseColor("#3B82F6"), Color.parseColor("#C084FC"), accent),
                null
            )
            angle = (angle + 4f) % 360f
            matrix2.setRotate(angle, width / 2f, height / 2f)
            shader.setLocalMatrix(matrix2)
            paint.shader = shader
            canvas.drawRoundRect(6f, 6f, width - 6f, height - 6f, 56f, 56f, paint)
            if (visibility == VISIBLE) postInvalidateOnAnimation()
        }
    }

    companion object {
        const val STOP = "com.kayai.assistant.OVERLAY_STOP"
        const val OVERLAY_PREFS = "kayai_overlay_prefs"
        const val KEY_AUTO_ON_BACKGROUND = "auto_on_background"
        @Volatile var isRunning: Boolean = false
    }
}
