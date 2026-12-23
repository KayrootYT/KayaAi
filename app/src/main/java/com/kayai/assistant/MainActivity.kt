package com.kayai.assistant


import android.os.Bundle
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.AlarmClock
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.material3.Shapes
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.ai.AiProvider
import com.kayai.assistant.ai.GeminiClient
import com.kayai.assistant.ai.GeminiTurn
import com.kayai.assistant.ai.KayAiAgentPlanner
import com.kayai.assistant.ai.KayAiAgentRuntime
import com.kayai.assistant.ai.FeatureAiService
import com.kayai.assistant.ai.ProviderApiClient
import com.kayai.assistant.data.ChatStore
import com.kayai.assistant.data.MemoryStore
import com.kayai.assistant.data.StoredMessage
import com.kayai.assistant.guardian.VoiceGuardianSettings
import com.kayai.assistant.security.SecureSecretStore
import com.kayai.assistant.voice.LegacyVoiceModelCleanup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.widget.Toast
import java.util.Locale

private val Accent = Color(0xFFB8A6FF)
private const val THEME_PREFS = "kayai_appearance"
private const val THEME_KEY = "mode"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Remove downloaded third-party STT/TTS payloads once; keep user-labeled training samples.
        runCatching { LegacyVoiceModelCleanup.run(this) }
        // Remove any API key left by the retired third-party voice integration.
        runCatching { SecureSecretStore(this).remove("elevenlabs.api_key") }
        getSharedPreferences("kayai_voice_studio", MODE_PRIVATE).edit().remove("elevenlabs_voice_id").apply()
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        setContent { KayAiApp() }
    }
}

private fun launchKnownApp(context: android.content.Context, packages: List<String>, label: String) {
    val launch = packages.firstNotNullOfOrNull { packageName ->
        runCatching { context.packageManager.getLaunchIntentForPackage(packageName) }.getOrNull()
    }
    if (launch == null) {
        Toast.makeText(context, "$label is not installed. Open Phone apps to see available alternatives.", Toast.LENGTH_LONG).show()
        return
    }
    runCatching { launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); context.startActivity(launch) }
        .onFailure { Toast.makeText(context, "Could not open $label: ${it.message ?: "unavailable"}", Toast.LENGTH_LONG).show() }
}

private fun launchMusicApp(context: android.content.Context) {
    val packages = listOf("com.spotify.music", "com.google.android.apps.youtube.music", "com.sec.android.app.music", "com.google.android.music")
    val launch = packages.firstNotNullOfOrNull { packageName ->
        runCatching { context.packageManager.getLaunchIntentForPackage(packageName) }.getOrNull()
    }
    if (launch == null) {
        Toast.makeText(context, "No supported music app found. Open Phone apps to choose another player.", Toast.LENGTH_LONG).show()
        return
    }
    runCatching { launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); context.startActivity(launch) }
        .onFailure { Toast.makeText(context, "Could not open music player.", Toast.LENGTH_SHORT).show() }
}

private enum class Destination(val label: String) {
    HOME("Home"), VOICE("Voice"), CHAT("Chat"), MEMORY("Memory"), SETTINGS("Settings")
}

private data class ChatMessage(val id: Long, val text: String, val fromUser: Boolean)

