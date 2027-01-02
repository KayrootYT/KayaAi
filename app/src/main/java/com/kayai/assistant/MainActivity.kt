package com.kayai.assistant

import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.runtime.collectAsState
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
import com.kayai.assistant.ui.KayaBottomDock
import com.kayai.assistant.ui.ChatScreen
import com.kayai.assistant.ui.MemoryScreen
import com.kayai.assistant.ui.SettingsScreen

private const val THEME_PREFS = "kayai_appearance"
private const val THEME_KEY = "mode"
private const val BLUR_KEY = "blur"
private const val MOTION_KEY = "motion"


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

internal enum class Destination(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Outlined.Home),
    VOICE("Voice", Icons.Outlined.Mic),
    CHAT("Chat", Icons.AutoMirrored.Outlined.Chat),
    MEMORY("Memory", Icons.Outlined.Memory),
    SETTINGS("Settings", Icons.Outlined.Settings)
}

internal data class ChatMessage(val id: Long, val text: String, val fromUser: Boolean)

@Composable
private fun KayAiApp() {
    val context = LocalContext.current
    val secrets = remember { SecureSecretStore(context) }
    com.kayai.assistant.data.KayaChatHistoryState.init(context)
    val chatHistoryEnabled by com.kayai.assistant.data.KayaChatHistoryState.enabled.collectAsState()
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
    var weatherOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        com.kayai.assistant.weather.WeatherRepository.scheduleBackgroundRefresh(context)
        com.kayai.assistant.ai.KayaScreenTaskState.events.collect { event ->
            if (event is com.kayai.assistant.ai.KayaScreenTaskState.TaskEvent.Completed ||
                event is com.kayai.assistant.ai.KayaScreenTaskState.TaskEvent.Cancelled
            ) {
                runCatching { com.kayai.assistant.device.KayaScreenCapture.stop() }
            }
        }
    }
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
        // If a background screen mission is still running, keep the overlay (and its
        // active voice/screen session) alive so opening the app does not kill the task.
        val taskRunning = runCatching {
            com.kayai.assistant.ai.KayaScreenTaskState.restore(context)
            com.kayai.assistant.ai.KayaScreenTaskState.snapshot().status == "Running"
        }.getOrDefault(false)
        if (MayaOverlayService.isRunning && !taskRunning) {
            runCatching { context.stopService(Intent(context, MayaOverlayService::class.java)) }
            MayaOverlayService.isRunning = false
        }
    }

    KayaTheme(mode = themeMode, blurEnabled = blurEnabled, motionEnabled = motionEnabled) {
        val rootPage = when {
            !onboardingCompleted -> "onboarding"
            weatherOpen -> "weather"
            apexAvatarOpen -> "apex"
            else -> "main"
        }
        BackHandler(enabled = weatherOpen) { weatherOpen = false }
        AnimatedContent(
            targetState = rootPage,
            transitionSpec = {
                if (targetState == "weather") {
                    (slideInHorizontally(animationSpec = com.kayai.assistant.ui.IosNavSpec) { it / 4 } + fadeIn(tween(240))) togetherWith
                        (fadeOut(tween(180)))
                } else if (initialState == "weather") {
                    (fadeIn(tween(220))) togetherWith
                        (slideOutHorizontally(animationSpec = tween(220)) { it / 4 } + fadeOut(tween(180)))
                } else if (targetState == "apex") {
                    (slideInVertically(animationSpec = com.kayai.assistant.ui.IosNavSpec) { it / 5 } + fadeIn(tween(260))) togetherWith
                        (fadeOut(tween(180)))
                } else if (initialState == "apex") {
                    (fadeIn(tween(220))) togetherWith
                        (slideOutVertically(animationSpec = tween(240)) { it / 5 } + fadeOut(tween(180)))
                } else {
                    fadeIn(tween(260)) togetherWith fadeOut(tween(200))
                }
            },
            label = "rootPage"
        ) { page ->
        if (page == "onboarding") {
            Box(Modifier.fillMaxSize()) {
                KayaScenicBackdrop(Modifier.fillMaxSize()) {
                    KayAiFirstRunTutorial { onboardingCompleted = true }
                }
            }
        } else if (page == "weather") {
            Box(
                Modifier.fillMaxSize()
                    .background(androidx.compose.material3.MaterialTheme.colorScheme.background)
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                com.kayai.assistant.ui.WeatherScreen(onBack = { weatherOpen = false })
            }
        } else if (page == "apex") {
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
                        AnimatedContent(
                            targetState = destination,
                            transitionSpec = {
                                val forward = targetState.ordinal >= initialState.ordinal
                                if (forward) {
                                    (slideInHorizontally(animationSpec = com.kayai.assistant.ui.IosNavSpec) { it / 7 } + fadeIn(tween(220))) togetherWith
                                        (slideOutHorizontally(animationSpec = tween(200)) { -it / 12 } + fadeOut(tween(150)))
                                } else {
                                    (slideInHorizontally(animationSpec = com.kayai.assistant.ui.IosNavSpec) { -it / 7 } + fadeIn(tween(220))) togetherWith
                                        (slideOutHorizontally(animationSpec = tween(200)) { it / 12 } + fadeOut(tween(150)))
                                }
                            },
                            label = "kayaDestination"
                        ) { dest ->
                        when (dest) {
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
                                onOpenApexAvatar = { liveVoiceOpen = false; apexAvatarOpen = true },
                                onOpenWeather = { weatherOpen = true }
                            )
                            Destination.VOICE -> Crossfade(
                                targetState = liveVoiceOpen,
                                animationSpec = tween(260),
                                label = "voiceMode"
                            ) { isLive ->
                                if (isLive) {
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
                                },
                                chatHistoryEnabled = chatHistoryEnabled,
                                onChatHistoryChanged = { enabled ->
                                    com.kayai.assistant.data.KayaChatHistoryState.set(context, enabled)
                                    if (!enabled) {
                                        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                                            com.kayai.assistant.data.ChatStore(context).clearAllThreads()
                                        }
                                    }
                                }
                            )
                        }
                        }
                    }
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
