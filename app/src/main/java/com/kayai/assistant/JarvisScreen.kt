package com.kayai.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.kayai.assistant.ai.FeatureAiService
import com.kayai.assistant.ai.KayAiEmotion
import com.kayai.assistant.ai.KayAiEmotionEngine
import com.kayai.assistant.ai.KayAiSpeechStyle
import com.kayai.assistant.data.ChatStore
import com.kayai.assistant.data.MemoryStore
import com.kayai.assistant.data.StoredMessage
import com.kayai.assistant.voice.KayaSharedVoiceSession
import com.kayai.assistant.voice.KayaVoiceReply
import com.kayai.assistant.voice.KayaVoiceState

/**
 * Hands-free loop: own-VAD listening -> own CTC recognition -> phone action or unified AI
 * brain -> own formant TTS -> listening again. All states (including Interrupted) are driven
 * by the same [KayaSharedVoiceSession] used by the floating overlay.
 */
@Composable
internal fun JarvisScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val chatStore = remember { ChatStore(context) }
    var state by remember { mutableStateOf(KayaVoiceState.IDLE) }
    var heard by remember { mutableStateOf("") }
    var reply by remember { mutableStateOf("") }
    var trace by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var activeEmotion by remember { mutableStateOf(KayAiEmotion.NEUTRAL) }
    var level by remember { mutableStateOf(0f) }

    val session = remember {
        KayaSharedVoiceSession(
            context = context,
            onState = { newState ->
                state = newState
                if (newState != KayaVoiceState.ERROR) errorText = null
            },
            onRecognized = { text ->
                heard = text
                reply = ""
                trace = ""
            },
            onReply = { item ->
                reply = item.displayText
                activeEmotion = item.style.emotion
                trace = item.trace
            },
            onError = { message -> errorText = message ?: "Voice session error." },
            onLevel = { value -> level = value },
            responder = { command ->
                val action = PhoneActionDispatcher.execute(context, command)
                if (action.handled) {
                    val now = System.currentTimeMillis()
                    runCatching {
                        chatStore.append(StoredMessage(now, command, true, now))
                        chatStore.append(StoredMessage(now + 1, action.message, false, now + 1))
                    }
                    KayaVoiceReply(action.message, trace = "Phone action")
                } else {
                    val result = FeatureAiService.converse(context, command, persistToChatStore = true)
                    val seconds = result.durationMs / 1000.0
                    val actionSummary = if (result.actionNotes.isNotEmpty()) {
                        " • " + result.actionNotes.joinToString(" | ")
                    } else ""
                    KayaVoiceReply(
                        speech = result.text,
                        style = result.style,
                        displayText = result.text,
                        trace = "${result.plan.intent.replace('_', ' ')}, ${"%.1f".format(seconds)}s$actionSummary",
                    )
                }
            },
        )
    }

    DisposableEffect(session) {
        onDispose { session.release() }
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) {
        if (session.isActive()) session.stop()
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            session.start()
        } else {
            errorText = "Microphone permission chahiye."
        }
    }

    fun toggleMic() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        session.onMicTap()
    }

    fun startOverlay() {
        if (!android.provider.Settings.canDrawOverlays(context)) {
            context.startActivity(
                Intent(
                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + context.packageName)
                )
            )
            return
        }
        session.stop()
        ContextCompat.startForegroundService(context, Intent(context, MayaOverlayService::class.java))
        onClose()
    }
    val overlayPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startOverlay()
        } else {
            errorText = "Overlay ke liye microphone permission chahiye."
        }
    }

    fun runPreset(label: String, prompt: String) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        val ok = session.submitManual(prompt, label)
        if (!ok) errorText = "Preset start nahi hua."
    }

    LaunchedEffect(Unit) {
        if (WakeSignal.consume() && !session.isActive()) toggleMic()
    }

    val calendarPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) runPreset("Digest", "digest") else errorText = "Digest ke liye calendar permission chahiye."
    }
    val presets = listOf(
        "Daily brief" to {
            val notes = MemoryStore(context).all().takeLast(8).joinToString("\n") { "- " + it.take(200) }
            "Aaj ${java.time.LocalDate.now()} hai. In saved notes se mera chhota daily brief banao. " +
                "Live news, email ya calendar ka data nahi hai, unhe invent mat karo.\n$notes"
        },
        "Digest" to { "digest" },
        "Usage report" to { "usage report" },
        "Deep think" to { "Meri pichli baat ko step by step deeply analyze karo. Agar koi baat nahi hui to topic poochho." },
        "Code help" to { "Mujhe code debug karne mein help chahiye. Pehle poochho kaunsa error hai." },
    )

    val spinState = rememberInfiniteTransition(label = "orb").animateFloat(
        0f, 360f, infiniteRepeatable(tween(9000, easing = LinearEasing)), label = "spin"
    )
    val pulseState = rememberInfiniteTransition(label = "pulse").animateFloat(
        0.90f, 1.10f,
        infiniteRepeatable(tween(if (state == KayaVoiceState.THINKING) 620 else 980, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse"
    )
    val accent = when (state) {
        KayaVoiceState.THINKING -> Color(0xFFFFC46B)
        KayaVoiceState.ERROR -> Color(0xFFFF7A85)
        KayaVoiceState.INTERRUPTED -> Color(0xFFFFA552)
        KayaVoiceState.LISTENING -> Color(0xFF6FE7FF)
        KayaVoiceState.SPEAKING -> when (activeEmotion) {
            KayAiEmotion.JOY, KayAiEmotion.EXCITEMENT -> Color(0xFFFFD166)
            KayAiEmotion.ANGER -> Color(0xFFFF5C6C)
            KayAiEmotion.FRUSTRATION -> Color(0xFFFF8C5A)
            KayAiEmotion.JEALOUS -> Color(0xFFFF4FA3)
            KayAiEmotion.NARAZ -> Color(0xFFB07CFF)
            KayAiEmotion.SADNESS -> Color(0xFF5DA9FF)
            KayAiEmotion.AFFECTION, KayAiEmotion.CARING, KayAiEmotion.SHY -> Color(0xFFFF8FB1)
            KayAiEmotion.PLAYFUL, KayAiEmotion.TEASING -> Color(0xFFC59BFF)
            KayAiEmotion.NEUTRAL -> Color(0xFFC59BFF)
        }
        KayaVoiceState.IDLE -> Color(0xFF9AB8FF)
    }
    val statusLabel = when (state) {
        KayaVoiceState.IDLE -> "TAP TO START"
        KayaVoiceState.LISTENING -> "SUN RAHI HOON…"
        KayaVoiceState.THINKING -> "SOCH RAHI HOON…"
        KayaVoiceState.SPEAKING -> "BOL RAHI HOON…"
        KayaVoiceState.INTERRUPTED -> "RUK GAYI — BOLO…"
        KayaVoiceState.ERROR -> "ERROR — TAP TO RETRY"
    }
    val micLabel = when (state) {
        KayaVoiceState.IDLE, KayaVoiceState.ERROR -> "Start Listening"
        KayaVoiceState.LISTENING -> "Stop Listening"
        KayaVoiceState.THINKING, KayaVoiceState.SPEAKING, KayaVoiceState.INTERRUPTED -> "Interrupt & Listen"
    }
    val colors = MaterialTheme.colorScheme
    val palette = rememberGlassPalette()
    val muted = colors.onSurfaceVariant

    Column(
        Modifier.fillMaxSize().padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text("Kaya", color = colors.onBackground, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = accent.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
            ) {
                Text(
                    "Mood: ${KayAiEmotionEngine.displayLabel(activeEmotion)}",
                    Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    color = accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        // Live state strip: Listening / Thinking / Speaking / Interrupted
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(
                KayaVoiceState.LISTENING to "Listening",
                KayaVoiceState.THINKING to "Thinking",
                KayaVoiceState.SPEAKING to "Speaking",
                KayaVoiceState.INTERRUPTED to "Interrupted",
            ).forEach { (target, label) ->
                val activePhase = state == target
                Surface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    color = if (activePhase) accent.copy(alpha = 0.24f) else palette.surface.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, if (activePhase) accent else palette.border.copy(alpha = 0.5f))
                ) {
                    Text(
                        label,
                        Modifier.padding(vertical = 6.dp),
                        color = if (activePhase) accent else muted,
                        fontSize = 10.sp,
                        fontWeight = if (activePhase) FontWeight.Bold else FontWeight.Medium,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
        }
        Canvas(
            Modifier.padding(vertical = 12.dp).size(220.dp).clickable(onClickLabel = "Start, stop or interrupt listening") { toggleMic() }
        ) {
            val spin = spinState.value
            val pulse = pulseState.value
            val currentState = state
            val currentLevel = level
            val r = size.minDimension / 2
            val core = r * when (currentState) {
                KayaVoiceState.SPEAKING -> (0.50f + 0.08f * currentLevel + 0.05f * (pulse - 1f) * 10f)
                KayaVoiceState.LISTENING -> (0.44f + 0.18f * currentLevel)
                KayaVoiceState.THINKING -> 0.40f * pulse
                else -> 0.46f
            }
            drawCircle(
                Brush.radialGradient(listOf(accent.copy(alpha = 0.45f), Color.Transparent), radius = r),
                r, center
            )
            drawCircle(
                Brush.radialGradient(listOf(Color.White, accent, accent.copy(alpha = 0.15f)), radius = core),
                core, center
            )
            when (currentState) {
                KayaVoiceState.LISTENING -> {
                    listOf(0.72f, 0.88f, 1.0f).forEachIndexed { i, f ->
                        val d = r * f * (0.94f + 0.06f * pulse + i * 0.02f)
                        drawArc(
                            accent.copy(alpha = 0.85f - i * 0.22f),
                            spin * (if (i % 2 == 0) 0.25f else -0.18f),
                            240f - i * 20f,
                            false,
                            topLeft = Offset(center.x - d, center.y - d),
                            size = Size(d * 2, d * 2),
                            style = Stroke(2.dp.toPx())
                        )
                    }
                }
                KayaVoiceState.THINKING -> {
                    listOf(0.74f, 0.92f).forEachIndexed { i, f ->
                        val d = r * f
                        drawArc(
                            accent.copy(alpha = 0.9f - i * 0.25f),
                            spin * 1.8f * (if (i == 0) 1 else -1),
                            130f,
                            false,
                            topLeft = Offset(center.x - d, center.y - d),
                            size = Size(d * 2, d * 2),
                            style = Stroke(3.dp.toPx())
                        )
                    }
                    drawCircle(accent.copy(alpha = 0.20f), r * 0.30f * pulse, center, style = Stroke(2.dp.toPx()))
                }
                KayaVoiceState.SPEAKING -> {
                    listOf(0.70f, 0.84f, 0.98f).forEachIndexed { i, f ->
                        val d = r * f * (0.92f + 0.08f * pulse)
                        drawArc(
                            accent.copy(alpha = 0.9f - i * 0.22f),
                            spin * 0.6f * (if (i % 2 == 0) 1 else -1),
                            300f,
                            false,
                            topLeft = Offset(center.x - d, center.y - d),
                            size = Size(d * 2, d * 2),
                            style = Stroke(3.dp.toPx())
                        )
                    }
                }
                KayaVoiceState.INTERRUPTED -> {
                    drawArc(
                        accent.copy(alpha = 0.9f),
                        -45f, 150f, false,
                        topLeft = Offset(center.x - r * 0.82f, center.y - r * 0.82f),
                        size = Size(r * 1.64f, r * 1.64f),
                        style = Stroke(4.dp.toPx())
                    )
                    drawArc(
                        accent.copy(alpha = 0.55f),
                        135f, 120f, false,
                        topLeft = Offset(center.x - r * 0.94f, center.y - r * 0.94f),
                        size = Size(r * 1.88f, r * 1.88f),
                        style = Stroke(2.dp.toPx())
                    )
                }
                KayaVoiceState.ERROR -> {
                    drawCircle(accent.copy(alpha = 0.75f), r * 0.9f, center, style = Stroke(3.dp.toPx()))
                }
                KayaVoiceState.IDLE -> {
                    drawArc(
                        accent.copy(alpha = 0.55f), spin * 0.2f, 260f, false,
                        topLeft = Offset(center.x - r * 0.82f, center.y - r * 0.82f),
                        size = Size(r * 1.64f, r * 1.64f),
                        style = Stroke(2.dp.toPx())
                    )
                }
            }
        }
        Text(statusLabel, color = accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        errorText?.let {
            Text(
                it,
                color = colors.error,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 6.dp, start = 8.dp, end = 8.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
        // Mic button reflects state: start / stop / interrupt+listen
        Button(
            onClick = { toggleMic() },
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(containerColor = accent.copy(alpha = 0.18f), contentColor = accent)
        ) {
            Text(micLabel, fontWeight = FontWeight.SemiBold)
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (heard.isNotBlank()) Text(heard, color = muted)
            if (reply.isNotBlank()) GlassCard(Modifier.fillMaxWidth(), corner = 20.dp, strong = true) {
                Text(reply, Modifier.fillMaxWidth().padding(16.dp), color = colors.onSurface, lineHeight = 22.sp)
            }
            if (trace.isNotBlank()) Text(trace, color = muted, fontSize = 12.sp)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            presets.forEach { (label, prompt) ->
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable {
                            if (label != "Digest") runPreset(label, prompt())
                            else calendarPermission.launch(Manifest.permission.READ_CALENDAR)
                        },
                    shape = RoundedCornerShape(999.dp),
                    color = palette.surface,
                    border = BorderStroke(1.dp, palette.border)
                ) {
                    Text(
                        label,
                        Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        color = colors.onSurface,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
            TextButton(onClick = {
                overlayPermissions.launch(
                    arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS) +
                        if (android.os.Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray()
                )
            }) { Text("Home screen mode", color = colors.primary) }
            TextButton(onClick = {
                session.stop()
                context.stopService(Intent(context, MayaOverlayService::class.java))
            }) { Text("Stop overlay", color = muted) }
        }
    }
    // Keep an explicit coroutine hook so a rapid close/cancel does not leave pending work.
    LaunchedEffect(state) {
        if (state == KayaVoiceState.IDLE) level = 0f
    }
}
