package com.kayai.assistant.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kayai.assistant.*

@Composable
internal fun SettingsPreferencesSection(
    themeMode: String,
    voiceLanguage: String,
    savedKey: Boolean,
    onAppearanceClick: () -> Unit,
    onVoiceModelClick: () -> Unit,
    onOpenVoiceStudio: (String) -> Unit,
    onOpenMemory: () -> Unit,
    onReplaySetup: () -> Unit,
    onPrivacyClick: () -> Unit,
    chatHistoryEnabled: Boolean = true,
    onChatHistoryChanged: (Boolean) -> Unit = {},
    onOpenDiagnostics: () -> Unit = {}
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
        // ---- Preferences ----
        KayaSectionHeader("Preferences", "Look, voice aur bhasha")
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                KayaIosToggleRow(
                    icon = Icons.Outlined.History,
                    iconColors = listOf(Color(0xFF5FD7FF), Color(0xFF8C7BFF)),
                    title = "Chat History",
                    subtitle = if (chatHistoryEnabled) "Baatein save hoti hain aur history mein dikhti hain" else "OFF — naye chats save nahi honge",
                    checked = chatHistoryEnabled,
                    onCheckedChange = onChatHistoryChanged
                )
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
                    onClick = onAppearanceClick
                )
                KayaSettingRow(
                    icon = Icons.Outlined.Mic,
                    iconColors = listOf(Color(0xFF5FD7FF), Color(0xFF7C6BFF)),
                    title = "Voice Model",
                    subtitle = "Offline Whisper Tiny download karo (Hindi/Hinglish)",
                    onClick = onVoiceModelClick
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
                    trailingText = if (savedKey) "Key saved" else "No key",
                    onClick = onPrivacyClick
                )
                KayaSettingRow(
                    icon = Icons.Outlined.Settings,
                    iconColors = listOf(Color(0xFF4CE3B2), Color(0xFF35C8FF)),
                    title = "Diagnostics & Action History",
                    subtitle = "Live capabilities, task state aur redacted audit timeline",
                    onClick = onOpenDiagnostics
                )
            }
        }
}
