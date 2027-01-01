package com.kayai.assistant.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.kayai.assistant.*

@Composable
internal fun SettingsAssistantSection(resumeTick: Int) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var wakeEnabled by remember {
        mutableStateOf(context.getSharedPreferences("kayai_voice_state", android.content.Context.MODE_PRIVATE).getBoolean("enabled", false))
    }
    var wakeStatus by remember { mutableStateOf<String?>(null) }
    var wakeSensitivity by remember {
        mutableStateOf(com.kayai.assistant.voice.KayAiWakeWordGate.savedSensitivity(context))
    }
    var wakeTestResult by remember { mutableStateOf<String?>(null) }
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

        KayaAssistantRoleCard(resumeTick)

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
                    KayaIosSwitch(
                        checked = autoOverlay,
                        onCheckedChange = { enabled ->
                            autoOverlay = enabled
                            overlayPrefs.edit().putBoolean(MayaOverlayService.KEY_AUTO_ON_BACKGROUND, enabled).apply()
                        },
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
                            "Bolo \"Hey Kaya\" ya \"Wake up\" — screen on ya background mein (device/OEM par depend karta hai)",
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
                Text("Wake sensitivity", color = colors.onSurface, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                KayaIosSegmentedControl(
                    items = com.kayai.assistant.voice.KayAiWakeWordGate.Sensitivity.entries
                        .map { it to it.label },
                    selected = wakeSensitivity,
                    onSelect = { chosen ->
                        wakeSensitivity = chosen
                        com.kayai.assistant.voice.KayAiWakeWordGate.saveSensitivity(context, chosen)
                        wakeTestResult = "Sensitivity ${chosen.label} save ho gaya; service chal raha ho to agle utterances se lagu hoga."
                    }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    com.kayai.assistant.GlassPill(
                        label = "Test \"Hey Kaya\"",
                        accent = colors.primary,
                        active = false,
                        onClick = {
                            val gate = com.kayai.assistant.voice.KayAiWakeWordGate(
                                cooldownMs = wakeSensitivity.cooldownMs,
                                sensitivity = wakeSensitivity,
                            )
                            wakeTestResult = if (gate.shouldActivate("Hey Kaya", android.os.SystemClock.elapsedRealtime())) {
                                "Phrase match: \"Hey Kaya\" is sensitivity (${wakeSensitivity.label}) par activate karegi."
                            } else "Phrase match nahi hua — Strict mode me clear \"Hey Kaya\" bolo."
                        }
                    )
                    wakeTestResult?.let {
                        Text(it, color = colors.onSurfaceVariant, fontSize = 10.5.sp, modifier = Modifier.weight(1f))
                    }
                }
            }
        }

    SettingsAboutSection(bodyStatus)
}
