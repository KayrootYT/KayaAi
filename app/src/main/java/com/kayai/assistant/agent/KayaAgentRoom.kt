package com.kayai.assistant.agent

import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.GlassCard
import com.kayai.assistant.KayaGradientButton
import com.kayai.assistant.KayaScenicBackdrop
import com.kayai.assistant.KayaTheme
import com.kayai.assistant.KayaTopBar
import com.kayai.assistant.normalizeThemeMode
import com.kayai.assistant.rememberGlassPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.core.graphics.scale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class KayaAgentRoomActivity : ComponentActivity() {
    companion object {
        const val EXTRA_TASK = "kaya_agent_room_task"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mode = normalizeThemeMode(
            getSharedPreferences("kayai_appearance", MODE_PRIVATE).getString("mode", "dark")
        )
        val initialTask = intent.getStringExtra(EXTRA_TASK)?.trim().takeUnless { it.isNullOrBlank() }
        intent.removeExtra(EXTRA_TASK)
        setContent {
            KayaTheme(mode = mode) {
                KayaScenicBackdrop(Modifier.fillMaxSize()) {
                    KayaAgentRoomScreen(initialTask = initialTask)
                }
            }
        }
    }
}

enum class KayaRobotStatus { IDLE, WORKING, DONE, ERROR }

