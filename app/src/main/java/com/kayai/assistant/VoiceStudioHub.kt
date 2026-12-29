package com.kayai.assistant

import androidx.compose.ui.graphics.Brush

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.tts.TextToSpeech
import java.util.Locale
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.ModelTraining
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.kayai.assistant.voice.KayAiLiveAudioVad
import com.kayai.assistant.voice.KayaCtcTrainer
import com.kayai.assistant.voice.KayaDatasetPolicy
import com.kayai.assistant.voice.KayaLiveRecognitionRouter
import com.kayai.assistant.voice.KayaModelStore
import com.kayai.assistant.ai.KayaCloudTts
import com.kayai.assistant.ai.KayaSarvamTts
import com.kayai.assistant.security.SecureSecretStore
import com.kayai.assistant.voice.KayaLinkImporter
import com.kayai.assistant.voice.KayaNeuralVoiceStore
import com.kayai.assistant.voice.KayaOwnTtsEngine
import com.kayai.assistant.voice.KayaVoicePlaybackProfile
import com.kayai.assistant.voice.KayaVoiceTrainingExporter
import com.kayai.assistant.voice.LocalVoiceLearningStore
import com.kayai.assistant.voice.SttSampleRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

private enum class StudioTab(val key: String, val title: String, val icon: ImageVector) {
    DASHBOARD("overview", "Overview", Icons.Outlined.Dashboard),
    LIVE("live", "Live Voice", Icons.Outlined.GraphicEq),
    TRAINING_DATA("language", "Language Training", Icons.Outlined.Mic),
    DATASET("dataset", "My Dataset", Icons.Outlined.Folder),
    TRAIN("train", "Training Center", Icons.Outlined.ModelTraining),
    ONLINE_MODELS("online-models", "Online AI Models", Icons.Outlined.Cloud),
    MODELS("models", "Kaya Models", Icons.Outlined.Memory),
    PERSONALITY("personality", "Voice Personality", Icons.Outlined.RecordVoiceOver),
    STORAGE("storage", "Settings & Storage", Icons.Outlined.Storage)
}

private val studioLanguages = listOf(
    "hindi" to "Hindi (हिंदी)",
    "desi_hindi" to "देसी हिंदी",
    "khadi_boli" to "खड़ी बोली",
    "hinglish" to "Hinglish",
    "english" to "English"
)

private val voiceModes = listOf(
    "CHULBULI" to "Chulbuli",
    "SWEET" to "Sweet",
    "CALM" to "Calm",
    "ENERGETIC" to "Energetic",
    "PROFESSIONAL" to "Professional",
    "CUSTOM" to "Custom"
)

@Composable
internal fun VoiceStudioHub(initialTab: String = "overview") {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme

    val store = remember { LocalVoiceLearningStore(context) }
    val modelStore = remember { KayaModelStore(context) }
    val scope = rememberCoroutineScope()

    var activeTab by remember(initialTab) {
        mutableStateOf(StudioTab.entries.firstOrNull { it.key == initialTab } ?: StudioTab.DASHBOARD)
    }
    var samples by remember { mutableStateOf<List<LocalVoiceLearningStore.Sample>>(emptyList()) }
    var models by remember { mutableStateOf<List<KayaModelStore.ModelInfo>>(emptyList()) }

    fun refreshAll() {
        scope.launch {
            val (s, m) = withContext(Dispatchers.IO) { store.listSamples() to modelStore.listModels() }
            samples = s
            models = m
        }
    }

    LaunchedEffect(Unit) { refreshAll() }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Frosted-glass Studio header + 9-section chip selector
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp, strong = true) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        KayaIconBadge(
                            icon = Icons.Outlined.GraphicEq,
                            colors = listOf(Color(0xFF4FD8FF), Color(0xFF7C6BFF), Color(0xFFC36BFF)),
                            size = 38.dp,
                            iconSize = 18.dp
                        )
                        Spacer(Modifier.size(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Kaya Voice Studio", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                "Hindi • Hinglish • English",
                                color = colors.onSurfaceVariant,
                                fontSize = 11.sp
                            )
                        }
                    }
                    val trainedActive = models.any { it.isActive && it.isTrained }
                    KayaTag(
                        text = if (trainedActive) "Model Ready" else "Untrained",
                        color = if (trainedActive) colors.tertiary else colors.primary
                    )
                }

                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    StudioTab.entries.forEach { tab ->
                        KayaChip(
                            label = tab.title,
                            selected = activeTab == tab,
                            icon = tab.icon,
                            onClick = { activeTab = tab }
                        )
                    }
                }
            }
        }

        when (activeTab) {
            StudioTab.DASHBOARD -> VoiceDashboardTab(
                samples = samples,
                models = models,
                onNavigate = { activeTab = it }
            )
            StudioTab.LIVE -> LiveVoiceTab(
                hasTrainedModel = models.any { it.isActive && it.isTrained },
                onOpenModels = { activeTab = StudioTab.MODELS }
            )
            StudioTab.TRAINING_DATA -> LanguageTrainingTab(
                store = store,
                onSamplesUpdated = { refreshAll() }
            )
            StudioTab.DATASET -> DatasetManagerTab(
                store = store,
                samples = samples,
                onSamplesUpdated = { refreshAll() }
            )
            StudioTab.TRAIN -> TrainingCenterTab(
                store = store,
                modelStore = modelStore,
                labeledCount = samples.count { it.transcript.isNotBlank() },
                speakerCount = samples.map { it.speakerId.trim() }.filter { it.isNotEmpty() }.distinct().size,
                onTrained = { refreshAll() },
                onOpenModels = { activeTab = StudioTab.MODELS }
            )
            StudioTab.MODELS -> MyModelsTab(
                modelStore = modelStore,
                models = models,
                labeledCount = samples.count { it.transcript.isNotBlank() },
                onModelsUpdated = { refreshAll() },
                onOpenTraining = { activeTab = StudioTab.TRAIN },
                onOpenDataset = { activeTab = StudioTab.DATASET }
            )
            StudioTab.ONLINE_MODELS -> OnlineAiModelsTab()
            StudioTab.PERSONALITY -> VoicePersonalityTab(store = store, labeledCount = samples.count { it.transcript.isNotBlank() })
            StudioTab.STORAGE -> VoiceStorageSettingsTab(
                store = store,
                modelStore = modelStore,
                samples = samples,
                models = models,
                onCleared = { refreshAll() }
            )
        }
    }
}

