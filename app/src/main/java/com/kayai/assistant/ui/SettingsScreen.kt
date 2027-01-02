package com.kayai.assistant.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kayai.assistant.security.SecureSecretStore
import com.kayai.assistant.*

@Composable
internal fun SettingsScreen(
    secrets: SecureSecretStore,
    themeMode: String,
    onThemeChanged: (String) -> Unit,
    blurEnabled: Boolean = true,
    onBlurChanged: (Boolean) -> Unit = {},
    motionEnabled: Boolean = true,
    onMotionChanged: (Boolean) -> Unit = {},
    onOpenVoiceStudio: (String) -> Unit = {},
    onOpenMemory: () -> Unit = {},
    onReplaySetup: () -> Unit = {},
    chatHistoryEnabled: Boolean = true,
    onChatHistoryChanged: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var appearanceOpen by rememberSaveable { mutableStateOf(false) }
    var voiceModelOpen by rememberSaveable { mutableStateOf(false) }
    var privacyOpen by remember { mutableStateOf(false) }
    var diagnosticsOpen by remember { mutableStateOf(false) }
    var resumeTick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { resumeTick++ }
    val voiceStudioPrefs = remember { context.getSharedPreferences("kayai_voice_studio", android.content.Context.MODE_PRIVATE) }
    var voiceLanguage by remember(resumeTick) { mutableStateOf(voiceStudioPrefs.getString("language", "hinglish") ?: "hinglish") }
    var savedKey by remember {
        mutableStateOf(runCatching {
            val pid = context.getSharedPreferences("kayai_ai_settings", android.content.Context.MODE_PRIVATE)
                .getString("provider_id", "gemini") ?: "gemini"
            val sn = if (pid == "gemini") "gemini.api_key" else "provider.$pid.api_key"
            secrets.contains(sn)
        }.getOrDefault(false))
    }


    BackHandler(enabled = voiceModelOpen || appearanceOpen || diagnosticsOpen) {
        voiceModelOpen = false
        appearanceOpen = false
        diagnosticsOpen = false
    }
    val settingsPage = when {
        voiceModelOpen -> "voiceModel"
        appearanceOpen -> "appearance"
        diagnosticsOpen -> "diagnostics"
        else -> "main"
    }
    AnimatedContent(
        targetState = settingsPage,
        transitionSpec = {
            val pushing = targetState != "main"
            if (pushing) {
                (slideInHorizontally(animationSpec = IosNavSpec) { it / 4 } + fadeIn(tween(240))) togetherWith
                    (slideOutHorizontally(animationSpec = tween(220)) { -it / 8 } + fadeOut(tween(160)))
            } else {
                (slideInHorizontally(animationSpec = IosNavSpec) { -it / 8 } + fadeIn(tween(240))) togetherWith
                    (slideOutHorizontally(animationSpec = tween(220)) { it / 4 } + fadeOut(tween(160)))
            }
        },
        label = "settingsPage"
    ) { target ->
    when (target) {
        "voiceModel" -> KayaVoiceModelScreen(onBack = { voiceModelOpen = false })
        "diagnostics" -> DiagnosticsScreen(onBack = { diagnosticsOpen = false })
        "appearance" -> AppearanceModeScreen(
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
        else -> {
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

        SettingsPreferencesSection(
            themeMode = themeMode,
            voiceLanguage = voiceLanguage,
            savedKey = savedKey,
            onAppearanceClick = { appearanceOpen = true },
            onVoiceModelClick = { voiceModelOpen = true },
            onOpenVoiceStudio = onOpenVoiceStudio,
            onOpenMemory = onOpenMemory,
            onReplaySetup = onReplaySetup,
            onPrivacyClick = { privacyOpen = true },
            chatHistoryEnabled = chatHistoryEnabled,
            onChatHistoryChanged = onChatHistoryChanged,
            onOpenDiagnostics = { diagnosticsOpen = true }
        )
        SettingsAiSection(secrets = secrets, onSavedChanged = { savedKey = it })
        AlarmSettingsSection()
        SettingsDeviceSection(resumeTick)
        SettingsAssistantSection(resumeTick)
        Spacer(Modifier.height(16.dp))
    }
        }
    }
    }
}
