package com.kayai.assistant.voicestudio


import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.kayai.assistant.voice.KayAiLiveAudioVad
import com.kayai.assistant.voice.KayaLiveRecognitionRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.kayai.assistant.*

@Composable
internal fun LiveVoiceTab(
    hasTrainedModel: Boolean,
    onOpenModels: () -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var vadState by remember { mutableStateOf(KayAiLiveAudioVad.State.IDLE) }
    var sttBackend by remember { mutableStateOf(com.kayai.assistant.voice.KayaSttBackend.read(context)) }
    var transcript by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf(false) }

    val vad = remember {
        KayAiLiveAudioVad(
            context = context,
            onUtterance = { wav ->
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        try {
                            KayaLiveRecognitionRouter.transcribeWithKayaModel(context, wav)
                        } finally {
                            runCatching { wav.delete() }
                        }
                    }
                    res.onSuccess { text ->
                        transcript = text.ifBlank { "(Koi clear speech detect nahi hui)" }
                        status = "Kaya Own Model ne decode kiya."
                    }.onFailure { err ->
                        transcript = ""
                        status = err.message
                    }
                }
            },
            onState = { st -> vadState = st },
            onError = { err -> status = err; running = false }
        )
    }
    DisposableEffect(vad) { onDispose { vad.close() } }

    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            runCatching { vad.start(); running = true; status = "VAD listening active…" }
                .onFailure { status = it.message }
        } else status = "Microphone permission chahiye."
    }

    GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Live Voice Engine", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "Engine: aap yahan jo STT backend chunte ho wahi live VAD test mein use hota hai — Gemini Transcribe Live (cloud streaming), Whisper Tiny (on-device), trained Kaya Offline model, ya Kaya API server. Android SpeechRecognizer use nahi hota; koi chhupa hua fallback nahi hai.",
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            Text("Sunne wala model (STT) chuno:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            val offlineLabel = if (hasTrainedModel) "Kaya Offline (Ready)" else "Kaya Offline (Not trained)"
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GlassPill(
                    label = offlineLabel,
                    accent = colors.primary,
                    active = sttBackend == com.kayai.assistant.voice.KayaSttBackend.OWN,
                    onClick = {
                        if (!hasTrainedModel) {
                            status = "Kaya Offline model trained + active nahi hai. Pehle Training Center mein train karke My Models mein Activate karo."
                        } else {
                            sttBackend = com.kayai.assistant.voice.KayaSttBackend.OWN
                            com.kayai.assistant.voice.KayaSttBackend.write(context, com.kayai.assistant.voice.KayaSttBackend.OWN)
                            status = "Kaya Offline (trained model) select ho gaya."
                        }
                    }
                )
                GlassPill(
                    label = "Whisper Offline (Voice Model)",
                    accent = colors.tertiary,
                    active = sttBackend == com.kayai.assistant.voice.KayaSttBackend.WHISPER,
                    onClick = {
                        sttBackend = com.kayai.assistant.voice.KayaSttBackend.WHISPER
                        com.kayai.assistant.voice.KayaSttBackend.write(context, com.kayai.assistant.voice.KayaSttBackend.WHISPER)
                        val manager = com.kayai.assistant.voice.KayaWhisperModelManager.get(context)
                        status = when (manager.state.value) {
                            is com.kayai.assistant.voice.VoiceModelState.Active -> "Whisper Offline ready hai — on-device recognition."
                            is com.kayai.assistant.voice.VoiceModelState.Downloaded -> "Whisper Offline downloaded hai — Settings > Voice Model mein Apply dabao."
                            else -> "Whisper Offline selected — pehle Settings > Voice Model se download + Apply karo."
                        }
                    }
                )
                GlassPill(
                    label = "Gemini Transcribe Live (Cloud)",
                    accent = colors.primary,
                    active = sttBackend == com.kayai.assistant.voice.KayaSttBackend.CLOUD,
                    onClick = {
                        sttBackend = com.kayai.assistant.voice.KayaSttBackend.CLOUD
                        com.kayai.assistant.voice.KayaSttBackend.write(context, com.kayai.assistant.voice.KayaSttBackend.CLOUD)
                        status = "Gemini Transcribe Live select ho gaya — internet + Gemini key lagegi."
                    }
                )
                GlassPill(
                    label = "Kaya API (Server)",
                    accent = colors.secondary,
                    active = sttBackend == com.kayai.assistant.voice.KayaSttBackend.KAYA_API,
                    onClick = {
                        sttBackend = com.kayai.assistant.voice.KayaSttBackend.KAYA_API
                        com.kayai.assistant.voice.KayaSttBackend.write(context, com.kayai.assistant.voice.KayaSttBackend.KAYA_API)
                        status = "Kaya API STT select hua — Online AI Models mein server URL/token aur ASR readiness check karo."
                    }
                )
            }
            if (sttBackend == com.kayai.assistant.voice.KayaSttBackend.CLOUD) {
                Text(
                    "Cloud sunna Gemini Transcribe Live se hoga — 16 kHz audio, internet + Gemini key (Google charge karega). Fail hone par batch Gemini STT fallback try hota hai.",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (!hasTrainedModel) {
                Text(
                    "Abhi koi trained + quality-gated Kaya model active nahi hai. Pehle Training Center mein model train karo aur My Models mein activate karo.",
                    color = colors.error,
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(onClick = onOpenModels, shape = RoundedCornerShape(16.dp)) { Text("Open My Models") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = {
                        if (running) {
                            vad.stop(); running = false; status = "Stopped."
                        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                            runCatching { vad.start(); running = true; status = "VAD listening active…" }
                                .onFailure { status = it.message }
                        } else micPerm.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Outlined.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(if (running) "Stop VAD" else "Start Live VAD")
                }
                GlassPill(label = "VAD: ${vadState.name}", accent = colors.primary, active = running)
            }
            if (transcript.isNotBlank()) {
                GlassCard(Modifier.fillMaxWidth(), corner = 18.dp, strong = true) {
                    Text(transcript, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
            status?.let { Text(it, color = colors.primary, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
