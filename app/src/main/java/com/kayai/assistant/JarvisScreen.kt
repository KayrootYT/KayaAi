package com.kayai.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import com.kayai.assistant.ai.KayAiAgentPlanner
import com.kayai.assistant.data.MemoryStore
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.kayai.assistant.ai.FeatureAiService
import com.kayai.assistant.ai.KayAiEmotion
import com.kayai.assistant.ai.KayAiEmotionEngine
import com.kayai.assistant.ai.KayAiSpeechStyle
import com.kayai.assistant.data.ChatStore
import com.kayai.assistant.data.StoredMessage
import com.kayai.assistant.voice.KayAiConversationTurnController
import kotlinx.coroutines.launch
import java.util.Locale

/** Hands-free loop: listen -> phone action or unified AI brain -> natural voice -> listen. */
@Composable
internal fun JarvisScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val chatStore = remember { ChatStore(context) }
    var state by remember { mutableStateOf("TAP TO START") }
    var heard by remember { mutableStateOf("") }
    var reply by remember { mutableStateOf("") }
    var activeEmotion by remember { mutableStateOf(KayAiEmotion.NEUTRAL) }
    var active by remember { mutableStateOf(false) }
    var level by remember { mutableStateOf(0f) }
    var misses by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var trace by remember { mutableStateOf("") }
    var listeningTurn by remember { mutableStateOf<KayAiConversationTurnController.ListeningTurn?>(null) }
    val turnController = remember { KayAiConversationTurnController() }
    val recognizer = remember {
        if (SpeechRecognizer.isRecognitionAvailable(context)) SpeechRecognizer.createSpeechRecognizer(context) else null
    }
    val engine = remember { VoiceEngine(context) }

    fun listen() {
        if (!active || recognizer == null) return
        // Cancel the previous recognition session before opening a fresh microphone turn.
        runCatching { recognizer.cancel() }
        listeningTurn = turnController.beginListening()
        state = "LISTENING"
        runCatching {
            recognizer.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            )
        }
    }
    fun stop(message: String = "TAP TO START") {
        active = false
        turnController.stop()
        listeningTurn = null
        recognizer?.cancel()
        engine.stop()
        level = 0f
        state = message
    }
    fun speak(text: String, style: KayAiSpeechStyle = KayAiSpeechStyle.NEUTRAL) {
        reply = text
        activeEmotion = style.emotion
        if (!active) return
        turnController.beginSpeaking()
        state = "SPEAKING"
        if (!engine.speak(text.take(3900), style, applyProfileOffset = true) { scope.launch { listen() } }) listen()
    }
    fun handle(text: String, label: String? = null) {
        if (busy) return
        val responseTurn = listeningTurn
        heard = label ?: text
        reply = ""
        trace = ""
        turnController.beginThinking()
        state = "THINKING"
        if (label == null || text == "usage report" || text == "digest") {
            val action = PhoneActionDispatcher.execute(context, text)
            if (action.handled) {
                trace = "Phone action"
                val now = System.currentTimeMillis()
                runCatching {
                    chatStore.append(StoredMessage(now, text, true, now))
                    chatStore.append(StoredMessage(now + 1, action.message, false, now + 1))
                }
                speak(action.message)
                return
            }
        }
        busy = true
        scope.launch {
            try {
                val result = FeatureAiService.converse(context, text, persistToChatStore = true)
                // Ignore an AI result if the user tapped or spoke over the assistant meanwhile.
                if (responseTurn == null || !turnController.isCurrent(responseTurn)) return@launch
                val seconds = result.durationMs / 1000.0
                val actionSummary = if (result.actionNotes.isNotEmpty()) " • " + result.actionNotes.joinToString(" | ") else ""
                trace = "${result.plan.intent.replace('_', ' ')}, ${"%.1f".format(seconds)}s$actionSummary"
                speak(result.text, result.style)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (e: Exception) {
                reply = e.message ?: "AI reply failed. API key aur internet check karo."
                stop("ERROR")
            } finally {
                busy = false
            }
        }
    }
    fun start() {
        if (recognizer == null) { state = "NO SPEECH SERVICE"; return }
        context.stopService(Intent(context, MayaOverlayService::class.java))
        active = true
        misses = 0
        listen()
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) start() else state = "MIC PERMISSION NEEDED"
    }

    fun startOverlay() {
        if (!android.provider.Settings.canDrawOverlays(context)) {
            context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:" + context.packageName)))
            return
        }
        stop()
        ContextCompat.startForegroundService(context, Intent(context, MayaOverlayService::class.java))
        onClose()
    }
    val overlayPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startOverlay()
    }

    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { if (active) stop() }

    DisposableEffect(Unit) {
        engine.onBargeIn = {
            mainThreadBargeIn@ run {
                if (active) {
                    recognizer?.cancel()
                    turnController.interruptAndListen()
                    listeningTurn = null
                    listen()
                }
            }
        }
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                val turn = listeningTurn
                if (turn == null) return
                if (text.isNullOrBlank()) {
                    if (active && turnController.currentState() == KayAiConversationTurnController.State.LISTENING) listen()
                    return
                }
                if (!turnController.acceptFinalResult(turn, text)) return
                misses = 0
                handle(text)
            }
            override fun onPartialResults(partial: Bundle?) {
                if (turnController.currentState() != KayAiConversationTurnController.State.LISTENING) return
                partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { heard = it }
            }
            override fun onError(error: Int) {
                if (!active || turnController.currentState() != KayAiConversationTurnController.State.LISTENING) return
                val silent = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                    recognizer?.cancel()
                    scope.launch { kotlinx.coroutines.delay(500); listen() }
                } else if (silent && ++misses < 4) listen()
                else stop(if (silent) "TAP TO START" else "MIC ERROR $error")
            }
            override fun onRmsChanged(rms: Float) { level = (rms / 10f).coerceIn(0f, 1f) }
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { level = 0f }
            override fun onEvent(type: Int, params: Bundle?) {}
        })
        onDispose { active = false; turnController.stop(); recognizer?.destroy(); engine.release() }
    }

    fun runPreset(label: String, prompt: String) {
        if (busy) return
        recognizer?.cancel()
        engine.stop()
        handle(prompt, label)
    }
    fun toggleMic() {
        if (!active) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start()
            else permission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        // While Kaya is talking/thinking, a tap means "stop and listen to me", not "turn off".
        if (state == "SPEAKING" || state == "THINKING") {
            engine.stop()
            recognizer?.cancel()
            turnController.interruptAndListen()
            listeningTurn = null
            busy = false
            listen()
        } else {
            stop()
        }
    }
    LaunchedEffect(Unit) { if (WakeSignal.consume() && !active) toggleMic() }
    val calendarPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        runPreset("Digest", "digest")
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
        0f, 360f, infiniteRepeatable(tween(18000, easing = LinearEasing)), label = "spin"
    )
    val accent = when (state) {
        "THINKING" -> Color(0xFFFFC46B)
        "ERROR" -> Color(0xFFFF7A85)
        "SPEAKING" -> when (activeEmotion) {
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
        else -> Color(0xFF6FE7FF)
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
                border = androidx.compose.foundation.BorderStroke(1.dp, accent.copy(alpha = 0.45f))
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
        Canvas(Modifier.padding(vertical = 12.dp).size(220.dp).clickable(onClickLabel = "Start or stop listening") { toggleMic() }) {
            val spin = spinState.value
            val r = size.minDimension / 2
            val core = r * (0.46f + 0.16f * level)
            drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = 0.45f), Color.Transparent), radius = r), r)
            drawCircle(Brush.radialGradient(listOf(Color.White, accent, accent.copy(alpha = 0.15f)), radius = core), core)
            listOf(0.72f, 0.9f).forEachIndexed { i, f ->
                val d = r * f
                drawArc(
                    accent.copy(alpha = 0.8f - i * 0.35f), spin * (if (i == 0) 1 else -1), 250f, false,
                    topLeft = Offset(center.x - d, center.y - d), size = Size(d * 2, d * 2),
                    style = Stroke(2.dp.toPx()),
                )
            }
        }
        Text(
            if (state == "TAP TO START") "Orb dabakar boliye" else state.lowercase().replaceFirstChar { it.uppercase() },
            color = accent, fontSize = 16.sp,
        )
        Column(
            Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp).verticalScroll(rememberScrollState()),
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
                        .clickable(enabled = !busy) {
                            if (label != "Digest") runPreset(label, prompt())
                            else calendarPermission.launch(Manifest.permission.READ_CALENDAR)
                        },
                    shape = RoundedCornerShape(999.dp),
                    color = palette.surface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, palette.border)
                ) {
                    Text(
                        label,
                        Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        color = colors.onSurface.copy(alpha = if (busy) 0.5f else 1f),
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
            TextButton(onClick = { context.stopService(Intent(context, MayaOverlayService::class.java)) }) { Text("Stop overlay", color = muted) }
        }
    }
}
