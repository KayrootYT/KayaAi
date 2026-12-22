package com.kayai.assistant

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.data.MemoryStore
import com.kayai.assistant.reminders.ReminderScheduler
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale

@Composable
internal fun HomeScreen(openVoice: () -> Unit, askChat: (String) -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var question by remember { mutableStateOf("") }
    var brief by remember { mutableStateOf("") }
    val hour = LocalTime.now().hour
    val greeting = when { hour < 12 -> "Subah ki shuruaat"; hour < 17 -> "Dopahar"; hour < 21 -> "Shaam"; else -> "Raat" }
    val today = LocalDate.now()
    // Slower, calmer animation to reduce UI lag/jank on low-end devices.
    val spinState = rememberInfiniteTransition(label = "orb").animateFloat(
        0f, 360f, infiniteRepeatable(tween(22000, easing = LinearEasing)), label = "spin"
    )
    val pulseState = rememberInfiniteTransition(label = "pulse").animateFloat(
        0.96f, 1.02f, infiniteRepeatable(tween(3200, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse"
    )

    Box(Modifier.fillMaxSize()) {
        // Soft ambient blobs for liquid-glass feel (static, cheap to draw).
        Box(
            Modifier
                .size(260.dp)
                .offset(x = (-60).dp, y = 40.dp)
                .background(Brush.radialGradient(listOf(colors.primary.copy(alpha = 0.20f), Color.Transparent)), RoundedCornerShape(200.dp))
        )
        Box(
            Modifier
                .size(220.dp)
                .align(Alignment.TopEnd)
                .offset(x = 60.dp, y = 120.dp)
                .background(Brush.radialGradient(listOf(colors.secondary.copy(alpha = 0.16f), Color.Transparent)), RoundedCornerShape(200.dp))
        )
        Column(
            Modifier.fillMaxSize().padding(horizontal = 20.dp),
        ) {
        Spacer(Modifier.height(16.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(greeting, color = colors.onSurfaceVariant, fontSize = 14.sp)
                Text("Kya karna hai aaj?", color = colors.onBackground, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            }
            val autoOverlayOn = remember {
                context.getSharedPreferences(MayaOverlayService.OVERLAY_PREFS, android.content.Context.MODE_PRIVATE)
                    .getBoolean(MayaOverlayService.KEY_AUTO_ON_BACKGROUND, true)
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (autoOverlayOn) colors.primary.copy(alpha = 0.16f) else colors.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.primary.copy(alpha = 0.35f))
            ) {
                Text(
                    if (autoOverlayOn) "BG Voice ON" else "BG Voice OFF",
                    Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    color = colors.primary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (brief.isBlank()) {
                Canvas(Modifier.size(230.dp).clickable(onClickLabel = "Voice shuru karo") { openVoice() }) {
                    val spin = spinState.value
                    val pulse = pulseState.value
                    val r = size.minDimension / 2
                    // Soft glass halo
                    drawCircle(Brush.radialGradient(listOf(colors.primary.copy(alpha = 0.22f), Color.Transparent), radius = r), r)
                    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.95f), colors.primary.copy(alpha = 0.75f), colors.secondary.copy(alpha = 0.15f)), radius = r * 0.52f * pulse), r * 0.52f * pulse)
                    drawCircle(Color.White.copy(alpha = 0.22f), r * 0.52f * pulse, style = Stroke(width = 1.5.dp.toPx()))
                    listOf(0.68f to colors.primary, 0.86f to colors.secondary, 1f to colors.primary).forEachIndexed { i, (f, c) ->
                        val d = r * f * 0.97f
                        drawArc(
                            c.copy(alpha = 0.55f - i * 0.12f), spin * (if (i == 1) -1.2f else 0.85f) + i * 70, 110f + i * 35, false,
                            topLeft = Offset(center.x - d, center.y - d), size = Size(d * 2, d * 2),
                            style = Stroke(width = (2.6f - i * 0.6f).dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round),
                        )
                    }
                }
            } else {
                GlassPanel(Modifier.fillMaxWidth().clickable { brief = "" }, corner = 24.dp) {
                    Text(brief, Modifier.padding(20.dp), color = colors.onSurface, lineHeight = 22.sp)
                }
            }
        }

        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            listOf("Digest" to "digest", "Research" to "research ", "Yaad rakho" to "yaad rakho ").forEach { (label, cmd) ->
                AssistChip(
                    onClick = {
                        if (cmd == "digest") brief = LocalSkills.run(context, cmd) ?: ""
                        else question = cmd
                    },
                    label = { Text(label) },
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
            val reminders = remember { runCatching { ReminderScheduler.all(context).count { !it.title.startsWith(LocalSkills.DIGEST) } }.getOrDefault(0) }
            val notes = remember { runCatching { MemoryStore(context).all().size }.getOrDefault(0) }
            Tile("Aaj", "${today.dayOfMonth}", today.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()), Modifier.weight(1f))
            Tile("Reminders", "$reminders", "pending", Modifier.weight(1f))
            Tile("Yaadein", "$notes", "saved", Modifier.weight(1f))
        }
        Spacer(Modifier.height(14.dp))
        fun send() { if (question.isNotBlank()) { askChat(question.trim()); question = "" } }
        GlassPanel(Modifier.fillMaxWidth(), corner = 28.dp) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.text.BasicTextField(
                    value = question,
                    onValueChange = { question = it },
                    modifier = Modifier.weight(1f).padding(vertical = 10.dp),
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(color = colors.onSurface, fontSize = 16.sp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    decorationBox = { inner ->
                        if (question.isBlank()) Text("Kuch bhi poochho…", color = colors.onSurfaceVariant, fontSize = 16.sp)
                        inner()
                    }
                )
                FilledIconButton(
                    onClick = { send() },
                    shape = RoundedCornerShape(16.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.primary.copy(alpha = 0.9f))
                ) { Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Bhejo", tint = colors.onPrimary) }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
    }
}

@Composable
private fun GlassPanel(modifier: Modifier = Modifier, corner: androidx.compose.ui.unit.Dp = 24.dp, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier,
        shape = RoundedCornerShape(corner),
        color = colors.surface.copy(alpha = 0.58f),
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.35f))
    ) {
        Box(
            Modifier.background(
                Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = 0.30f),
                        colors.surface.copy(alpha = 0.08f),
                        colors.primary.copy(alpha = 0.05f)
                    )
                )
            )
        ) { content() }
    }
}

@Composable
private fun Tile(title: String, value: String, caption: String, modifier: Modifier) {
    GlassPanel(modifier, corner = 24.dp) {
        Column(Modifier.padding(14.dp)) {
            Text(title, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            Text(value, color = MaterialTheme.colorScheme.onSurface, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text(caption, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        }
    }
}