/** Chhota animated robot jo agent ki halat dikhata hai (blink, bob, haath hilana, mouth bars). */
@Composable
internal fun KayaRobotAvatar(
    color: Color,
    status: KayaRobotStatus,
    modifier: Modifier = Modifier,
) {
    val motion = rememberInfiniteTransition(label = "robot-${color.value}")
    val bob by motion.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(if (status == KayaRobotStatus.WORKING) 700 else 1900), RepeatMode.Reverse),
        label = "bob",
    )
    val blink by motion.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(3600, easing = LinearEasing), RepeatMode.Restart),
        label = "blink",
    )
    val spin by motion.animateFloat(
        0f, 360f,
        infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "spin",
    )
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val unit = minOf(w, h)
        val cx = w / 2f
        val t = spin * (PI.toFloat() / 180f)
        val floatY = sin(bob * PI.toFloat() * 2f) * unit * 0.02f
        val working = status == KayaRobotStatus.WORKING
        val errorColor = if (status == KayaRobotStatus.ERROR) Color(0xFFFF6B7A) else color

        // Ground shadow
        drawOval(
            Color.Black.copy(alpha = 0.18f),
            topLeft = Offset(cx - unit * 0.16f, h * 0.88f),
            size = Size(unit * 0.32f, unit * 0.06f),
        )
        // Antenna + light (working par pulse)
        drawLine(color.copy(alpha = 0.9f), Offset(cx, h * 0.16f + floatY), Offset(cx, h * 0.26f + floatY), unit * 0.035f, StrokeCap.Round)
        val lightAlpha = if (working) 0.55f + 0.45f * abs(sin(t * 3f)) else 0.85f
        drawCircle(errorColor.copy(alpha = lightAlpha), unit * 0.045f, Offset(cx, h * 0.13f + floatY))
        drawCircle(Color.White.copy(alpha = 0.35f * lightAlpha), unit * 0.016f, Offset(cx - unit * 0.014f, h * 0.115f + floatY))

        val headTop = h * 0.24f + floatY
        val headH = h * 0.34f
        val headW = w * 0.52f
        // Ears/side pods
        drawRoundRect(errorColor.copy(alpha = 0.9f), Offset(cx - headW / 2 - unit * 0.05f, headTop + headH * 0.35f), Size(unit * 0.07f, headH * 0.3f), CornerRadius(unit * 0.03f))
        drawRoundRect(errorColor.copy(alpha = 0.9f), Offset(cx + headW / 2 - unit * 0.02f, headTop + headH * 0.35f), Size(unit * 0.07f, headH * 0.3f), CornerRadius(unit * 0.03f))
        // Head shell
        drawRoundRect(
            Brush.verticalGradient(listOf(errorColor.copy(alpha = 0.95f), errorColor.copy(alpha = 0.45f))),
            topLeft = Offset(cx - headW / 2, headTop),
            size = Size(headW, headH),
            cornerRadius = CornerRadius(unit * 0.14f),
        )
        // Face screen
        val faceInset = unit * 0.045f
        drawRoundRect(
            Color(0xFF0A1428),
            topLeft = Offset(cx - headW / 2 + faceInset, headTop + faceInset * 0.8f),
            size = Size(headW - faceInset * 2, headH - faceInset * 1.7f),
            cornerRadius = CornerRadius(unit * 0.10f),
        )
        val eyeY = headTop + headH * 0.42f
        val eyeDx = headW * 0.20f
        val blinking = blink > 0.96f
        for (side in listOf(-1f, 1f)) {
            val ex = cx + eyeDx * side
            when {
                status == KayaRobotStatus.ERROR -> {
                    drawLine(Color(0xFFFF8FA3), Offset(ex - unit * 0.03f, eyeY - unit * 0.03f), Offset(ex + unit * 0.03f, eyeY + unit * 0.03f), unit * 0.018f, StrokeCap.Round)
                    drawLine(Color(0xFFFF8FA3), Offset(ex + unit * 0.03f, eyeY - unit * 0.03f), Offset(ex - unit * 0.03f, eyeY + unit * 0.03f), unit * 0.018f, StrokeCap.Round)
                }
                blinking -> drawLine(Color(0xFF9BEAFF), Offset(ex - unit * 0.032f, eyeY), Offset(ex + unit * 0.032f, eyeY), unit * 0.018f, StrokeCap.Round)
                status == KayaRobotStatus.DONE -> {
                    val arc = Path().apply {
                        moveTo(ex - unit * 0.035f, eyeY + unit * 0.01f)
                        quadraticTo(ex, eyeY - unit * 0.035f, ex + unit * 0.035f, eyeY + unit * 0.01f)
                    }
                    drawPath(arc, Color(0xFF9BEAFF), style = Stroke(unit * 0.018f, cap = StrokeCap.Round))
                }
                else -> {
                    drawCircle(Color.White.copy(alpha = 0.25f), unit * 0.042f, Offset(ex, eyeY))
                    drawCircle(Color(0xFF9BEAFF), unit * 0.030f, Offset(ex, eyeY))
                    drawCircle(Color.White, unit * 0.010f, Offset(ex - unit * 0.010f, eyeY - unit * 0.012f))
                }
            }
        }
        // Mouth: working par bars, done par smile, idle par line, error par ulta arc
        val mouthY = headTop + headH * 0.74f
        when (status) {
            KayaRobotStatus.WORKING -> {
                for (i in -1..1) {
                    val barH = unit * (0.02f + 0.030f * abs(sin(t * 4f + i * 1.2f)))
                    drawRoundRect(
                        Color(0xFF9BEAFF),
                        topLeft = Offset(cx + i * unit * 0.055f - unit * 0.011f, mouthY - barH / 2),
                        size = Size(unit * 0.022f, barH),
                        cornerRadius = CornerRadius(unit * 0.01f),
                    )
                }
            }
            KayaRobotStatus.DONE -> {
                val smile = Path().apply {
                    moveTo(cx - unit * 0.07f, mouthY - unit * 0.01f)
                    quadraticTo(cx, mouthY + unit * 0.045f, cx + unit * 0.07f, mouthY - unit * 0.01f)
                }
                drawPath(smile, Color(0xFF9BEAFF), style = Stroke(unit * 0.016f, cap = StrokeCap.Round))
            }
            KayaRobotStatus.ERROR -> {
                val frown = Path().apply {
                    moveTo(cx - unit * 0.06f, mouthY + unit * 0.025f)
                    quadraticTo(cx, mouthY - unit * 0.03f, cx + unit * 0.06f, mouthY + unit * 0.025f)
                }
                drawPath(frown, Color(0xFFFF8FA3), style = Stroke(unit * 0.016f, cap = StrokeCap.Round))
            }
            KayaRobotStatus.IDLE -> drawLine(Color(0xFF9BEAFF).copy(alpha = 0.8f), Offset(cx - unit * 0.045f, mouthY), Offset(cx + unit * 0.045f, mouthY), unit * 0.016f, StrokeCap.Round)
        }

        // Arms (working par wave)
        val shoulderY = h * 0.66f + floatY
        val armWave = if (working) sin(t * 5f) * 26f else 0f
        rotate(degrees = armWave, pivot = Offset(cx - headW * 0.62f, shoulderY)) {
            drawLine(errorColor.copy(alpha = 0.9f), Offset(cx - headW * 0.62f, shoulderY), Offset(cx - headW * 0.78f, shoulderY + unit * 0.13f), unit * 0.045f, StrokeCap.Round)
        }
        rotate(degrees = -armWave, pivot = Offset(cx + headW * 0.62f, shoulderY)) {
            drawLine(errorColor.copy(alpha = 0.9f), Offset(cx + headW * 0.62f, shoulderY), Offset(cx + headW * 0.78f, shoulderY + unit * 0.13f), unit * 0.045f, StrokeCap.Round)
        }
        // Body
        drawRoundRect(
            Brush.verticalGradient(listOf(errorColor.copy(alpha = 0.85f), Color(0xFF10233F))),
            topLeft = Offset(cx - unit * 0.20f, h * 0.60f + floatY),
            size = Size(unit * 0.40f, h * 0.26f),
            cornerRadius = CornerRadius(unit * 0.09f),
        )
        // Chest light
        val chestAlpha = if (working) 0.55f + 0.45f * abs(sin(t * 3f)) else 0.8f
        drawCircle(errorColor.copy(alpha = chestAlpha), unit * 0.045f, Offset(cx, h * 0.71f + floatY))
        drawCircle(Color.White.copy(alpha = 0.5f * chestAlpha), unit * 0.016f, Offset(cx - unit * 0.014f, h * 0.70f + floatY))
    }
}