@Composable
private fun KayAiTheme(mode: String, content: @Composable () -> Unit) {
    val dark = darkColorScheme(
        primary = Color(0xFF7EE7FF), onPrimary = Color(0xFF03161D),
        secondary = Color(0xFFD0B3FF), onSecondary = Color(0xFF201436),
        tertiary = Color(0xFF8EF0D0), onTertiary = Color(0xFF06251C),
        background = Color(0xFF070B14), surface = Color(0xFF111827), surfaceVariant = Color(0xFF1A2335),
        onBackground = Color(0xFFF5F7FF), onSurface = Color(0xFFF5F7FF), onSurfaceVariant = Color(0xFF9AA7C2),
        outline = Color(0x55FFFFFF), outlineVariant = Color(0x26FFFFFF),
        error = Color(0xFFFF8A8A), onError = Color(0xFF3A0B0B)
    )
    val scheme = when (mode) {
        "light" -> lightColorScheme(
            primary = Color(0xFF2F7BFF), onPrimary = Color.White,
            secondary = Color(0xFF7C5CFF), onSecondary = Color.White,
            tertiary = Color(0xFF15A88A), onTertiary = Color.White,
            background = Color(0xFFF2F5FB), surface = Color(0xFFFFFFFF), surfaceVariant = Color(0xFFE8EEF9),
            onBackground = Color(0xFF101828), onSurface = Color(0xFF101828), onSurfaceVariant = Color(0xFF5A6780),
            outline = Color(0x2E101828), outlineVariant = Color(0x1F101828),
            error = Color(0xFFC0362C), onError = Color.White
        )
        "amoled" -> dark.copy(
            background = Color.Black,
            surface = Color(0xFF090C13),
            surfaceVariant = Color(0xFF121722),
            onBackground = Color(0xFFF5F7FF),
            onSurface = Color(0xFFF5F7FF)
        )
        "glass" -> dark.copy(
            primary = Color(0xFF8CEBFF),
            secondary = Color(0xFFC9A7FF),
            tertiary = Color(0xFF8BE7C8),
            background = Color(0xFF0A1424),
            surface = Color(0xFF19304A),
            surfaceVariant = Color(0xFF203B58),
            onBackground = Color(0xFFF4F8FF),
            onSurface = Color(0xFFF4F8FF),
            onSurfaceVariant = Color(0xFFB6C6DC),
            outline = Color(0x66C8E5FF),
            outlineVariant = Color(0x33C8E5FF)
        )
        else -> dark
    }
    MaterialTheme(colorScheme = scheme, shapes = Shapes(extraSmall = RoundedCornerShape(12.dp), small = RoundedCornerShape(18.dp), medium = RoundedCornerShape(24.dp), large = RoundedCornerShape(30.dp), extraLarge = RoundedCornerShape(38.dp)), content = content)
}

