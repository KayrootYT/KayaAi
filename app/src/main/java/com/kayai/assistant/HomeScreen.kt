package com.kayai.assistant

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
    val spinState = rememberInfiniteTransition(label = "orb").animateFloat(
        0f, 360f, infiniteRepeatable(tween(14000, easing = LinearEasing)), label = "spin"
    )
    val pulseState = rememberInfiniteTransition(label = "pulse").animateFloat(
        0.92f, 1.04f, infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse"
    )

    Column(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(colors.surfaceVariant, colors.background)))
            .padding(horizontal = 20.dp),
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
                    drawCircle(Brush.radialGradient(listOf(colors.primary.copy(alpha = 0.35f), Color.Transparent), radius = r), r)
                    drawCircle(
                        Brush.radialGradient(listOf(Color.White, colors.primary, colors.secondary), radius = r * 0.5f * pulse),
                        r * 0.5f * pulse,
                    )
                    listOf(0.68f to colors.primary, 0.86f to colors.secondary, 1f to colors.primary).forEachIndexed { i, (f, c) ->
                        val d = r * f * 0.97f
                        drawArc(
                            c.copy(alpha = 0.7f - i * 0.15f), spin * (if (i == 1) -1.4f else 1f) + i * 70, 120f + i * 40, false,
                            topLeft = Offset(center.x - d, center.y - d), size = Size(d * 2, d * 2),
                            style = Stroke(width = (3 - i * 0.7f).dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round),
                        )
                    }
                }
            } else {
                Surface(
                    Modifier.fillMaxWidth().clickable { brief = "" },
                    shape = RoundedCornerShape(24.dp), color = colors.surface, tonalElevation = 4.dp,
                ) { Text(brief, Modifier.padding(20.dp), color = colors.onSurface, lineHeight = 22.sp) }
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
        OutlinedTextField(
            question, { question = it }, Modifier.fillMaxWidth(),
            placeholder = { Text("Kuch bhi poochho…") },
            shape = RoundedCornerShape(28.dp), singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
            trailingIcon = {
                IconButton(onClick = { send() }) { Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Bhejo", tint = colors.primary) }
            },
        )
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun Tile(title: String, value: String, caption: String, modifier: Modifier) {
    Surface(modifier, shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f), shadowElevation = 8.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.55f))) {
        Column(Modifier.padding(14.dp)) {
            Text(title, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            Text(value, color = MaterialTheme.colorScheme.onSurface, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text(caption, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        }
    }
}
