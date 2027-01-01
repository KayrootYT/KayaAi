package com.kayai.assistant

import android.animation.ValueAnimator
import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.*
import android.os.*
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
import com.kayai.assistant.ai.KayaScreenTaskState
import com.kayai.assistant.data.ChatStore
import com.kayai.assistant.data.StoredMessage
import com.kayai.assistant.voice.KayaOverlayWakeGate
import com.kayai.assistant.voice.KayaSharedVoiceSession
import com.kayai.assistant.voice.KayaVoiceReply
import com.kayai.assistant.voice.KayaVoiceState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import java.util.Locale

/**
 * Floating animated Kaya orb + edge glow + live status caption + background "Hey Kaya" listener.
 * Uses the same shared voice session as Jarvis (own VAD, own STT, own TTS) instead of a
 * second independent speech-recognizer loop.
 */
class MayaOverlayService : Service() {
    private val wm by lazy { getSystemService(WindowManager::class.java) }
    private val main = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var session: KayaSharedVoiceSession? = null
    private val narrationScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate
    )
    private val wakeGate = KayaOverlayWakeGate(autoArmMs = 15_000L, confirmArmMs = 25_000L)
    private var container: LinearLayout? = null
    private var orbView: KayaOrbView? = null
    private var captionView: TextView? = null
    private var glow: GlowView? = null
    private var edgeGlows: List<View> = emptyList()
    private var stopTarget: TextView? = null
    private var orbParams: WindowManager.LayoutParams? = null
    private var tappedAt = 0L
    private var pendingTapAction: Runnable? = null
    private var lastTapUpAtMs = 0L
    private var lastReplyPreview = ""
    private var lastReplyEmotion = KayAiEmotion.NEUTRAL
    private var overlayState = OverlayState.IDLE
    private var lastNotificationKey = ""
    private var isContinuation = false
    private val hideCaption = Runnable { captionView?.visibility = View.GONE }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep the foreground overlay alive when Kaya's task is swiped away.
        // Android may still stop it for force-stop/battery policy; those are
        // reported through the persistent notification rather than hidden.
        super.onTaskRemoved(rootIntent)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == APPROVE_TASK) {
            if (KayaScreenTaskState.snapshot().needsConfirmation) {
                KayaScreenTaskState.approveConfirmation()
            }
            refreshNotification(force = true)
            return START_STICKY
        }
        if (intent?.action == STOP) {
            if (isContinuation) {
                KayaLiveSessionState.session?.stop()
                KayaLiveSessionState.inAppLive = false
                isContinuation = false
            }
            stopOverlay()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_CONTINUE_LIVE) {
            // Keep the already-running in-app voice session alive in the background.
            // Never create a second KayaSharedVoiceSession here: that would clash for the mic.
            if (container != null || session != null) return START_STICKY
            isContinuation = true
            isRunning = true
            val channelName = "maya_overlay"
            if (Build.VERSION.SDK_INT >= 26) {
                getSystemService(NotificationManager::class.java)
                    .createNotificationChannel(NotificationChannel(channelName, "Kaya background overlay", NotificationManager.IMPORTANCE_LOW))
            }
            val note = buildOverlayNotification("Kaya live hai", "Voice session background me chal rahi hai", showApprove = false)
            val foregroundOk = runCatching {
                if (Build.VERSION.SDK_INT >= 30) startForeground(7, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                else startForeground(7, note)
            }.isSuccess
            if (!foregroundOk) {
                isContinuation = false
                isRunning = false
                stopSelf()
                return START_NOT_STICKY
            }
            runCatching {
                wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KayaAi:VoiceOverlay")
                    .apply { setReferenceCounted(false); acquire() }
            }
            lastNotificationKey = ""
            return START_NOT_STICKY
        }
        val prefs = getSharedPreferences(OVERLAY_PREFS, MODE_PRIVATE)
        if (intent == null && !prefs.getBoolean(KEY_EXPLICIT_ENABLED, false)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent != null) prefs.edit().putBoolean(KEY_EXPLICIT_ENABLED, true).apply()
        if (container != null) return START_STICKY
        isRunning = true
        runCatching {
            wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KayaAi:VoiceOverlay")
                .apply { setReferenceCounted(false); acquire() }
        }

        val channel = "maya_overlay"
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(channel, "Kaya background overlay", NotificationManager.IMPORTANCE_LOW))
        }
        val note = buildOverlayNotification("Kaya sun rahi hai", "\"Hey Kaya\" bolo ya orb tap karo", showApprove = false)

        runCatching {
            if (Build.VERSION.SDK_INT >= 30) startForeground(7, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(7, note)
        }.onFailure {
            stopSelf()
            return START_NOT_STICKY
        }
        lastNotificationKey = ""

        if (runCatching { showOverlay() }.isFailure) {
            stopSelf()
            return START_NOT_STICKY
        }

        val voiceSession = KayaSharedVoiceSession(
            context = this,
            onState = { state -> handleOverlayState(state) },
            onRecognized = { text -> if (text.isNotBlank()) showCaption(text, keepOpen = true) },
            onReply = { item ->
                // Mood is visual-only. Never prefix the spoken/displayed reply
                // with "Happy", "Naraz", "Jealous", etc.
                lastReplyPreview = item.displayText.take(55)
                lastReplyEmotion = item.style.emotion
            },
            onError = { message -> setVisualState(OverlayState.ERROR, message?.take(90) ?: "Voice error") },
            onUnclear = { setVisualState(OverlayState.LISTENING, "Awaaz clear nahi mili — phir bolo") },
            onIdleTimeout = {
                // Overlay mode is hands-free: an empty 25-second window must
                // not turn the persistent listener off. The capture remains
                // alive and a fresh turn is opened automatically.
                session?.interruptAndListen()
                setVisualState(OverlayState.LISTENING, "Sun rahi hoon…")
            },
            onTranscriptionError = { message -> setVisualState(OverlayState.LISTENING, message.take(90)) },
            onLevel = { level -> orbView?.setLevel(level) },
            onSpeechDetected = { setVisualState(OverlayState.LISTENING, "Sun liya — bolte raho…") },
            responder = { command -> respond(command) },
        )
        session = voiceSession
        narrationScope.launch {
            com.kayai.assistant.ai.KayaAgentNarration.step.collect { step ->
                if (step.isNotBlank()) voiceSession.speakProgress(step)
            }
        }
        narrationScope.launch {
            com.kayai.assistant.ai.KayaScreenTaskState.events.collect { event ->
                if (event is com.kayai.assistant.ai.KayaScreenTaskState.TaskEvent.Completed ||
                    event is com.kayai.assistant.ai.KayaScreenTaskState.TaskEvent.Cancelled
                ) {
                    runCatching { com.kayai.assistant.device.KayaScreenCapture.stop() }
                }
            }
        }
        voiceSession.start()
        // Sticky: if the system kills the process, Android restarts the service and
        // the background listener comes back instead of vanishing silently.
        return START_STICKY
    }

    private fun handleOverlayState(state: KayaVoiceState) {
        when (state) {
            KayaVoiceState.IDLE -> setVisualState(OverlayState.IDLE, null)
            KayaVoiceState.LISTENING -> setVisualState(OverlayState.LISTENING, "Sun rahi hoon…")
            KayaVoiceState.THINKING -> setVisualState(OverlayState.THINKING, "Soch rahi hoon…")
            KayaVoiceState.SPEAKING -> setVisualState(
                OverlayState.SPEAKING,
                lastReplyPreview.ifBlank { "Bol rahi hoon…" },
                emotionColor(lastReplyEmotion)
            )
            KayaVoiceState.INTERRUPTED -> setVisualState(OverlayState.INTERRUPTED, "Ruk gayi — bolo…")
            KayaVoiceState.ERROR -> setVisualState(OverlayState.ERROR, "Voice error — orb tap karo")
        }
    }

    private suspend fun respond(command: String): KayaVoiceReply? {
        val now = SystemClock.elapsedRealtime()
        val clean = wakeGate.commandFor(command, now) ?: return null
        if (clean.isEmpty()) {
            wakeGate.armFor(15_000L, SystemClock.elapsedRealtime())
            return KayaVoiceReply("Haan bolo na, sun rahi hoon!")
        }
        wakeGate.disarm()
        val pre = com.kayai.assistant.core.KayaAssistantCoordinator.preRoute(this@MayaOverlayService, clean)
        if (pre is com.kayai.assistant.core.KayaAssistantCoordinator.Outcome.Handled) {
            return KayaVoiceReply(pre.reply, trace = pre.intent.name, speak = pre.speak)
        }
        val action = withContext(Dispatchers.IO) { PhoneActionDispatcher.execute(this@MayaOverlayService, clean) }
        if (action.handled) {
            val nowMs = System.currentTimeMillis()
            runCatching {
                val store = ChatStore(this)
                store.append(StoredMessage(nowMs, clean, true, nowMs))
                store.append(StoredMessage(nowMs + 1, action.message, false, nowMs + 1))
            }
            if (PhoneControl.hasPendingConfirmation()) {
                wakeGate.armAfterConfirmation(SystemClock.elapsedRealtime())
            }
            return KayaVoiceReply(action.message, trace = "Phone action", speak = action.speakReply)
        }
        val result = try {
            FeatureAiService.converse(
                this,
                clean,
                persistToChatStore = true,
                onProgress = { step -> com.kayai.assistant.ai.KayaAgentNarration.publish(step) }
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            com.kayai.assistant.ai.KayaConversationReply(
                text = "Abhi answer process nahi hua. " + (failure.message?.take(120) ?: "Provider busy hai. Thodi der baad dobara bolo."),
                style = com.kayai.assistant.ai.KayAiSpeechStyle.NEUTRAL,
                plan = com.kayai.assistant.ai.KayAiAgentPlanner.plan(clean),
                durationMs = 0L,
            )
        }
        if (PhoneControl.hasPendingConfirmation()) {
            wakeGate.armAfterConfirmation(SystemClock.elapsedRealtime())
        }
        val seconds = result.durationMs / 1000.0
        return KayaVoiceReply(
            speech = result.text,
            style = result.style,
            displayText = result.text,
            trace = "${result.plan.intent.replace('_', ' ')}, ${"%.1f".format(Locale.US, seconds)}s",
        )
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
        KayAiEmotion.FAKE_ANGER -> Color.parseColor("#FF8C5A")
        KayAiEmotion.SURPRISE -> Color.parseColor("#7CEBFF")
        KayAiEmotion.WORRY -> Color.parseColor("#9AA8FF")
        KayAiEmotion.PRIDE -> Color.parseColor("#FFD166")
        KayAiEmotion.BOREDOM -> Color.parseColor("#8A93A6")
        KayAiEmotion.NEUTRAL -> Color.parseColor("#6FE7FF")
    }

    private fun buildOverlayNotification(title: String, text: String, showApprove: Boolean): android.app.Notification {
        val stop = PendingIntent.getService(this, 2, Intent(this, javaClass).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val approve = PendingIntent.getService(this, 4, Intent(this, javaClass).setAction(APPROVE_TASK), PendingIntent.FLAG_IMMUTABLE)
        val openApp = PendingIntent.getActivity(
            this, 3, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, "maya_overlay")
            .setSmallIcon(R.drawable.ic_kaya_notify)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openApp)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
        if (showApprove) builder.addAction(0, "Approve", approve)
        return builder.build()
    }

    private fun refreshNotification(force: Boolean = false) {
        val task = KayaScreenTaskState.snapshot()
        val activeTask = task.task.isNotBlank() && task.status != "Idle" && task.status != "Complete" && task.status != "Stopped"
        val title = when {
            task.needsConfirmation -> "Kaya — confirmation chahiye"
            activeTask -> "Kaya — ${task.status}"
            overlayState == OverlayState.LISTENING -> "Kaya sun rahi hai"
            overlayState == OverlayState.THINKING -> "Kaya soch rahi hai"
            overlayState == OverlayState.SPEAKING -> "Kaya bol rahi hai"
            overlayState == OverlayState.INTERRUPTED -> "Kaya ruki hai — bolo"
            overlayState == OverlayState.ERROR -> "Kaya voice error"
            else -> "Kaya background mein hai"
        }
        val text = when {
            task.needsConfirmation && task.verification.isNotBlank() -> "Approve dabao: ${task.verification.take(80)}"
            activeTask -> com.kayai.assistant.ai.KayaAgentNarration.step.value.ifBlank {
                "${task.status}: ${task.task.take(60)}" + if (task.step.isNotBlank()) " • ${task.step.take(30)}" else ""
            }
            else -> lastReplyPreview.take(60).ifBlank { "\"Hey Kaya\" bolo ya orb tap karo" }
        }
        val key = "$title|$text|${task.needsConfirmation}"
        if (!force && key == lastNotificationKey) return
        lastNotificationKey = key
        runCatching {
            getSystemService(NotificationManager::class.java)?.notify(7, buildOverlayNotification(title, text, task.needsConfirmation))
        }
    }

    private fun fitOverlayOnScreen() {
        val row = container ?: return
        val p = orbParams ?: return
        val d = resources.displayMetrics.density
        val margin = (10 * d).toInt()
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val w = row.width.coerceAtLeast(row.measuredWidth)
        val h = row.height.coerceAtLeast(row.measuredHeight)
        var changed = false
        if (w > 0 && p.x + w > screenW - margin) {
            p.x = (screenW - w - margin).coerceAtLeast(0)
            changed = true
        }
        if (p.x < 0) { p.x = margin; changed = true }
        if (h > 0 && p.y + h > screenH - margin) {
            p.y = (screenH - h - margin).coerceAtLeast((24 * d).toInt())
            changed = true
        }
        if (changed) runCatching { wm.updateViewLayout(row, p) }
    }

    private fun setVisualState(state: OverlayState, caption: String?, accentColor: Int? = null) {
        overlayState = state
        val color = accentColor ?: when (state) {
            OverlayState.IDLE -> Color.parseColor("#6FE7FF")
            OverlayState.LISTENING -> Color.parseColor("#4CE1FF")
            OverlayState.THINKING -> Color.parseColor("#FFC46B")
            OverlayState.SPEAKING -> Color.parseColor("#C59BFF")
            OverlayState.INTERRUPTED -> Color.parseColor("#FFA552")
            OverlayState.ERROR -> Color.parseColor("#FF7A85")
        }
        orbView?.setState(state, color)
        glow?.setAccent(color)
        glow?.on(state != OverlayState.IDLE)
        if (!caption.isNullOrBlank()) {
            showCaption(caption, keepOpen = state != OverlayState.IDLE)
        } else if (state == OverlayState.IDLE) {
            main.removeCallbacks(hideCaption)
            main.postDelayed(hideCaption, 1800L)
        }
        refreshNotification()
    }

    private fun showCaption(text: String, keepOpen: Boolean) {
        captionView?.apply {
            this.text = text.take(90)
            visibility = View.VISIBLE
        }
        container?.post { fitOverlayOnScreen() }
        main.removeCallbacks(hideCaption)
        if (!keepOpen) main.postDelayed(hideCaption, 3000L)
    }

    private fun stopOverlay() {
        KayaScreenTaskState.cancel()
        KayaScreenTaskState.persist(this)
        getSharedPreferences(OVERLAY_PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_EXPLICIT_ENABLED, false).apply()
        stopSelf()
    }

    /** Double tap on the orb: close/open the microphone without closing the overlay. */
    private fun toggleMic() {
        val controller = session ?: return
        if (controller.isActive()) {
            controller.stop()
            setVisualState(OverlayState.IDLE, "Mic band — double tap se on karo", null)
        } else {
            wakeGate.armFor(15_000L, SystemClock.elapsedRealtime())
            if (controller.start()) {
                setVisualState(OverlayState.LISTENING, "Sun rahi hoon…")
            }
        }
    }

    private fun showOverlay() {
        val d = resources.displayMetrics.density
        val screenH = resources.displayMetrics.heightPixels
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        // Drag-to-Stop target: bottom-center circle shown while the orb is dragged.
        stopTarget = TextView(this).apply {
            text = "Stop"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(Color.argb(205, 190, 35, 55))
                setStroke((2 * d).toInt(), Color.argb(255, 255, 125, 135))
            }
            visibility = View.GONE
            val exSize = (88 * d).toInt()
            val ep = WindowManager.LayoutParams(
                exSize, exSize, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )
            ep.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ep.y = (58 * d).toInt()
            runCatching { wm.addView(this, ep) }
        }

        // Four thin, completely non-touchable edge strips form a continuous rotating
        // glow ring around the display while Kaya runs in background, without adding
        // a full-screen overlay that could swallow touches on Android 12+/OEM ROMs.
        glow = null
        edgeGlows = installEdgeGlows(type, d)

        val orbSize = (62 * d).toInt()
        val orb = KayaOrbView(this, false).apply {
            layoutParams = LinearLayout.LayoutParams(orbSize, orbSize)
        }
        val caption = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding((12 * d).toInt(), (7 * d).toInt(), (12 * d).toInt(), (7 * d).toInt())
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(205, 44, 62, 96), Color.argb(185, 16, 28, 52), Color.argb(200, 12, 22, 44))
            ).apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = 21 * d
                setStroke((1 * d).toInt(), Color.argb(130, 255, 255, 255))
            }
            maxWidth = (200 * d).toInt()
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (4 * d).toInt() }
        }
        // Options stay hidden until the orb is tapped.
        val actions = LinearLayout(this@MayaOverlayService).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
        }
        fun optionView(label: String, argb: Int, onPick: () -> Unit): TextView =
            TextView(this@MayaOverlayService).apply {
                text = label
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                gravity = Gravity.CENTER
                setPadding((14 * d).toInt(), (7 * d).toInt(), (14 * d).toInt(), (7 * d).toInt())
                background = android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.argb(235, (android.graphics.Color.red(argb) * 1.18f).toInt().coerceAtMost(255), (android.graphics.Color.green(argb) * 1.18f).toInt().coerceAtMost(255), (android.graphics.Color.blue(argb) * 1.18f).toInt().coerceAtMost(255)),
                        Color.argb(225, android.graphics.Color.red(argb), android.graphics.Color.green(argb), android.graphics.Color.blue(argb)),
                        Color.argb(205, (android.graphics.Color.red(argb) * 0.72f).toInt(), (android.graphics.Color.green(argb) * 0.72f).toInt(), (android.graphics.Color.blue(argb) * 0.72f).toInt())
                    )
                ).apply {
                    shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                    cornerRadius = 17 * d
                    setStroke((1 * d).toInt(), Color.argb(145, 255, 255, 255))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (5 * d).toInt() }
                setOnClickListener {
                    actions.visibility = View.GONE
                    onPick()
                }
            }
        val openAppOption = optionView("KayaAI kholo", Color.argb(225, 42, 112, 232)) {
            val intent = Intent(this@MayaOverlayService, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            runCatching { startActivity(intent) }
        }
        val dashboardOption = optionView("Agent Terminal", Color.argb(225, 47, 150, 125)) {
            val intent = Intent(this@MayaOverlayService, com.kayai.assistant.agent.KayaTerminalDashboardActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(intent) }
        }
        val stopOption = optionView("Stop", Color.argb(225, 190, 45, 70)) {
            stopOverlay()
        }
        actions.addView(openAppOption)
        actions.addView(dashboardOption)
        actions.addView(stopOption)
        actions.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = (5 * d).toInt() }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
            addView(orb)
            addView(caption)
            addView(actions)
        }

        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.TOP or Gravity.START
        p.x = (14 * d).toInt()
        p.y = (screenH * 0.34f).toInt()

        val stopZoneTop = screenH - (190 * d).toInt()
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        var nearStop = false
        orb.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = p.x; startY = p.y
                    dragging = false
                    nearStop = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dist = abs(e.rawX - downX) + abs(e.rawY - downY)
                    if (dist > 14f) {
                        if (!dragging) {
                            dragging = true
                            pendingTapAction?.let { main.removeCallbacks(it) }
                            pendingTapAction = null
                            lastTapUpAtMs = 0L
                            actions.visibility = View.GONE
                            stopTarget?.visibility = View.VISIBLE
                        }
                        p.x = startX + (e.rawX - downX).toInt()
                        p.y = (startY + (e.rawY - downY).toInt()).coerceIn((40 * d).toInt(), screenH - (90 * d).toInt())
                        runCatching { wm.updateViewLayout(row, p) }
                        nearStop = e.rawY > stopZoneTop
                        stopTarget?.apply {
                            text = if (nearStop) "Chhod do\nStop" else "Stop"
                            alpha = if (nearStop) 1f else 0.72f
                        }
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    nearStop = false
                    stopTarget?.visibility = View.GONE
                }
                MotionEvent.ACTION_UP -> {
                    val moved = abs(e.rawX - downX) + abs(e.rawY - downY)
                    val wasNearStop = nearStop
                    dragging = false
                    nearStop = false
                    stopTarget?.visibility = View.GONE
                    if (moved < 20) {
                        val now = SystemClock.elapsedRealtime()
                        val pending = pendingTapAction
                        val isDoubleTap = lastTapUpAtMs != 0L && now - lastTapUpAtMs in 1..400L
                        if (isDoubleTap) {
                            // Double tap: cancel pending options toggle and close/open the mic.
                            pending?.let { main.removeCallbacks(it) }
                            pendingTapAction = null
                            if (pending == null) {
                                // First tap already opened the options panel; close it.
                                actions.visibility = View.GONE
                            }
                            lastTapUpAtMs = 0L
                            toggleMic()
                        } else {
                            lastTapUpAtMs = now
                            val action = Runnable {
                                pendingTapAction = null
                                actions.visibility = if (actions.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                                row.post { fitOverlayOnScreen() }
                            }
                            pendingTapAction = action
                            main.postDelayed(action, 300L)
                        }
                    } else if (wasNearStop) {
                        stopOverlay()
                    } else {
                        // Smooth snap to nearest screen edge so Kaya never blocks the center.
                        val screenW = resources.displayMetrics.widthPixels
                        val rowWidth = row.width.coerceAtLeast(orbSize)
                        val targetX = if (p.x + orbSize / 2 < screenW / 2) (10 * d).toInt()
                        else (screenW - rowWidth - (10 * d).toInt()).coerceAtLeast(0)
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
        val taskCaptionUpdater = object : Runnable {
            override fun run() {
                val task = KayaScreenTaskState.snapshot()
                val activeTask = task.task.isNotBlank() && task.status != "Idle" && task.status != "Complete" && task.status != "Stopped"
                if (activeTask) {
                    val activeTodo = com.kayai.assistant.ai.KayaTaskTodoState.snapshot()
                        .firstOrNull { it.status == com.kayai.assistant.ai.KayaTaskTodoState.IN_PROGRESS }
                        ?.content
                    val narration = com.kayai.assistant.ai.KayaAgentNarration.step.value
                    val text = if (task.needsConfirmation && task.verification.isNotBlank()) {
                        "Approve dabao: ${task.verification.take(45)}"
                    } else if (narration.isNotBlank()) {
                        narration.take(90)
                    } else "${task.status}: ${(activeTodo ?: task.task).take(45)}"
                    if (task.needsConfirmation) {
                        showCaption(text, keepOpen = true)
                        actions.visibility = View.VISIBLE
                        row.post { fitOverlayOnScreen() }
                    } else if (captionView?.text?.toString() != text) {
                        showCaption(text, keepOpen = true)
                    }
                }
                refreshNotification()
                main.postDelayed(this, 1_000L)
            }
        }
        container = row
        orbView = orb
        captionView = caption
        orbParams = p
        row.post { fitOverlayOnScreen() }
        main.post(taskCaptionUpdater)
        refreshNotification()
    }

    override fun onDestroy() {
        narrationScope.cancel()
        com.kayai.assistant.ai.KayaAgentNarration.clear()
        isRunning = false
        isContinuation = false
        main.removeCallbacksAndMessages(null)
        runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
        wakeLock = null
        session?.release()
        session = null
        container?.let { runCatching { wm.removeView(it) } }
        glow?.let { runCatching { wm.removeView(it) } }
        stopTarget?.let { runCatching { wm.removeView(it) } }
        edgeGlows.forEach { runCatching { wm.removeView(it) } }
        edgeGlows = emptyList()
        container = null
        orbView = null
        captionView = null
        glow = null
        stopTarget = null
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    private enum class OverlayState { IDLE, LISTENING, THINKING, SPEAKING, INTERRUPTED, ERROR }

    private class KayaOrbView(context: android.content.Context, private val male: Boolean = false) : View(context) {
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
            if (state == OverlayState.LISTENING || state == OverlayState.SPEAKING) invalidate()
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
                OverlayState.INTERRUPTED -> 4.2f
                OverlayState.ERROR -> 0.8f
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

            // Tiny portrait face keeps the floating overlay visually consistent with Kaya's
            // new character instead of showing only a generic glowing sphere.
            val headW = coreR * 0.88f
            val headH = coreR * 1.02f
            val headTop = cy - headH * 0.58f
            paint.shader = null
            paint.color = if (male) Color.rgb(28, 24, 34) else Color.rgb(30, 22, 43)
            canvas.drawOval(cx - headW * 0.62f, headTop - (if (male) headH * 0.04f else headH * 0.10f),
                cx + headW * 0.62f, cy + headH * 0.82f, paint)
            paint.color = if (male) Color.rgb(226, 184, 156) else Color.rgb(255, 218, 202)
            canvas.drawOval(cx - headW * 0.43f, headTop, cx + headW * 0.43f,
                headTop + headH, paint)
            paint.color = if (male) Color.rgb(34, 27, 38) else Color.rgb(39, 27, 49)
            canvas.drawOval(cx - headW * 0.46f, headTop - headH * 0.10f,
                cx + headW * 0.46f, headTop + headH * (if (male) 0.22f else 0.30f), paint)
            if (!male) {
                // Side locks frame the cheeks for Kaya; Kabir gets a short cropped cut.
                canvas.drawRoundRect(cx - headW * 0.54f, headTop + headH * 0.10f,
                    cx - headW * 0.36f, headTop + headH * 0.88f, headW * 0.12f, headW * 0.12f, paint)
                canvas.drawRoundRect(cx + headW * 0.36f, headTop + headH * 0.10f,
                    cx + headW * 0.54f, headTop + headH * 0.88f, headW * 0.12f, headW * 0.12f, paint)
            }
            paint.color = Color.rgb(63, 38, 43)
            val eyeY = headTop + headH * 0.48f
            canvas.drawCircle(cx - headW * 0.18f, eyeY, headW * 0.045f, paint)
            canvas.drawCircle(cx + headW * 0.18f, eyeY, headW * 0.045f, paint)
            paint.color = if (male) Color.rgb(150, 96, 92) else Color.rgb(190, 77, 103)
            canvas.drawRoundRect(cx - headW * 0.10f, headTop + headH * 0.70f,
                cx + headW * 0.10f, headTop + headH * 0.75f, headW * 0.05f, headW * 0.05f, paint)

            // Orbit arc
            paint.shader = null
            ringPaint.color = accent
            ringPaint.strokeWidth = r * 0.07f
            val d = r * 0.72f
            val sweep = when (state) {
                OverlayState.THINKING -> 140f
                OverlayState.INTERRUPTED -> 90f
                OverlayState.ERROR -> 210f
                else -> 220f
            }
            canvas.drawArc(cx - d, cy - d, cx + d, cy + d, angle, sweep, false, ringPaint)

            if (state != OverlayState.IDLE || abs(wave) > 0.01f) {
                postInvalidateOnAnimation()
            }
        }
    }

    private fun installEdgeGlows(type: Int, d: Float): List<View> {
        val thick = (14 * d).toInt()
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        return (0 until 4).map { edge ->
            val view = EdgeGlowView(this, edge, thick)
            val lp = when (edge) {
                0 -> WindowManager.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, thick, type, flags, PixelFormat.TRANSLUCENT).apply {
                    gravity = Gravity.TOP
                }
                1 -> WindowManager.LayoutParams(thick, android.view.ViewGroup.LayoutParams.MATCH_PARENT, type, flags, PixelFormat.TRANSLUCENT).apply {
                    gravity = Gravity.RIGHT
                }
                2 -> WindowManager.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, thick, type, flags, PixelFormat.TRANSLUCENT).apply {
                    gravity = Gravity.BOTTOM
                }
                else -> WindowManager.LayoutParams(thick, android.view.ViewGroup.LayoutParams.MATCH_PARENT, type, flags, PixelFormat.TRANSLUCENT).apply {
                    gravity = Gravity.LEFT
                }
            }
            runCatching { wm.addView(view, lp) }
            view
        }
    }

    /** Thin edge strip with a travelling coloured glow; four instances ring the screen. */
    private class EdgeGlowView(
        context: android.content.Context,
        private val edge: Int,
        private val thick: Int
    ) : View(context) {
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val now = SystemClock.uptimeMillis().toFloat()
            val progress = ((now / 5_200f) + edge * 0.25f) % 1f
            val hue = (Color.HSVToColor(floatArrayOf((now / 55f + edge * 40f) % 360f, 0.78f, 1f)) and 0x00FFFFFF) or 0x99000000.toInt()
            // Constant soft rim on all four sides.
            rimPaint.shader = LinearGradient(
                0f, 0f, if (w > h) w else 0f, if (h > w) h else 0f,
                intArrayOf(Color.TRANSPARENT, hue, Color.TRANSPARENT), null, Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, rimPaint)
            // Travelling comet completes one full lap around the four edges.
            val cx: Float
            val cy: Float
            when (edge) {
                0 -> { cx = progress * w; cy = 0f }
                1 -> { cx = w; cy = progress * h }
                2 -> { cx = (1f - progress) * w; cy = h }
                else -> { cx = 0f; cy = (1f - progress) * h }
            }
            val rad = (thick * 12f).coerceAtLeast(140f)
            glowPaint.shader = RadialGradient(
                cx, cy, rad,
                intArrayOf(Color.argb(220, 120, 225, 255), Color.argb(110, 155, 120, 255), Color.TRANSPARENT),
                floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, glowPaint)
            postInvalidateOnAnimation()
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
        const val ACTION_CONTINUE_LIVE = "com.kayai.assistant.CONTINUE_LIVE"
        const val APPROVE_TASK = "com.kayai.assistant.OVERLAY_APPROVE_TASK"
        const val OVERLAY_PREFS = "kayai_overlay_prefs"
        const val KEY_AUTO_ON_BACKGROUND = "auto_on_background"
        private const val KEY_EXPLICIT_ENABLED = "overlay_explicit_enabled"
        @Volatile var isRunning: Boolean = false
    }
}
