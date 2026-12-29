package com.kayai.assistant

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kayai.assistant.ai.AiProvider
import com.kayai.assistant.ai.KayAiEmotion
import com.kayai.assistant.ai.FeatureAiService
import com.kayai.assistant.ai.GeminiClient
import com.kayai.assistant.ai.ProviderApiClient
import com.kayai.assistant.data.ChatStore
import com.kayai.assistant.data.KayaParsedSkill
import com.kayai.assistant.data.KayaSkillEntity
import com.kayai.assistant.data.KayaSkillFileLoad
import com.kayai.assistant.data.KayaSkillImporter
import com.kayai.assistant.data.KayaSkillMarkdown
import com.kayai.assistant.data.SkillConflictChoice
import com.kayai.assistant.data.MemoryStore
import com.kayai.assistant.data.StoredMessage
import com.kayai.assistant.guardian.VoiceGuardianSettings
import com.kayai.assistant.security.SecureSecretStore
import com.kayai.assistant.voice.LegacyVoiceModelCleanup
import com.kayai.assistant.voice.KayaVoiceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import java.util.Locale

private const val THEME_PREFS = "kayai_appearance"
private const val THEME_KEY = "mode"
private const val BLUR_KEY = "blur"
private const val MOTION_KEY = "motion"

private val Accent = Color(0xFFB8A6FF)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.getBooleanExtra(KayaOnboarding.EXTRA_OPEN_VOICE, false) == true) {
            WakeSignal.requested = true
            intent.removeExtra(KayaOnboarding.EXTRA_OPEN_VOICE)
        }
        // Remove downloaded third-party STT/TTS payloads once; keep user-labeled training samples.
        runCatching { LegacyVoiceModelCleanup.run(this) }
        // Remove any API key left by the retired third-party voice integration.
        runCatching { SecureSecretStore(this).remove("elevenlabs.api_key") }
        getSharedPreferences("kayai_voice_studio", MODE_PRIVATE).edit().remove("elevenlabs_voice_id").apply()
        // While Kaya is open, keep the conversation display awake. Background
        // behavior is handled separately by the foreground overlay service.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        setContent { KayAiApp() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(KayaOnboarding.EXTRA_OPEN_VOICE, false)) {
            WakeSignal.requested = true
            intent.removeExtra(KayaOnboarding.EXTRA_OPEN_VOICE)
        }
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

private enum class Destination(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Outlined.Home),
    VOICE("Voice", Icons.Outlined.Mic),
    CHAT("Chat", Icons.AutoMirrored.Outlined.Chat),
    MEMORY("Memory", Icons.Outlined.Memory),
    SETTINGS("Settings", Icons.Outlined.Settings)
}

private data class ChatMessage(val id: Long, val text: String, val fromUser: Boolean)

