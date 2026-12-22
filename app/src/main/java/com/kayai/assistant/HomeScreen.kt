package com.kayai.assistant

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.data.MemoryStore
import com.kayai.assistant.reminders.ReminderScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    var reminderCount by remember { mutableIntStateOf(0) }
    var memoryCount by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val r = runCatching { ReminderScheduler.all(context).count { !it.title.startsWith(LocalSkills.DIGEST) } }.getOrDefault(0)
            val m = runCatching { MemoryStore(context).all().size }.getOrDefault(0)
            withContext(Dispatchers.Main) {
                reminderCount = r
                memoryCount = m
            }
        }
    }

    val hour = LocalTime.now().hour
    val greeting = when {
        hour < 12 -> "Good Morning"
        hour < 17 -> "Good Afternoon"
        hour < 21 -> "Good Evening"
        else -> "Good Night"
    }
    val today = LocalDate.now()
    val autoOverlayOn = remember {
        context.getSharedPreferences(MayaOverlayService.OVERLAY_PREFS, android.content.Context.MODE_PRIVATE)
            .getBoolean(MayaOverlayService.KEY_AUTO_ON_BACKGROUND, true)
    }

    // GPU-accelerated rotation via graphicsLayer so Canvas is never re-recorded every frame.
    val spin by rememberInfiniteTransition(label = "orb").animateFloat(
        0f, 360f, infiniteRepeatable(tween(26000, easing = LinearEasing)), label = "spin"
    )

    Column(
        Modifier.fillMaxSize().padding(horizontal = 18.dp),
    ) {
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                Text(greeting, color = colors.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text("Kaya AI", color = colors.onBackground, fontSize = 27.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
            }
            GlassPill(
                label = if (autoOverlayOn) "BG Voice ON" else "BG Voice OFF",
                accent = if (autoOverlayOn) colors.primary else colors.onSurfaceVariant,
                active = autoOverlayOn
            )
        }

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (brief.isBlank()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier
                            .size(214.dp)
                            .clip(CircleShape)
                            .clickable(onClickLabel = "Voice shuru karo") { openVoice() },
                        contentAlignment = Alignment.Center
                    ) {
                        // Cached static glass sphere
                        Box(
                            Modifier.fillMaxSize().drawWithCache {
                                val cx = size.width / 2f
                                val cy = size.height / 2f
                                val r = size.minDimension / 2f
                                val core = r * 0.58f
                                val halo = Brush.radialGradient(listOf(colors.primary.copy(alpha = 0.28f), Color.Transparent), radius = r)
                                val sphere = Brush.radialGradient(
                                    listOf(
                                        Color.White.copy(alpha = if (palette.isDark) 0.94f else 0.85f),
                                        colors.primary.copy(alpha = 0.82f),
                                        colors.secondary.copy(alpha = 0.36f)
                                    ),
                                    center = Offset(cx - core * 0.26f, cy - core * 0.28f),
                                    radius = core * 1.45f
                                )
                                onDrawBehind {
                                    drawCircle(halo, r)
                                    drawCircle(sphere, core)
                                    drawCircle(Color.White.copy(alpha = 0.35f), core, style = Stroke(width = 1.5.dp.toPx()))
                                    drawCircle(
                                        Color.White.copy(alpha = 0.58f),
                                        radius = core * 0.20f,
                                        center = Offset(cx - core * 0.32f, cy - core * 0.34f)
                                    )
                                }
                            }
                        )
                        // GPU-rotated ring layer
                        Canvas(Modifier.fillMaxSize().graphicsLayer { rotationZ = spin }) {
                            val r = size.minDimension / 2
                            val d1 = r * 0.72f
                            val d2 = r * 0.88f
                            drawArc(
                                colors.primary.copy(alpha = 0.65f), 0f, 130f, false,
                                topLeft = Offset(center.x - d1, center.y - d1), size = Size(d1 * 2, d1 * 2),
                                style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                            )
                            drawArc(
                                colors.secondary.copy(alpha = 0.55f), 190f, 110f, false,
                                topLeft = Offset(center.x - d2, center.y - d2), size = Size(d2 * 2, d2 * 2),
                                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                            )
                        }
                        Icon(
                            Icons.Outlined.Mic,
                            contentDescription = "Voice",
                            tint = Color.White,
                            modifier = Modifier.size(40.dp)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Tap orb to talk with Kaya",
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

        // Quick 1-tap Liquid Glass Actions
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            QuickGlassAction("WhatsApp", Icons.Outlined.Chat) { askChat("Open WhatsApp") }
            QuickGlassAction("YouTube", Icons.Outlined.PlayArrow) { askChat("Open YouTube") }
            QuickGlassAction("Alarm", Icons.Outlined.Alarm) { question = "Subah 7 baje ka alarm laga do" }
            QuickGlassAction("Digest", Icons.Outlined.AutoAwesome) { brief = LocalSkills.run(context, "digest") ?: "" }
        }
        Spacer(Modifier.height(12.dp))

        // Compact Bento Glass Stats
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            GlassTile(
                "Aaj", "${today.dayOfMonth}",
                today.dayOfWeek.getDisplayName(DateTextStyle.SHORT, Locale.getDefault()),
                colors.primary, Modifier.weight(1f)
            )
            GlassTile("Reminders", "$reminderCount", "pending", colors.secondary, Modifier.weight(1f))
            GlassTile("Yaadein", "$memoryCount", "saved", colors.tertiary, Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))

        fun send() { if (question.isNotBlank()) { askChat(question.trim()); question = "" } }
        GlassCard(Modifier.fillMaxWidth(), corner = 28.dp, strong = true) {
            Row(Modifier.padding(start = 18.dp, end = 6.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    value = question,
                    onValueChange = { question = it },
                    modifier = Modifier.weight(1f).padding(vertical = 10.dp),
                    singleLine = true,
                    textStyle = TextStyle(color = colors.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    decorationBox = { inner ->
                        if (question.isBlank()) Text("Kaya se kuch bhi poochho…", color = colors.onSurfaceVariant, fontSize = 15.sp)
                        inner()
                    }
                )
                FilledIconButton(
                    onClick = { send() },
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.primary)
                ) { Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Bhejo", tint = colors.onPrimary) }
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun QuickGlassAction(label: String, icon: ImageVector, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    GlassCard(
        modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable(onClick = onClick),
        corner = 999.dp
    ) {
        Row(
            Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, contentDescription = null, tint = colors.primary, modifier = Modifier.size(16.dp))
            Text(label, color = colors.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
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
            Spacer(Modifier.height(4.dp))
            Text(value, color = colors.onSurface, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(caption, color = colors.onSurfaceVariant, fontSize = 11.sp, maxLines = 1)
        }
    }
}