@Composable
private fun KayAiApp() {
    val context = LocalContext.current
    val secrets = remember { SecureSecretStore(context) }
    var onboardingCompleted by remember { mutableStateOf(context.getSharedPreferences("kayai_onboarding", android.content.Context.MODE_PRIVATE).getBoolean("complete", false) && context.getSharedPreferences("kayai_onboarding", android.content.Context.MODE_PRIVATE).getInt("version", 0) >= 3) }
    var themeMode by remember { mutableStateOf(context.getSharedPreferences(THEME_PREFS, android.content.Context.MODE_PRIVATE).getString(THEME_KEY, "light") ?: "light") }
    var pendingPrompt by remember { mutableStateOf<String?>(null) }
    var destination by remember { mutableStateOf(Destination.HOME) }
    LaunchedEffect(WakeSignal.requested) { if (WakeSignal.requested) destination = Destination.VOICE }

    // Automatically activate floating Kaya overlay when leaving the app (if enabled & permitted),
    // and cleanly stop it when returning so the in-app mic never clashes with the overlay mic.
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) {
        val activity = context as? android.app.Activity
        if (activity?.isChangingConfigurations == true) return@LifecycleEventEffect
        val autoOverlay = context.getSharedPreferences(MayaOverlayService.OVERLAY_PREFS, android.content.Context.MODE_PRIVATE)
            .getBoolean(MayaOverlayService.KEY_AUTO_ON_BACKGROUND, true)
        val hasMic = ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val hasOverlay = android.provider.Settings.canDrawOverlays(context)
        if (onboardingCompleted && autoOverlay && hasMic && hasOverlay && !MayaOverlayService.isRunning) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, MayaOverlayService::class.java))
            }
        }
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_START) {
        if (MayaOverlayService.isRunning) {
            runCatching { context.stopService(Intent(context, MayaOverlayService::class.java)) }
        }
    }
    KayAiTheme(themeMode) {
        // One shared backdrop wraps onboarding and every destination so the visual identity stays consistent.
        GlassBackdrop(Modifier.fillMaxSize()) {
        if (!onboardingCompleted) {
            KayAiFirstRunTutorial { onboardingCompleted = true }
        } else {
            val glassPalette = rememberGlassPalette()
            Scaffold(
                containerColor = Color.Transparent,
                bottomBar = {
                    val items = listOf(
                        Destination.HOME to Icons.Outlined.Home, Destination.VOICE to Icons.Outlined.Mic, Destination.CHAT to Icons.Outlined.Chat,
                        Destination.MEMORY to Icons.Outlined.Memory, Destination.SETTINGS to Icons.Outlined.Settings,
                    )
                    // iOS-like floating liquid-glass dock
                    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp)) {
                        GlassCard(Modifier.fillMaxWidth(), corner = 34.dp, strong = true) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                items.forEach { (item, icon) ->
                                    val selected = destination == item
                                    val bg by androidx.compose.animation.animateColorAsState(
                                        if (selected) MaterialTheme.colorScheme.primary.copy(alpha = if (glassPalette.isDark) 0.20f else 0.14f) else Color.Transparent,
                                        label = "nav"
                                    )
                                    Column(
                                        Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(22.dp))
                                            .background(bg)
                                            .clickable { destination = item }
                                            .padding(horizontal = 4.dp, vertical = 8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Icon(
                                            icon,
                                            item.label,
                                            modifier = Modifier.size(22.dp),
                                            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            item.label,
                                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    when (destination) {
                        Destination.HOME -> HomeScreen(
                            openVoice = { destination = Destination.VOICE },
                            askChat = { pendingPrompt = it; destination = Destination.CHAT },
                        )
                        Destination.VOICE -> JarvisScreen(onClose = { destination = Destination.CHAT })
                        Destination.CHAT -> ChatScreen(secrets, initialPrompt = pendingPrompt, onInitialPromptConsumed = { pendingPrompt = null })
                        Destination.MEMORY -> MemoryScreen(MemoryStore(context))
                        Destination.SETTINGS -> SettingsScreen(
                            secrets = secrets,
                            onProviderChanged = {},
                            themeMode = themeMode,
                            onThemeChanged = { selected -> themeMode = selected; context.getSharedPreferences(THEME_PREFS, android.content.Context.MODE_PRIVATE).edit().putString(THEME_KEY, selected).apply() }
                        )
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun ChatScreen(secrets: SecureSecretStore, initialPrompt: String? = null, onInitialPromptConsumed: () -> Unit = {}) {
    val context = LocalContext.current
    val store = remember { ChatStore(context) }
    val messages = remember { mutableStateListOf<ChatMessage>() }
    var draft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    fun sendPrompt(prompt: String) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty() || busy) return
        draft = ""
        error = null
        val phoneAction = PhoneActionDispatcher.execute(context, cleanPrompt)
        if (phoneAction.handled) {
            val userMessage = ChatMessage(System.currentTimeMillis(), cleanPrompt, true)
            messages.add(userMessage)
            store.append(StoredMessage(userMessage.id, cleanPrompt, true, userMessage.id))
            val actionReply = ChatMessage(System.currentTimeMillis() + 1, phoneAction.message, false)
            messages.add(actionReply)
            store.append(StoredMessage(actionReply.id, actionReply.text, false, actionReply.id))
            return
        }
        val userMessage = ChatMessage(System.currentTimeMillis(), cleanPrompt, true)
        messages.add(userMessage)
        activeJob = scope.launch {
            busy = true
            try {
                val result = FeatureAiService.converse(context, cleanPrompt, persistToChatStore = true)
                val displayText = buildString {
                    append(result.text)
                    if (result.actionNotes.isNotEmpty()) {
                        append("\n\n")
                        append(result.actionNotes.joinToString("\n") { "• $it" })
                    }
                }
                val reply = ChatMessage(System.currentTimeMillis(), displayText, false)
                messages.add(reply)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                error = "Response cancelled."
                throw cancelled
            } catch (failure: Exception) {
                messages.removeAll { it.id == userMessage.id }
                error = failure.message ?: "Unable to get a response. Check your connection and API key."
            } finally {
                busy = false
                activeJob = null
            }
        }
    }

    LaunchedEffect(initialPrompt) {
        if (!initialPrompt.isNullOrBlank()) {
            sendPrompt(initialPrompt)
            onInitialPromptConsumed()
        }
    }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            store.load().map { ChatMessage(it.id, it.text, it.fromUser) }
        }
        messages.clear()
        messages.addAll(loaded)
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Conversation", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = {
                store.clear()
                messages.clear()
                error = null
            }, enabled = !busy && messages.isNotEmpty()) { Text("Clear") }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (messages.isEmpty()) item {
                Text("Your conversation will appear here. Messages are saved locally on this device.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 24.dp))
            }
            items(messages, key = { it.id }) { message -> MessageBubble(message) }
            if (busy) item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("KayAI is thinking…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp)) }
        GlassCard(Modifier.fillMaxWidth().padding(vertical = 8.dp), corner = 26.dp, strong = true) {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = draft, onValueChange = { draft = it }, modifier = Modifier.weight(1f),
                    placeholder = { Text("Message KayAI") }, maxLines = 4, enabled = !busy,
                    shape = RoundedCornerShape(22.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent,
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        disabledBorderColor = Color.Transparent,
                    )
                )
                if (busy) {
                    OutlinedButton(onClick = { activeJob?.cancel() }, modifier = Modifier.padding(start = 4.dp)) {
                        Text("Stop")
                    }
                } else {
                    Button(
                        onClick = { sendPrompt(draft) },
                        enabled = draft.isNotBlank(), modifier = Modifier.padding(start = 4.dp)
                    ) { Icon(Icons.Outlined.Send, contentDescription = "Send message") }
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start
    ) {
        GlassCard(
            modifier = Modifier.fillMaxWidth(0.86f),
            corner = 20.dp,
            strong = message.fromUser,
            borderBrush = if (message.fromUser) {
                Brush.linearGradient(listOf(colors.primary.copy(alpha = 0.65f), colors.secondary.copy(alpha = 0.45f)))
            } else null
        ) {
            Text(
                message.text,
                Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 12.dp),
                color = if (message.fromUser) colors.onSurface else colors.onSurface,
                style = MaterialTheme.typography.bodyMedium,
                lineHeight = 21.sp
            )
        }
    }
}

@Composable
private fun MemoryScreen(store: MemoryStore) {
    val context = LocalContext.current
    val learningStore = remember { com.kayai.assistant.voice.LocalVoiceLearningStore(context) }
    val memories = remember { mutableStateListOf<String>() }
    val skills = remember { mutableStateListOf<Pair<String, String>>() }
    var draft by remember { mutableStateOf("") }
    var skillName by remember { mutableStateOf("") }
    var skillInstruction by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    val learnedCount = remember(memories.size, skills.size) { learningStore.learnedTranscriptCount() }
    val autoLearnEnabled = remember { learningStore.isAutoLearningEnabled() }

    LaunchedEffect(Unit) {
        val (loadedMemories, loadedSkills) = withContext(Dispatchers.IO) {
            store.all() to LocalSkills.listSkills(context)
        }
        memories.clear(); memories.addAll(loadedMemories)
        skills.clear(); skills.addAll(loadedSkills)
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Kaya Brain & Memory", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Ye saari yaadein, skills aur style patterns phone par hi save rehte hain aur Voice + Chat dono mein connected hain.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }
        item {
            GlassCard(Modifier.fillMaxWidth(), corner = 22.dp, strong = true) {
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${memories.size}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text("Yaadein", style = MaterialTheme.typography.labelSmall)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${skills.size}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text("Skills", style = MaterialTheme.typography.labelSmall)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("$learnedCount", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(if (autoLearnEnabled) "Style (ON)" else "Style (OFF)", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        item {
            Text("Saved memories", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), label = { Text("Add a memory") }, maxLines = 3)
                Button(onClick = {
                    runCatching { store.add(draft) }.onSuccess { memories.clear(); memories.addAll(store.all()); draft = "" }
                }, enabled = draft.isNotBlank(), modifier = Modifier.padding(start = 6.dp)) { Text("Add") }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${memories.size} saved", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { confirmClear = true }, enabled = memories.isNotEmpty()) { Text("Clear all") }
            }
        }
        items(memories) { memory ->
            GlassCard(Modifier.fillMaxWidth(), corner = 18.dp) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(memory, Modifier.weight(1f))
                    TextButton(onClick = { store.remove(memory); memories.remove(memory) }) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete memory")
                    }
                }
            }
        }
        item {
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(8.dp))
            Text("Kaya Skills", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "Kaya ko custom kaam sikhao (e.g. name: \"morning brief\", instruction: \"Aaj ke reminders aur notes batao\"). Chat ya Voice mein bas \"skill <name>\" bolo!",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(skillName, { skillName = it.take(60) }, Modifier.fillMaxWidth(), label = { Text("Skill name") }, singleLine = true)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(skillInstruction, { skillInstruction = it.take(500) }, Modifier.fillMaxWidth(), label = { Text("Kaya ko kya karna hai?") }, maxLines = 3)
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = {
                    runCatching { LocalSkills.saveSkill(context, skillName, skillInstruction) }
                        .onSuccess {
                            skills.clear(); skills.addAll(LocalSkills.listSkills(context))
                            skillName = ""; skillInstruction = ""
                        }
                },
                enabled = skillName.isNotBlank() && skillInstruction.isNotBlank()
            ) { Text("Save skill") }
        }
        items(skills, key = { "skill_${it.first}" }) { (name, instruction) ->
            GlassCard(Modifier.fillMaxWidth(), corner = 18.dp) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(name, fontWeight = FontWeight.SemiBold)
                        Text(instruction, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 3)
                    }
                    TextButton(onClick = {
                        LocalSkills.deleteSkill(context, name)
                        skills.removeAll { it.first == name }
                    }) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete skill")
                    }
                }
            }
        }
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Clear all memories?") },
        text = { Text("This permanently removes all locally saved memory notes.") },
        confirmButton = { TextButton(onClick = { store.clear(); memories.clear(); confirmClear = false }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } }
    )
}