@Composable
private fun KayAiApp() {
    val context = LocalContext.current
    val secrets = remember { SecureSecretStore(context) }
    val appearancePrefs = remember { context.getSharedPreferences(THEME_PREFS, android.content.Context.MODE_PRIVATE) }
    var onboardingCompleted by remember { mutableStateOf(KayaOnboarding.isComplete(context)) }
    var themeMode by remember { mutableStateOf(normalizeThemeMode(appearancePrefs.getString(THEME_KEY, "dark"))) }
    var blurEnabled by remember { mutableStateOf(appearancePrefs.getBoolean(BLUR_KEY, true)) }
    var motionEnabled by remember { mutableStateOf(appearancePrefs.getBoolean(MOTION_KEY, true)) }
    var pendingPrompt by rememberSaveable { mutableStateOf<String?>(null) }
    var destination by rememberSaveable { mutableStateOf(Destination.HOME) }
    var voiceStudioTab by rememberSaveable { mutableStateOf("overview") }
    var liveVoiceOpen by rememberSaveable { mutableStateOf(false) }
    var apexAvatarOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(WakeSignal.requested) { if (WakeSignal.requested) { destination = Destination.VOICE; liveVoiceOpen = true } }
    LaunchedEffect(Unit) { com.kayai.assistant.voice.KayaWhisperModelManager.get(context).ensureAutoLoad() }

    // An active live-voice turn keeps running when another app opens (e.g. YouTube).
    // A microphone-type foreground service keeps Android from muting capture in background,
    // while the same in-app session continues seamlessly (no stop + second mic loop).
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
        val activity = context as? android.app.Activity
        if (activity?.isChangingConfigurations == true) return@LifecycleEventEffect
        val hasMic = ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (KayaLiveSessionState.inAppLive && hasMic && !MayaOverlayService.isRunning) {
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, MayaOverlayService::class.java).setAction(MayaOverlayService.ACTION_CONTINUE_LIVE)
                )
            }
        }
    }
    // Idle background overlay still activates when leaving the app (if enabled & permitted),
    // but never replaces an active live-voice session.
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) {
        val activity = context as? android.app.Activity
        if (activity?.isChangingConfigurations == true) return@LifecycleEventEffect
        val autoOverlay = context.getSharedPreferences(MayaOverlayService.OVERLAY_PREFS, android.content.Context.MODE_PRIVATE)
            .getBoolean(MayaOverlayService.KEY_AUTO_ON_BACKGROUND, true)
        val hasMic = ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val hasOverlay = android.provider.Settings.canDrawOverlays(context)
        if (KayaLiveSessionState.inAppLive) {
            if (hasMic && !MayaOverlayService.isRunning) {
                runCatching {
                    ContextCompat.startForegroundService(
                        context,
                        Intent(context, MayaOverlayService::class.java).setAction(MayaOverlayService.ACTION_CONTINUE_LIVE)
                    )
                }
            }
            return@LifecycleEventEffect
        }
        if (onboardingCompleted && autoOverlay && hasMic && hasOverlay && !MayaOverlayService.isRunning) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, MayaOverlayService::class.java))
            }
        }
    }
    // Returning to Kaya stops only the background keep-alive/overlay service;
    // the in-app live session itself stays active without any gap.
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        if (MayaOverlayService.isRunning) {
            runCatching { context.stopService(Intent(context, MayaOverlayService::class.java)) }
            MayaOverlayService.isRunning = false
        }
    }

    KayaTheme(mode = themeMode, blurEnabled = blurEnabled, motionEnabled = motionEnabled) {
        if (!onboardingCompleted) {
            Box(Modifier.fillMaxSize()) {
                KayaScenicBackdrop(Modifier.fillMaxSize()) {
                    KayAiFirstRunTutorial { onboardingCompleted = true }
                }
            }
        } else if (apexAvatarOpen) {
            KayaApexAvatarScreen(
                onBack = { apexAvatarOpen = false },
                onOpenLiveVoice = {
                    apexAvatarOpen = false
                    liveVoiceOpen = true
                    destination = Destination.VOICE
                }
            )
        } else {
            KayaScenicBackdrop(Modifier.fillMaxSize()) {
                Scaffold(
                    containerColor = Color.Transparent,
                    bottomBar = {
                        KayaBottomDock(selected = destination) { selected ->
                            if (MayaOverlayService.isRunning) {
                                runCatching { context.stopService(Intent(context, MayaOverlayService::class.java)) }
                                MayaOverlayService.isRunning = false
                            }
                            liveVoiceOpen = false
                            destination = selected
                        }
                    }
                ) { padding ->
                    Box(Modifier.fillMaxSize().padding(padding)) {
                        when (destination) {
                            Destination.HOME -> HomeScreen(
                                openVoice = { liveVoiceOpen = true; destination = Destination.VOICE },
                                askChat = { pendingPrompt = it; liveVoiceOpen = false; destination = Destination.CHAT },
                                onOpenVoiceStudio = { tab ->
                                    voiceStudioTab = tab
                                    liveVoiceOpen = false
                                    destination = Destination.VOICE
                                },
                                onOpenMemory = { liveVoiceOpen = false; destination = Destination.MEMORY },
                                onOpenSettings = { liveVoiceOpen = false; destination = Destination.SETTINGS },
                                onOpenApexAvatar = { liveVoiceOpen = false; apexAvatarOpen = true }
                            )
                            Destination.VOICE -> if (liveVoiceOpen) {
                                JarvisScreen(
                                    onClose = { liveVoiceOpen = false; destination = Destination.CHAT },
                                    onOpenVoiceStudio = { tab ->
                                        voiceStudioTab = tab
                                        liveVoiceOpen = false
                                        destination = Destination.VOICE
                                    }
                                )
                            } else {
                                VoiceStudioScreen(initialTab = voiceStudioTab)
                            }
                            Destination.CHAT -> ChatScreen(secrets, initialPrompt = pendingPrompt, onInitialPromptConsumed = { pendingPrompt = null })
                            Destination.MEMORY -> MemoryScreen(MemoryStore(context))
                            Destination.SETTINGS -> SettingsScreen(
                                secrets = secrets,
                                themeMode = themeMode,
                                onThemeChanged = { selected ->
                                    val normalized = normalizeThemeMode(selected)
                                    themeMode = normalized
                                    appearancePrefs.edit().putString(THEME_KEY, normalized).apply()
                                },
                                blurEnabled = blurEnabled,
                                onBlurChanged = { enabled ->
                                    blurEnabled = enabled
                                    appearancePrefs.edit().putBoolean(BLUR_KEY, enabled).apply()
                                },
                                motionEnabled = motionEnabled,
                                onMotionChanged = { enabled ->
                                    motionEnabled = enabled
                                    appearancePrefs.edit().putBoolean(MOTION_KEY, enabled).apply()
                                },
                                onOpenVoiceStudio = { tab ->
                                    voiceStudioTab = tab
                                    liveVoiceOpen = false
                                    destination = Destination.VOICE
                                },
                                onOpenMemory = { liveVoiceOpen = false; destination = Destination.MEMORY },
                                onReplaySetup = {
                                    KayaOnboarding.reset(context)
                                    liveVoiceOpen = false
                                    destination = Destination.HOME
                                    onboardingCompleted = false
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Floating liquid-glass bottom dock with 5 tabs and a glowing active pill. */
@Composable
private fun KayaBottomDock(selected: Destination, onSelect: (Destination) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val palette = rememberGlassPalette()
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp)) {
        GlassCard(Modifier.fillMaxWidth(), corner = KayaRadii.dock, strong = true) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Destination.entries.forEach { item ->
                    val isSelected = selected == item
                    val bg by animateColorAsState(
                        targetValue = if (isSelected) colors.primary.copy(alpha = 0.24f) else Color.Transparent,
                        label = "dockBg"
                    )
                    val itemShape = RoundedCornerShape(24.dp)
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(itemShape)
                            .background(bg)
                            .then(
                                if (isSelected) Modifier
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(
                                                colors.primary.copy(alpha = if (palette.isDark) 0.34f else 0.20f),
                                                colors.primary.copy(alpha = if (palette.isDark) 0.14f else 0.08f)
                                            )
                                        )
                                    )
                                    .background(palette.topSheen)
                                    .border(BorderStroke(1.dp, palette.specularRim), itemShape)
                                else Modifier
                            )
                            .clickable { onSelect(item) }
                            .padding(horizontal = 3.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            item.icon,
                            item.label,
                            modifier = Modifier.size(22.dp),
                            tint = if (isSelected) colors.primary else colors.onSurfaceVariant
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            item.label,
                            color = if (isSelected) colors.primary else colors.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceStudioScreen(initialTab: String) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        KayaTopBar(
            title = "Voice Studio",
            subtitle = "Apni awaaz, apna model — sab local",
            trailing = { KayaProPill() }
        )
        Spacer(Modifier.height(10.dp))
        VoiceStudioHub(initialTab = initialTab)
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun ChatScreen(secrets: SecureSecretStore, initialPrompt: String? = null, onInitialPromptConsumed: () -> Unit = {}) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val store = remember { ChatStore(context) }
    val messages = remember { mutableStateListOf<ChatMessage>() }
    var draft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var busyStatus by remember { mutableStateOf("Kaya soch rahi hai…") }
    var error by remember { mutableStateOf<String?>(null) }
    var activeEmotion by remember { mutableStateOf(KayAiEmotion.NEUTRAL) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    fun sendPrompt(prompt: String) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty() || busy) return
        draft = ""
        error = null
        val phoneAction = PhoneActionDispatcher.execute(context, cleanPrompt)
        if (phoneAction.handled) {
            if (!phoneAction.speakReply) {
                val userMessage = ChatMessage(System.currentTimeMillis(), cleanPrompt, true)
                messages.add(userMessage)
                store.append(StoredMessage(userMessage.id, cleanPrompt, true, userMessage.id))
                return
            }
            val userMessage = ChatMessage(System.currentTimeMillis(), cleanPrompt, true)
            messages.add(userMessage)
            store.append(StoredMessage(userMessage.id, cleanPrompt, true, userMessage.id))
            val actionReply = ChatMessage(System.currentTimeMillis() + 1, phoneAction.message, false)
            messages.add(actionReply)
            val visibleActionText = com.kayai.assistant.ai.KayAiEmotionEngine.stripLeadingTag(actionReply.text)
            messages[messages.lastIndex] = actionReply.copy(text = visibleActionText)
            store.append(StoredMessage(actionReply.id, visibleActionText, false, actionReply.id))
            return
        }
        val userMessage = ChatMessage(System.currentTimeMillis(), cleanPrompt, true)
        messages.add(userMessage)
        activeJob = scope.launch {
            busy = true
            busyStatus = "Soch rahi hoon…"
            try {
                val result = FeatureAiService.converse(
                    context,
                    cleanPrompt,
                    persistToChatStore = true,
                    onProgress = { busyStatus = it }
                )
                val displayText = buildString {
                    append(result.text)
                    val notes = result.actionNotes.map { it.trim() }.filter { it.isNotBlank() }.distinct()
                    if (notes.isNotEmpty()) {
                        append("\n\n")
                        append(notes.take(6).joinToString("\n") { "• $it" })
                    }
                    val sources = result.webSources.distinctBy { it.url }.take(3)
                    if (sources.isNotEmpty()) {
                        append("\n\nSources:\n")
                        append(sources.joinToString("\n") { "• ${it.title.take(80)} — ${it.url}" })
                    }
                }
                val reply = ChatMessage(
                    System.currentTimeMillis(),
                    com.kayai.assistant.ai.KayAiEmotionEngine.stripLeadingTag(displayText),
                    false
                )
                messages.add(reply)
                activeEmotion = result.style.emotion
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

    val chatListState = rememberLazyListState()
    // Chat hamesha latest message par rakho: naya message aate hi bottom par scroll.
    LaunchedEffect(messages.size, busy) {
        if (messages.isNotEmpty()) {
            val lastIndex = messages.lastIndex + if (busy) 1 else 0
            runCatching { chatListState.animateScrollToItem(lastIndex.coerceAtLeast(0)) }
        }
    }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            store.load().map {
                ChatMessage(
                    it.id,
                    com.kayai.assistant.ai.KayAiEmotionEngine.stripLeadingTag(it.text),
                    it.fromUser
                )
            }
        }
        messages.clear()
        messages.addAll(loaded)
        if (!initialPrompt.isNullOrBlank()) {
            sendPrompt(initialPrompt)
            onInitialPromptConsumed()
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(10.dp))
        KayaTopBar(
            title = "Kaya Chat",
            subtitle = if (messages.isEmpty()) "Baatein local save hoti hain" else "${messages.size} messages • saved locally",
            trailing = {
                TextButton(
                    onClick = { store.clear(); messages.clear(); error = null },
                    enabled = !busy && messages.isNotEmpty()
                ) { Text("Clear", fontWeight = FontWeight.SemiBold) }
            }
        )
        if (messages.isEmpty()) {
            // Friendly empty state with quick starter prompts
            Column(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                KayaLotus(Modifier.size(84.dp))
                Spacer(Modifier.height(8.dp))
                Text("Namaste! Main Kaya hoon", color = colors.onBackground, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Kuch bhi poochho, ya neeche se ek quick prompt chuno.",
                    color = colors.onSurfaceVariant,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp)
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    KayaChip("Aaj ka plan", false, { sendPrompt("Aaj ke din ka ek chhota plan banao.") }, icon = Icons.Outlined.AutoAwesome)
                    KayaChip("Mera digest", false, { sendPrompt("digest") }, icon = Icons.Outlined.Layers)
                    KayaChip("Yaad rakho…", false, { draft = "Yaad rakho: " }, icon = Icons.Outlined.Favorite)
                }
            }
        } else {
            val showScrollDown by remember { derivedStateOf { chatListState.canScrollForward } }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = chatListState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 10.dp)
                ) {
                    items(messages, key = { it.id }) { message ->
                        MessageBubble(message, if (message.fromUser) KayAiEmotion.NEUTRAL else activeEmotion)
                    }
                    if (busy) item {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.primary)
                            Text(busyStatus, color = colors.onSurfaceVariant, fontSize = 12.sp)
                        }
                    }
                }
                if (showScrollDown) {
                    FilledIconButton(
                        onClick = {
                            scope.launch {
                                runCatching {
                                    chatListState.animateScrollToItem(messages.lastIndex.coerceAtLeast(0))
                                }
                            }
                        },
                        modifier = Modifier.align(androidx.compose.ui.Alignment.BottomEnd).padding(end = 14.dp, bottom = 12.dp).size(44.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = colors.primary, contentColor = colors.onPrimary
                        )
                    ) {
                        Text("↓", fontSize = 20.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    }
                }
            }
        }
        error?.let {
            Text(
                it,
                color = colors.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }
        GlassCard(Modifier.fillMaxWidth().padding(vertical = 8.dp), corner = 26.dp, strong = true) {
            Row(
                Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                KayaTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = "Message KayAI",
                    modifier = Modifier.weight(1f),
                    maxLines = 4,
                    enabled = !busy
                )
                Spacer(Modifier.width(8.dp))
                if (busy) {
                    OutlinedButton(
                        onClick = { activeJob?.cancel() },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.padding(bottom = 6.dp)
                    ) { Text("Stop") }
                } else {
                    FilledIconButton(
                        onClick = { sendPrompt(draft) },
                        enabled = draft.isNotBlank(),
                        shape = CircleShape,
                        modifier = Modifier.padding(bottom = 4.dp).size(48.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = colors.primary,
                            contentColor = colors.onPrimary,
                            disabledContainerColor = colors.primary.copy(alpha = 0.28f),
                            disabledContentColor = colors.onPrimary.copy(alpha = 0.6f)
                        )
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send message", modifier = Modifier.size(19.dp))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(message: ChatMessage, emotion: KayAiEmotion = KayAiEmotion.NEUTRAL) {
    val colors = MaterialTheme.colorScheme
    val clipboardContext = LocalContext.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 2.dp),
        horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!message.fromUser) {
            KayaHologramAvatar(
                male = remember(clipboardContext) { KayaAvatarCharacterPref.read(clipboardContext) == KayaAvatarCharacter.MALE },
                state = KayaVoiceState.IDLE,
                level = 0f,
                accent = Color(0xFFC59BFF),
                modifier = Modifier.size(34.dp),
                emotion = emotion,
            )
            Spacer(Modifier.width(8.dp))
        }
        val palette = rememberGlassPalette()
        val shape = RoundedCornerShape(
            topStart = 22.dp,
            topEnd = 22.dp,
            bottomStart = if (message.fromUser) 22.dp else 8.dp,
            bottomEnd = if (message.fromUser) 8.dp else 22.dp
        )
        val fill = if (message.fromUser) {
            Brush.verticalGradient(listOf(Color(0xFF2E8BFF), Color(0xFF5E6BFF), Color(0xFFA95CFF)))
        } else {
            Brush.verticalGradient(
                listOf(
                    palette.surfaceStrong.copy(alpha = (palette.surfaceStrong.alpha * 1.25f).coerceAtMost(0.86f)),
                    palette.surface.copy(alpha = (palette.surface.alpha * 1.05f).coerceAtMost(0.80f))
                )
            )
        }
        val bubbleRim: Brush = if (message.fromUser) {
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.62f), Color.White.copy(alpha = 0.18f)))
        } else {
            palette.specularRim
        }
        Box(
            Modifier
                .fillMaxWidth(0.84f)
                .clip(shape)
                .background(fill)
                .background(
                    if (message.fromUser) {
                        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.24f), Color.Transparent, Color.Black.copy(alpha = 0.10f)))
                    } else {
                        palette.topSheen
                    }
                )
                .border(BorderStroke(1.dp, bubbleRim), shape)
                .combinedClickable(
                    onClick = { },
                    onLongClick = {
                        val cm = clipboardContext.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("KayaAI message", message.text))
                        Toast.makeText(clipboardContext, "Message copy ho gaya", Toast.LENGTH_SHORT).show()
                    }
                )
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                com.kayai.assistant.ai.KayAiEmotionEngine.stripLeadingTag(message.text),
                color = if (message.fromUser) Color.White else colors.onSurface,
                style = MaterialTheme.typography.bodyMedium,
                lineHeight = 21.sp
            )
        }
    }
}

