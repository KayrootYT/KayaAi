package com.kayai.assistant

import com.kayai.assistant.voice.KayaVoiceState

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.ModelTraining
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.rememberCoroutineScope
import com.kayai.assistant.data.MemoryStore
import com.kayai.assistant.reminders.ReminderScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle as DateTextStyle
import java.util.Locale

@Composable
internal fun HomeScreen(
    openVoice: () -> Unit,
    askChat: (String) -> Unit,
    onOpenVoiceStudio: (String) -> Unit = { openVoice() },
    onOpenMemory: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenApexAvatar: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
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

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
    ) {
        Spacer(Modifier.height(10.dp))

        // ---- Brand + status header ----
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            KayaBrandMark(logoSize = 32, fontSize = 23)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassPill(
                    label = if (autoOverlayOn) "BG Voice ON" else "BG Voice OFF",
                    accent = if (autoOverlayOn) colors.tertiary else colors.onSurfaceVariant,
                    active = autoOverlayOn,
                    onClick = onOpenSettings
                )
                val palette = rememberGlassPalette()
                Box(
                    Modifier
                        .size(38.dp)
                        .shadow(8.dp, CircleShape, clip = false, ambientColor = Color(0xFF8E7CFF).copy(alpha = 0.40f), spotColor = Color(0xFF8E7CFF).copy(alpha = 0.40f))
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(Color(0xFF5FD7FF), Color(0xFF8E7CFF), Color(0xFFCF7BFF))))
                        .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.42f), Color.Transparent, Color.Black.copy(alpha = 0.12f))))
                        .border(BorderStroke(1.dp, palette.specularRim), CircleShape)
                        .clickable(onClick = onOpenSettings),
                    contentAlignment = Alignment.Center
                ) {
                    Text("K", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // ---- Greeting glass card ----
        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp, strong = true) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "$greeting 👋",
                        color = colors.onSurface,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Have a great day! Aaj main kaise help karun?",
                        color = colors.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                }
                KayaIconBadge(
                    icon = Icons.Outlined.AutoAwesome,
                    colors = listOf(Color(0xFF5FD7FF), Color(0xFF8C7BFF)),
                    size = 40.dp,
                    iconSize = 19.dp
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // ---- Hero voice orb ----
        Column(
            Modifier.fillMaxWidth().padding(vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (brief.isBlank()) {
                Box(contentAlignment = Alignment.Center) {
                    // Soft halo behind the orb
                    Box(
                        Modifier
                            .size(230.dp)
                            .background(
                                Brush.radialGradient(
                                    listOf(Color(0xFF58DCFF).copy(alpha = 0.26f), Color(0xFF8A5CFF).copy(alpha = 0.14f), Color.Transparent)
                                ),
                                CircleShape
                            )
                    )
                    val orbPalette = rememberGlassPalette()
                    val heroCharacter = remember(context) { KayaAvatarCharacterPref.read(context) }
                    Box(
                        Modifier.size(228.dp).clickable { openVoice() },
                        contentAlignment = Alignment.Center
                    ) {
                        when (heroCharacter) {
                            KayaAvatarCharacter.APEX -> {
                                KayaApexAvatar(
                                    state = KayaVoiceState.IDLE,
                                    level = 0.12f,
                                    modifier = Modifier.fillMaxSize().clip(CircleShape),
                                    showHud = false,
                                    showCaption = false,
                                    interactive = false
                                )
                            }
                            KayaAvatarCharacter.TRIANGLE -> {
                                KayaTriAvatar(modifier = Modifier.fillMaxSize(), onTap = { openVoice() })
                            }
                            else -> {
                                KayaHologramAvatar(
                                    male = heroCharacter == KayaAvatarCharacter.MALE,
                                    state = KayaVoiceState.IDLE,
                                    level = 0.12f,
                                    accent = Color(0xFF6FE7FF),
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                    // Liquid Glass lens rim around the orb
                    Box(
                        Modifier
                            .size(236.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.White.copy(alpha = 0.12f), Color.Transparent, Color.White.copy(alpha = 0.04f))
                                )
                            )
                            .border(BorderStroke(1.2.dp, orbPalette.specularRim), CircleShape)
                    )
                }
                Spacer(Modifier.height(2.dp))
                KayaWaveform(
                    modifier = Modifier.width(168.dp).height(30.dp),
                    barCount = 24,
                    level = 0.12f,
                    active = false
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Tap to Talk",
                    color = colors.onBackground,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "Say \"Hey Kaya\"",
                    color = colors.primary.copy(alpha = 0.92f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(10.dp))
                GlassPill(
                    label = "✦ Apex Energy Avatar",
                    accent = Color(0xFF35DCFF),
                    active = true,
                    onClick = onOpenApexAvatar
                )
            } else {
                GlassCard(Modifier.fillMaxWidth().clickable { brief = "" }, corner = 24.dp, strong = true) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            KayaIconBadge(
                                icon = Icons.Outlined.AutoAwesome,
                                colors = listOf(Color(0xFF5FD7FF), Color(0xFF8C7BFF)),
                                size = 30.dp, iconSize = 15.dp
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Kaya Digest", color = colors.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Spacer(Modifier.weight(1f))
                            Text("Tap to close", color = colors.onSurfaceVariant, fontSize = 10.sp)
                        }
                        Text(brief, color = colors.onSurface, lineHeight = 22.sp, fontSize = 14.sp)
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // ---- Feature tiles (2 columns, 3 balanced rows) ----
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            KayaFeatureTile(
                title = "Voice Studio",
                subtitle = "Kaya ki apni awaaz ka ghar",
                icon = Icons.Outlined.GraphicEq,
                colors = listOf(Color(0xFF4FD8FF), Color(0xFF4C8DFF)),
                onClick = { onOpenVoiceStudio("overview") },
                modifier = Modifier.weight(1f)
            )
            KayaFeatureTile(
                title = "My Dataset",
                subtitle = "Samples, language aur size",
                icon = Icons.Outlined.Layers,
                colors = listOf(Color(0xFF8F7BFF), Color(0xFFC36BFF)),
                onClick = { onOpenVoiceStudio("dataset") },
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            KayaFeatureTile(
                title = "Training Center",
                subtitle = "Apna model train karo",
                icon = Icons.Outlined.ModelTraining,
                colors = listOf(Color(0xFF4CE3B2), Color(0xFF2FA8C9)),
                onClick = { onOpenVoiceStudio("train") },
                modifier = Modifier.weight(1f)
            )
            KayaFeatureTile(
                title = "My Models",
                subtitle = "Trained models manage karo",
                icon = Icons.Outlined.Memory,
                colors = listOf(Color(0xFFFFB35C), Color(0xFFFF7E9E)),
                onClick = { onOpenVoiceStudio("models") },
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            KayaFeatureTile(
                title = "Voice Personality",
                subtitle = "Sweet, Chulbuli, Calm…",
                icon = Icons.Outlined.RecordVoiceOver,
                colors = listOf(Color(0xFFFF86C2), Color(0xFFB57BFF)),
                onClick = { onOpenVoiceStudio("personality") },
                modifier = Modifier.weight(1f)
            )
            KayaFeatureTile(
                title = "Memory & Skills",
                subtitle = "Yaadein aur custom kaam",
                icon = Icons.Outlined.Favorite,
                colors = listOf(Color(0xFFFF8A8A), Color(0xFFFFB05C)),
                onClick = onOpenMemory,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(14.dp))

        // ---- Agent Room prominent entry (opens its own full window) ----
        Spacer(Modifier.height(12.dp))
        GlassCard(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(KayaRadii.tile)).clickable {
                runCatching {
                    context.startActivity(
                        android.content.Intent(context, com.kayai.assistant.agent.KayaAgentRoomActivity::class.java)
                    )
                }
            },
            corner = KayaRadii.tile,
            strong = true
        ) {
            Row(
                Modifier.background(
                        Brush.horizontalGradient(
                            listOf(Color(0xFF2E8BFF).copy(alpha = 0.46f), Color(0xFF8A5CFF).copy(alpha = 0.34f))
                        )
                    )
                    .padding(horizontal = 16.dp, vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                KayaIconBadge(
                    icon = Icons.Outlined.SmartToy,
                    colors = listOf(Color(0xFF4FD8FF), Color(0xFF8A5CFF)),
                    size = 40.dp,
                    iconSize = 21.dp
                )
                Column(Modifier.weight(1f)) {
                    Text("Agent Room", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp)
                    Text("Chhote robot agents ko kaam par lagao — live dekho", color = Color.White.copy(alpha = 0.92f), fontSize = 12.sp)
                }
                Text("›", color = Color.White.copy(alpha = 0.92f), fontSize = 26.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(14.dp))

        // ---- Screen Agent live dashboard ----
        GlassCard(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(KayaRadii.tile)).clickable {
                context.startActivity(android.content.Intent(context, com.kayai.assistant.agent.KayaAgentDashboardActivity::class.java))
            },
            corner = KayaRadii.tile,
            strong = true
        ) {
            Row(
                Modifier.background(
                        Brush.horizontalGradient(
                            listOf(Color(0xFF1E6AA8).copy(alpha = 0.44f), Color(0xFF6A45B8).copy(alpha = 0.36f))
                        )
                    )
                    .padding(horizontal = 16.dp, vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                KayaIconBadge(
                    icon = Icons.Outlined.SmartToy,
                    colors = listOf(Color(0xFF5FD7FF), Color(0xFF7C6BFF)),
                    size = 40.dp,
                    iconSize = 20.dp
                )
                Column(Modifier.weight(1f)) {
                    Text("Agent Dashboard", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp)
                    Text("Live screen preview, task progress, controls aur activity logs", color = Color.White.copy(alpha = 0.92f), fontSize = 12.sp)
                }
                Text("›", color = Color.White.copy(alpha = 0.92f), fontSize = 26.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(14.dp))

        // ---- Quick 1-tap glass actions ----
        Text("Quick Actions", color = colors.onBackground, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            QuickGlassAction("WhatsApp", Icons.AutoMirrored.Outlined.Chat) { askChat("Open WhatsApp") }
            QuickGlassAction("YouTube", Icons.Outlined.PlayArrow) { askChat("Open YouTube") }
            QuickGlassAction("Alarm", Icons.Outlined.Alarm) { askChat("Subah 7 baje ka alarm laga do") }
             QuickGlassAction("Digest", Icons.Outlined.AutoAwesome) {
                 scope.launch {
                     brief = withContext(Dispatchers.IO) {
                         LocalSkills.run(context, "digest") ?: "Digest abhi nahi mil paya."
                     }
                 }
             }
            QuickGlassAction("Agent Room", Icons.Outlined.SmartToy) {
                context.startActivity(android.content.Intent(context, com.kayai.assistant.agent.KayaAgentRoomActivity::class.java))
            }
            QuickGlassAction("Terminal", Icons.Outlined.Storage) {
                context.startActivity(android.content.Intent(context, com.kayai.assistant.agent.KayaTerminalDashboardActivity::class.java))
            }
            QuickGlassAction("Device Health", Icons.Outlined.Tune) {
                context.startActivity(android.content.Intent(context, com.kayai.assistant.device.KayaDeviceDashboardActivity::class.java))
            }
        }

        Spacer(Modifier.height(14.dp))

        // ---- Bento glass stats ----
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            KayaStatTile(
                title = "Aaj",
                value = "${today.dayOfMonth}",
                caption = today.dayOfWeek.getDisplayName(DateTextStyle.SHORT, Locale.getDefault()),
                accent = colors.primary,
                icon = Icons.Outlined.CalendarToday,
                modifier = Modifier.weight(1f)
            )
            KayaStatTile(
                title = "Reminders",
                value = "$reminderCount",
                caption = "pending",
                accent = colors.secondary,
                icon = Icons.Outlined.NotificationsNone,
                modifier = Modifier.weight(1f)
            )
            KayaStatTile(
                title = "Yaadein",
                value = "$memoryCount",
                caption = "saved",
                accent = colors.tertiary,
                icon = Icons.Outlined.Favorite,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(14.dp))

        // ---- Ask input dock ----
        fun send() {
            if (question.isNotBlank()) {
                askChat(question.trim())
                question = ""
            }
        }
        GlassCard(Modifier.fillMaxWidth(), corner = 28.dp, strong = true) {
            Row(
                Modifier.padding(start = 18.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicTextField(
                    value = question,
                    onValueChange = { question = it },
                    modifier = Modifier.weight(1f).padding(vertical = 12.dp),
                    singleLine = true,
                    textStyle = TextStyle(color = colors.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    decorationBox = { inner ->
                        if (question.isBlank()) Text("Kaya se kuch bhi poochho…", color = colors.onSurfaceVariant, fontSize = 14.sp)
                        inner()
                    }
                )
                FilledIconButton(
                    onClick = { send() },
                    enabled = question.isNotBlank(),
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.primary, contentColor = colors.onPrimary)
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Bhejo", modifier = Modifier.size(19.dp))
                }
            }
        }
        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun QuickGlassAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(KayaRadii.pill)
    val palette = rememberGlassPalette()
    Row(
        modifier = Modifier
            .shadow(6.dp, shape, clip = false, ambientColor = palette.shadow, spotColor = palette.shadow)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(palette.clearSurface, palette.surface.copy(alpha = 0.62f))))
            .background(palette.topSheen)
            .border(BorderStroke(1.dp, palette.glassBorder), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(icon, contentDescription = null, tint = colors.primary, modifier = Modifier.size(16.dp))
        Text(label, color = colors.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}
