package com.kayai.assistant

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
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
import java.time.format.TextStyle as DateTextStyle
import java.util.Locale

@Composable
internal fun HomeScreen(openVoice: () -> Unit, askChat: (String) -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val palette = rememberGlassPalette()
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

    Column(
        Modifier.fillMaxSize().padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(14.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                Text(greeting, color = colors.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text("Kya karna hai aaj?", color = colors.onBackground, fontSize = 25.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
            }
            val autoOverlayOn = remember {
                context.getSharedPreferences(MayaOverlayService.OVERLAY_PREFS, android.content.Context.MODE_PRIVATE)
                    .getBoolean(MayaOverlayService.KEY_AUTO_ON_BACKGROUND, true)
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (autoOverlayOn) colors.primary.copy(alpha = if (palette.isDark) 0.18f else 0.14f) else palette.surface,
                border = BorderStroke(1.dp, if (autoOverlayOn) colors.primary.copy(alpha = 0.45f) else palette.border)
            ) {
                Text(
                    if (autoOverlayOn) "BG Voice ON" else "BG Voice OFF",
                    Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                    color = if (autoOverlayOn) colors.primary else colors.onSurfaceVariant,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (brief.isBlank()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(224.dp).clickable(onClickLabel = "Voice shuru karo") { openVoice() },
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            val spin = spinState.value
                            val pulse = pulseState.value
                            val r = size.minDimension / 2
                            // Soft glass halo
                            drawCircle(Brush.radialGradient(listOf(colors.primary.copy(alpha = 0.28f), Color.Transparent), radius = r), r)
                            val core = r * 0.56f * pulse
                            drawCircle(
                                Brush.radialGradient(
                                    listOf(
                                        Color.White.copy(alpha = if (palette.isDark) 0.92f else 0.78f),
                                        colors.primary.copy(alpha = 0.78f),
                                        colors.secondary.copy(alpha = 0.30f)
                                    ),
                                    center = Offset(center.x - core * 0.25f, center.y - core * 0.28f),
                                    radius = core * 1.5f
                                ),
                                core
                            )
                            drawCircle(Color.White.copy(alpha = 0.30f), core, style = Stroke(width = 1.5.dp.toPx()))
                            drawCircle(
                                Color.White.copy(alpha = 0.55f),
                                radius = core * 0.22f,
                                center = Offset(center.x - core * 0.34f, center.y - core * 0.36f)
                            )
                            listOf(0.70f to colors.primary, 0.86f to colors.secondary, 1f to colors.primary).forEachIndexed { i, (f, c) ->
                                val d = r * f * 0.97f
                                drawArc(
                                    c.copy(alpha = 0.65f - i * 0.14f), spin * (if (i == 1) -1.2f else 0.85f) + i * 70, 110f + i * 35, false,
                                    topLeft = Offset(center.x - d, center.y - d), size = Size(d * 2, d * 2),
                                    style = Stroke(width = (2.6f - i * 0.6f).dp.toPx(), cap = StrokeCap.Round),
                                )
                            }
                        }
                        Icon(
                            Icons.Outlined.Mic,
                            contentDescription = "Voice",
                            tint = Color.White,
                            modifier = Modifier.size(42.dp)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Tap karke baat karo",
                        color = colors.onSurfaceVariant,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            } else {
                GlassCard(Modifier.fillMaxWidth().clickable { brief = "" }, corner = 24.dp, strong = true) {
                    Text(brief, Modifier.padding(20.dp), color = colors.onSurface, lineHeight = 22.sp)
                }
            }
        }

        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            listOf("Digest" to "digest", "Research" to "research ", "Yaad rakho" to "yaad rakho ").forEach { (label, cmd) ->
                GlassChip(label) {
                    if (cmd == "digest") brief = LocalSkills.run(context, cmd) ?: ""
                    else question = cmd
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            val reminders = remember { runCatching { ReminderScheduler.all(context).count { !it.title.startsWith(LocalSkills.DIGEST) } }.getOrDefault(0) }
            val notes = remember { runCatching { MemoryStore(context).all().size }.getOrDefault(0) }
            GlassTile(
                "Aaj", "${today.dayOfMonth}",
                today.dayOfWeek.getDisplayName(DateTextStyle.SHORT, Locale.getDefault()),
                colors.primary, Modifier.weight(1f)
            )
            GlassTile("Reminders", "$reminders", "pending", colors.secondary, Modifier.weight(1f))
            GlassTile("Yaadein", "$notes", "saved", colors.tertiary, Modifier.weight(1f))
        }
        Spacer(Modifier.height(14.dp))
        fun send() { if (question.isNotBlank()) { askChat(question.trim()); question = "" } }
        GlassCard(Modifier.fillMaxWidth(), corner = 28.dp, strong = true) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    value = question,
                    onValueChange = { question = it },
                    modifier = Modifier.weight(1f).padding(vertical = 10.dp),
                    singleLine = true,
                    textStyle = TextStyle(color = colors.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Medium),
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
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.primary)
                ) { Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Bhejo", tint = colors.onPrimary) }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun GlassChip(label: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val palette = rememberGlassPalette()
    Surface(
        modifier = Modifier.clickable { onClick() },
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

@Composable
private fun GlassTile(title: String, value: String, caption: String, accent: Color, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    GlassCard(modifier, corner = 22.dp) {
        Column(Modifier.padding(horizontal = 13.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).background(accent.copy(alpha = 0.85f), CircleShape))
                Spacer(Modifier.size(6.dp))
                Text(
                    title.uppercase(Locale.getDefault()),
                    color = colors.onSurfaceVariant,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.5.sp,
                    maxLines = 1
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(value, color = colors.onSurface, fontSize = 26.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(caption, color = colors.onSurfaceVariant, fontSize = 11.sp, maxLines = 1)
        }
    }
}