private data class SkillConflictPrompt(
    val parsed: KayaParsedSkill,
    val existing: KayaSkillEntity,
    val decision: CompletableDeferred<SkillConflictChoice>,
)

private data class SkillEditorState(
    val id: Long? = null,
    val name: String = "",
    val description: String = "",
    val instructions: String = "",
)

@Composable
private fun MemoryScreen(store: MemoryStore) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val learningStore = remember { com.kayai.assistant.voice.LocalVoiceLearningStore(context) }
    val memories = remember { mutableStateListOf<String>() }
    val skills = remember { mutableStateListOf<KayaSkillEntity>() }
    var draft by remember { mutableStateOf("") }
    var skillName by remember { mutableStateOf("") }
    var skillInstruction by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    var learnedCount by remember { mutableStateOf(0) }
    var importing by remember { mutableStateOf(false) }
    var importStatus by remember { mutableStateOf<String?>(null) }
    var importErrors by remember { mutableStateOf<List<String>>(emptyList()) }
    var conflictPrompt by remember { mutableStateOf<SkillConflictPrompt?>(null) }
    var viewingSkill by remember { mutableStateOf<KayaSkillEntity?>(null) }
    var editingSkill by remember { mutableStateOf<SkillEditorState?>(null) }
    var deletingSkill by remember { mutableStateOf<KayaSkillEntity?>(null) }
    val autoLearnEnabled = remember { learningStore.isAutoLearningEnabled() }

    fun reloadSkills() {
        skills.clear()
        skills.addAll(LocalSkills.allSkills(context))
    }

    LaunchedEffect(Unit) {
        val (loadedMemories, loadedSkills, learned) = withContext(Dispatchers.IO) {
            Triple(store.all(), LocalSkills.allSkills(context), learningStore.learnedTranscriptCount())
        }
        memories.clear(); memories.addAll(loadedMemories)
        skills.clear(); skills.addAll(loadedSkills)
        learnedCount = learned
    }

    val skillPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        importing = true
        importStatus = null
        importErrors = emptyList()
        scope.launch {
            val parsedSkills = mutableListOf<KayaParsedSkill>()
            val failures = mutableListOf<String>()
            withContext(Dispatchers.IO) {
                for (uri in uris) {
                    when (val loaded = KayaSkillImporter.load(context, uri)) {
                        is KayaSkillFileLoad.Error -> failures += "${loaded.fileName}: ${loaded.message}"
                        is KayaSkillFileLoad.Success -> {
                            when (val parsed = KayaSkillMarkdown.parse(loaded.fileName, loaded.text, loaded.byteSize)) {
                                is KayaSkillMarkdown.Result.Success -> parsedSkills += parsed.skill
                                is KayaSkillMarkdown.Result.Failure -> failures += "${loaded.fileName}: ${parsed.message}"
                            }
                        }
                    }
                }
            }
            var importedCount = 0
            var skippedCount = 0
            for (parsed in parsedSkills) {
                val existing = withContext(Dispatchers.IO) {
                    LocalSkills.findSkillsByName(context, parsed.name).firstOrNull()
                }
                if (existing == null) {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { LocalSkills.insertParsedSkill(context, parsed) }.isSuccess
                    }
                    if (ok) importedCount++ else failures += "${parsed.name}: save nahi ho paya"
                } else {
                    val decision = CompletableDeferred<SkillConflictChoice>()
                    conflictPrompt = SkillConflictPrompt(parsed, existing, decision)
                    val choice = decision.await()
                    when (choice) {
                        SkillConflictChoice.REPLACE -> {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching { LocalSkills.replaceSkill(context, existing.id, parsed) != null }.getOrDefault(false)
                            }
                            if (ok) importedCount++ else failures += "${parsed.name}: replace nahi ho paya"
                        }
                        SkillConflictChoice.KEEP_BOTH -> {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching { LocalSkills.insertWithUniqueName(context, parsed) }.isSuccess
                            }
                            if (ok) importedCount++ else failures += "${parsed.name}: dono save nahi ho paye"
                        }
                        SkillConflictChoice.CANCEL -> skippedCount++
                    }
                }
            }
            reloadSkills()
            val parts = mutableListOf<String>()
            if (importedCount > 0) parts += "$importedCount skill import ho gayi"
            if (skippedCount > 0) parts += "$skippedCount duplicate skip ki"
            if (failures.isNotEmpty()) parts += "${failures.size} file fail hui"
            importStatus = parts.joinToString(", ").ifBlank { "Koi file import nahi hui." }
            importErrors = failures
            importing = false
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 10.dp, bottom = 24.dp)
    ) {
        item {
            KayaTopBar(
                title = "Memory",
                subtitle = "Kaya ki yaadein, skills aur style",
                trailing = { KayaTag(if (autoLearnEnabled) "Style ON" else "Style OFF", if (autoLearnEnabled) colors.tertiary else colors.onSurfaceVariant) }
            )
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KayaStatTile(
                    title = "Yaadein", value = "${memories.size}", caption = "saved notes",
                    accent = colors.primary, icon = Icons.Outlined.Favorite, modifier = Modifier.weight(1f)
                )
                KayaStatTile(
                    title = "Skills", value = "${skills.size}", caption = "custom kaam",
                    accent = colors.secondary, icon = Icons.Outlined.AutoAwesome, modifier = Modifier.weight(1f)
                )
                KayaStatTile(
                    title = "Style", value = "$learnedCount", caption = "voice lines",
                    accent = colors.tertiary, icon = Icons.Outlined.RecordVoiceOver, modifier = Modifier.weight(1f)
                )
            }
        }
        item {
            GlassCard(Modifier.fillMaxWidth(), corner = 26.dp, strong = true) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        KayaIconBadge(Icons.Outlined.Favorite, listOf(Color(0xFF5FD7FF), Color(0xFF7C6BFF)), size = 34.dp, iconSize = 16.dp)
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Saved memories", color = colors.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text("Ye Voice + Chat dono mein use hoti hain", color = colors.onSurfaceVariant, fontSize = 11.sp)
                        }
                        TextButton(onClick = { confirmClear = true }, enabled = memories.isNotEmpty()) { Text("Clear all", fontSize = 12.sp) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        KayaTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            label = "Nayi yaad likho…",
                            modifier = Modifier.weight(1f),
                            maxLines = 3
                        )
                        Spacer(Modifier.width(8.dp))
                        FilledIconButton(
                            onClick = {
                                runCatching { store.add(draft) }.onSuccess {
                                    memories.clear(); memories.addAll(store.all()); draft = ""
                                }
                            },
                            enabled = draft.isNotBlank(),
                            shape = CircleShape,
                            modifier = Modifier.size(46.dp),
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = colors.primary,
                                contentColor = colors.onPrimary,
                                disabledContainerColor = colors.primary.copy(alpha = 0.28f)
                            )
                        ) { Icon(Icons.Outlined.Add, contentDescription = "Add memory") }
                    }
                }
            }
        }
        if (memories.isEmpty()) item {
            GlassCard(Modifier.fillMaxWidth(), corner = 20.dp) {
                Text(
                    "Abhi koi memory save nahi hai. Upar likhkar Add dabao ya Kaya se bolo \"yaad rakho…\"",
                    color = colors.onSurfaceVariant,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }
        items(memories) { memory ->
            GlassCard(Modifier.fillMaxWidth(), corner = 20.dp) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(8.dp).background(colors.primary.copy(alpha = 0.85f), CircleShape))
                    Spacer(Modifier.width(10.dp))
                    Text(memory, Modifier.weight(1f), color = colors.onSurface, fontSize = 13.sp, lineHeight = 19.sp)
                    TextButton(onClick = { store.remove(memory); memories.remove(memory) }) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete memory", tint = colors.error.copy(alpha = 0.85f), modifier = Modifier.size(19.dp))
                    }
                }
            }
        }
        item {
            Spacer(Modifier.height(4.dp))
            KayaSectionHeader("Kaya Skills", "SKILL.md upload karo ya custom skill banao. Chat/Voice mein \"skill <name>\" bolo.")
        }
        item {
            GlassCard(Modifier.fillMaxWidth(), corner = 26.dp, strong = true) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    KayaGradientButton(
                        text = if (importing) "Import kar raha hoon…" else "SKILL.md files upload karo",
                        icon = Icons.Outlined.AutoAwesome,
                        enabled = !importing,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            skillPicker.launch(arrayOf("text/*", "application/octet-stream"))
                        }
                    )
                    Text(
                        "Ek saath multiple .md files chuno. YAML front matter se name/description, baaki text instructions. Max 100 KB per file.",
                        color = colors.onSurfaceVariant,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                    importStatus?.let { status ->
                        Text(status, color = if (importErrors.isEmpty()) colors.tertiary else colors.error, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                    importErrors.forEach { error ->
                        Text("• $error", color = colors.error, fontSize = 11.sp, lineHeight = 15.sp)
                    }
                    HorizontalDivider(color = colors.onSurface.copy(alpha = 0.10f))
                    KayaTextField(
                        value = skillName,
                        onValueChange = { skillName = it.take(80) },
                        label = "Skill name (e.g. morning brief)",
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    KayaTextField(
                        value = skillInstruction,
                        onValueChange = { skillInstruction = it.take(5000) },
                        label = "Kaya ko kya karna hai?",
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 4
                    )
                    KayaGradientButton(
                        text = "Save skill",
                        icon = Icons.Outlined.AutoAwesome,
                        enabled = skillName.isNotBlank() && skillInstruction.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            runCatching { LocalSkills.saveSkill(context, skillName, skillInstruction) }
                                .onSuccess {
                                    reloadSkills()
                                    skillName = ""; skillInstruction = ""
                                }
                        }
                    )
                }
            }
        }
        if (skills.isEmpty()) item {
            GlassCard(Modifier.fillMaxWidth(), corner = 20.dp) {
                Text(
                    "Abhi koi skill saved nahi hai. Upar se SKILL.md upload karo.",
                    color = colors.onSurfaceVariant,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }
        items(skills, key = { "skill_${it.id}" }) { skill ->
            GlassCard(Modifier.fillMaxWidth(), corner = 20.dp) {
                Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        KayaIconBadge(Icons.Outlined.AutoAwesome, listOf(Color(0xFF5FD7FF), Color(0xFFB45CFF)), size = 34.dp, iconSize = 16.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(skill.name, color = colors.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 2)
                            if (skill.description.isNotBlank()) {
                                Text(skill.description, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 3)
                            }
                        }
                        Switch(
                            checked = skill.enabled,
                            onCheckedChange = { checked ->
                                LocalSkills.setSkillEnabled(context, skill.id, checked)
                                reloadSkills()
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = colors.onPrimary, checkedTrackColor = colors.primary)
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { viewingSkill = skill }) {
                            Icon(Icons.Outlined.Visibility, contentDescription = "View skill", tint = colors.primary, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("View", fontSize = 11.sp)
                        }
                        TextButton(onClick = {
                            editingSkill = SkillEditorState(skill.id, skill.name, skill.description, skill.instructions)
                        }) {
                            Icon(Icons.Outlined.Edit, contentDescription = "Edit skill", tint = colors.secondary, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Edit", fontSize = 11.sp)
                        }
                        TextButton(onClick = { deletingSkill = skill }) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete skill", tint = colors.error.copy(alpha = 0.85f), modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Delete", fontSize = 11.sp, color = colors.error)
                        }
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
    conflictPrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = {
                conflictPrompt = null
                if (!prompt.decision.isCompleted) prompt.decision.complete(SkillConflictChoice.CANCEL)
            },
            title = { Text("Duplicate skill name") },
            text = {
                Text("\"${prompt.parsed.name}\" naam ki skill pehle se saved hai. Kya karna hai?\n\nReplace = purani wali update ho jayegi.\nDono rakho = nayi alag copy banegi.\nCancel = ye file skip hogi.")
            },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        conflictPrompt = null
                        if (!prompt.decision.isCompleted) prompt.decision.complete(SkillConflictChoice.REPLACE)
                    }) { Text("Replace") }
                    TextButton(onClick = {
                        conflictPrompt = null
                        if (!prompt.decision.isCompleted) prompt.decision.complete(SkillConflictChoice.KEEP_BOTH)
                    }) { Text("Dono rakho") }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    conflictPrompt = null
                    if (!prompt.decision.isCompleted) prompt.decision.complete(SkillConflictChoice.CANCEL)
                }) { Text("Cancel") }
            }
        )
    }
    viewingSkill?.let { skill ->
        AlertDialog(
            onDismissRequest = { viewingSkill = null },
            title = { Text(skill.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (skill.description.isNotBlank()) {
                        Text(skill.description, color = colors.onSurfaceVariant, fontSize = 12.sp)
                        HorizontalDivider(color = colors.onSurface.copy(alpha = 0.10f))
                    }
                    Text(
                        skill.instructions,
                        color = colors.onSurface,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.verticalScroll(rememberScrollState()).height(300.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewingSkill = null
                    editingSkill = SkillEditorState(skill.id, skill.name, skill.description, skill.instructions)
                }) { Text("Edit") }
            },
            dismissButton = { TextButton(onClick = { viewingSkill = null }) { Text("Close") } }
        )
    }
    editingSkill?.let { state ->
        AlertDialog(
            onDismissRequest = { editingSkill = null },
            title = { Text(if (state.id == null) "New skill" else "Edit skill") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    KayaTextField(
                        value = state.name,
                        onValueChange = { if (state.name.length <= 80) editingSkill = state.copy(name = it.take(80)) },
                        label = "Skill name",
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    KayaTextField(
                        value = state.description,
                        onValueChange = { editingSkill = state.copy(description = it.take(240)) },
                        label = "Description",
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 2
                    )
                    KayaTextField(
                        value = state.instructions,
                        onValueChange = { editingSkill = state.copy(instructions = it) },
                        label = "Instructions",
                        modifier = Modifier.fillMaxWidth().height(190.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = state.name.isNotBlank() && state.instructions.isNotBlank(),
                    onClick = {
                        val saved = if (state.id == null) {
                            runCatching {
                                LocalSkills.insertWithUniqueName(
                                    context,
                                    KayaParsedSkill(state.name, state.description, state.instructions)
                                )
                            }.isSuccess
                        } else {
                            val existing = LocalSkills.findSkillById(context, state.id)
                            existing != null && LocalSkills.updateSkill(
                                context,
                                existing.copy(
                                    name = state.name,
                                    description = state.description,
                                    instructions = state.instructions,
                                )
                            )
                        }
                        if (saved) {
                            editingSkill = null
                            reloadSkills()
                        }
                    }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editingSkill = null }) { Text("Cancel") } }
        )
    }
    deletingSkill?.let { skill ->
        AlertDialog(
            onDismissRequest = { deletingSkill = null },
            title = { Text("Delete skill?") },
            text = { Text("\"${skill.name}\" permanently delete ho jayegi.") },
            confirmButton = {
                TextButton(onClick = {
                    LocalSkills.deleteSkillById(context, skill.id)
                    deletingSkill = null
                    reloadSkills()
                }) { Text("Delete", color = colors.error) }
            },
            dismissButton = { TextButton(onClick = { deletingSkill = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun SettingsScreen(
    secrets: SecureSecretStore,
    themeMode: String,
    onThemeChanged: (String) -> Unit,
    blurEnabled: Boolean = true,
    onBlurChanged: (Boolean) -> Unit = {},
    motionEnabled: Boolean = true,
    onMotionChanged: (Boolean) -> Unit = {},
    onOpenVoiceStudio: (String) -> Unit = {},
    onOpenMemory: () -> Unit = {},
    onReplaySetup: () -> Unit = {}
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var appearanceOpen by rememberSaveable { mutableStateOf(false) }
    var voiceModelOpen by rememberSaveable { mutableStateOf(false) }
    var privacyOpen by remember { mutableStateOf(false) }
    var resumeTick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { resumeTick++ }
    val voiceStudioPrefs = remember { context.getSharedPreferences("kayai_voice_studio", android.content.Context.MODE_PRIVATE) }
    var voiceLanguage by remember(resumeTick) { mutableStateOf(voiceStudioPrefs.getString("language", "hinglish") ?: "hinglish") }
    var key by remember { mutableStateOf("") }
    var providerId by remember {
        mutableStateOf(
            context.getSharedPreferences("kayai_ai_settings", android.content.Context.MODE_PRIVATE)
                .getString("provider_id", "gemini") ?: "gemini"
        )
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
    var wakeEnabled by remember {
        mutableStateOf(context.getSharedPreferences("kayai_voice_state", android.content.Context.MODE_PRIVATE).getBoolean("enabled", false))
    }
    var wakeStatus by remember { mutableStateOf<String?>(null) }
    var bodyStatus by remember { mutableStateOf<com.kayai.assistant.ai.KayaBodyStatus?>(null) }
    // Wake service khud band ho jaye (model/permission error) to Settings UI bhi sahi dikhe.
    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences("kayai_voice_state", android.content.Context.MODE_PRIVATE)
        wakeEnabled = prefs.getBoolean("enabled", false)
        prefs.getString("last_error", null)?.takeIf { it.isNotBlank() }?.let { wakeStatus = it }
        bodyStatus = withContext(Dispatchers.IO) {
            runCatching { com.kayai.assistant.ai.KayaBrainStatus.snapshot(context) }.getOrNull()
        }
    }
    val overlayPrefs = remember { context.getSharedPreferences(MayaOverlayService.OVERLAY_PREFS, android.content.Context.MODE_PRIVATE) }
    var autoOverlay by remember { mutableStateOf(overlayPrefs.getBoolean(MayaOverlayService.KEY_AUTO_ON_BACKGROUND, true)) }
    val hasOverlayPermission = remember(resumeTick) { android.provider.Settings.canDrawOverlays(context) }
    val hasMicPermission = remember(resumeTick) {
        ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
    val wakePermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val audioGranted = grants[android.Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (audioGranted) {
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, com.kayai.assistant.voice.WakeWordService::class.java).setAction(com.kayai.assistant.voice.WakeWordService.ACTION_START)
                )
                wakeEnabled = true
                context.getSharedPreferences("kayai_voice_state", android.content.Context.MODE_PRIVATE).edit().putBoolean("enabled", true).apply()
                wakeStatus = "Wake-word service started. Keep its notification visible."
            }.onFailure { wakeStatus = it.message ?: "Could not start voice service." }
        } else wakeStatus = "Microphone permission is required. Enable it in Android Settings to use wake words."
    }

    if (voiceModelOpen) {
        BackHandler { voiceModelOpen = false }
        KayaVoiceModelScreen(onBack = { voiceModelOpen = false })
        return
    }

    if (appearanceOpen) {
        BackHandler { appearanceOpen = false }
        AppearanceModeScreen(
            themeMode = themeMode,
            pendingBlur = blurEnabled,
            pendingMotion = motionEnabled,
            onApply = { mode, blur, motion ->
                onThemeChanged(mode)
                onBlurChanged(blur)
                onMotionChanged(motion)
                appearanceOpen = false
            },
            onBack = { appearanceOpen = false }
        )
        return
    }

    if (privacyOpen) {
        AlertDialog(
            onDismissRequest = { privacyOpen = false },
            title = { Text("Privacy & Security") },
            text = {
                Text(
                    "• API keys Android Keystore se encrypted hokar sirf is device par rehti hain.\n" +
                        "• Chat history, memory notes aur voice samples local app storage mein rehte hain.\n" +
                        "• Wake-word aur overlay microphone sirf permission milne par, visible notification ke saath chalte hain.\n" +
                        "• Screen preview sensitive/banking apps par privacy shield se hide rehta hai.\n" +
                        "• Web search sirf aapke research/latest info poochhne par use hota hai.",
                    color = colors.onSurfaceVariant,
                    fontSize = 13.sp,
                    lineHeight = 20.sp
                )
            },
            confirmButton = { TextButton(onClick = { privacyOpen = false }) { Text("Done") } }
        )
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(4.dp))
        KayaTopBar(title = "Settings", subtitle = "KayaAI ko apna banao", trailing = { KayaProPill() })

        // ---- Profile header card ----
        GlassCard(Modifier.fillMaxWidth(), corner = 28.dp, strong = true) {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(Color(0xFF5FD7FF), Color(0xFF7C6BFF), Color(0xFFC86BFF)))),
                    contentAlignment = Alignment.Center
                ) {
                    Text("K", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 24.sp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("KayaAI User", color = colors.onSurface, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Spacer(Modifier.width(8.dp))
                        KayaProPill()
                    }
                    Text(
                        "Sab kuch is device par — private & local",
                        color = colors.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                }
                KayaLotus(Modifier.size(34.dp))
            }
        }

        // ---- Preferences ----
        KayaSectionHeader("Preferences", "Look, voice aur bhasha")
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val modeLabel = when (normalizeThemeMode(themeMode)) {
                    "light" -> "Light"
                    "dark" -> "Dark"
                    "amoled" -> "AMOLED"
                    else -> "Dark"
                }
                val languageLabel = when (voiceLanguage) {
                    "hindi" -> "Hindi"
                    "desi_hindi" -> "Desi Hindi"
                    "khadi_boli" -> "Khadi Boli"
                    "english" -> "English"
                    else -> "Hinglish"
                }
                KayaSettingRow(
                    icon = Icons.Outlined.Palette,
                    iconColors = listOf(Color(0xFF5FD7FF), Color(0xFF4C8DFF)),
                    title = "Appearance Mode",
                    subtitle = "Light, Dark ya AMOLED theme",
                    trailingText = modeLabel,
                    onClick = { appearanceOpen = true }
                )
                KayaSettingRow(
                    icon = Icons.Outlined.Mic,
                    iconColors = listOf(Color(0xFF5FD7FF), Color(0xFF7C6BFF)),
                    title = "Voice Model",
                    subtitle = "Offline Whisper Tiny download karo (Hindi/Hinglish)",
                    onClick = { voiceModelOpen = true }
                )
                KayaSettingRow(
                    icon = Icons.Outlined.RecordVoiceOver,
                    iconColors = listOf(Color(0xFFFF86C2), Color(0xFFB57BFF)),
                    title = "Voice Personality",
                    subtitle = "Sweet, Chulbuli, Calm, Energetic aur Custom",
                    onClick = { onOpenVoiceStudio("personality") }
                )
                KayaSettingRow(
                    icon = Icons.Outlined.Language,
                    iconColors = listOf(Color(0xFF4CE3B2), Color(0xFF2FA8C9)),
                    title = "Conversation Language",
                    subtitle = "Voice reply language: $languageLabel (Hindi • Hinglish • English)",
                    trailingText = languageLabel,
                    onClick = { onOpenVoiceStudio("personality") }
                )
                KayaSettingRow(
                    icon = Icons.Outlined.Memory,
                    iconColors = listOf(Color(0xFFFFB35C), Color(0xFFFF7E9E)),
                    title = "Memory & Skills",
                    subtitle = "Saved yaadein, skills aur voice style corpus",
                    onClick = onOpenMemory
                )
                KayaSettingRow(
                    icon = Icons.Outlined.AutoAwesome,
                    iconColors = listOf(Color(0xFF6FE7FF), Color(0xFF9B7BFF)),
                    title = "Startup setup dobara dekho",
                    subtitle = "Intro, API key aur access steps phir se",
                    onClick = onReplaySetup
                )
                KayaSettingRow(
                    icon = Icons.Outlined.Layers,
                    iconColors = listOf(Color(0xFF4CE3B2), Color(0xFF3B82F6)),
                    title = "Quick Settings tile",
                    subtitle = "Notification panel se seedha Kaya Voice kholo",
                    onClick = {
                        KayaShortcuts.requestAddTile(context) { message ->
                            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                        }
                    }
                )
                KayaSettingRow(
                    icon = Icons.Outlined.Home,
                    iconColors = listOf(Color(0xFF5FD7FF), Color(0xFF7C6BFF)),
                    title = "Home screen widget",
                    subtitle = "Ek tap me \"Ask Kaya\" voice",
                    onClick = {
                        KayaShortcuts.requestPinWidget(context) { message ->
                            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                        }
                    }
                )
                KayaSettingRow(
                    icon = Icons.Outlined.Lock,
                    iconColors = listOf(Color(0xFF7F8CFF), Color(0xFF4C6BFF)),
                    title = "Privacy & Security",
                    subtitle = "API key Android Keystore se encrypted, data local",
                    trailingText = if (saved) "Key saved" else "No key",
                    onClick = { privacyOpen = true }
                )
            }
        }

        // ---- AI Brain ----
                KayaSectionHeader("AI Brain", "Text jawab ka provider; voice engine neeche alag select hota hai")
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KayaIconBadge(Icons.Outlined.AutoAwesome, listOf(Color(0xFF5FD7FF), Color(0xFF8C7BFF), Color(0xFFD46BFF)), size = 36.dp, iconSize = 17.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Choose text/brain provider", color = colors.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("Free tier ya apni API key — aapki marzi", color = colors.onSurfaceVariant, fontSize = 11.sp)
                    }
                }
                Box {
                    OutlinedButton(
                        onClick = { providerMenuExpanded = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(provider.title + if (provider.freeTierNote != null) " • Free tier" else " • API key")
                    }
                    DropdownMenu(expanded = providerMenuExpanded, onDismissRequest = { providerMenuExpanded = false }) {
                        AiProvider.values().forEach { option ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(option.title, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            if (option.freeTierNote != null) "Free tier / developer access" else "Bring your own API key",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                },
                                onClick = { providerId = option.id; providerMenuExpanded = false }
                            )
                        }
                    }
                }
                provider.freeTierNote?.let {
                    Text(
                        it + " Free quotas and access can change; check your provider dashboard before relying on it.",
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                KayaTextField(
                    value = modelId,
                    onValueChange = { modelId = it.trim().take(160) },
                    label = "Model ID",
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                        supportingText = "Ye model sirf text/AI reasoning ke liye hai. Voice ke liye Voice Studio > Online AI Models mein alag STT/TTS engine chunein. Default: ${provider.defaultModel}."
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { modelId = provider.defaultModel },
                        enabled = modelId != provider.defaultModel,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("Reset", maxLines = 1) }
                    KayaGradientButton(
                        text = "Use provider",
                        enabled = providerIdValid && modelId.matches(Regex("[a-zA-Z0-9._:/-]{1,160}")) && !working,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            context.getSharedPreferences("kayai_ai_settings", android.content.Context.MODE_PRIVATE)
                                .edit()
                                .putString("provider_id", provider.id)
                                .putString("model_id.${provider.id}", modelId.ifBlank { provider.defaultModel })
                                .apply()
                            providerId = provider.id
                            status = "Text brain saved. Voice is setting alag hai; Voice Studio > Online AI Models mein STT/TTS test karein."
                        }
                    )
                }
            }
        }
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KayaIconBadge(Icons.Outlined.Key, listOf(Color(0xFF4CE3B2), Color(0xFF2FA8C9)), size = 36.dp, iconSize = 17.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${provider.title} API key", color = colors.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("${provider.title} • ${provider.defaultModel}", color = colors.onSurfaceVariant, fontSize = 11.sp)
                    }
                    KayaTag(if (saved) "Saved" else "Not set", if (saved) colors.tertiary else colors.onSurfaceVariant)
                }
                Text(
                    "Apni API key daalo. Ye Android Keystore se encrypt hokar sirf is device par rehti hai; provider usage par charges lag sakte hain.",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                if (provider.keyUrl.isNotBlank()) {
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(provider.keyUrl))
                            runCatching { context.startActivity(intent) }
                                .onFailure { status = "Unable to open ${provider.title} key page: ${it.message}" }
                        },
                        shape = RoundedCornerShape(16.dp)
                    ) { Text("Get ${provider.title} API key") }
                }
                KayaTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = "${provider.title} API key",
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    leadingIcon = Icons.Outlined.Key,
                    visualTransformation = PasswordVisualTransformation()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    KayaGradientButton(
                        text = "Save securely",
                        enabled = key.isNotBlank() && !working,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            runCatching { secrets.put(secretName, key.trim()) }
                                .onSuccess {
                                    saved = true; key = ""
                                    status = "API key encrypted and saved on this device."
                                }
                                .onFailure { status = it.message ?: "Could not save API key." }
                        }
                    )
                    OutlinedButton(
                        onClick = {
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
                                } finally {
                                    working = false
                                }
                            }
                        },
                        enabled = !working && (key.isNotBlank() || saved),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (working) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        else Text("Test connection", maxLines = 1)
                    }
                }
                if (saved) TextButton(onClick = {
                    runCatching { secrets.remove(secretName) }
                        .onSuccess { saved = false; status = "Saved API key removed from this device." }
                        .onFailure { status = it.message ?: "Could not remove API key." }
                }) { Text("Remove saved key", color = colors.error) }
                status?.let {
                    Text(
                        it,
                        color = if (it.startsWith("Connection successful") || it.startsWith("API key encrypted") ||
                            it.startsWith("Text brain saved") || it.startsWith("Saved API key removed")
                        ) colors.tertiary else colors.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        // ---- Voice & Assistant ----
        KayaSectionHeader("Voice & Assistant", "Overlay, screen awareness aur wake word")
        val screenAwarePrefs = remember { context.getSharedPreferences(KayAiAccessibilityService.SCREEN_AWARE_PREFS, android.content.Context.MODE_PRIVATE) }
        var screenAware by remember { mutableStateOf(screenAwarePrefs.getBoolean(KayAiAccessibilityService.KEY_SCREEN_AWARE, false)) }
        var screenAgent by remember { mutableStateOf(screenAwarePrefs.getBoolean(KayAiAccessibilityService.KEY_SCREEN_AGENT, false)) }
        var showScreenAppPicker by remember { mutableStateOf(false) }
        var screenAppSearch by remember { mutableStateOf("") }
        var blockedScreenApps by remember {
            mutableStateOf(com.kayai.assistant.device.KayaScreenAgentPolicy.blockedPackages(context))
        }
        val screenAgentApps = remember { mutableStateListOf<com.kayai.assistant.device.KayaInstalledApp>() }
        LaunchedEffect(Unit) {
            val installed = withContext(Dispatchers.IO) {
                com.kayai.assistant.device.KayaInstalledAppsScanner.scan(context)
                    .filter { it.hasLaunchIntent }
                    .take(250)
            }
            screenAgentApps.clear()
            screenAgentApps.addAll(installed)
        }
        val screenCaptureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != android.app.Activity.RESULT_OK) {
                Toast.makeText(context, "Screen sharing cancelled.", Toast.LENGTH_SHORT).show()
            } else {
                val resultData = result.data ?: return@rememberLauncherForActivityResult
                val serviceIntent = android.content.Intent(
                    context,
                    com.kayai.assistant.device.KayaScreenCaptureService::class.java
                ).apply {
                    action = com.kayai.assistant.device.KayaScreenCaptureService.ACTION_START
                    putExtra(com.kayai.assistant.device.KayaScreenCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                    putExtra(com.kayai.assistant.device.KayaScreenCaptureService.EXTRA_RESULT_DATA, resultData)
                }
                runCatching {
                    context.startForegroundService(serviceIntent)
                }.onSuccess {
                    Toast.makeText(context, "Screen sharing allowed for this session.", Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(context, "Screen sharing could not start: ${it.message ?: "unknown error"}", Toast.LENGTH_LONG).show()
                }
            }
        }
        val hasA11y = remember(resumeTick) {
            android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )?.contains(context.packageName) == true
        }
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    KayaIconBadge(Icons.Outlined.Visibility, listOf(Color(0xFF5FD7FF), Color(0xFF4C8DFF)), size = 38.dp, iconSize = 18.dp)
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Screen + Device awareness", color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Ek toggle se screen context aur device state milegi — passwords/OTP kabhi nahi.",
                            color = colors.onSurfaceVariant, fontSize = 11.sp, lineHeight = 15.sp
                        )
                    }
                    Switch(
                        checked = screenAware,
                        onCheckedChange = { enabled ->
                            screenAware = enabled
                            screenAwarePrefs.edit().putBoolean(KayAiAccessibilityService.KEY_SCREEN_AWARE, enabled).apply()
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = colors.primary)
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    KayaIconBadge(Icons.Outlined.TouchApp, listOf(Color(0xFFFFB86B), Color(0xFFFF6B8A)), size = 38.dp, iconSize = 18.dp)
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Screen Agent actions", color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Kaya ko screen par click, scroll aur type karne ki permission. Sensitive fields aur payments blocked rahenge.",
                            color = colors.onSurfaceVariant, fontSize = 11.sp, lineHeight = 15.sp
                        )
                    }
                    Switch(
                        checked = screenAgent,
                        onCheckedChange = { enabled ->
                            screenAgent = enabled
                            // Screen Agent needs screen reading, so enabling it also enables awareness.
                            if (enabled) screenAware = true
                            screenAwarePrefs.edit()
                                .putBoolean(KayAiAccessibilityService.KEY_SCREEN_AGENT, enabled)
                                .putBoolean(KayAiAccessibilityService.KEY_SCREEN_AWARE, screenAware || enabled)
                                .apply()
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = colors.primary)
                    )
                }
                Text(
                    "Screen Agent ON hone par sabhi normal apps default allowed hain. Banking/UPI/finance apps hamesha blocked rehte hain; neeche se kisi app ko alag se block kar sakte ho.",
                    color = colors.onSurfaceVariant, fontSize = 11.sp, lineHeight = 15.sp,
                    modifier = Modifier.padding(horizontal = 10.dp)
                )
                OutlinedButton(
                    onClick = { showScreenAppPicker = true },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(16.dp),
                    enabled = screenAgent
                ) {
                    Text("Block specific apps (optional) — ${blockedScreenApps.size} blocked")
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { screenCaptureLauncher.launch(com.kayai.assistant.device.KayaScreenCapture.requestIntent(context)) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp),
                        enabled = screenAgent
                    ) { Text("Allow screen capture") }
                    OutlinedButton(
                        onClick = {
                            val stopped = context.stopService(
                                android.content.Intent(context, com.kayai.assistant.device.KayaScreenCaptureService::class.java)
                            )
                            Toast.makeText(
                                context,
                                if (stopped) "Screen sharing stopped." else "No active screen-sharing session.",
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp)
                    ) { Text("Stop sharing") }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    KayaStatusDot(if (hasA11y) "Accessibility ON" else "Accessibility OFF", if (hasA11y) colors.tertiary else colors.error)
                    if (!hasA11y) {
                        TextButton(onClick = {
                            runCatching {
                                context.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }) { Text("Open settings") }
                    }
                }
            }
        }
        if (showScreenAppPicker) {
            val filteredScreenApps = screenAgentApps.filter { app ->
                screenAppSearch.isBlank() ||
                    app.label.contains(screenAppSearch, ignoreCase = true) ||
                    app.packageName.contains(screenAppSearch, ignoreCase = true)
            }.take(80)
            AlertDialog(
                onDismissRequest = { showScreenAppPicker = false },
                title = { Text("Block apps from Screen Agent") },
                text = {
                    Column {
                        Text(
                            "All normal apps are allowed by default. Switch ON any app here to block Kaya from tapping or typing into it. Banking, UPI and finance apps are always blocked.",
                            color = colors.onSurfaceVariant,
                            fontSize = 12.sp
                        )
                        OutlinedTextField(
                            value = screenAppSearch,
                            onValueChange = { screenAppSearch = it },
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            singleLine = true,
                            label = { Text("Search installed apps") }
                        )
                        LazyColumn(Modifier.height(360.dp)) {
                            items(filteredScreenApps, key = { it.packageName }) { app ->
                                val sensitive = com.kayai.assistant.device.KayaScreenAgentPolicy
                                    .isSensitiveApp(app.packageName, app.label)
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(app.label, color = colors.onSurface, fontSize = 13.sp)
                                        Text(app.packageName, color = colors.onSurfaceVariant, fontSize = 10.sp)
                                        if (sensitive) {
                                            Text("Blocked for safety", color = colors.error, fontSize = 10.sp)
                                        }
                                    }
                                    Switch(
                                        checked = app.packageName in blockedScreenApps,
                                        enabled = !sensitive,
                                        onCheckedChange = { enabled ->
                                            com.kayai.assistant.device.KayaScreenAgentPolicy
                                                .setBlocked(context, app.packageName, enabled)
                                            blockedScreenApps = blockedScreenApps.toMutableSet().apply {
                                                if (enabled) add(app.packageName) else remove(app.packageName)
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showScreenAppPicker = false }) { Text("Done") }
                }
            )
        }
        var taskHistoryTick by remember { mutableIntStateOf(0) }
        val taskHistory = remember(taskHistoryTick) { com.kayai.assistant.device.KayaScreenAgentPolicy.history(context).take(20) }
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Screen Agent task history", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (screenAgent) "Screen Agent ON" else "Screen Agent OFF",
                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            if (screenAgent) "All normal apps allowed${if (blockedScreenApps.isNotEmpty()) " (${blockedScreenApps.size} blocked)" else ""}. Banking, UPI aur sensitive apps hamesha blocked."
                            else "Upar Screen Agent actions switch ON karo.",
                            color = colors.onSurfaceVariant, fontSize = 10.sp
                        )
                    }
                    KayaStatusDot(if (screenAgent) "ON" else "OFF", if (screenAgent) colors.tertiary else colors.onSurfaceVariant)
                }
                if (taskHistory.isEmpty()) {
                    Text("No completed screen tasks yet.", color = colors.onSurfaceVariant, fontSize = 11.sp)
                } else taskHistory.forEach { item ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(item.optString("task").ifBlank { "Screen task" }, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text("${item.optString("status")} • ${item.optString("step")}", color = colors.onSurfaceVariant, fontSize = 10.sp)
                    }
                }
                if (taskHistory.isNotEmpty()) OutlinedButton(onClick = {
                    com.kayai.assistant.device.KayaScreenAgentPolicy.clearHistory(context)
                    taskHistoryTick++
                }, modifier = Modifier.fillMaxWidth()) { Text("Clear task history") }
            }
        }
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    KayaIconBadge(Icons.Outlined.Layers, listOf(Color(0xFF8F7BFF), Color(0xFFC36BFF)), size = 38.dp, iconSize = 18.dp)
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Auto overlay in background", color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "App minimize karte hi floating Kaya orb ON ho jayega aur background mein sunega.",
                            color = colors.onSurfaceVariant, fontSize = 11.sp, lineHeight = 15.sp
                        )
                    }
                    Switch(
                        checked = autoOverlay,
                        onCheckedChange = { enabled ->
                            autoOverlay = enabled
                            overlayPrefs.edit().putBoolean(MayaOverlayService.KEY_AUTO_ON_BACKGROUND, enabled).apply()
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = colors.primary)
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    KayaStatusDot(if (hasOverlayPermission) "Overlay allowed" else "Overlay needed", if (hasOverlayPermission) colors.tertiary else colors.error)
                    KayaStatusDot(if (hasMicPermission) "Mic allowed" else "Mic needed", if (hasMicPermission) colors.tertiary else colors.error)
                }
                if (!hasOverlayPermission) {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        android.net.Uri.parse("package:" + context.packageName)
                                    )
                                )
                            }
                        },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) { Text("Allow overlay permission") }
                }
            }
        }
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KayaIconBadge(Icons.Outlined.Mic, listOf(Color(0xFF4CE3B2), Color(0xFF2FA8C9)), size = 38.dp, iconSize = 18.dp)
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Hey Kaya wake word", color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Bolo \"Hey Kaya\" ya \"Wake up\" — screen band hone par bhi",
                            color = colors.onSurfaceVariant, fontSize = 11.sp, lineHeight = 15.sp
                        )
                    }
                    KayaTag(if (wakeEnabled) "ON" else "OFF", if (wakeEnabled) colors.tertiary else colors.onSurfaceVariant)
                }
                Text(
                    "Ye Kaya ke apne on-device VAD + active trained CTC model se chalta hai (koi Android system recognizer nahi). Active verified model ke bina service clear error ke saath ruk jaati hai. Battery optimisation band rakhein, warna phone ise rok deta hai.",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KayaGradientButton(
                        text = if (wakeEnabled) "Listening ON" else "Start",
                        enabled = !wakeEnabled,
                        onClick = {
                            val permissions = mutableListOf(android.Manifest.permission.RECORD_AUDIO)
                            if (Build.VERSION.SDK_INT >= 33) permissions.add(android.Manifest.permission.POST_NOTIFICATIONS)
                            val missing = permissions.filter {
                                ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                            }
                            if (missing.isEmpty()) {
                                runCatching {
                                    ContextCompat.startForegroundService(
                                        context,
                                        Intent(context, com.kayai.assistant.voice.WakeWordService::class.java)
                                            .setAction(com.kayai.assistant.voice.WakeWordService.ACTION_START)
                                    )
                                    wakeEnabled = true
                                    context.getSharedPreferences("kayai_voice_state", android.content.Context.MODE_PRIVATE)
                                        .edit().putBoolean("enabled", true).apply()
                                    wakeStatus = "Wake-word service started."
                                }.onFailure {
                                    wakeEnabled = false
                                    context.getSharedPreferences("kayai_voice_state", android.content.Context.MODE_PRIVATE)
                                        .edit().putBoolean("enabled", false).apply()
                                    wakeStatus = it.message ?: "Could not start voice service."
                                }
                            } else wakePermissionLauncher.launch(missing.toTypedArray())
                        }
                    )
                    OutlinedButton(
                        onClick = {
                            context.startService(
                                Intent(context, com.kayai.assistant.voice.WakeWordService::class.java)
                                    .setAction(com.kayai.assistant.voice.WakeWordService.ACTION_STOP)
                            )
                            wakeEnabled = false
                            context.getSharedPreferences("kayai_voice_state", android.content.Context.MODE_PRIVATE)
                                .edit().putBoolean("enabled", false).apply()
                            wakeStatus = "Wake-word listening stopped."
                        },
                        enabled = wakeEnabled,
                        shape = RoundedCornerShape(999.dp)
                    ) { Text("Stop") }
                }
                wakeStatus?.let { Text(it, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
            }
        }

        // ---- Device Health entry ----
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    KayaIconBadge(Icons.Outlined.Tune, listOf(Color(0xFF4CE3B2), Color(0xFF2FA8C9)), size = 36.dp, iconSize = 17.dp)
                    Column(Modifier.weight(1f)) {
                        Text("Device Health & Apps", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("CPU, RAM, battery, storage, network, installed apps aur diagnostics", fontSize = 11.sp, color = colors.onSurfaceVariant)
                    }
                }
                Button(onClick = {
                    context.startActivity(android.content.Intent(context, com.kayai.assistant.device.KayaDeviceDashboardActivity::class.java))
                }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) { Text("Device Dashboard Kholo") }
            }
        }

        // ---- Kaya Body System (brain connected senses dashboard) ----
        KayaSectionHeader("Kaya Body System", "Brain se saare hisse connected — kaan, zubaan, yaad, aankh, internet")
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                val status = bodyStatus
                if (status == null) {
                    Text("Body status load ho raha hai…", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                } else {
                    val rows = listOf(
                        "Sunaai (kaan)" to status.hearing,
                        "Awaaz (zubaan)" to status.voice,
                        "Yaad (dimaag)" to status.memory,
                        "Hunar (skills)" to status.skills,
                        "Aankhein (screen)" to status.vision,
                        "Internet" to status.web,
                        "Floating orb" to status.orb,
                    )
                    rows.forEach { (label, value) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(label, Modifier.weight(0.32f), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.primary)
                            Text(value, Modifier.weight(0.68f), style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
                        }
                    }
                }
            }
        }

        // ---- Voice Guardian ----
        KayaSectionHeader("Voice Guardian", "Sirf aapki awaaz pehchaanne wala on-device lock")
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                VoiceGuardianSettings()
            }
        }

        // ---- Privacy & About ----
        KayaSectionHeader("Privacy & About", "KayaAI kaise kaam karta hai")
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KayaIconBadge(Icons.Outlined.Lock, listOf(Color(0xFF7F8CFF), Color(0xFF4C6BFF)), size = 36.dp, iconSize = 17.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Privacy", color = colors.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("Aapka data aapke phone par", color = colors.onSurfaceVariant, fontSize = 11.sp)
                    }
                }
                Text(
                    "Chat history and manually added memory notes are stored locally. API keys use Android Keystore encryption. Wake-word listening is opt-in, uses a visible microphone foreground-service notification, and can be stopped at any time. Live speech uses Kaya's own on-device VAD and trained CTC model by default. After a wake phrase, recognized commands are handled locally when supported or sent to your selected AI provider for a reply. Web search (DuckDuckGo) is used only when you ask for latest/research info, and its sources are shown in chat.",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    lineHeight = 17.sp
                )
                HorizontalDivider(color = colors.outlineVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KayaIconBadge(Icons.Outlined.Info, listOf(Color(0xFF5FD7FF), Color(0xFF8C7BFF)), size = 36.dp, iconSize = 17.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("About KayaAI", color = colors.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("Version 1.0 • Himalayan glass edition", color = colors.onSurfaceVariant, fontSize = 11.sp)
                    }
                    KayaLotus(Modifier.size(28.dp))
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** Reference-style Appearance Mode screen: three interactive theme previews + blur/motion toggles. */
@Composable
private fun AppearanceModeScreen(
    themeMode: String,
    pendingBlur: Boolean,
    pendingMotion: Boolean,
    onApply: (mode: String, blur: Boolean, motion: Boolean) -> Unit,
    onBack: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var selectedMode by remember { mutableStateOf(normalizeThemeMode(themeMode)) }
    var blur by remember { mutableStateOf(pendingBlur) }
    var motion by remember { mutableStateOf(pendingMotion) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(4.dp))
        KayaTopBar(title = "Appearance Mode", subtitle = "Apna favourite look choose karo", onBack = onBack)
        Text(
            "Light din, Dark sunset, AMOLED moonlit raat — teeno mein Himalayan background dikhega, bas roshni badlegi.",
            color = colors.onSurfaceVariant,
            fontSize = 12.sp,
            lineHeight = 17.sp
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                Triple("light", "Light", "Bright clean look"),
                Triple("dark", "Dark", "Sunset twilight look"),
                Triple("amoled", "AMOLED", "Moonlit raat, OLED friendly")
            ).forEach { (mode, label, desc) ->
                val selected = selectedMode == mode
                val shape = RoundedCornerShape(22.dp)
                Column(
                    Modifier
                        .weight(1f)
                        .clip(shape)
                        .background(
                            if (selected) colors.primary.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.06f)
                        )
                        .border(
                            if (selected) 2.dp else 1.dp,
                            if (selected) colors.primary.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.22f),
                            shape
                        )
                        .clickable { selectedMode = mode }
                        .padding(7.dp)
                ) {
                    ThemePreview(mode = mode, modifier = Modifier.fillMaxWidth().height(116.dp))
                    Spacer(Modifier.height(7.dp))
                    Text(
                        label,
                        color = if (selected) colors.primary else colors.onSurface,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    Text(desc, color = colors.onSurfaceVariant, fontSize = 9.sp, lineHeight = 12.sp, maxLines = 2)
                    Spacer(Modifier.height(4.dp))
                    KayaTag(if (selected) "Selected" else "Tap", if (selected) colors.primary else colors.onSurfaceVariant)
                }
            }
        }
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(8.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    KayaIconBadge(Icons.Outlined.Layers, listOf(Color(0xFF5FD7FF), Color(0xFF7C6BFF)), size = 36.dp, iconSize = 17.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Glass Glow Boost", color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text("Glass cards zyada bright aur translucent dikhenge", color = colors.onSurfaceVariant, fontSize = 11.sp)
                    }
                    Switch(
                        checked = blur,
                        onCheckedChange = { blur = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = colors.primary)
                    )
                }
                HorizontalDivider(color = colors.outlineVariant, modifier = Modifier.padding(horizontal = 10.dp))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    KayaIconBadge(Icons.Outlined.AutoAwesome, listOf(Color(0xFF4CE3B2), Color(0xFF5FD7FF)), size = 36.dp, iconSize = 17.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Smooth Animations", color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text("Orb, halo aur waveform ki halki animations", color = colors.onSurfaceVariant, fontSize = 11.sp)
                    }
                    Switch(
                        checked = motion,
                        onCheckedChange = { motion = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = colors.primary)
                    )
                }
            }
        }
        KayaGradientButton(
            text = "Apply Theme",
            icon = Icons.Outlined.AutoAwesome,
            modifier = Modifier.fillMaxWidth(),
            onClick = { onApply(selectedMode, blur, motion) }
        )
        Text(
            "Theme turant apply ho jayega aur agle launch par bhi yaad rahega.",
            color = colors.onSurfaceVariant,
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(16.dp))
    }
}

