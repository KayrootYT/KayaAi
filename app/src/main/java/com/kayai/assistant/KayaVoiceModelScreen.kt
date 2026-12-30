package com.kayai.assistant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.voice.KayaWhisperModelManager
import com.kayai.assistant.voice.KayaWhisperModelSpec
import com.kayai.assistant.voice.VoiceModelState

/** Settings screen for downloading and managing the offline Whisper Tiny Int8 model. */
@Composable
internal fun KayaVoiceModelScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val manager = remember { KayaWhisperModelManager.get(context) }
    val state by manager.state.collectAsState()
    val transcribing by manager.transcribing.collectAsState()
    val colors = MaterialTheme.colorScheme
    var message by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(4.dp))
        KayaTopBar(
            title = "Voice Model",
            subtitle = "Offline speech-to-text — sirf ek baar download",
            onBack = onBack
        )

        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp, strong = true) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KayaIconBadge(
                        icon = Icons.Outlined.Memory,
                        colors = listOf(colors.primary, colors.secondary),
                        size = 40.dp,
                        iconSize = 19.dp
                    )
                    Spacer(Modifier.size(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            KayaWhisperModelSpec.MODEL_NAME,
                            color = colors.onSurface,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Text(
                            "sherpa-onnx Whisper Tiny Int8 • Hindi (hi), Hinglish, English",
                            color = colors.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                    }
                    KayaTag(stateLabel(state), stateColor(state))
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Model size: ${KayaWhisperModelSpec.formatMb(KayaWhisperModelSpec.totalBytes)}",
                        color = colors.onSurface,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Location: app-private storage (APK mein bundled nahi hai). " +
                            "Download ke baad internet ke bina bhi kaam karega.",
                        color = colors.onSurfaceVariant,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }

                when (val current = state) {
                    is VoiceModelState.NotDownloaded -> {
                        Text(
                            "Model download karke Apply karo, phir live voice commands on-device suni jayengi.",
                            color = colors.onSurfaceVariant,
                            fontSize = 12.sp
                        )
                        KayaGradientButton(
                            text = "Download (${KayaWhisperModelSpec.formatMb(KayaWhisperModelSpec.totalBytes)})",
                            onClick = { message = null; manager.download() },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    is VoiceModelState.Downloading -> {
                        val percent = (current.progress.coerceIn(0f, 1f) * 100f).toInt()
                        Text(
                            "Downloading… $percent%  (${KayaWhisperModelSpec.formatMb(current.downloadedBytes)} / " +
                                "${KayaWhisperModelSpec.formatMb(current.totalBytes)})",
                            color = colors.onSurface,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        LinearProgressIndicator(
                            progress = { current.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            "Download foreground notification ke saath background mein chalta rahega; screen ghumane ya app minimize karne se rukega nahi. Cancel dabane ya notification se app kholkar Cancel karne par download ruk jayega.",
                            color = colors.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                        OutlinedButton(
                            onClick = { manager.cancelDownload() },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp)
                        ) { Text("Cancel") }
                    }

                    is VoiceModelState.Downloaded -> {
                        Text(
                            "Download complete aur file size verify ho gaya. Apply dabao to model load hokar active hoga.",
                            color = colors.onSurfaceVariant,
                            fontSize = 12.sp
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            KayaGradientButton(
                                text = "Apply",
                                onClick = { message = null; manager.applyModel() },
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(
                                onClick = {
                                    val ok = manager.deleteModel()
                                    message = if (ok) null else "Transcription chal rahi hai — Delete abhi nahi ho sakta."
                                },
                                enabled = !transcribing,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(16.dp)
                            ) { Text("Delete", color = colors.error) }
                        }
                    }

                    is VoiceModelState.Loading -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                            Text(
                                "Model load ho raha hai — background thread par, app rukega nahi.",
                                color = colors.onSurfaceVariant,
                                fontSize = 12.sp
                            )
                        }
                    }

                    is VoiceModelState.Active -> {
                        Text(
                            "Active — offline voice recognition isi model se chal Rahi hai (language: hi).",
                            color = colors.tertiary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (transcribing) {
                            Text(
                                "Abhi transcription chal rahi hai — khatam hone tak Delete disabled hai.",
                                color = colors.onSurfaceVariant,
                                fontSize = 11.sp
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                val ok = manager.deleteModel()
                                message = if (ok) null else "Transcription chal rahi hai — Delete abhi nahi ho sakta."
                            },
                            enabled = !transcribing,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp)
                        ) { Text("Delete", color = if (transcribing) colors.onSurfaceVariant else colors.error) }
                    }

                    is VoiceModelState.Error -> {
                        Text(
                            current.message,
                            color = colors.error,
                            fontSize = 12.sp
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            KayaGradientButton(
                                text = "Retry",
                                onClick = { message = null; manager.retry() },
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(
                                onClick = {
                                    val ok = manager.deleteModel()
                                    message = if (ok) null else "Transcription chal rahi hai — Delete abhi nahi ho sakta."
                                },
                                enabled = !transcribing,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(16.dp)
                            ) { Text("Delete", color = colors.error) }
                        }
                    }
                }

                message?.let {
                    Text(it, color = colors.error, fontSize = 12.sp)
                }
            }
        }

        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Kaise kaam karta hai", color = colors.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(
                    "• 16 kHz mono audio VAD se record hoti hai aur isi model se text banti hai.\n" +
                        "• Recognized text pehle jaise command flow mein hi jaata hai.\n" +
                        "• Applied model next app start par automatically load hota hai; agar pichhli load crash hui thi to auto-load nahi hoga.\n" +
                        "• Delete pehle recognizer release karta hai, phir downloaded files hata deta hai.",
                    color = colors.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

private fun stateLabel(state: VoiceModelState): String = when (state) {
    is VoiceModelState.NotDownloaded -> "Not downloaded"
    is VoiceModelState.Downloading -> "Downloading"
    is VoiceModelState.Downloaded -> "Downloaded"
    is VoiceModelState.Loading -> "Loading"
    is VoiceModelState.Active -> "Active"
    is VoiceModelState.Error -> "Error"
}

@Composable
private fun stateColor(state: VoiceModelState): androidx.compose.ui.graphics.Color {
    val colors = MaterialTheme.colorScheme
    return when (state) {
        is VoiceModelState.Active -> colors.tertiary
        is VoiceModelState.Error -> colors.error
        is VoiceModelState.Downloaded -> colors.primary
        is VoiceModelState.Downloading, is VoiceModelState.Loading -> colors.primary
        is VoiceModelState.NotDownloaded -> colors.onSurfaceVariant
    }
}