@Composable
private fun VoiceDashboardTab(
    samples: List<LocalVoiceLearningStore.Sample>,
    models: List<KayaModelStore.ModelInfo>,
    onNavigate: (StudioTab) -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val labeled = samples.count { it.transcript.isNotBlank() }
    val trainedModels = models.count { it.isTrained }
    val activeModel = models.firstOrNull { it.isActive }
    val totalSizeMb = samples.sumOf { it.sizeBytes } / (1024.0 * 1024.0)
    val totalSamples = samples.size.coerceAtLeast(1)
    val readyFraction = ((labeled.toFloat() / totalSamples) * 0.6f + (if (trainedModels > 0) 0.4f else 0f)).coerceIn(0f, 1f)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // ---- Engine Status hero card ----
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp, strong = true) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Engine Status", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        "Engine: Kaya Offline (VAD + STT + TTS)",
                        color = colors.onSurfaceVariant,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                    KayaStatusDot(
                        text = if (trainedModels > 0) "Offline Ready" else "Offline Model Not Trained",
                        color = if (trainedModels > 0) colors.tertiary else colors.primary
                    )
                }
                // Engine waveform visual
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(
                            androidx.compose.ui.graphics.Brush.linearGradient(
                                listOf(Color(0xFF1D6BFF).copy(alpha = 0.36f), Color(0xFF7C4DFF).copy(alpha = 0.30f))
                            )
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        KayaVoiceOrb(size = 62.dp, iconSize = 20.dp, active = true)
                        Spacer(Modifier.size(12.dp))
                        Column(Modifier.weight(1f)) {
                            KayaWaveform(
                                modifier = Modifier.fillMaxWidth().height(30.dp),
                                barCount = 20
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                if (trainedModels > 0) "Kaya ka apna model active hai — Live Voice mein test karo."
                                else "Offline model training optional hai. Abhi Google Cloud STT chala sakte ho.",
                                color = colors.onSurface,
                                fontSize = 11.sp,
                                lineHeight = 15.sp
                            )
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KayaTag("Hindi", colors.primary)
                    KayaTag("Hinglish", colors.secondary)
                    KayaTag("English", colors.tertiary)
                }
                if (trainedModels == 0) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            com.kayai.assistant.voice.KayaSttBackend.write(context, com.kayai.assistant.voice.KayaSttBackend.CLOUD)
                            onNavigate(StudioTab.ONLINE_MODELS)
                        }, Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) { Text("Use Cloud Now") }
                        OutlinedButton(onClick = { onNavigate(StudioTab.TRAIN) }, Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) { Text("Train Offline") }
                    }
                }
            }
        }

        // ---- Quick Actions ----
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Quick Actions", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickStudioAction(
                        "Add Audio / Video", Icons.Outlined.AudioFile,
                        listOf(Color(0xFF4FD8FF), Color(0xFF4C8DFF)),
                        Modifier.weight(1f)
                    ) { onNavigate(StudioTab.TRAINING_DATA) }
                    QuickStudioAction(
                        "Record Sample", Icons.Outlined.Mic,
                        listOf(Color(0xFF4CE3B2), Color(0xFF2FA8C9)),
                        Modifier.weight(1f)
                    ) { onNavigate(StudioTab.TRAINING_DATA) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickStudioAction(
                        "Manage Dataset", Icons.Outlined.Layers,
                        listOf(Color(0xFF8F7BFF), Color(0xFFC36BFF)),
                        Modifier.weight(1f)
                    ) { onNavigate(StudioTab.DATASET) }
                    QuickStudioAction(
                        "Start Training", Icons.Outlined.ModelTraining,
                        listOf(Color(0xFFFFB35C), Color(0xFFF0709B)),
                        Modifier.weight(1f)
                    ) { onNavigate(StudioTab.TRAIN) }
                }
            }
        }

        // ---- Your Progress ----
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Your Progress", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            "$labeled labeled • $trainedModels trained • ${"%.1f".format(Locale.US, totalSizeMb)} MB",
                            color = colors.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                    }
                    Text(
                        "${(readyFraction * 100).toInt()}%",
                        color = colors.primary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp
                    )
                }
                LinearProgressIndicator(
                    progress = { readyFraction },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(999.dp)),
                    color = colors.primary,
                    trackColor = colors.onSurface.copy(alpha = 0.10f)
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricBox("Labeled", "$labeled / ${samples.size}", colors.primary, Modifier.weight(1f))
                    MetricBox("Trained", "$trainedModels", colors.secondary, Modifier.weight(1f))
                    MetricBox("Active", activeModel?.id?.take(8) ?: "None", colors.tertiary, Modifier.weight(1f))
                }
                Text(
                    "Kaya bina kisi third-party pretrained model ke tumhare local recordings & audio/video corpus se apna CTC acoustic model train karta hai.",
                    color = colors.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }
    }
}

@Composable
private fun QuickStudioAction(
    label: String,
    icon: ImageVector,
    colors: List<Color>,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier
            .clip(shape)
            .background(Color.White.copy(alpha = 0.06f))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        KayaIconBadge(icon = icon, colors = colors, size = 36.dp, iconSize = 17.dp)
        Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
    }
}