/** Miniature app preview card used inside the Appearance Mode selector. */
@Composable
private fun ThemePreview(mode: String, modifier: Modifier = Modifier) {
    val isLight = mode == "light"
    val isTransparent = false
    val isAmoled = mode == "amoled"
    val shape = RoundedCornerShape(16.dp)
    val skyTop = when {
        isLight -> Color(0xFFEAF5FF)
        isAmoled -> Color.Black
        else -> Color(0xFF07132E)
    }
    val skyBottom = when {
        isLight -> Color(0xFFBFDDFF)
        isAmoled -> Color(0xFF050505)
        else -> Color(0xFF152C5C)
    }
    val peakColor = when {
        isLight -> Color.White
        isAmoled -> Color(0xFF222222)
        else -> Color(0xFF9DB6E6)
    }
    val hillColor = when {
        isLight -> Color(0xFF9CC8F5)
        isAmoled -> Color(0xFF080808)
        else -> Color(0xFF0F2B4F)
    }
    val lakeColor = when {
        isLight -> Color(0xFF8FD0FF)
        isAmoled -> Color.Black
        else -> Color(0xFF0A1E42)
    }
    val orbColors = if (isLight) listOf(Color(0xFF4FB6FF), Color(0xFF8B6BFF)) else listOf(Color(0xFF7CEBFF), Color(0xFFB45CFF))
    val cardAlpha = if (isLight) 0.62f else if (isAmoled) 0.88f else 0.20f

    Box(modifier.clip(shape).background(Brush.verticalGradient(listOf(skyTop, skyBottom)))) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            // Sun / moon
            drawCircle(
                color = if (isLight) Color(0xFFFFF2C9) else Color(0xFFDFF2FF).copy(alpha = 0.75f),
                radius = w * 0.075f,
                center = Offset(w * 0.24f, h * 0.24f)
            )
            // Far ridge
            val far = Path().apply {
                moveTo(0f, h * 0.62f)
                lineTo(w * 0.22f, h * 0.38f)
                lineTo(w * 0.40f, h * 0.56f)
                lineTo(w * 0.62f, h * 0.30f)
                lineTo(w * 0.86f, h * 0.54f)
                lineTo(w, h * 0.42f)
                lineTo(w, h * 0.7f)
                lineTo(0f, h * 0.7f)
                close()
            }
            drawPath(far, color = peakColor.copy(alpha = if (isTransparent) 0.92f else 0.85f))
            // Green hills
            val hills = Path().apply {
                moveTo(0f, h * 0.72f)
                quadraticTo(w * 0.30f, h * 0.58f, w * 0.62f, h * 0.68f)
                quadraticTo(w * 0.84f, h * 0.74f, w, h * 0.62f)
                lineTo(w, h * 0.86f)
                lineTo(0f, h * 0.86f)
                close()
            }
            drawPath(hills, color = hillColor)
            // Lake
            drawRect(
                brush = Brush.verticalGradient(listOf(lakeColor, lakeColor.copy(alpha = 0.85f))),
                topLeft = Offset(0f, h * 0.80f),
                size = Size(w, h * 0.20f)
            )
            // Water shimmer lines
            for (i in 0 until 3) {
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.28f),
                    topLeft = Offset(w * (0.14f + i * 0.16f), h * (0.86f + i * 0.035f)),
                    size = Size(w * 0.30f, 1.6f)
                )
            }
        }
        // Mock glass UI card on the right
        Column(
            Modifier
                .align(Alignment.TopEnd)
                .padding(7.dp)
                .width(52.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White.copy(alpha = cardAlpha))
                .border(1.dp, Color.White.copy(alpha = 0.42f), RoundedCornerShape(8.dp))
                .padding(5.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Box(Modifier.fillMaxWidth(0.8f).height(4.dp).clip(RoundedCornerShape(999.dp)).background(Color.White.copy(alpha = 0.85f)))
            Box(Modifier.fillMaxWidth(0.55f).height(4.dp).clip(RoundedCornerShape(999.dp)).background(Color.White.copy(alpha = 0.55f)))
            Box(Modifier.fillMaxWidth(0.7f).height(4.dp).clip(RoundedCornerShape(999.dp)).background(Color.White.copy(alpha = 0.40f)))
        }
        // Mini glowing orb
        Box(
            Modifier
                .align(Alignment.Center)
                .padding(top = 8.dp)
                .size(30.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(orbColors))
                .border(1.dp, Color.White.copy(alpha = 0.55f), CircleShape)
        ) {
            Box(
                Modifier.align(Alignment.Center).size(9.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.85f))
            )
        }
        // Mini glass dock
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 6.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color.White.copy(alpha = cardAlpha + 0.12f))
                .border(1.dp, Color.White.copy(alpha = 0.40f), RoundedCornerShape(999.dp))
                .padding(horizontal = 7.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            repeat(4) { i ->
                Box(
                    Modifier.size(if (i == 0) 6.dp else 4.dp).clip(CircleShape)
                        .background(Color.White.copy(alpha = if (i == 0) 0.95f else 0.55f))
                )
            }
        }
    }
}