internal data class AgentUiState(
    val status: KayaRobotStatus = KayaRobotStatus.IDLE,
    val currentWork: String = "",
    val lastResult: String = "",
)

@Composable
internal fun KayaAgentRoomScreen(initialTask: String? = null) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var taskText by remember { mutableStateOf("") }
    var speakAnswer by remember { mutableStateOf(true) }
    var running by remember { mutableStateOf(false) }
    var imageBytes by remember { mutableStateOf<ByteArray?>(null) }
    var imageName by remember { mutableStateOf<String?>(null) }
    val events = remember { mutableStateListOf<KayaAgentEvent>() }
    val eventChannel = remember { Channel<KayaAgentEvent>(Channel.UNLIMITED) }
    val terminalLines = remember { mutableStateListOf<KayaTerminalLine>() }

    var freeMode by remember { mutableStateOf(false) }
    var walks by remember { mutableStateOf<List<KayaWalkAnim>>(emptyList()) }
    var meetingAttendees by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedAgentId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        terminalLines += KayaTerminalLine(
            kayaTimeNow(), "boot",
            "# KayaAI AgentOS terminal attached - ${KayaAgents.ALL.size} agents online (Manager, Trainer, Planner + specialists)",
        )
        terminalLines += KayaTerminalLine(kayaTimeNow(), "cmd", "$ agentos status --all")
        terminalLines += KayaTerminalLine(
            kayaTimeNow(), "info",
            "rooms: Command | Manager Cabin | Training Lab / Library | Vision | Sound / MEETING HALL / Device Lab | Banking",
        )
        for (event in eventChannel) {
            events.add(event)
            terminalLines += kayaTerminalLineFor(event, kayaTimeNow())
            when (event) {
                is KayaAgentEvent.Handoff -> {
                    walks = listOf(KayaWalkAnim(event.from.id, event.to.id, System.currentTimeMillis(), durationMs = 2_600L))
                }
                is KayaAgentEvent.MeetingStarted -> {
                    val nowMs = System.currentTimeMillis()
                    meetingAttendees = event.attendees.map { it.id }.toSet()
                    walks = event.attendees.mapIndexed { i, agent ->
                        KayaWalkAnim(
                            fromId = agent.id, toId = agent.id, startedAtMs = nowMs,
                            durationMs = 2_800L, toMeeting = true, delayMs = i * 160L,
                        )
                    }
                    selectedAgentId = KayaAgents.PLANNER.id
                }
                is KayaAgentEvent.MeetingEnded -> {
                    val nowMs = System.currentTimeMillis()
                    val returning = meetingAttendees.toList()
                    meetingAttendees = emptySet()
                    walks = returning.mapIndexed { i, agentId ->
                        KayaWalkAnim(
                            fromId = agentId, toId = agentId, startedAtMs = nowMs,
                            durationMs = 2_200L, fromMeeting = true, delayMs = i * 120L,
                        )
                    }
                }
                is KayaAgentEvent.StepStarted -> {
                    selectedAgentId = event.step.agent.id
                }
                else -> Unit
            }
        }
    }
    LaunchedEffect(freeMode) {
        if (freeMode) {
            try {
                KayaAgentOrchestrator.runFreeSession(
                    context = context.applicationContext,
                    onEvent = { event -> eventChannel.trySend(event) },
                    isActive = { freeMode },
                )
            } catch (_: kotlinx.coroutines.CancellationException) {
                // Screen closed or free mode turned off.
            } finally {
                if (!freeMode) running = false
            }
        }
    }
    LaunchedEffect(initialTask) {
        val task = initialTask ?: return@LaunchedEffect
        taskText = task
        events.clear()
        running = true
        try {
            KayaAgentOrchestrator.execute(
                context = context.applicationContext,
                task = task,
                imageJpeg = null,
                speakAnswer = true,
            ) { event -> eventChannel.trySend(event) }
        } finally {
            running = false
        }
    }

    LaunchedEffect(walks) {
        val current = walks
        if (current.isNotEmpty()) {
            val waitMs = (current.maxOfOrNull { it.delayMs + it.durationMs } ?: 0L) + 500L
            delay(waitMs)
            if (walks == current) walks = emptyList()
        }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val bytes = withContext(Dispatchers.IO) {
                    runCatching {
                        val bitmap = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                            ?: error("Photo khul nahi payi.")
                        val scaled = if (bitmap.width > 1024) {
                            val h = (1024f * bitmap.height / bitmap.width).toInt().coerceAtLeast(1)
                            bitmap.scale(1024, h)
                        } else bitmap
                        ByteArrayOutputStream().also { scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 75, it) }.toByteArray()
                    }.getOrNull()
                }
                if (bytes != null) {
                    imageBytes = bytes
                    imageName = uri.lastPathSegment?.substringAfterLast('/') ?: "photo.jpg"
                }
            }
        }
    }

    val agentStates: Map<String, AgentUiState> = remember(events.toList()) {
        val map = mutableMapOf<String, AgentUiState>()
        for (event in events) {
            when (event) {
                is KayaAgentEvent.StepStarted -> map[event.step.agent.id] = AgentUiState(KayaRobotStatus.WORKING, event.step.title)
                is KayaAgentEvent.StepDone -> map[event.step.agent.id] = AgentUiState(KayaRobotStatus.DONE, event.step.title, event.result.take(120))
                is KayaAgentEvent.StepFailed -> map[event.step.agent.id] = AgentUiState(KayaRobotStatus.ERROR, event.step.title, event.error)
                is KayaAgentEvent.Handoff -> {
                    val to = map[event.to.id] ?: AgentUiState()
                    map[event.to.id] = to.copy(currentWork = "koi kaam mila ${event.from.name} se")
                }
                else -> Unit
            }
        }
        map
    }
    val workingCount = agentStates.values.count { it.status == KayaRobotStatus.WORKING }
    val doneCount = agentStates.values.count { it.status == KayaRobotStatus.DONE }
    val workingAgentNames = agentStates.entries
        .filter { it.value.status == KayaRobotStatus.WORKING }
        .map { KayaAgents.byId(it.key).name }
    val terminalActiveSummary = when {
        workingAgentNames.isNotEmpty() -> "kaam par: " + workingAgentNames.joinToString(", ")
        freeMode -> "free agents ghum rahe hain"
        else -> "koi agent kaam par nahi hai"
    }
    val launchTask: (String) -> Unit = { raw ->
        val task = raw.trim()
        if (task.isNotBlank() && !running && !freeMode) {
            events.clear()
            running = true
            scope.launch {
                try {
                    KayaAgentOrchestrator.execute(
                        context = context.applicationContext,
                        task = task,
                        imageJpeg = imageBytes,
                        speakAnswer = speakAnswer,
                    ) { event -> eventChannel.trySend(event) }
                } finally {
                    running = false
                }
            }
        }
    }

    BackHandler(enabled = true) {
        if (freeMode) {
            freeMode = false
            running = false
            terminalLines += KayaTerminalLine(kayaTimeNow(), "cmd", "$ free-mode off")
        } else {
            (context as? android.app.Activity)?.finish()
        }
    }

    Surface(Modifier.fillMaxSize(), color = Color.Transparent) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            KayaTopBar(
                title = "Agent Room",
                subtitle = "Live KayaAI Room \u2014 kisi desk par tap karo, us agent ki detail dikhegi.",
                onBack = { (context as? android.app.Activity)?.finish() },
                trailing = { Text("KAYA • AGENT ROOM", color = colors.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatChip("Agents", "${KayaAgents.ALL.size}")
                StatChip("Abhi kaam par", "$workingCount")
                StatChip("Ho gaya", "$doneCount")
            }
            if (running) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("Agents kaam kar rahe hain… neeche realtime dekho.", color = colors.primary, fontSize = 13.sp)
            }

            Text("KayaAI Room", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "Free Mode on karo to agents ghumte aur coordinate karte dikhenge.",
                color = colors.onSurfaceVariant,
                fontSize = 12.sp,
            )
            GlassCard(Modifier.fillMaxWidth(), corner = 24.dp, strong = true) {
                KayaPixelOffice(
                    states = agentStates,
                    walks = walks,
                    meetingAttendees = meetingAttendees,
                    selectedId = selectedAgentId,
                    onAgentTap = { selectedAgentId = it },
                    modifier = Modifier.fillMaxWidth().aspectRatio(340f / 408f),
                )
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KayaAgents.ALL.forEach { agent ->
                    val state = agentStates[agent.id] ?: AgentUiState()
                    val isSelected = selectedAgentId == agent.id
                    val chipShape = RoundedCornerShape(999.dp)
                    val palette = rememberGlassPalette()
                    Row(
                        Modifier
                            .clip(chipShape)
                            .background(
                                Brush.verticalGradient(
                                    if (isSelected) {
                                        listOf(Color(agent.colorHex).copy(alpha = 0.42f), Color(agent.colorHex).copy(alpha = 0.20f))
                                    } else {
                                        listOf(palette.clearSurface, palette.surface.copy(alpha = 0.62f))
                                    }
                                )
                            )
                            .background(palette.topSheen)
                            .border(
                                1.dp,
                                if (isSelected) {
                                    Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.65f), Color(agent.colorHex).copy(alpha = 0.55f)))
                                } else {
                                    palette.glassBorder
                                },
                                chipShape
                            )
                            .clickable { selectedAgentId = agent.id }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(Modifier.size(9.dp).clip(CircleShape).background(statusColor(state.status)))
                        Text(agent.name.substringBefore(" "), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            val selectedAgent = selectedAgentId?.let { KayaAgents.byId(it) }
            if (selectedAgent != null) {
                val selState = agentStates[selectedAgent.id] ?: AgentUiState()
                GlassCard(Modifier.fillMaxWidth(), corner = 20.dp) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${selectedAgent.name} — ${selectedAgent.role}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text(
                            when (selState.status) {
                                KayaRobotStatus.WORKING -> "Abhi kaam kar raha hai: ${selState.currentWork}"
                                KayaRobotStatus.DONE -> "Ho gaya ✓ ${selState.lastResult}"
                                KayaRobotStatus.ERROR -> "Error: ${selState.lastResult}"
                                KayaRobotStatus.IDLE -> if (selectedAgent.id.startsWith("free")) "Free agent hai - koi fixed task nahi. Free Mode mein ye office mein ghumta hai, dusron ke room jaata hai, baat karta hai aur meeting mein bhi aata hai."
                                else "Taiyaar hai — is task mein abhi iska kaam nahi aaya."
                            },
                            fontSize = 12.sp,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
            KayaTerminalDashboard(
                lines = terminalLines.toList(),
                live = running || freeMode,
                freeMode = freeMode,
                activeSummary = terminalActiveSummary,
                onClear = {
                    terminalLines.clear()
                    terminalLines += KayaTerminalLine(kayaTimeNow(), "boot", "# screen saaf - terminal dobara attached, agents wahi hain")
                },
                onSubmit = { submitted -> launchTask(submitted) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(2.dp))

            GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Naya Task", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = taskText,
                onValueChange = { taskText = it.take(500) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Task likho — jaise: aaj ki khabar batao aur battery/storage check karo") },
                minLines = 2,
                maxLines = 4,
                enabled = !running,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text("Awaaz mein jawab", fontSize = 13.sp)
                Switch(checked = speakAnswer, onCheckedChange = { speakAnswer = it }, enabled = !running)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text("Free Mode \u2014 agents free ghumenge", fontSize = 13.sp, modifier = Modifier.weight(1f))
                Switch(
                    checked = freeMode,
                    enabled = freeMode || !running,
                    onCheckedChange = { on ->
                        if (on) {
                            if (!running) {
                                events.clear()
                                running = true
                                terminalLines += KayaTerminalLine(kayaTimeNow(), "cmd", "$ free-mode on -- agents free hain, office mein ghumte hue dekho")
                                freeMode = true
                            }
                        } else {
                            terminalLines += KayaTerminalLine(kayaTimeNow(), "cmd", "$ free-mode off")
                            freeMode = false
                            running = false
                        }
                    },
                )
            }
            if (freeMode) {
                Text("Free Mode chal raha hai: agents khud kaam chun rahe hain, office mein ghum rahe hain, sab main brain se jude hain. Band karne ke liye upar wala switch off karo.", color = colors.primary, fontSize = 12.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { imagePicker.launch(arrayOf("image/*")) }, Modifier.weight(1f), enabled = !running) {
                    Text(imageName?.let { "Photo: $it ✓" } ?: "Photo Chuno (Vision ke liye)")
                }
                KayaGradientButton(
                    text = if (running) "Agents chal rahe hain…" else "Agents Chalao",
                    onClick = { launchTask(taskText) },
                    modifier = Modifier.weight(1f),
                    enabled = !running && taskText.isNotBlank()
                )
            }
            OutlinedButton(onClick = {
                if (running) return@OutlinedButton
                val topic = taskText.trim().ifBlank { "assistant ko improve karna hai" }
                running = true
                scope.launch {
                    try {
                        KayaAgentOrchestrator.runMeeting(
                            context = context.applicationContext,
                            topic = topic,
                            speakAnswer = speakAnswer,
                        ) { event -> eventChannel.trySend(event) }
                    } finally {
                        running = false
                    }
                }
            }, Modifier.fillMaxWidth(), enabled = !running) {
                Text("Meeting Room bulao \u2014 review aur plan")
            }
            Text("Hint: aaj ki khabar batao aur battery check karo", fontSize = 11.sp, color = colors.onSurfaceVariant)

                }
            }
            Spacer(Modifier.height(6.dp))

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun StatChip(label: String, value: String) {
    val shape = RoundedCornerShape(999.dp)
    val palette = rememberGlassPalette()
    Box(
        Modifier
            .clip(shape)
            .background(Brush.verticalGradient(listOf(palette.clearSurface, palette.surface.copy(alpha = 0.62f))))
            .background(palette.topSheen)
            .border(1.dp, palette.glassBorder, shape)
    ) {
        Text("$label: $value", Modifier.padding(horizontal = 12.dp, vertical = 8.dp), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun statusColor(status: KayaRobotStatus): Color = when (status) {
    KayaRobotStatus.WORKING -> Color(0xFF6FE7FF)
    KayaRobotStatus.DONE -> Color(0xFF4BE3A4)
    KayaRobotStatus.ERROR -> Color(0xFFFF8FA3)
    KayaRobotStatus.IDLE -> Color(0xFF9AA8C7)
}

private fun kayaTimeNow(): String =
    SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