@Composable
private fun SettingsScreen(secrets: SecureSecretStore, onProviderChanged: (Boolean) -> Unit, themeMode: String, onThemeChanged: (String) -> Unit) {
    val context = LocalContext.current
    var key by remember { mutableStateOf("") }
    var providerId by remember {
        mutableStateOf(context.getSharedPreferences("kayai_ai_settings", android.content.Context.MODE_PRIVATE)
            .getString("provider_id", "gemini") ?: "gemini")
    }
    val provider = AiProvider.fromId(providerId)
    var providerMenuExpanded by remember { mutableStateOf(false) }
    var modelId by remember { mutableStateOf(provider.defaultModel) }
    val providerIdValid = provider.id == providerId
    val secretName = if (provider == AiProvider.GEMINI) "gemini.api_key" else "provider.${provider.id}.api_key"
    var saved by remember { mutableStateOf(secrets.contains(secretName)) }
    var status by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(providerId) {
        saved = secrets.contains(secretName)
        key = ""
        modelId = context.getSharedPreferences("kayai_ai_settings", android.content.Context.MODE_PRIVATE)
            .getString("model_id.${provider.id}", provider.defaultModel) ?: provider.defaultModel
        status = null
    }
    var working by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var wakeEnabled by remember { mutableStateOf(context.getSharedPreferences("kayai_voice_state", android.content.Context.MODE_PRIVATE).getBoolean("enabled", false)) }
    var wakeStatus by remember { mutableStateOf<String?>(null) }
    val overlayPrefs = remember { context.getSharedPreferences(MayaOverlayService.OVERLAY_PREFS, android.content.Context.MODE_PRIVATE) }
    var autoOverlay by remember { mutableStateOf(overlayPrefs.getBoolean(MayaOverlayService.KEY_AUTO_ON_BACKGROUND, true)) }
    val hasOverlayPermission = android.provider.Settings.canDrawOverlays(context)
    val hasMicPermission = ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    val wakePermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val audioGranted = grants[android.Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (audioGranted) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, com.kayai.assistant.voice.WakeWordService::class.java).setAction(com.kayai.assistant.voice.WakeWordService.ACTION_START))
                wakeEnabled = true
                context.getSharedPreferences("kayai_voice_state", android.content.Context.MODE_PRIVATE).edit().putBoolean("enabled", true).apply()
                wakeStatus = "Wake-word service started. Keep its notification visible."
            }.onFailure { wakeStatus = it.message ?: "Could not start voice service." }
        } else wakeStatus = "Microphone permission is required. Enable it in Android Settings to use wake words."
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text("Appearance", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Liquid glass theme", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        Triple("light", "Light", Color(0xFFF2F5FB)),
                        Triple("dark", "Dark", Color(0xFF111827)),
                        Triple("amoled", "AMOLED", Color(0xFF000000)),
                        Triple("glass", "Glass", Color(0xFF19304A))
                    ).forEach { (mode, label, previewColor) ->
                        val selected = themeMode == mode
                        val onPreview = if (mode == "light") Color(0xFF101828) else Color(0xFFF5F7FF)
                        val previewAccent = if (mode == "light") Color(0xFF2F7BFF) else Color(0xFF8CEBFF)
                        Surface(
                            modifier = Modifier.weight(1f).clickable { onThemeChanged(mode) },
                            shape = RoundedCornerShape(18.dp),
                            color = previewColor,
                            border = androidx.compose.foundation.BorderStroke(
                                if (selected) 2.dp else 1.dp,
                                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                            )
                        ) {
                            Column(Modifier.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    repeat(3) { dot ->
                                        Box(
                                            Modifier.size(if (dot == 0) 12.dp else 8.dp)
                                                .align(Alignment.CenterVertically)
                                                .background(
                                                    when (dot) {
                                                        0 -> previewAccent
                                                        1 -> previewAccent.copy(alpha = 0.45f)
                                                        else -> previewAccent.copy(alpha = 0.22f)
                                                    },
                                                    CircleShape
                                                )
                                        )
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(label, color = onPreview, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, fontSize = 13.sp)
                                Text(if (selected) "Selected" else "Tap to apply", color = onPreview.copy(alpha = 0.65f), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
        Text("AI provider", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Choose AI provider", fontWeight = FontWeight.SemiBold)
                Box {
                    OutlinedButton(onClick = { providerMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(provider.title + if (provider.freeTierNote != null) " • Free tier" else " • API key")
                    }
                    DropdownMenu(expanded = providerMenuExpanded, onDismissRequest = { providerMenuExpanded = false }) {
                        AiProvider.values().forEach { option ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(option.title, fontWeight = FontWeight.SemiBold)
                                        Text(if (option.freeTierNote != null) "Free tier / developer access" else "Bring your own API key",
                                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                },
                                onClick = { providerId = option.id; providerMenuExpanded = false }
                            )
                        }
                    }
                }
                provider.freeTierNote?.let {
                    Text(it + " Free quotas and access can change; check your provider dashboard before relying on it.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                Text("Model ID", fontWeight = FontWeight.Medium)
                OutlinedTextField(
                    value = modelId,
                    onValueChange = { modelId = it.trim().take(160) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Model ID") },
                    supportingText = { Text("Default: ${provider.defaultModel}. You can enter another model supported by this provider.") },
                    singleLine = true
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { modelId = provider.defaultModel }, enabled = modelId != provider.defaultModel) {
                        Text("Reset model")
                    }
                    Button(onClick = {
                        context.getSharedPreferences("kayai_ai_settings", android.content.Context.MODE_PRIVATE)
                            .edit()
                            .putString("provider_id", provider.id)
                            .putString("model_id.${provider.id}", modelId.ifBlank { provider.defaultModel })
                            .apply()
                        providerId = provider.id
                        onProviderChanged(secrets.contains(secretName))
                        status = "Provider and model saved. API key remains encrypted on this device."
                    }, enabled = providerIdValid && modelId.matches(Regex("[a-zA-Z0-9._:/-]{1,160}")) && !working) { Text("Use provider") }
                }
            }
        }
        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(" ${provider.title} • ${provider.defaultModel}", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Text(if (saved) "Saved" else "Not set", color = if (saved) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Add your own API key. It is encrypted with Android Keystore and stored only on this device; provider usage may incur charges under your account.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (provider.keyUrl.isNotBlank()) {
                    OutlinedButton(onClick = {
                        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse(provider.keyUrl))
                        runCatching { context.startActivity(intent) }
                            .onFailure { status = "Unable to open ${provider.title} key page: ${it.message}" }
                    }) { Text("Get ${provider.title} API key") }
                }
                OutlinedTextField(
                    value = key, onValueChange = { key = it }, modifier = Modifier.fillMaxWidth(),
                    label = { Text("${provider.title} API key") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        runCatching { secrets.put(secretName, key.trim()) }
                            .onSuccess { saved = true; onProviderChanged(secrets.contains(secretName)); key = ""; status = "API key encrypted and saved on this device." }
                            .onFailure { status = it.message ?: "Could not save API key." }
                    }, enabled = key.isNotBlank() && !working) { Text("Save securely") }
                    OutlinedButton(onClick = {
                        scope.launch {
                            working = true
                            status = null
                            try {
                                val candidate = key.trim().ifBlank { secrets.get(secretName).orEmpty() }
                                if (candidate.isBlank()) error("Enter or save an API key first.")
                                val selectedModel = modelId.ifBlank { provider.defaultModel }
                                val result = if (provider == AiProvider.GEMINI) {
                                    GeminiClient(candidate, selectedModel).test()
                                } else {
                                    ProviderApiClient(provider, candidate, selectedModel).test()
                                }
                                status = "Connection successful: $result"
                            } catch (failure: Exception) {
                                status = failure.message ?: "Connection test failed."
                            } finally { working = false }
                        }
                    }, enabled = !working && (key.isNotBlank() || saved)) {
                        if (working) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Text("Test connection")
                    }
                }
                if (saved) TextButton(onClick = {
                    runCatching { secrets.remove(secretName) }
                        .onSuccess { saved = false; onProviderChanged(false); status = "Saved API key removed from this device." }
                        .onFailure { status = it.message ?: "Could not remove API key." }
                }) { Text("Remove saved key") }
                status?.let { Text(it, color = if (it.startsWith("Connection successful") || it.startsWith("API key encrypted")) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        }
        VoiceStudioHub()
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text("Voice assistant", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        val screenAwarePrefs = remember { context.getSharedPreferences(KayAiAccessibilityService.SCREEN_AWARE_PREFS, android.content.Context.MODE_PRIVATE) }
        var screenAware by remember { mutableStateOf(screenAwarePrefs.getBoolean(KayAiAccessibilityService.KEY_SCREEN_AWARE, true)) }
        val hasA11y = remember { android.provider.Settings.Secure.getString(context.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)?.contains(context.packageName) == true }

        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Screen awareness (Kaya ko screen dikhe)", fontWeight = FontWeight.SemiBold)
                        Text("ON hone par Kaya ko pata chalega kaunsa app/screen khula hai, jisse YouTube play aur actions better honge.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(
                        checked = screenAware,
                        onCheckedChange = { enabled ->
                            screenAware = enabled
                            screenAwarePrefs.edit().putBoolean(KayAiAccessibilityService.KEY_SCREEN_AWARE, enabled).apply()
                        }
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (hasA11y) "Accessibility: ON" else "Accessibility: OFF",
                        color = if (hasA11y) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (!hasA11y) {
                        TextButton(onClick = {
                            runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }) { Text("Open") }
                    }
                }
            }
        }

        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Auto overlay in background", fontWeight = FontWeight.SemiBold)
                        Text("App minimize karte hi floating Kaya orb ON ho jayega aur background mein sunega", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(
                        checked = autoOverlay,
                        onCheckedChange = { enabled ->
                            autoOverlay = enabled
                            overlayPrefs.edit().putBoolean(MayaOverlayService.KEY_AUTO_ON_BACKGROUND, enabled).apply()
                        }
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (hasOverlayPermission) "Overlay: Allowed" else "Overlay: Needed",
                        color = if (hasOverlayPermission) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        if (hasMicPermission) "Mic: Allowed" else "Mic: Needed",
                        color = if (hasMicPermission) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (!hasOverlayPermission) {
                    OutlinedButton(onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    android.net.Uri.parse("package:" + context.packageName)
                                )
                            )
                        }
                    }) { Text("Allow overlay permission") }
                }
            }
        }
        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Mic, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text("Hey Kay wake word", fontWeight = FontWeight.SemiBold)
                        Text("Bolo \"Hey Kaya\" ya \"Wake up\" — screen band hone par bhi", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                    Text(if (wakeEnabled) "ON" else "OFF", color = if (wakeEnabled) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Ye Android ki awaaz pehchaan se chalta hai. Battery optimisation band rakhein, warna phone ise rok deta hai.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val permissions = mutableListOf(android.Manifest.permission.RECORD_AUDIO)
                        if (Build.VERSION.SDK_INT >= 33) permissions.add(android.Manifest.permission.POST_NOTIFICATIONS)
                        val missing = permissions.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
                        if (missing.isEmpty()) {
                            runCatching {
                                ContextCompat.startForegroundService(context, Intent(context, com.kayai.assistant.voice.WakeWordService::class.java).setAction(com.kayai.assistant.voice.WakeWordService.ACTION_START))
                                wakeEnabled = true
                                context.getSharedPreferences("kayai_voice_state", android.content.Context.MODE_PRIVATE).edit().putBoolean("enabled", true).apply()
                                wakeStatus = "Wake-word service started."
                            }.onFailure { wakeStatus = it.message ?: "Could not start voice service." }
                        } else wakePermissionLauncher.launch(missing.toTypedArray())
                    }) { Text("Start") }
                    OutlinedButton(onClick = {
                        context.startService(Intent(context, com.kayai.assistant.voice.WakeWordService::class.java).setAction(com.kayai.assistant.voice.WakeWordService.ACTION_STOP))
                        wakeEnabled = false
                        context.getSharedPreferences("kayai_voice_state", android.content.Context.MODE_PRIVATE).edit().putBoolean("enabled", false).apply()
                        wakeStatus = "Wake-word listening stopped."
                    }, enabled = wakeEnabled) { Text("Stop") }
                }
                wakeStatus?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                VoiceGuardianSettings()
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text("Privacy", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text("Chat history and manually added memory notes are stored locally. API keys use Android Keystore encryption. Wake-word listening is opt-in, uses a visible microphone foreground-service notification, and can be stopped at any time. KayAI prefers Android's on-device speech recognizer when available; otherwise the device's system speech service may process audio according to its own privacy settings. After a wake phrase, recognized commands are handled locally when supported or sent to your selected AI provider for a reply.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