@Composable
private fun LiveVoiceTab(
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

@Composable
private fun LanguageTrainingTab(
    store: LocalVoiceLearningStore,
    onSamplesUpdated: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val recorder = remember { SttSampleRecorder(context) }

    var transcript by remember { mutableStateOf("") }
    var speakerId by remember { mutableStateOf("speaker_01") }
    var lang by remember { mutableStateOf("hinglish") }
    var langMenu by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    var recordingStartedAt by remember { mutableStateOf(0L) }
    var recordingElapsedSec by remember { mutableIntStateOf(0) }
    LaunchedEffect(recording) {
        if (recording) {
            recordingStartedAt = System.currentTimeMillis()
            while (recording) {
                recordingElapsedSec = ((System.currentTimeMillis() - recordingStartedAt) / 1000).toInt()
                kotlinx.coroutines.delay(500)
            }
        } else {
            recordingElapsedSec = 0
        }
    }
    var working by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val linkImporter = remember { KayaLinkImporter(context) }
    var linkUrl by remember { mutableStateOf("") }
    var linkBusy by remember { mutableStateOf(false) }
    var linkChecking by remember { mutableStateOf(false) }
    var linkFraction by remember { mutableFloatStateOf(0f) }
    var linkInfoText by remember { mutableStateOf<String?>(null) }
    val linkCancel = remember { AtomicBoolean(false) }

    DisposableEffect(recorder) { onDispose { recorder.cancel() } }

    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            runCatching { recorder.start(); recording = true; status = "Recording chalu hai… bolo!" }
                .onFailure { status = it.message }
        } else status = "Microphone permission chahiye."
    }

    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            working = true
            status = "Audio/Video extract & import ho raha hai…"
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                        store.importSample(uri, transcript, speakerId, lang)
                    }
                }
                working = false
                res.onSuccess {
                    transcript = ""
                    onSamplesUpdated()
                    status = "Sample save ho gaya (Video se audio decode automatically training mein hoga)."
                }.onFailure { status = it.message ?: "Import fail hua." }
            }
        }
    }

    GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("My Language Training", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Audio/video pehle upload kar sakte ho; transcript baad mein Dataset Manager se add ya edit karna. Training ke liye labeled transcript zaroori rahega.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = transcript,
                onValueChange = { transcript = it.take(4_000) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Exact spoken words (Transcript)") },
                supportingText = { Text("Hindi, देसी हिंदी, खड़ी बोली, Hinglish ya English — jaisa bola waisa likho.") },
                minLines = 2,
                maxLines = 5
            )
            OutlinedTextField(
                value = speakerId,
                onValueChange = { speakerId = it.trim().take(80) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Speaker ID") },
                singleLine = true
            )
            Box {
                val label = studioLanguages.firstOrNull { it.first == lang }?.second ?: "Hinglish"
                OutlinedButton(onClick = { langMenu = true }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                    Text("Language: $label")
                }
                DropdownMenu(expanded = langMenu, onDismissRequest = { langMenu = false }) {
                    studioLanguages.forEach { (id, name) ->
                        DropdownMenuItem(text = { Text(name) }, onClick = { lang = id; langMenu = false })
                    }
                }
            }
            Button(
                onClick = { mediaPicker.launch(arrayOf("audio/*", "video/*")) },
                enabled = !working && !recording && !linkBusy && !linkChecking && speakerId.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Outlined.AudioFile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text("Upload Audio / Video")
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                            runCatching { recorder.start(); recording = true; status = "Mic recording… sentence bolo!" }
                                .onFailure { status = it.message }
                        } else micPerm.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    enabled = !recording && !working && !linkBusy && !linkChecking && speakerId.isNotBlank(),
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("Record Mic") }
                Button(
                    onClick = {
                        working = true
                        recording = false
                        status = "Recording save & import ho rahi hai…"
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                runCatching {
                                    val wav = recorder.stop()
                                    store.importRecordedWav(wav, transcript, speakerId, lang)
                                }
                            }
                            working = false
                            res.onSuccess {
                                transcript = ""
                                onSamplesUpdated()
                                status = "16 kHz WAV sample save ho gaya!"
                            }.onFailure { status = it.message ?: "Save fail hua." }
                        }
                    },
                    enabled = recording && !working,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("Stop & Save") }
            }
            if (recording) {
                Text(
                    "Recording… ${recordingElapsedSec / 60}:${"%02d".format(recordingElapsedSec % 60)} — bolte raho, khatam karke Stop & Save dabao. Training lambi recording ko chunks mein auto-split karegi.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                Text(
                    "Tip: Ek baar mein 1-3 minute tak bol sakte ho, bas transcript mein wohi sab likho jo bola. Training lambi recording ko chhote chunks mein auto-split kar degi.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            // ---- Link import: analyse video/audio from a URL and create a training sample ----
            Text("Link se Import (YouTube / Facebook / Direct MP3-MP4)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "Link paste karo. Direct mp3/mp4 link sabse reliable hai. YouTube/Facebook public video par auto-try hoga; na mile to saaf error milega, phir video download karke Upload karo. Upar transcript likha ho to wahi use hoga, khaali ho to active model se auto-transcribe ki koshish hogi.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedTextField(
                value = linkUrl,
                onValueChange = { linkUrl = it.take(2_000) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Video / Audio link") },
                singleLine = true,
                enabled = !linkBusy
            )
            linkInfoText?.let {
                Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
            }
            if (linkBusy) {
                LinearProgressIndicator(progress = { linkFraction.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(
                    onClick = { linkCancel.set(true) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("Cancel Link Import") }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            linkChecking = true
                            scope.launch {
                                linkInfoText = "Link check ho raha hai…"
                                val res = withContext(Dispatchers.IO) { runCatching { linkImporter.inspect(linkUrl) } }
                                linkChecking = false
                                res.onSuccess { info ->
                                    linkInfoText = "Type: ${info.kind.name}" +
                                        (info.title?.let { " \u2022 $it" } ?: "") +
                                        "\n${info.note}" +
                                        if (info.resolvedMediaUrl != null) "\nMedia mila \u2014 Download + Import dabao." else ""
                                }.onFailure { err -> linkInfoText = err.message }
                            }
                        },
                        enabled = linkUrl.isNotBlank() && !working && !recording && !linkChecking && !linkBusy,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp)
                    ) { Text(if (linkChecking) "Checking…" else "Link Check") }
                    Button(
                        onClick = {
                            linkBusy = true
                            linkCancel.set(false)
                            linkFraction = 0f
                            linkInfoText = "Download shuru…"
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    runCatching {
                                        linkImporter.importFromLink(
                                            rawUrl = linkUrl,
                                            transcript = transcript.takeIf { it.isNotBlank() },
                                            speakerId = speakerId,
                                            language = lang,
                                            store = store,
                                            cancelled = linkCancel,
                                        ) { st, fr ->
                                            scope.launch(Dispatchers.Main.immediate) {
                                                linkInfoText = st
                                                linkFraction = fr
                                            }
                                        }
                                    }
                                }
                                linkBusy = false
                                res.onSuccess { imported ->
                                    onSamplesUpdated()
                                    transcript = ""
                                    linkUrl = ""
                                    status = "Link sample save ho gaya!${imported.title?.let { " ($it)" } ?: ""}" +
                                        if (imported.autoTranscribed) " Auto-transcribe hua hai — Dataset Manager mein transcript check karke Edit se sahi karo." else ""
                                    linkInfoText = null
                                }.onFailure { err -> status = err.message ?: "Link import fail hua." }
                            }
                        },
                        enabled = linkUrl.isNotBlank() && speakerId.isNotBlank() && !working && !recording && !linkChecking && !linkBusy,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp)
                    ) { Text("Download + Import") }
                }
            }
            status?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun DatasetManagerTab(
    store: LocalVoiceLearningStore,
    samples: List<LocalVoiceLearningStore.Sample>,
    onSamplesUpdated: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<LocalVoiceLearningStore.Sample?>(null) }
    var pendingDelete by remember { mutableStateOf<LocalVoiceLearningStore.Sample?>(null) }
    var showAllSamples by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }

    GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Dataset Manager (${samples.size} samples)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            val visibleSamples = if (showAllSamples) samples else samples.take(15)
            visibleSamples.forEach { item ->
                GlassCard(Modifier.fillMaxWidth(), corner = 18.dp, strong = true) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${item.language.uppercase()} • ${item.speakerId.ifBlank { "default" }} • ${formatSize(item.sizeBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                item.transcript.ifBlank { "(Transcript khali hai — Edit dabao)" },
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2
                            )
                        }
                        TextButton(onClick = { editing = item }, enabled = !working) { Text("Edit") }
                        TextButton(onClick = { pendingDelete = item }, enabled = !working) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
            if (samples.size > 15) {
                OutlinedButton(
                    onClick = { showAllSamples = !showAllSamples },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) { Text(if (showAllSamples) "Kam samples dikhao" else "Saare ${samples.size} samples dikhao") }
            }
            Button(
                onClick = {
                    working = true; status = "Exporting to ${KayaVoiceTrainingExporter.VISIBLE_FOLDER}…"
                    scope.launch {
                        val res = withContext(Dispatchers.IO) { runCatching { KayaVoiceTrainingExporter.export(context, store) } }
                        working = false
                        res.onSuccess { status = "Exported: ${it.joinToString(" • ")}" }
                            .onFailure { status = it.message }
                    }
                },
                enabled = samples.any { it.transcript.isNotBlank() } && !working,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text(if (working) "Exporting…" else "Export Dataset ZIP & Vocabulary")
            }
            if (samples.none { it.transcript.isNotBlank() }) {
                Text(
                    "Export ke liye kam se kam ek labeled transcript wala sample chahiye. Khaali transcript wale samples ko Edit karke exact words likho.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            OutlinedButton(
                onClick = {
                    if (!KayaVoiceTrainingExporter.openFolder(context)) {
                        Toast.makeText(context, "Folder: ${KayaVoiceTrainingExporter.VISIBLE_FOLDER}", Toast.LENGTH_LONG).show()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text("Open Download/KayaAI/VoiceTraining")
            }
            status?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
        }
    }

    editing?.let { sample ->
        TranscriptDialog(
            sample = sample,
            onDismiss = { editing = null },
            onSave = { text ->
                working = true
                scope.launch {
                    val res = withContext(Dispatchers.IO) { runCatching { store.updateSampleTranscript(sample.name, text) } }
                    working = false
                    res.onSuccess { editing = null; onSamplesUpdated(); status = "Transcript updated." }
                        .onFailure { status = it.message }
                }
            }
        )
    }

    pendingDelete?.let { sample ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Sample delete karein?") },
            text = { Text("${sample.name} aur uski recording hamesha ke liye delete ho jayegi.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    working = true
                    scope.launch {
                        val res = withContext(Dispatchers.IO) { runCatching { store.deleteSample(sample.name) } }
                        working = false
                        res.onSuccess { onSamplesUpdated(); status = "Sample deleted." }
                            .onFailure { status = it.message }
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun TrainingCenterTab(
    store: LocalVoiceLearningStore,
    modelStore: KayaModelStore,
    labeledCount: Int,
    speakerCount: Int,
    onTrained: () -> Unit,
    onOpenModels: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var epochs by remember { mutableIntStateOf(5) }
    var training by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<KayaCtcTrainer.Progress?>(null) }
    var resultText by remember { mutableStateOf<String?>(null) }
    var resultIsError by remember { mutableStateOf(false) }
    var lastResult by remember { mutableStateOf<KayaCtcTrainer.Result?>(null) }
    var incomplete by remember { mutableStateOf<KayaModelStore.ModelInfo?>(null) }
    val cancelFlag = remember { AtomicBoolean(false) }

    LaunchedEffect(Unit) {
        incomplete = withContext(Dispatchers.IO) { modelStore.latestIncompleteCheckpoint() }
    }

    fun runTraining(resume: Boolean) {
        training = true
        cancelFlag.set(false)
        resultText = null
        resultIsError = false
        lastResult = null
        progress = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    KayaCtcTrainer.train(
                        context = context,
                        learningStore = store,
                        modelStore = modelStore,
                        epochs = epochs,
                        cancelled = cancelFlag,
                        onProgress = { p -> scope.launch(Dispatchers.Main.immediate) { progress = p } },
                        resume = resume
                    )
                }
            }
            training = false
            incomplete = modelStore.latestIncompleteCheckpoint()
            res.onSuccess { r ->
                lastResult = r
                resultIsError = false
                onTrained()
                resultText = "Model saved: ${r.modelId} • ${r.stepsCompleted} CTC steps"
            }.onFailure { err ->
                resultIsError = true
                resultText = err.message ?: "Training fail hua."
            }
        }
    }

    GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Training Center (Real CTC)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "Speaker-independent train/validation/test split, 16 kHz PCM validation, duplicate rejection, gain+noise augmentation aur real CTC loss updates. Model sirf quality gate pass hone par activate ho sakta hai.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                "Epochs: $epochs • Labeled samples: $labeledCount • Speakers: $speakerCount",
                style = MaterialTheme.typography.labelMedium
            )
            Slider(
                value = epochs.toFloat(),
                onValueChange = { epochs = it.toInt().coerceIn(1, 30) },
                valueRange = 1f..30f,
                enabled = !training
            )
            if (training) {
                progress?.let { p ->
                    val fraction = if (p.totalSteps > 0) {
                        ((p.epoch - 1).coerceAtLeast(0) * p.totalSteps + p.step).toFloat() /
                            (p.totalEpochs.coerceAtLeast(1) * p.totalSteps)
                    } else 0f
                    LinearProgressIndicator(progress = { fraction.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    Text(p.status, style = MaterialTheme.typography.bodySmall)
                    if (p.loss.isFinite()) {
                        Text("Loss: ${"%.3f".format(Locale.US, p.loss)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    if (p.validationCer.isFinite() && p.testCer.isFinite()) {
                        Text(
                            "Val CER ${"%.1f".format(Locale.US, p.validationCer * 100)}% • WER ${"%.1f".format(Locale.US, p.validationWer * 100)}%  |  Test CER ${"%.1f".format(Locale.US, p.testCer * 100)}% • WER ${"%.1f".format(Locale.US, p.testWer * 100)}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                OutlinedButton(
                    onClick = { cancelFlag.set(true) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("Cancel Training") }
            } else {
                val canTrain = labeledCount >= 2 && speakerCount >= 1
                Button(
                    onClick = { runTraining(resume = false) },
                    enabled = canTrain,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(
                        if (canTrain) "Start Real CTC Training"
                        else "Need >= 2 labeled samples to train"
                    )
                }
                incomplete?.let { cp ->
                    OutlinedButton(
                        onClick = { runTraining(resume = true) },
                        enabled = canTrain,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp)
                    ) { Text("Resume Checkpoint ${cp.id} (${cp.epochsCompleted}/${cp.totalEpochs} epochs)") }
                    if (!canTrain) {
                        Text(
                            "Resume ke liye bhi kam se kam 2 labeled samples aur 1 speaker chahiye.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
            lastResult?.let { r ->
                Text(
                    "${r.stepsCompleted} steps • ${r.sampleCount} valid samples • Train ${r.trainSamples} / Val ${r.validationSamples} / Test ${r.testSamples}",
                    style = MaterialTheme.typography.labelSmall
                )
                Text(
                    "Val CER ${"%.1f".format(Locale.US, r.validationCer * 100)}% • WER ${"%.1f".format(Locale.US, r.validationWer * 100)}%  |  Test CER ${"%.1f".format(Locale.US, r.testCer * 100)}% • WER ${"%.1f".format(Locale.US, r.testWer * 100)}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                r.languageMetrics.forEach { (lang, m) ->
                    Text(
                        "${lang.uppercase()}: CER ${"%.1f".format(Locale.US, m.cer * 100)}% • WER ${"%.1f".format(Locale.US, m.wer * 100)}% • ${m.samples} samples",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    "Model file app ke andar save hai (kaya_voice_models/${r.modelId}.json) — My Models tab mein dikhega, wahan jaakar Activate karo tabhi live voice chalegi.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (r.rejectedSamples > 0) {
                    Text("Rejected invalid/duplicate/low-quality samples: ${r.rejectedSamples}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
                Text(
                    r.qualityNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (r.passesQualityGate) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error
                )
            }
            resultText?.let {
                Text(
                    it,
                    color = if (resultIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall
                )
                if (!resultIsError && lastResult != null) {
                    OutlinedButton(onClick = onOpenModels, shape = RoundedCornerShape(16.dp)) { Text("View in My Models") }
                }
            }
        }
    }
}

@Composable
private fun MyModelsTab(
    modelStore: KayaModelStore,
    models: List<KayaModelStore.ModelInfo>,
    labeledCount: Int = 0,
    onModelsUpdated: () -> Unit,
    onOpenTraining: () -> Unit = {},
    onOpenDataset: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var pendingDeleteModel by remember { mutableStateOf<KayaModelStore.ModelInfo?>(null) }
    val modelImportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        val tmp = java.io.File(context.cacheDir, "kaya-import-model.json")
                        val input = context.contentResolver.openInputStream(uri)
                            ?: error("Model file khul nahi payi.")
                        input.use { stream -> tmp.outputStream().use { stream.copyTo(it) } }
                        try {
                            modelStore.importModel(tmp)
                        } finally {
                            tmp.delete()
                        }
                    }
                }
                res.onSuccess { imported ->
                    onModelsUpdated()
                    status = "Model import ho gaya: ${imported.id} — ab Activate dabao, live voice chalega."
                }.onFailure { err -> status = err.message }
            }
        }
    }

    val onnxImportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        val onnxUri = uris.firstOrNull { it.lastPathSegment?.endsWith(".onnx") == true }
                            ?: error("ONNX file select nahi hui — .onnx aur uska .json meta dono select karo.")
                        val metaUri = uris.firstOrNull { it != onnxUri && it.lastPathSegment?.endsWith(".json") == true }
                            ?: error("Meta .json file select nahi hui — .onnx ke saath uska .json bhi select karo.")
                        val tmpOnnx = java.io.File(context.cacheDir, "kaya-import-model.onnx")
                        val tmpMeta = java.io.File(context.cacheDir, "kaya-import-meta.json")
                        context.contentResolver.openInputStream(onnxUri)?.use { input ->
                            tmpOnnx.outputStream().use { input.copyTo(it) }
                        } ?: error("ONNX file khul nahi payi.")
                        context.contentResolver.openInputStream(metaUri)?.use { input ->
                            tmpMeta.outputStream().use { input.copyTo(it) }
                        } ?: error("Meta file khul nahi payi.")
                        try {
                            modelStore.importOnnxModel(tmpOnnx, tmpMeta)
                        } finally {
                            tmpOnnx.delete(); tmpMeta.delete()
                        }
                    }
                }
                res.onSuccess { imported ->
                    onModelsUpdated()
                    status = "ONNX model import ho gaya: ${imported.id} — ab Activate dabao, live voice ONNX se sunega."
                }.onFailure { err -> status = err.message }
            }
        }
    }

    val sherpaImportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        val tmp = java.io.File(context.cacheDir, "kaya-sherpa-import.zip")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            tmp.outputStream().use { input.copyTo(it) }
                        } ?: error("Sherpa ZIP khul nahi paya.")
                        try {
                            modelStore.importSherpaZip(tmp)
                        } finally {
                            tmp.delete()
                        }
                    }
                }
                res.onSuccess { imported ->
                    onModelsUpdated()
                    status = "Sherpa model import ho gaya: ${imported.id} — ab Activate dabao, live voice sherpa-onnx se sunega."
                }.onFailure { err -> status = err.message }
            }
        }
    }

    GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("My Models (${models.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (models.isEmpty()) {
                Text(
                    if (labeledCount > 0) "Tumhare paas $labeledCount labeled samples hain — bas training karke model banao, phir yahan Activate karke live voice chalega."
                    else "Dataset bhi khaali lag raha hai (0 labeled samples). Pehle awaaz record/import karo. Dhyan do: APK uninstall karke fresh install karne par app ke andar ka data (samples + models) reset ho jata hai — aage se sirf upar update install karo, uninstall mat karo.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                Button(onClick = onOpenTraining, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                    Text("Training Center Kholo")
                }
                OutlinedButton(
                    onClick = {
                        com.kayai.assistant.voice.KayaSttBackend.write(context, com.kayai.assistant.voice.KayaSttBackend.CLOUD)
                        status = "Cloud voice (Gemini) select ho gaya — Voice screen par mic chalao, internet + Gemini key lagegi."
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("Ya Cloud Voice Chalao (Bina Training)") }
                OutlinedButton(onClick = onOpenDataset, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                    Text("Record / Import Karo (Dataset)")
                }
                OutlinedButton(
                    onClick = { modelImportPicker.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("Model File Import Karo") }
                OutlinedButton(
                    onClick = { onnxImportPicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("ONNX Model Import Karo (.onnx + .json)") }
                OutlinedButton(
                    onClick = { sherpaImportPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("Sherpa-ONNX Zip Import Karo") }
                Text(
                    "Pehle model Export kiya tha to Downloads/KayaAI/VoiceTraining mein .json file hogi — yahan import karke dobara Activate kar sakte ho.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            models.forEach { m ->
                GlassCard(Modifier.fillMaxWidth(), corner = 18.dp, strong = m.isActive) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(m.id, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                            GlassPill(
                                label = if (m.isActive) "Active" else if (m.isTrained) "Trained" else "Untrained",
                                accent = if (m.isActive) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                                active = m.isActive
                            )
                        }
                        Text(
                            "Steps: ${m.trainingSteps} • Loss: ${"%.3f".format(Locale.US, m.lastLoss)} • Size: ${formatSize(m.sizeBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (m.isTrained) {
                            Text(
                                "Val CER ${"%.1f".format(Locale.US, m.validationCer * 100)}% • WER ${"%.1f".format(Locale.US, m.validationWer * 100)}%  |  Test CER ${"%.1f".format(Locale.US, m.testCer * 100)}% • WER ${"%.1f".format(Locale.US, m.testWer * 100)}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                "Samples train/val/test: ${m.trainSamples}/${m.validationSamples}/${m.testSamples} • Speakers: ${m.trainSpeakers}/${m.validationSpeakers}/${m.testSpeakers} • Epochs: ${m.epochsCompleted}/${m.totalEpochs}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                if (m.meetsQualityGate) "Quality gate PASS — live voice ke liye ready."
                                else "Quality gate FAIL (${m.qualityRejectionReason ?: "quality low"}) — Activate tabhi hoga jab aur behtar labeled samples se dobara train karke gate pass ho.",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (m.meetsQualityGate) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            runCatching { modelStore.setActiveModel(if (m.isActive) null else m.id) }
                                        }
                                        res.onSuccess {
                                            onModelsUpdated()
                                            status = if (m.isActive) "Deactivated." else "${m.id} activated for Live Voice!"
                                        }.onFailure { status = it.message }
                                    }
                                },
                                enabled = m.isActive || m.meetsQualityGate
                            ) { Text(if (m.isActive) "Deactivate" else "Activate") }
                            TextButton(onClick = {
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) { modelStore.verifyIntegrity(m.id) }
                                    status = if (ok) "${m.id} SHA-256 verified!" else "${m.id} SHA-256 verification failed!"
                                }
                            }) { Text("Verify") }
                            TextButton(onClick = {
                                scope.launch {
                                    val res = withContext(Dispatchers.IO) { runCatching { modelStore.exportToDownloads(m.id) } }
                                    res.onSuccess { status = "Exported to ${it.joinToString(" & ")}" }
                                        .onFailure { status = it.message }
                                }
                            }) { Text("Export") }
                            TextButton(onClick = { pendingDeleteModel = m }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
            status?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
        }
    }

    pendingDeleteModel?.let { model ->
        AlertDialog(
            onDismissRequest = { pendingDeleteModel = null },
            title = { Text("Model delete karein?") },
            text = { Text("${model.id} app storage se delete ho jayega. Agar ye active model hai to live voice ke liye dobara train/import karna padega.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteModel = null
                    scope.launch {
                        val res = withContext(Dispatchers.IO) { runCatching { modelStore.deleteModel(model.id) } }
                        res.onSuccess { onModelsUpdated(); status = "${model.id} deleted." }
                            .onFailure { status = it.message }
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDeleteModel = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun VoicePersonalityTab(store: LocalVoiceLearningStore, labeledCount: Int = 0) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("kayai_voice_studio", android.content.Context.MODE_PRIVATE) }
    val ttsEngine = remember { KayaOwnTtsEngine(context) }
    val scope = rememberCoroutineScope()

    var mode by remember { mutableStateOf(prefs.getString("mode", "CHULBULI") ?: "CHULBULI") }
    var language by remember { mutableStateOf(prefs.getString("language", "hinglish") ?: "hinglish") }
    var personality by remember {
        mutableStateOf(
            prefs.getString(
                "personality",
                com.kayai.assistant.ai.KayAiVoiceProfile.DEFAULT_PERSONALITY
            ).orEmpty()
        )
    }
    var baseRate by remember { mutableFloatStateOf(prefs.getFloat(KayaOwnTtsEngine.KEY_BASE_RATE, KayaOwnTtsEngine.DEFAULT_BASE_RATE)) }
    var basePitch by remember { mutableFloatStateOf(prefs.getFloat(KayaOwnTtsEngine.KEY_BASE_PITCH, KayaOwnTtsEngine.DEFAULT_BASE_PITCH)) }
    var autoLearn by remember { mutableStateOf(store.isAutoLearningEnabled()) }
    var modeMenu by remember { mutableStateOf(false) }
    var languageMenu by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val neuralStore = remember { KayaNeuralVoiceStore(context) }
    var neuralStatus by remember { mutableStateOf<String?>(null) }
    var neuralTrained by remember { mutableStateOf(false) }
    var neuralBusy by remember { mutableStateOf(false) }
    var neuralProgress by remember { mutableStateOf("") }
    var neuralFraction by remember { mutableFloatStateOf(0f) }
    val neuralCancel = remember { AtomicBoolean(false) }
    var ttsBackend by remember { mutableStateOf(KayaOwnTtsEngine.resolveBackend(prefs)) }
    var cloudVoiceName by remember { mutableStateOf(prefs.getString(KayaOwnTtsEngine.KEY_CLOUD_VOICE, KayaOwnTtsEngine.DEFAULT_CLOUD_VOICE) ?: KayaOwnTtsEngine.DEFAULT_CLOUD_VOICE) }
    var cloudVoiceMenu by remember { mutableStateOf(false) }
    var deviceTts by remember { mutableStateOf<TextToSpeech?>(null) }
    var deviceTtsReady by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        var engineRef: TextToSpeech? = null
        val engine = TextToSpeech(context) { result ->
            val tts = engineRef
            if (result == TextToSpeech.SUCCESS && tts != null) {
                val locale = if (language == "hindi") Locale("hi", "IN") else Locale("en", "IN")
                val availability = tts.setLanguage(locale)
                deviceTtsReady = availability >= TextToSpeech.LANG_AVAILABLE
                tts.setSpeechRate(baseRate)
                tts.setPitch(basePitch)
                if (!deviceTtsReady) {
                    status = "Device voice selected language ke liye installed nahi hai; default voice use ho sakti hai."
                }
            } else {
                deviceTtsReady = false
                status = "Device voice initialize nahi hui (TTS engine available nahi)."
            }
        }
        engineRef = engine
        deviceTts = engine
        onDispose {
            runCatching { engine.stop() }
            runCatching { engine.shutdown() }
            deviceTts = null
            deviceTtsReady = false
        }
    }
    LaunchedEffect(language, baseRate, basePitch, deviceTtsReady) {
        val engine = deviceTts ?: return@LaunchedEffect
        if (deviceTtsReady) {
            engine.setSpeechRate(baseRate)
            engine.setPitch(basePitch)
            val locale = if (language == "hindi") Locale("hi", "IN") else Locale("en", "IN")
            val availability = engine.setLanguage(locale)
            if (availability < TextToSpeech.LANG_AVAILABLE) {
                status = "Selected language voice is not installed; device default voice may be used."
            }
        }
    }
    LaunchedEffect(Unit) {
        val (desc, trained) = withContext(Dispatchers.IO) {
            neuralStore.describe() to neuralStore.hasTrainedVoice()
        }
        neuralStatus = desc
        neuralTrained = trained
    }

    DisposableEffect(ttsEngine) { onDispose { ttsEngine.release() } }

    GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            KayaCharacterPicker()
            Text("Voice Personality & Own TTS", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "Kaya ke teen voice engines hain: Kaya Own (offline formant synthesizer + tumhare dataset se train hone wali neural-prosody voice), Phone Voice (Android ka installed speech engine) aur online voices (Google Cloud / Sarvam / Kaya API). Yahan speed, pitch aur personality set hoti hai; engine aur output ON/OFF Online AI Models tab mein chunte ho. Formant voice synthetic hai (human clone nahi).",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            Text("Speed: ${"%.2f".format(Locale.US, baseRate)}x (0.80x – 1.25x)", style = MaterialTheme.typography.labelMedium)
            Slider(
                value = baseRate,
                onValueChange = { baseRate = it },
                onValueChangeFinished = { prefs.edit().putFloat(KayaOwnTtsEngine.KEY_BASE_RATE, baseRate).apply() },
                valueRange = 0.80f..1.25f
            )
            Text("Pitch: ${"%.2f".format(Locale.US, basePitch)}x (0.85x – 1.20x)", style = MaterialTheme.typography.labelMedium)
            Slider(
                value = basePitch,
                onValueChange = { basePitch = it },
                onValueChangeFinished = { prefs.edit().putFloat(KayaOwnTtsEngine.KEY_BASE_PITCH, basePitch).apply() },
                valueRange = 0.85f..1.20f
            )
            Text(
                "Test Natural Voice hamesha Phone Voice (installed speech engine) sunata hai. Test Kaya TTS aapke chune hue active voice engine se sunata hai.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    ttsEngine.stop()
                    val engine = deviceTts
                    if (engine == null || !deviceTtsReady) {
                        status = "Device voice abhi load ho rahi hai ya selected language installed nahi hai."
                    } else {
                        engine.setSpeechRate(baseRate)
                        engine.setPitch(basePitch)
                        val previewText = "Namaste! Main Kaya hoon. Kaise ho? Chalo aaj kuch achchi baatein karte hain."
                        val params = KayaVoicePlaybackProfile.resolve(prefs, null, previewText)
                        val availabilityPreview = engine.setLanguage(java.util.Locale.forLanguageTag(params.languageTag))
                        if (availabilityPreview < TextToSpeech.LANG_AVAILABLE) engine.setLanguage(java.util.Locale.getDefault())
                        engine.setSpeechRate(params.rate)
                        engine.setPitch(params.pitch)
                        val result = engine.speak(
                            previewText,
                            TextToSpeech.QUEUE_FLUSH,
                            android.os.Bundle(),
                            "kaya-natural-preview"
                        )
                        status = if (result == TextToSpeech.SUCCESS) "Natural device voice preview…" else "Device voice preview start nahi hua."
                    }
                }, Modifier.weight(1f), enabled = deviceTtsReady, shape = RoundedCornerShape(16.dp)) { Text("Test Natural Voice") }
                OutlinedButton(onClick = {
                    deviceTts?.stop()
                    val backend = KayaOwnTtsEngine.resolveBackend(prefs)
                    ttsBackend = backend
                    val previewText = "Namaste! Main Kaya hoon. Ab batao, meri awaaz kaisi lag rahi hai?"
                    if (!KayaOwnTtsEngine.isBackendEnabled(prefs, backend)) {
                        status = "Voice output Off hai — Online AI Models tab mein pehle ON karo."
                    } else if (backend == KayaOwnTtsEngine.VALUE_DEVICE) {
                        val engine = deviceTts
                        if (engine == null || !deviceTtsReady) {
                            status = "Phone Voice abhi load ho rahi hai ya selected language installed nahi hai."
                        } else {
                            engine.setSpeechRate(baseRate)
                            engine.setPitch(basePitch)
                            val params = KayaVoicePlaybackProfile.resolve(prefs, null, previewText)
                            val availabilityPreview = engine.setLanguage(Locale.forLanguageTag(params.languageTag))
                            if (availabilityPreview < TextToSpeech.LANG_AVAILABLE) engine.setLanguage(Locale.getDefault())
                            engine.setSpeechRate(params.rate)
                            engine.setPitch(params.pitch)
                            val result = engine.speak(previewText, TextToSpeech.QUEUE_FLUSH, android.os.Bundle(), "kaya-selected-preview")
                            status = if (result == TextToSpeech.SUCCESS) "Phone Voice preview…" else "Phone Voice preview start nahi hua."
                        }
                    } else if (backend == KayaOwnTtsEngine.VALUE_CLOUD) {
                        status = "Cloud voice check ho raha hai…"
                        scope.launch {
                            val probeError = withContext(Dispatchers.IO) {
                                val key = runCatching { SecureSecretStore(context).get("gemini.api_key") }.getOrNull()
                                if (key.isNullOrBlank()) {
                                    "Gemini API key saved nahi hai — Settings mein Gemini key daalo, phir cloud voice chalegi."
                                } else {
                                    KayaCloudTts.probe(cloudVoiceName, key)
                                }
                            }
                            if (probeError != null) {
                                status = "Cloud voice error: $probeError"
                            } else {
                                val ok = ttsEngine.speak(
                                    previewText,
                                    applyProfileOffset = false,
                                    finished = { status = "Cloud voice preview done." },
                                    failed = { message -> status = message }
                                )
                                status = if (ok) "Cloud voice speaking…" else "AudioTrack start nahi hua."
                            }
                        }
                    } else {
                        val ok = ttsEngine.speak(
                            previewText,
                            applyProfileOffset = false,
                            finished = { status = "Voice preview done." },
                            failed = { message -> status = message }
                        )
                        status = if (ok) "Selected voice engine speaking…" else "AudioTrack start nahi hua (backend/key check karo)."
                    }
                }, Modifier.weight(1f), shape = RoundedCornerShape(16.dp)) { Text("Test Kaya TTS") }
            }
            if (!deviceTtsReady) {
                Text(
                    "Phone Voice load ho rahi hai ya is device par available nahi hai…",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            OutlinedButton(onClick = {
                deviceTts?.stop()
                ttsEngine.stop()
                baseRate = KayaOwnTtsEngine.DEFAULT_BASE_RATE
                basePitch = KayaOwnTtsEngine.DEFAULT_BASE_PITCH
                prefs.edit()
                    .putFloat(KayaOwnTtsEngine.KEY_BASE_RATE, baseRate)
                    .putFloat(KayaOwnTtsEngine.KEY_BASE_PITCH, basePitch)
                    .apply()
                status = "Speed aur pitch default par reset ho gaye."
            }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) { Text("Stop & Reset Speed/Pitch") }
            // Provider selection is centralized in Online AI Models.
            Text(
                "Provider aur routing settings Online AI Models tab mein ek jagah manage hote hain. Yahan sirf voice personality, speed, pitch aur training controls hain.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            // ---- Neural voice training (speaker profile + prosody MLP from dataset) ----
            Text("Neural Voice (Apne Dataset Se Train Karo)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "Tumhare labeled audio samples se pitch range, bolne ki speed aur intonation (sawaal/upar-neeche sur) seekh kar awaaz tumhari awaaz jaisi pitch/lehar mein bolegi. Kam se kam 3 saaf samples chahiye; zyada samples = behtar result.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            if (labeledCount < 3) {
                Text(
                    "Neural voice training ke liye kam se kam 3 labeled samples chahiye (abhi $labeledCount hain).",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            neuralStatus?.let {
                Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
            }
            if (neuralBusy) {
                LinearProgressIndicator(progress = { neuralFraction.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                if (neuralProgress.isNotBlank()) {
                    Text(neuralProgress, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedButton(
                    onClick = { neuralCancel.set(true) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("Cancel Neural Training") }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            neuralBusy = true
                            neuralCancel.set(false)
                            neuralProgress = "Shuru ho raha hai…"
                            neuralFraction = 0f
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    runCatching {
                                        neuralStore.trainFromDataset(store, neuralCancel) { st, fr ->
                                            scope.launch(Dispatchers.Main.immediate) {
                                                neuralProgress = st
                                                neuralFraction = fr
                                            }
                                        }
                                    }
                                }
                                neuralBusy = false
                                KayaNeuralVoiceStore.invalidateCache()
                                ttsEngine.stop()
                                res.onSuccess { r ->
                                    neuralTrained = true
                                    neuralStatus = withContext(Dispatchers.IO) { neuralStore.describe() }
                                    status = "Neural voice trained! ${(r.profile.medianF0Hz).toInt()} Hz pitch, ${r.samplesUsed} samples, loss ${"%.3f".format(Locale.US, r.finalLoss)}."
                                }.onFailure { err ->
                                    neuralStatus = err.message ?: "Neural training fail hui."
                                }
                            }
                        },
                        enabled = labeledCount >= 3,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp)
                    ) { Text("Train Neural Voice") }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { neuralStore.deleteTrainedVoice() }
                                KayaNeuralVoiceStore.invalidateCache()
                                neuralTrained = false
                                neuralStatus = withContext(Dispatchers.IO) { neuralStore.describe() }
                                status = "Trained neural voice hata di gayi; default profile chalegi."
                            }
                        },
                        enabled = neuralTrained,
                        shape = RoundedCornerShape(16.dp)
                    ) { Text("Remove") }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Auto-learn my style", fontWeight = FontWeight.Medium)
                    Text("${store.learnedTranscriptCount()} saved phrases", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = autoLearn, onCheckedChange = { autoLearn = it; store.setAutoLearningEnabled(it) })
            }
            Box {
                OutlinedButton(onClick = { modeMenu = true }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                    Text("Character Mode: ${voiceModes.firstOrNull { it.first == mode }?.second ?: "Chulbuli"}")
                }
                DropdownMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
                    voiceModes.forEach { (k, label) -> DropdownMenuItem(text = { Text(label) }, onClick = {
                        mode = k
                        modeMenu = false
                    }) }
                }
            }
            Box {
                val languageOptions = listOf("hinglish" to "Hinglish", "hindi" to "Hindi", "adaptive" to "Auto")
                val languageLabel = languageOptions.firstOrNull { it.first == language }?.second ?: "Hinglish"
                OutlinedButton(onClick = { languageMenu = true }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                    Text("Reply Language: $languageLabel")
                }
                DropdownMenu(expanded = languageMenu, onDismissRequest = { languageMenu = false }) {
                    languageOptions.forEach { (k, label) ->
                        DropdownMenuItem(text = { Text(label) }, onClick = {
                            language = k
                            languageMenu = false
                        })
                    }
                }
            }
            OutlinedTextField(personality, { personality = it.take(2_000) }, Modifier.fillMaxWidth(), label = { Text("Kaya Personality") }, minLines = 2, maxLines = 4)
            Button(onClick = {
                prefs.edit().putString("mode", mode).putString("language", language).putString("personality", personality.trim()).apply()
                status = "Personality saved!"
            }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) { Text("Save Personality") }
            status?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun VoiceStorageSettingsTab(
    store: LocalVoiceLearningStore,
    modelStore: KayaModelStore,
    samples: List<LocalVoiceLearningStore.Sample>,
    models: List<KayaModelStore.ModelInfo>,
    onCleared: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmClear by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val sampleBytes = remember(samples) { store.totalStorageBytes() }
    val modelBytes = remember(models) { modelStore.totalStorageBytes() }
    var hasMic by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasMic = granted
        status = if (granted) "Microphone permission mil gayi." else "Microphone permission nahi mili."
    }

    GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Settings & Storage", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Public Export Folder: ${KayaVoiceTrainingExporter.VISIBLE_FOLDER}/", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            Text("Corpus Storage: ${formatSize(sampleBytes)} (${samples.size} files)", style = MaterialTheme.typography.bodySmall)
            Text("Kaya Models Storage: ${formatSize(modelBytes)} (${models.size} models)", style = MaterialTheme.typography.bodySmall)
            Text("Microphone Permission: ${if (hasMic) "Allowed" else "Not granted"}", style = MaterialTheme.typography.bodySmall)
            if (!hasMic) {
                OutlinedButton(
                    onClick = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("Grant Microphone Permission") }
            }
            OutlinedButton(
                onClick = {
                    var removed = 0
                    context.cacheDir.listFiles()?.forEach { f ->
                        if (f.isFile && (f.name.startsWith("kayai-stt-") || f.name.startsWith("kayaai-utterance-"))) {
                            if (runCatching { f.delete() }.getOrDefault(false)) removed++
                        }
                    }
                    status = "Cleared $removed temporary audio cache files."
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp)
            ) { Text("Clear Temp Audio Cache") }
            OutlinedButton(
                onClick = { confirmClear = true },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
            ) { Text("Clear All Training Dataset") }
            status?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear all voice training samples?") },
            text = { Text("Isse sirf training dataset ke saare recorded/imported samples delete honge. Trained models, neural voice aur Voice Guardian profiles alag rehte hain.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    scope.launch {
                        withContext(Dispatchers.IO) { store.clearAll() }
                        onCleared()
                        status = "Dataset cleared."
                    }
                }) { Text("Clear", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun MetricBox(label: String, value: String, accent: Color, modifier: Modifier) {
    GlassCard(modifier, corner = 18.dp, strong = true) {
        Column(Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = accent, maxLines = 1)
            Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
internal fun TranscriptDialog(
    sample: LocalVoiceLearningStore.Sample,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var text by remember(sample.name) { mutableStateOf(sample.transcript) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Exact words likho") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(4_000) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Jo bole gaya wahi likho") },
                minLines = 3,
                maxLines = 6
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank()) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

internal fun formatSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> "%.1f MB".format(Locale.US, bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "%.0f KB".format(Locale.US, bytes / 1024.0)
    else -> "$bytes B"
}


@Composable
private fun OnlineAiModelsTab() {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val apiClient = remember { com.kayai.assistant.ai.KayaVoiceApiClient(context) }
    val prefs = remember { context.getSharedPreferences("kaya_voice_model_selection", android.content.Context.MODE_PRIVATE) }
    var selectedStt by remember {
        mutableStateOf(
            when (com.kayai.assistant.voice.KayaSttBackend.read(context)) {
                com.kayai.assistant.voice.KayaSttBackend.KAYA_API -> "kaya_api"
                com.kayai.assistant.voice.KayaSttBackend.CLOUD -> "gemini"
                com.kayai.assistant.voice.KayaSttBackend.WHISPER -> "whisper"
                else -> "offline"
            }
        )
    }
    var sttStatus by remember { mutableStateOf<String?>(null) }
    val voicePrefs = remember { context.getSharedPreferences(KayaOwnTtsEngine.VOICE_PREFS, android.content.Context.MODE_PRIVATE) }
    var selectedTts by remember { mutableStateOf(KayaOwnTtsEngine.resolveBackend(voicePrefs)) }
    var ttsEnabled by remember {
        mutableStateOf(KayaOwnTtsEngine.isBackendEnabled(voicePrefs, selectedTts))
    }
    var ttsStatus by remember { mutableStateOf<String?>(null) }
    val hasGeminiKey = remember { SecureSecretStore(context).contains("gemini.api_key") }
    var hasSarvamKey by remember { mutableStateOf(SecureSecretStore(context).contains("sarvam.api_key")) }
    var sarvamKey by remember { mutableStateOf("") }
    var sarvamStatus by remember { mutableStateOf<String?>(null) }
    var sarvamWorking by remember { mutableStateOf(false) }
    val ownSttUsable = remember {
        runCatching { com.kayai.assistant.voice.KayaModelStore(context).hasUsableActiveModel() }.getOrDefault(false)
    }
    var baseUrl by remember { mutableStateOf(prefs.getString("kaya_api_url_draft", "") ?: "") }
    var token by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }

    val offlineSttLabel = if (ownSttUsable) "Kaya Offline (Ready)" else "Kaya Offline (Not trained)"
    val ttsBackendLabel = when (selectedTts) {
        KayaOwnTtsEngine.VALUE_DEVICE -> "Phone Voice"
        KayaOwnTtsEngine.VALUE_CLOUD -> "Google Cloud TTS"
        KayaOwnTtsEngine.VALUE_SARVAM -> "Sarvam AI TTS"
        KayaOwnTtsEngine.VALUE_BACKEND -> "Kaya API TTS"
        else -> "Kaya Own (Experimental)"
    }

    fun selectTtsBackend(backend: String) {
        selectedTts = backend
        ttsEnabled = KayaOwnTtsEngine.isBackendEnabled(voicePrefs, backend)
        voicePrefs.edit().putString(KayaOwnTtsEngine.KEY_BACKEND, backend).apply()
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp, strong = true) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Online AI Models", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("1. Sunna (STT)", fontWeight = FontWeight.SemiBold)
                Text(
                    "Ye sirf aapki awaaz ko text banata hai. Sahi backend chuno: Gemini Cloud, downloadable Whisper Offline (Settings > Voice Model), trained Kaya Offline model, ya Kaya API server.",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    GlassPill(label = offlineSttLabel, accent = colors.primary, active = selectedStt == "offline", onClick = {
                        if (!ownSttUsable) {
                            sttStatus = "Kaya Offline model trained + active nahi hai. Pehle Training Center mein train karke My Models mein Activate karo."
                        } else {
                            selectedStt = "offline"
                            com.kayai.assistant.voice.KayaSttBackend.write(context, com.kayai.assistant.voice.KayaSttBackend.OWN)
                            sttStatus = "Kaya Offline selected — trained model active hai."
                        }
                    })
                    GlassPill(label = "Whisper Offline (Voice Model)", accent = colors.tertiary, active = selectedStt == "whisper", onClick = {
                        val manager = com.kayai.assistant.voice.KayaWhisperModelManager.get(context)
                        selectedStt = "whisper"
                        com.kayai.assistant.voice.KayaSttBackend.write(context, com.kayai.assistant.voice.KayaSttBackend.WHISPER)
                        sttStatus = when (manager.state.value) {
                            is com.kayai.assistant.voice.VoiceModelState.Active ->
                                "Whisper Offline (Voice Model) selected — on-device Hindi/Hinglish recognition."
                            is com.kayai.assistant.voice.VoiceModelState.Downloading ->
                                "Whisper Offline selected. Download chal raha hai — complete hone par Settings > Voice Model mein Apply karo."
                            is com.kayai.assistant.voice.VoiceModelState.Downloaded ->
                                "Whisper Offline selected. Ab Settings > Voice Model mein Apply dabao."
                            is com.kayai.assistant.voice.VoiceModelState.Loading ->
                                "Whisper Offline selected. Model load ho raha hai, thoda wait karo."
                            else ->
                                "Whisper Offline selected. Pehle Settings > Voice Model se Whisper Tiny download karke Apply karo."
                        }
                    })
                    GlassPill(label = "Gemini Transcribe Live (Cloud)", accent = colors.primary, active = selectedStt == "gemini", onClick = {
                        selectedStt = "gemini"
                        com.kayai.assistant.voice.KayaSttBackend.write(context, com.kayai.assistant.voice.KayaSttBackend.CLOUD)
                        sttStatus = if (hasGeminiKey) "Gemini Transcribe Live STT selected. API key saved." else "Gemini Transcribe Live selected, lekin Settings mein API key save karni hai."
                    })
                    GlassPill(label = "Kaya API (Server)", accent = colors.secondary, active = selectedStt == "kaya_api", onClick = {
                        selectedStt = "kaya_api"
                        com.kayai.assistant.voice.KayaSttBackend.write(context, com.kayai.assistant.voice.KayaSttBackend.KAYA_API)
                        sttStatus = "Kaya API STT selected. Neeche server URL/token save karke health check karo (asr_ready hona chahiye)."
                    })
                }
                sttStatus?.let { Text(it, color = colors.primary, style = MaterialTheme.typography.bodySmall) }

                Text("2. Bolna (TTS)", fontWeight = FontWeight.SemiBold)
                Text(
                    "Jo engine select karoge wahi voice output use karega. Cloud, Sarvam ya Kaya API fail hone par Phone Voice fallback chalta hai (agar output ON hai). Shruti model install ya use nahi hota.",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    GlassPill(label = "Phone Voice (Installed)", accent = colors.primary, active = selectedTts == KayaOwnTtsEngine.VALUE_DEVICE, onClick = {
                        selectTtsBackend(KayaOwnTtsEngine.VALUE_DEVICE)
                        ttsStatus = "Phone Voice (installed speech engine) selected."
                    })
                    GlassPill(label = "Google Cloud TTS (Gemini)", accent = colors.secondary, active = selectedTts == KayaOwnTtsEngine.VALUE_CLOUD, onClick = {
                        selectTtsBackend(KayaOwnTtsEngine.VALUE_CLOUD)
                        ttsStatus = if (hasGeminiKey) "Google Cloud TTS selected." else "Google Cloud selected; pehle Settings mein Gemini API key save karo."
                    })
                    GlassPill(label = "Sarvam AI TTS", accent = colors.secondary, active = selectedTts == KayaOwnTtsEngine.VALUE_SARVAM, onClick = {
                        selectTtsBackend(KayaOwnTtsEngine.VALUE_SARVAM)
                        ttsStatus = if (hasSarvamKey) "Sarvam AI TTS selected — API key saved hai." else "Sarvam AI TTS selected; Sarvam API key save karna baaki hai."
                    })
                    GlassPill(label = "Kaya API TTS (Server)", accent = colors.secondary, active = selectedTts == KayaOwnTtsEngine.VALUE_BACKEND, onClick = {
                        selectTtsBackend(KayaOwnTtsEngine.VALUE_BACKEND)
                        ttsStatus = "Kaya API TTS selected — neeche backend connection aur tts_ready check karo."
                    })
                    GlassPill(label = "Kaya Own (Experimental)", accent = colors.tertiary, active = selectedTts == KayaOwnTtsEngine.VALUE_OWN, onClick = {
                        selectTtsBackend(KayaOwnTtsEngine.VALUE_OWN)
                        ttsStatus = "Kaya Own experimental engine selected."
                    })
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Voice output: $ttsBackendLabel", fontWeight = FontWeight.SemiBold)
                        Text(
                            if (ttsEnabled) "ON — Kaya isi engine se bolne ki koshish karegi."
                            else "OFF — koi engine nahi bolega; pehle ON karo.",
                            color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(
                        checked = ttsEnabled,
                        onCheckedChange = {
                            ttsEnabled = it
                            KayaOwnTtsEngine.setBackendEnabled(voicePrefs, it)
                            ttsStatus = if (it) "Voice output ON — $ttsBackendLabel active." else "Voice output OFF."
                        }
                    )
                }
                ttsStatus?.let { Text(it, color = colors.primary, style = MaterialTheme.typography.bodySmall) }
                KayaTag(
                    text = if (hasGeminiKey) "Gemini key saved" else "Gemini key missing",
                    color = if (hasGeminiKey) colors.tertiary else colors.error
                )
                Text(
                    "Gemini Transcribe Live sirf speech recognition (STT) ke liye hai — streaming WebSocket (gemini-transcribe-live-1). Iske liye internet aur saved Google API key chahiye; usage par Google billing lagu ho sakti hai. Speech output aapke chune hue TTS engine se hota hai.",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KayaIconBadge(Icons.Outlined.Key, listOf(Color(0xFF4CE3B2), Color(0xFF2FA8C9)), size = 36.dp, iconSize = 17.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Sarvam AI API key", color = colors.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("Sarvam AI • sarvam-105b-conversations", color = colors.onSurfaceVariant, fontSize = 11.sp)
                    }
                    KayaTag(if (hasSarvamKey) "Saved" else "Not set", if (hasSarvamKey) colors.tertiary else colors.onSurfaceVariant)
                }
                Text(
                    "Apni Sarvam API key paste karo. Ye Android Keystore se encrypt hokar sirf is device par rehti hai; Sarvam usage par charges lag sakte hain.",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(
                    onClick = {
                        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://dashboard.sarvam.ai/"))
                        runCatching { context.startActivity(intent) }
                            .onFailure { sarvamStatus = "Sarvam key page nahi khul paaya: ${it.message}" }
                    },
                    shape = RoundedCornerShape(16.dp)
                ) { Text("Get Sarvam API key") }
                KayaTextField(
                    value = sarvamKey,
                    onValueChange = { sarvamKey = it },
                    label = "Sarvam API key",
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    leadingIcon = Icons.Outlined.Key,
                    visualTransformation = PasswordVisualTransformation()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    KayaGradientButton(
                        text = "Save securely",
                        enabled = sarvamKey.isNotBlank() && !sarvamWorking,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            runCatching { SecureSecretStore(context).put("sarvam.api_key", sarvamKey.trim()) }
                                .onSuccess {
                                    hasSarvamKey = true; sarvamKey = ""
                                    sarvamStatus = "Sarvam API key encrypted and saved on this device."
                                }
                                .onFailure { sarvamStatus = it.message ?: "Could not save Sarvam API key." }
                        }
                    )
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                sarvamWorking = true
                                sarvamStatus = null
                                try {
                                    val candidate = sarvamKey.trim().ifBlank {
                                        SecureSecretStore(context).get("sarvam.api_key").orEmpty()
                                    }
                                    if (candidate.isBlank()) error("Pehle Sarvam API key enter ya save karo.")
                                    val reply = withContext(Dispatchers.IO) {
                                        com.kayai.assistant.ai.KayaSarvamTts.testConnection(candidate)
                                    }
                                    sarvamStatus = "Connection successful: $reply"
                                } catch (failure: Exception) {
                                    sarvamStatus = failure.message ?: "Sarvam connection test failed."
                                } finally {
                                    sarvamWorking = false
                                }
                            }
                        },
                        enabled = !sarvamWorking && (sarvamKey.isNotBlank() || hasSarvamKey),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (sarvamWorking) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        else Text("Test connection", maxLines = 1)
                    }
                }
                if (hasSarvamKey) TextButton(onClick = {
                    runCatching { SecureSecretStore(context).remove("sarvam.api_key") }
                        .onSuccess { hasSarvamKey = false; sarvamStatus = "Saved Sarvam API key removed from this device." }
                        .onFailure { sarvamStatus = it.message ?: "Could not remove Sarvam API key." }
                }) { Text("Remove saved key", color = colors.error) }
                sarvamStatus?.let {
                    Text(
                        it,
                        color = if (it.startsWith("Connection successful") || it.startsWith("Sarvam API key encrypted") ||
                            it.startsWith("Saved Sarvam API key removed")
                        ) colors.tertiary else colors.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Kaya Backend Connection", fontWeight = FontWeight.Bold)
                Text(
                    "Kaya API STT/TTS ke liye HTTPS server URL aur bearer token. Health check batayega ki server par ASR/TTS model ready hai ya nahi.",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                KayaTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it.take(300) },
                    label = "HTTPS API Base URL",
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !checking
                )
                KayaTextField(
                    value = token,
                    onValueChange = { token = it.take(256) },
                    label = "Bearer token",
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !checking,
                    visualTransformation = PasswordVisualTransformation()
                )
                KayaGradientButton(
                    text = if (checking) "Checking…" else "Save & Check Connection",
                    onClick = {
                        checking = true
                        status = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    apiClient.configure(baseUrl)
                                    if (token.isNotBlank()) apiClient.saveToken(token)
                                    apiClient.health()
                                }
                            }
                            checking = false
                            result.onSuccess { health ->
                                prefs.edit().putString("kaya_api_url_draft", baseUrl.trim()).apply()
                                token = ""
                                val asrReady = health.optBoolean("asr_ready", false)
                                val ttsReady = health.optBoolean("tts_ready", false)
                                status = "Kaya API connected • STT: ${if (asrReady) "Ready" else "Model missing"} • TTS: ${if (ttsReady) "Ready" else "Model missing"}"
                            }.onFailure { status = it.message ?: "Kaya API connection fail hua." }
                        }
                    },
                    enabled = !checking && baseUrl.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                )
                status?.let { Text(it, color = colors.primary, style = MaterialTheme.typography.bodySmall) }
                Text("Token Android Keystore-backed secure storage mein save hota hai. Token ko chat ya public repo mein share mat karna.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
