package com.kayai.assistant

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.voice.KayaModelStore
import com.kayai.assistant.voice.KayaOwnTtsEngine
import com.kayai.assistant.voice.KayaSttBackend
import com.kayai.assistant.voice.KayaWhisperModelManager
import com.kayai.assistant.voice.VoiceModelState

@Composable
private fun OfflineHeroCard(
    title: String,
    subtitle: String,
    badge: String,
    badgeColor: Color,
    icon: ImageVector,
    gradient: List<Color>,
) {
    val colors = MaterialTheme.colorScheme
    GlassCard(Modifier.fillMaxWidth(), corner = 26.dp, strong = true) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Brush.linearGradient(gradient.map { it.copy(alpha = 0.16f) }))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Brush.linearGradient(gradient)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                }
                Spacer(Modifier.size(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(subtitle, color = colors.onSurfaceVariant, fontSize = 12.sp)
                }
                KayaTag(text = badge, color = badgeColor)
            }
        }
    }
}

@Composable
private fun OfflineEngineCard(
    title: String,
    note: String,
    selected: Boolean,
    accent: Color,
    badge: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    val bg = if (selected) accent.copy(alpha = 0.16f) else colors.onSurface.copy(alpha = 0.04f)
    val border = if (selected) accent.copy(alpha = 0.65f) else colors.onSurface.copy(alpha = 0.12f)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(10.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(if (selected) accent else colors.onSurface.copy(alpha = 0.25f))
        )
        Spacer(Modifier.size(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                    fontSize = 14.sp,
                    color = if (enabled) colors.onSurface else colors.onSurfaceVariant
                )
                if (badge != null) {
                    Spacer(Modifier.size(8.dp))
                    KayaTag(text = badge, color = accent)
                }
            }
            Text(note, color = colors.onSurfaceVariant, fontSize = 11.sp)
        }
        if (selected) {
            Text("Selected", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
internal fun OfflineVoiceModelsTab() {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val voicePrefs = remember { context.getSharedPreferences(KayaOwnTtsEngine.VOICE_PREFS, Context.MODE_PRIVATE) }
    var selectedStt by remember {
        mutableStateOf(
            when (KayaSttBackend.read(context)) {
                KayaSttBackend.OWN -> "kaya_offline"
                KayaSttBackend.WHISPER -> "whisper"
                else -> "none"
            }
        )
    }
    var selectedTts by remember {
        mutableStateOf(
            KayaOwnTtsEngine.resolveBackend(voicePrefs).let { backend ->
                if (backend == KayaOwnTtsEngine.VALUE_OWN) backend else KayaOwnTtsEngine.VALUE_DEVICE
            }
        )
    }
    var ttsEnabled by remember {
        mutableStateOf(KayaOwnTtsEngine.isBackendEnabled(voicePrefs, selectedTts))
    }
    val ownSttUsable = remember {
        runCatching { KayaModelStore(context).hasUsableActiveModel() }.getOrDefault(false)
    }
    val whisperManager = remember { KayaWhisperModelManager.get(context) }
    val whisperState by whisperManager.state.collectAsState()
    var status by remember { mutableStateOf<String?>(null) }

    fun selectTtsBackend(backend: String) {
        selectedTts = backend
        ttsEnabled = KayaOwnTtsEngine.isBackendEnabled(voicePrefs, backend)
        voicePrefs.edit().putString(KayaOwnTtsEngine.KEY_BACKEND, backend).apply()
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OfflineHeroCard(
            title = "Offline Voice Engine",
            subtitle = "Device par STT + TTS • internet ya API key ki zaroorat nahi",
            badge = "OFFLINE",
            badgeColor = Color(0xFF2EC4B6),
            icon = Icons.Outlined.Memory,
            gradient = listOf(Color(0xFF2EC4B6), Color(0xFF3DDC97), Color(0xFF4FD8FF)),
        )

        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("1 • Sunna (STT)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(
                    "On-device recognition. Online cloud STT ke liye 'Online Voice' tab use karo.",
                    color = colors.onSurfaceVariant,
                    fontSize = 11.sp
                )
                OfflineEngineCard(
                    title = "Whisper Offline (Voice Model)",
                    note = when (whisperState) {
                        is VoiceModelState.Active -> "Downloaded + active • on-device Hindi/Hinglish recognition"
                        is VoiceModelState.Downloaded -> "Downloaded • Settings > Voice Model mein Apply karo"
                        is VoiceModelState.Downloading -> "Download chal raha hai…"
                        is VoiceModelState.Loading -> "Model load ho raha hai…"
                        else -> "Download karna baaki hai — Settings > Voice Model se Whisper Tiny download karo"
                    },
                    selected = selectedStt == "whisper",
                    accent = Color(0xFF4FD8FF),
                    badge = if (whisperState is VoiceModelState.Active) "READY" else "SETUP",
                    onClick = {
                        selectedStt = "whisper"
                        KayaSttBackend.write(context, KayaSttBackend.WHISPER)
                        status = when (whisperState) {
                            is VoiceModelState.Active -> "Whisper Offline selected — on-device recognition ready."
                            is VoiceModelState.Downloading -> "Whisper Offline selected. Download complete hone par Settings > Voice Model mein Apply karo."
                            is VoiceModelState.Downloaded -> "Whisper Offline selected. Ab Settings > Voice Model mein Apply dabao."
                            is VoiceModelState.Loading -> "Whisper Offline selected. Model load ho raha hai, thoda wait karo."
                            else -> "Whisper Offline selected. Pehle Settings > Voice Model se Whisper Tiny download karke Apply karo."
                        }
                    }
                )
                OfflineEngineCard(
                    title = "Kaya Offline STT (Trained Model)",
                    note = if (ownSttUsable) "Trained model active • device par recognition" else "Abhi trained + activated model nahi hai — under training",
                    selected = selectedStt == "kaya_offline",
                    accent = Color(0xFF2EC4B6),
                    badge = if (ownSttUsable) "READY" else "TRAINING",
                    enabled = ownSttUsable,
                    onClick = {
                        if (!ownSttUsable) {
                            status = "Kaya Offline model trained + active nahi hai. Pehle Training Center mein train karke My Models mein Activate karo."
                        } else {
                            selectedStt = "kaya_offline"
                            KayaSttBackend.write(context, KayaSttBackend.OWN)
                            status = "Kaya Offline STT selected — trained model active hai."
                        }
                    }
                )

                Text("2 • Bolna (TTS)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(
                    "Device par hi bolne wale engines. Online cloud/Sarvam TTS 'Online Voice' tab mein hain.",
                    color = colors.onSurfaceVariant,
                    fontSize = 11.sp
                )
                OfflineEngineCard(
                    title = "Phone Voice (Installed • Reliable Fallback)",
                    note = "Android installed speech engine • har device par ready",
                    selected = selectedTts == KayaOwnTtsEngine.VALUE_DEVICE,
                    accent = Color(0xFF3DDC97),
                    badge = "TTS",
                    onClick = {
                        selectTtsBackend(KayaOwnTtsEngine.VALUE_DEVICE)
                        status = "Phone Voice selected — internet/API key ki zaroorat nahi."
                    }
                )
                OfflineEngineCard(
                    title = "Kaya Own (Experimental • Training Voice)",
                    note = "On-device formant/neural-prosody voice • training mode alag hai",
                    selected = selectedTts == KayaOwnTtsEngine.VALUE_OWN,
                    accent = Color(0xFF9B8CFF),
                    badge = "TTS",
                    onClick = {
                        selectTtsBackend(KayaOwnTtsEngine.VALUE_OWN)
                        status = "Kaya Own experimental engine selected."
                    }
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Selected offline voice engine active?", fontWeight = FontWeight.SemiBold)
                        Text(
                            if (ttsEnabled) "ON — Kaya isi offline engine se bolega." else "OFF — koi engine nahi bolega; pehle ON karo.",
                            color = colors.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = ttsEnabled,
                        onCheckedChange = {
                            ttsEnabled = it
                            KayaOwnTtsEngine.setBackendEnabled(voicePrefs, it)
                            status = if (it) "Selected offline voice engine ON." else "Voice output OFF."
                        }
                    )
                }
                status?.let { Text(it, color = colors.primary, style = MaterialTheme.typography.bodySmall) }
            }
        }

        GlassCard(Modifier.fillMaxWidth(), corner = 22.dp) {
            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Mic, contentDescription = null, tint = Color(0xFF2EC4B6), modifier = Modifier.size(20.dp))
                Spacer(Modifier.size(10.dp))
                Text(
                    "Offline models optional hain: bina model download kiye bhi Phone Voice se jawab sun sakte ho. Cloud engines alag 'Online Voice' tab mein activate/deactivate hote hain.",
                    color = colors.onSurfaceVariant,
                    fontSize = 12.sp
                )
            }
        }
    }
}
