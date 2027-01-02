package com.kayai.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.kayai.assistant.ui.iosPressFeedback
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Hands-free loop: own-VAD listening -> own CTC recognition -> phone action or unified AI
 * brain -> own formant TTS -> listening again. All states (including Interrupted) are driven
 * by the same [KayaSharedVoiceSession] used by the floating overlay.
 */
@Composable
internal fun JarvisScreen(onClose: () -> Unit, onOpenVoiceStudio: (String) -> Unit = {}) {
    val context = LocalContext.current
    val chatStore = remember { ChatStore(context) }
    var state by remember { mutableStateOf(KayaVoiceState.IDLE) }
    var heard by remember { mutableStateOf("") }
    var reply by remember { mutableStateOf("") }
    var trace by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var activeEmotion by remember { mutableStateOf(KayAiEmotion.NEUTRAL) }
    var level by remember { mutableStateOf(0f) }
    var liveStep by remember { mutableStateOf("") }
    var bgTaskStep by remember { mutableStateOf("") }
    var speakerStatus by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        com.kayai.assistant.ai.KayaScreenTaskState.restore(context)
    }
    LaunchedEffect(Unit) {
        com.kayai.assistant.ai.KayaAgentNarration.step.collect { step ->
            if (step.isNotBlank()) {
                liveStep = step
                KayaLiveSessionState.session?.speakProgress(step)
            }
        }
    }
    val session = remember {
        KayaSharedVoiceSession(
            context = context,
            onState = { newState ->
                state = newState
                if (newState == KayaVoiceState.IDLE) liveStep = ""
                if (newState != KayaVoiceState.ERROR) errorText = null
                KayaLiveSessionState.currentState = newState
                KayaLiveSessionState.mirrorListener?.invoke(newState)
                KayaLiveSessionState.inAppLive = when (newState) {
                    KayaVoiceState.LISTENING,
                    KayaVoiceState.THINKING,
                    KayaVoiceState.SPEAKING,
                    KayaVoiceState.INTERRUPTED -> true
                    else -> KayaLiveSessionState.session?.isActive() == true
                }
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
            onUnclear = {
                heard = "Awaaz clear nahi mili… mic ke paas se saaf bolo."
            },
            onIdleTimeout = {
                heard = "Kuch sunai nahi diya — mic band ho gaya. Tap karke phir bolo."
            },
            onTranscriptionError = { message ->
                heard = "Sunne mein dikkat: $message"
            },
            onLevel = { value -> level = value },
            onSpeakerIdentified = { name, role ->
                speakerStatus = when {
                    name == "" && role == null -> null
                    !name.isNullOrBlank() -> "Voice Guardian: $name • ${role ?: "recognized"}"
                    else -> "Voice Guardian: is awaaz ka profile match nahi mila"
                }
            },
            responder = { command ->
                val pre = com.kayai.assistant.core.KayaAssistantCoordinator.preRoute(context, command)
                if (pre is com.kayai.assistant.core.KayaAssistantCoordinator.Outcome.Handled) {
                    val now = System.currentTimeMillis()
                    runCatching {
                        chatStore.append(StoredMessage(now, command, true, now))
                        chatStore.append(StoredMessage(now + 1, pre.reply, false, now + 1))
                    }
                    KayaVoiceReply(pre.reply, trace = pre.intent.name, speak = pre.speak)
                } else {
                val action = withContext(Dispatchers.IO) { PhoneActionDispatcher.execute(context, command) }
                if (action.handled) {
                    val now = System.currentTimeMillis()
                    runCatching {
                        chatStore.append(StoredMessage(now, command, true, now))
                        chatStore.append(StoredMessage(now + 1, action.message, false, now + 1))
                    }
                    KayaVoiceReply(action.message, trace = "Phone action", speak = action.speakReply)
                } else {
                    val result = try {
                        FeatureAiService.converse(
                            context,
                            command,
                            persistToChatStore = true,
                            onProgress = { step ->
                                liveStep = step
                                com.kayai.assistant.ai.KayaAgentNarration.publish(step)
                            }
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Throwable) {
                        com.kayai.assistant.ai.KayaConversationReply(
                            text = "Abhi answer process nahi hua. " + (failure.message?.take(120) ?: "Provider busy hai. Thodi der baad dobara bolo."),
                            style = com.kayai.assistant.ai.KayAiSpeechStyle.NEUTRAL,
                            plan = com.kayai.assistant.ai.KayAiAgentPlanner.plan(command),
                            durationMs = 0L,
                        )
                    }
                    val seconds = result.durationMs / 1000.0
                    val webSummary = if (result.webSources.isNotEmpty()) {
                        " • Web se mila: " + result.webSources.first().title.take(60)
                    } else ""
                    val actionSummary = if (result.actionNotes.isNotEmpty()) {
                        " • " + result.actionNotes.distinct().take(4).joinToString(" | ")
                    } else ""
                    KayaVoiceReply(
                        speech = result.text,
                        style = result.style,
                        displayText = result.text,
                        trace = "${result.plan.intent.replace('_', ' ')}, ${"%.1f".format(seconds)}s$actionSummary$webSummary",
                    )
                }
                }
            },
        )
    }

    DisposableEffect(session) {
        KayaLiveSessionState.session = session
        onDispose {
            if (KayaLiveSessionState.session === session) {
                KayaLiveSessionState.session = null
                KayaLiveSessionState.inAppLive = false
                KayaLiveSessionState.currentState = KayaVoiceState.IDLE
                KayaLiveSessionState.mirrorListener?.invoke(KayaVoiceState.IDLE)
            }
            session.release()
        }
    }

    var pendingPreset by remember { mutableStateOf<Pair<String, String>?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val preset = pendingPreset
            pendingPreset = null
            if (preset != null) {
                val ok = session.submitManual(preset.second, preset.first)
                if (!ok) errorText = "Preset start nahi hua."
            } else {
                session.start()
            }
        } else {
            pendingPreset = null
            errorText = "Microphone permission chahiye."
        }
    }

    val haptic = LocalHapticFeedback.current
    fun toggleMic() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        session.onMicTap()
    }

    fun startOverlay() {
        if (!android.provider.Settings.canDrawOverlays(context)) {
            errorText = "Floating overlay permission do, phir 'Home screen mode' dobara dabao."
            runCatching {
                context.startActivity(
                    Intent(
                        android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:" + context.packageName)
                    )
                )
            }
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
            pendingPreset = label to prompt
            permission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        val ok = session.submitManual(prompt, label)
        if (!ok) errorText = "Preset start nahi hua."
    }

    // Entering Live Voice from the Home "Tap to Talk" hero starts listening immediately.
    // Wake-word launches use the same path; permission is requested only when needed.
    LaunchedEffect(Unit) {
        WakeSignal.consume()
        if (!session.isActive()) toggleMic()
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
            KayAiEmotion.FAKE_ANGER -> Color(0xFFFF8C5A)
            KayAiEmotion.SURPRISE -> Color(0xFF7CEBFF)
            KayAiEmotion.WORRY -> Color(0xFF9AA8FF)
            KayAiEmotion.PRIDE -> Color(0xFFFFD166)
            KayAiEmotion.BOREDOM -> Color(0xFF8A93A6)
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
    val jarvisCharacter = remember(context) { KayaAvatarCharacterPref.read(context) }

    BackHandler { onClose() }
    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("‹ Back", color = colors.primary) }
            Text("Kaya", color = colors.onBackground, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = accent.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
            ) {
                Text(
                    KayAiEmotionEngine.displayIcon(activeEmotion),
                    Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    color = accent,
                    fontSize = 21.sp,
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
                val phaseShape = RoundedCornerShape(14.dp)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(phaseShape)
                        .background(
                            if (activePhase) {
                                Brush.verticalGradient(
                                    listOf(accent.copy(alpha = 0.36f), accent.copy(alpha = 0.18f))
                                )
                            } else {
                                Brush.verticalGradient(
                                    listOf(palette.clearSurface, palette.surface.copy(alpha = 0.55f))
                                )
                            }
                        )
                        .background(palette.topSheen)
                        .border(
                            BorderStroke(1.dp, if (activePhase) palette.specularRim else palette.glassBorder),
                            phaseShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        label,
                        Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                        color = if (activePhase) accent else muted,
                        fontSize = 10.sp,
                        fontWeight = if (activePhase) FontWeight.Bold else FontWeight.Medium,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        maxLines = 1
                    )
                }
            }
        }
        Box(
            Modifier.padding(vertical = 8.dp).size(212.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier.size(200.dp)
                    .iosPressFeedback(scale = 0.97f)
                    .clickable(onClickLabel = "Start, stop or interrupt listening") { toggleMic() },
                contentAlignment = Alignment.Center
            ) {
                if (jarvisCharacter == KayaAvatarCharacter.ORB) {
                    KayaOrbAvatar(
                        state = state,
                        level = level,
                        modifier = Modifier.fillMaxSize(),
                        onTap = { toggleMic() }
                    )
                } else {
                    KayaApexAvatar(
                        state = state,
                        level = level,
                        modifier = Modifier.fillMaxSize().clip(androidx.compose.foundation.shape.CircleShape),
                        subtitle = if (state == KayaVoiceState.SPEAKING) reply else "",
                        showHud = false,
                        showCaption = false,
                        interactive = false
                    )
                }
            }
        }
        KayaWaveform(
            modifier = Modifier.width(190.dp).height(28.dp),
            barCount = 26,
            level = level,
            active = state == KayaVoiceState.LISTENING || state == KayaVoiceState.SPEAKING
        )
        Text(statusLabel, color = accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        if (state == KayaVoiceState.THINKING && liveStep.isNotBlank()) {
            Text(
                liveStep.take(90),
                color = colors.primary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
        speakerStatus?.let { Text(it, color = muted, fontSize = 10.sp, maxLines = 1) }
        var taskTick by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) {
            while (true) {
                kotlinx.coroutines.delay(500)
                runCatching { com.kayai.assistant.ai.KayaScreenTaskState.restore(context) }
                val snap = com.kayai.assistant.ai.KayaScreenTaskState.snapshot()
                bgTaskStep = if (snap.status == "Running") {
                    com.kayai.assistant.ai.KayaAgentNarration.step.value.ifBlank { snap.step }.ifBlank { snap.task }
                } else ""
                taskTick++
            }
        }
        if (bgTaskStep.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = colors.primary.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Background task: ${bgTaskStep.take(70)}",
                        color = colors.primary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        com.kayai.assistant.ai.KayaScreenTaskState.cancel()
                        com.kayai.assistant.ai.KayaScreenTaskState.persist(context)
                        com.kayai.assistant.ai.KayaAgentNarration.clear()
                        bgTaskStep = ""
                    }) { Text("Ruko", fontSize = 12.sp) }
                }
            }
        }
        errorText?.let {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = colors.errorContainer.copy(alpha = 0.85f),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            ) {
                Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        it,
                        color = colors.onErrorContainer,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(top = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                errorText = null
                                heard = "Dobara try ho raha hai…"
                                session.start()
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                        ) { Text("Retry") }
                        OutlinedButton(
                            onClick = { onOpenVoiceStudio("online-models") },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                        ) { Text("Voice Settings") }
                    }
                }
            }
        }
        // Mic button reflects state: start / stop / interrupt+listen
        KayaGradientButton(
            text = micLabel,
            onClick = { toggleMic() },
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            colors = when (state) {
                KayaVoiceState.LISTENING -> listOf(Color(0xFF8A6A1F), Color(0xFFA8842C), Color(0xFF7A5A18))
                KayaVoiceState.THINKING, KayaVoiceState.SPEAKING -> listOf(Color(0xFF6E4F14), Color(0xFF9C7A28), Color(0xFF6E4F14))
                else -> KayaPrimaryGradient
            }
        )
        val transcriptScroll = rememberScrollState()
        LaunchedEffect(reply, heard) { transcriptScroll.scrollTo(transcriptScroll.maxValue) }
        Column(
            Modifier.fillMaxWidth().heightIn(min = 60.dp, max = 240.dp).padding(vertical = 8.dp).verticalScroll(transcriptScroll),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (heard.isNotBlank()) Text(heard, color = muted)
            if (reply.isNotBlank()) GlassCard(Modifier.fillMaxWidth(), corner = 20.dp, strong = true) {
                Text(reply, Modifier.fillMaxWidth().padding(16.dp), color = colors.onSurface, lineHeight = 22.sp)
            }
            val taskReview = remember(taskTick) { com.kayai.assistant.ai.KayaReviewStore.latest(context) }
            if (taskReview != null) {
                GlassCard(Modifier.fillMaxWidth(), corner = 18.dp, strong = true) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("${taskReview.kind} review", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(taskReview.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        taskReview.lines.forEach { line -> Text("• $line", color = muted, fontSize = 11.sp) }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { com.kayai.assistant.ai.KayaReviewStore.clear(context); taskTick++ }, Modifier.weight(1f)) { Text("Clear") }
                            Button(onClick = { com.kayai.assistant.ai.KayaReviewStore.approve(context); taskTick++ }, Modifier.weight(1f), enabled = !taskReview.approved) {
                                Text(if (taskReview.approved) "Reviewed" else "Approve review")
                            }
                        }
                    }
                }
            }
            val taskCards = remember(taskTick) { com.kayai.assistant.ai.KayaResultStore.all(context).take(8) }
            if (taskCards.isNotEmpty()) {
                Text("Shopping / Trip options", color = accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { com.kayai.assistant.ai.KayaResultStore.clear(context); taskTick++ }) { Text("Clear options", fontSize = 11.sp) }
                }
                taskCards.forEach { card ->
                    GlassCard(Modifier.fillMaxWidth(), corner = 16.dp) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(card.title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            if (card.subtitle.isNotBlank()) Text(card.subtitle, color = muted, fontSize = 10.sp, maxLines = 3)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(card.kind.uppercase(), color = accent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                if (com.kayai.assistant.ai.KayaResultStore.isSafePublicResult(card.url)) {
                                    TextButton(onClick = {
                                        val uri = android.net.Uri.parse(card.url)
                                        runCatching {
                                            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                                        }
                                    }) { Text("Open", fontSize = 11.sp) }
                                }
                            }
                        }
                    }
                }
            }
            if (trace.isNotBlank()) Text(trace, color = muted, fontSize = 12.sp)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            presets.forEach { (label, prompt) ->
                val presetShape = RoundedCornerShape(KayaRadii.pill)
                Box(
                    modifier = Modifier
                        .clip(presetShape)
                        .background(Brush.verticalGradient(listOf(palette.clearSurface, palette.surface.copy(alpha = 0.62f))))
                        .background(palette.topSheen)
                        .border(BorderStroke(1.dp, palette.glassBorder), presetShape)
                        .clickable {
                            if (label != "Digest") runPreset(label, prompt())
                            else calendarPermission.launch(Manifest.permission.READ_CALENDAR)
                        }
                ) {
                    Text(
                        label,
                        Modifier.padding(horizontal = 15.dp, vertical = 10.dp),
                        color = colors.onSurface,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = {
                overlayPermissions.launch(
                    arrayOf(Manifest.permission.RECORD_AUDIO) +
                        if (android.os.Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray()
                )
            }) { Text("Home screen mode", color = colors.primary) }
            TextButton(
                onClick = {
                    session.stop()
                    runCatching {
                        context.startService(
                            Intent(context, MayaOverlayService::class.java).setAction(MayaOverlayService.STOP)
                        )
                    }
                    context.stopService(Intent(context, MayaOverlayService::class.java))
                },
                enabled = MayaOverlayService.isRunning,
            ) { Text(if (MayaOverlayService.isRunning) "Stop overlay" else "Overlay OFF", color = if (MayaOverlayService.isRunning) colors.primary else muted) }
        }
    }
    // NeonRingOverlay is shown only over other apps / when minimized (via MayaOverlayService).
    }
    // Keep an explicit coroutine hook so a rapid close/cancel does not leave pending work.
    LaunchedEffect(state) {
        if (state == KayaVoiceState.IDLE) level = 0f
    }
}
