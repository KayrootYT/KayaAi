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
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.GraphicEq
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
    DATASET("dataset", "My Dataset", Icons.Outlined.Layers),
    TRAIN("train", "Training Center", Icons.Outlined.ModelTraining),
    ONLINE_MODELS("online-models", "Online AI Models", Icons.Outlined.Layers),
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

    var activeTab by remember(initialTab) {
        mutableStateOf(StudioTab.entries.firstOrNull { it.key == initialTab } ?: StudioTab.DASHBOARD)
    }
    var samples by remember { mutableStateOf<List<LocalVoiceLearningStore.Sample>>(emptyList()) }
    var models by remember { mutableStateOf<List<KayaModelStore.ModelInfo>>(emptyList()) }

    fun refreshAll() {
        samples = store.listSamples()
        models = modelStore.listModels()
    }

    LaunchedEffect(Unit) {
        val (s, m) = withContext(Dispatchers.IO) { store.listSamples() to modelStore.listModels() }
        samples = s
        models = m
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Frosted-glass Studio header + 8-section chip selector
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
                onOpenDataset = { activeTab = StudioTab.TRAINING_DATA }
            )
            StudioTab.ONLINE_MODELS -> OnlineAiModelsTab()
            StudioTab.PERSONALITY -> VoicePersonalityTab(store = store)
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
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Engine Status", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text("Engine: Kaya Own Offline Pipeline (VAD • CTC STT • Formant TTS)", color = colors.onSurfaceVariant, fontSize = 11.sp)
                    }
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
                            "$labeled labeled • $trainedModels trained • ${"%.1f".format(totalSizeMb)} MB",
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
                "Engine: Default Google Cloud (Gemini) hai — Kaya ka apna offline model abhi UNDER TRAINING hai (development mein), isliye default active nahi hai. Apna model trained + verified ho jaye to Offline select karke use hoga. Android SpeechRecognizer live voice mein use nahi hota; cloud key/internet na ho to clear error dikhega, chhupa hua fallback nahi.",
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            Text("Sunne wala model (STT) chuno:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassPill(
                    label = "Apna Model (Under Training)",
                    accent = colors.primary,
                    active = sttBackend == com.kayai.assistant.voice.KayaSttBackend.OWN,
                    onClick = {
                        if (!hasTrainedModel) {
                            status = "Apna model Under Training hai - trained + activate model nahi hai, isliye ye abhi DISABLED hai. Pehle model train karke My Models mein Activate karo; tab tak Google Cloud (Default) chalega."
                        } else {
                            sttBackend = com.kayai.assistant.voice.KayaSttBackend.OWN
                            com.kayai.assistant.voice.KayaSttBackend.write(context, com.kayai.assistant.voice.KayaSttBackend.OWN)
                        }
                    }
                )
                GlassPill(
                    label = "Google Cloud (Default)",
                    accent = colors.primary,
                    active = sttBackend == com.kayai.assistant.voice.KayaSttBackend.CLOUD,
                    onClick = {
                        sttBackend = com.kayai.assistant.voice.KayaSttBackend.CLOUD
                        com.kayai.assistant.voice.KayaSttBackend.write(context, com.kayai.assistant.voice.KayaSttBackend.CLOUD)
                        status = "Cloud voice select ho gaya — internet + Gemini key lagegi. Ab mic test karo ya Jarvis par mic chalao."
                    }
                )
            }
            if (sttBackend == com.kayai.assistant.voice.KayaSttBackend.CLOUD) {
                Text(
                    "Cloud sunna Gemini se hoga (internet + tumhari key, Google charge karega). Apna model train ho jaye to Offline par wapas aa sakte ho.",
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
                enabled = !working && !recording && speakerId.isNotBlank(),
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
                    enabled = !recording && !working && speakerId.isNotBlank(),
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("Record Mic") }
                Button(
                    onClick = {
                        working = true
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                runCatching {
                                    val wav = recorder.stop()
                                    store.importRecordedWav(wav, transcript, speakerId, lang)
                                }
                            }
                            working = false; recording = false
                            res.onSuccess {
                                transcript = ""
                                onSamplesUpdated()
                                status = "16 kHz WAV sample save ho gaya!"
                            }.onFailure { status = it.message ?: "Save fail hua." }
                        }
                    },
                    enabled = recording,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("Stop & Save") }
            }
            if (recording) {
                Text(
                    "Recording… ${recordingElapsedSec / 60}:${"%02d".format(recordingElapsedSec % 60)} (max 5 min) — bolte raho, training mein auto-split hoga. Khatam karke Stop & Save dabao.",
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
                            scope.launch {
                                linkInfoText = "Link check ho raha hai…"
                                val res = withContext(Dispatchers.IO) { runCatching { linkImporter.inspect(linkUrl) } }
                                res.onSuccess { info ->
                                    linkInfoText = "Type: ${info.kind.name}" +
                                        (info.title?.let { " \u2022 $it" } ?: "") +
                                        "\n${info.note}" +
                                        if (info.resolvedMediaUrl != null) "\nMedia mila \u2014 Download + Import dabao." else ""
                                }.onFailure { err -> linkInfoText = err.message }
                            }
                        },
                        enabled = linkUrl.isNotBlank() && !working && !recording,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp)
                    ) { Text("Link Check") }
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
                        enabled = linkUrl.isNotBlank() && speakerId.isNotBlank() && !working && !recording,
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
                        TextButton(onClick = { editing = item }) { Text("Edit") }
                        TextButton(onClick = {
                            runCatching { store.deleteSample(item.name) }
                                .onSuccess { onSamplesUpdated(); status = "Sample deleted." }
                                .onFailure { status = it.message }
                        }) { Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error) }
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
                runCatching { store.updateSampleTranscript(sample.name, text) }
                    .onSuccess { editing = null; onSamplesUpdated(); status = "Transcript updated." }
                    .onFailure { status = it.message }
            }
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
                onTrained()
                resultText = "Model saved: ${r.modelId} • ${r.stepsCompleted} CTC steps"
            }.onFailure { err ->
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
                onValueChange = { if (!training) epochs = it.toInt().coerceIn(1, 30) },
                valueRange = 1f..30f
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
                        Text("Loss: ${"%.3f".format(p.loss)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    if (p.validationCer.isFinite() && p.testCer.isFinite()) {
                        Text(
                            "Val CER ${"%.1f".format(p.validationCer * 100)}% • WER ${"%.1f".format(p.validationWer * 100)}%  |  Test CER ${"%.1f".format(p.testCer * 100)}% • WER ${"%.1f".format(p.testWer * 100)}%",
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
                }
            }
            lastResult?.let { r ->
                Text(
                    "${r.stepsCompleted} steps • ${r.sampleCount} valid samples • Train ${r.trainSamples} / Val ${r.validationSamples} / Test ${r.testSamples}",
                    style = MaterialTheme.typography.labelSmall
                )
                Text(
                    "Val CER ${"%.1f".format(r.validationCer * 100)}% • WER ${"%.1f".format(r.validationWer * 100)}%  |  Test CER ${"%.1f".format(r.testCer * 100)}% • WER ${"%.1f".format(r.testWer * 100)}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                r.languageMetrics.forEach { (lang, m) ->
                    Text(
                        "${lang.uppercase()}: CER ${"%.1f".format(m.cer * 100)}% • WER ${"%.1f".format(m.wer * 100)}% • ${m.samples} samples",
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
                Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = onOpenModels, shape = RoundedCornerShape(16.dp)) { Text("View in My Models") }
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
                            "Steps: ${m.trainingSteps} • Loss: ${"%.3f".format(m.lastLoss)} • Size: ${formatSize(m.sizeBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (m.isTrained) {
                            Text(
                                "Val CER ${"%.1f".format(m.validationCer * 100)}% • WER ${"%.1f".format(m.validationWer * 100)}%  |  Test CER ${"%.1f".format(m.testCer * 100)}% • WER ${"%.1f".format(m.testWer * 100)}%",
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
                                else "Quality low hai (${m.qualityRejectionReason ?: "quality gate fail"}) — phir bhi Activate karke test kar sakte ho.",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (m.meetsQualityGate) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = {
                                runCatching { modelStore.setActiveModel(if (m.isActive) null else m.id) }
                                    .onSuccess { onModelsUpdated(); status = if (m.isActive) "Deactivated." else "${m.id} activated for Live Voice!" }
                                    .onFailure { status = it.message }
                            }) { Text(if (m.isActive) "Deactivate" else "Activate") }
                            TextButton(onClick = {
                                val ok = modelStore.verifyIntegrity(m.id)
                                status = if (ok) "${m.id} SHA-256 verified!" else "${m.id} SHA-256 verification failed!"
                            }) { Text("Verify") }
                            TextButton(onClick = {
                                scope.launch {
                                    val res = withContext(Dispatchers.IO) { runCatching { modelStore.exportToDownloads(m.id) } }
                                    res.onSuccess { status = "Exported to ${it.joinToString(" & ")}" }
                                        .onFailure { status = it.message }
                                }
                            }) { Text("Export") }
                            TextButton(onClick = {
                                modelStore.deleteModel(m.id)
                                onModelsUpdated()
                                status = "${m.id} deleted."
                            }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
                        OutlinedButton(
                onClick = { modelImportPicker.launch(arrayOf("application/json", "text/plain", "*/*")) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp)
            ) { Text("Model File Import Karo (Downloads se)") }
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
            status?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun VoicePersonalityTab(store: LocalVoiceLearningStore) {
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
                "Pyaari, chulbuli aur natural raho. Hindi, desi bolchaal aur Hinglish ko samjho. Serious baaton par shaant aur respectful raho."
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
        val engine = TextToSpeech(context) { result ->
            if (result == TextToSpeech.SUCCESS) {
                val locale = if (language == "hindi") Locale("hi", "IN") else Locale("en", "IN")
                val availability = deviceTts?.setLanguage(locale) ?: TextToSpeech.LANG_NOT_SUPPORTED
                deviceTtsReady = availability >= TextToSpeech.LANG_AVAILABLE
                deviceTts?.setSpeechRate(baseRate)
                deviceTts?.setPitch(basePitch)
            }
        }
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
        neuralStatus = withContext(Dispatchers.IO) { neuralStore.describe() }
    }

    DisposableEffect(ttsEngine) { onDispose { ttsEngine.release() } }

    GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            KayaCharacterPicker()
            Text("Voice Personality & Own TTS", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "Kaya ka apna offline TTS: sentence punctuation ke hisaab se pauses, speed aur pitch plan hote hain, phir pure-Kotlin formant synthesizer PCM AudioTrack par stream karta hai. Neeche tum apne dataset se neural prosody voice train kar sakte ho — model tumhari pitch, rate aur intonation seekhega. Ye abhi bhi synthetic awaaz hai (human clone nahi); Android system TTS ya online voice use nahi hota.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            Text("Speed: ${"%.2f".format(baseRate)}x • Pitch: ${"%.2f".format(basePitch)}x", style = MaterialTheme.typography.labelMedium)
            Slider(
                value = baseRate,
                onValueChange = { baseRate = it },
                onValueChangeFinished = { prefs.edit().putFloat(KayaOwnTtsEngine.KEY_BASE_RATE, baseRate).apply() },
                valueRange = 0.80f..1.25f
            )
            Slider(
                value = basePitch,
                onValueChange = { basePitch = it },
                onValueChangeFinished = { prefs.edit().putFloat(KayaOwnTtsEngine.KEY_BASE_PITCH, basePitch).apply() },
                valueRange = 0.85f..1.20f
            )
            Text(
                "Natural preview device ke installed speech voice se chalega. Kaya Own TTS abhi experimental formant voice hai; dono ko alag test kar sakte ho.",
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
                        val result = engine.speak(
                            "Namaste! Main Kaya hoon. Kaise ho? Chalo aaj kuch achchi baatein karte hain.",
                            TextToSpeech.QUEUE_FLUSH,
                            android.os.Bundle(),
                            "kaya-natural-preview"
                        )
                        status = if (result == TextToSpeech.SUCCESS) "Natural device voice preview…" else "Device voice preview start nahi hua."
                    }
                }, Modifier.weight(1f), enabled = deviceTtsReady, shape = RoundedCornerShape(16.dp)) { Text("Test Natural Voice") }
                OutlinedButton(onClick = {
                    deviceTts?.stop()
                    if (ttsBackend == KayaOwnTtsEngine.VALUE_CLOUD) {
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
                                    "Namaste! Main Kaya hoon. Ab batao, meri awaaz kaisi lag rahi hai?",
                                    applyProfileOffset = false,
                                    finished = { status = "Kaya experimental preview done." },
                                    failed = { message -> status = message }
                                )
                                status = if (ok) "Neural cloud voice speaking…" else "AudioTrack start nahi hua."
                            }
                        }
                    } else {
                        val ok = ttsEngine.speak(
                            "Namaste! Main Kaya hoon. Ab batao, meri awaaz kaisi lag rahi hai?",
                            applyProfileOffset = false,
                            finished = { status = "Kaya experimental preview done." },
                                    failed = { message -> status = message }
                        )
                        status = if (ok) "Kaya experimental voice speaking…" else "Kaya AudioTrack start nahi hua."
                    }
                }, Modifier.weight(1f), shape = RoundedCornerShape(16.dp)) { Text("Test Kaya TTS") }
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
                status = "Reset to defaults."
            }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) { Text("Stop / Reset") }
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
                                    neuralStatus = withContext(Dispatchers.IO) { neuralStore.describe() }
                                    status = "Neural voice trained! ${(r.profile.medianF0Hz).toInt()} Hz pitch, ${r.samplesUsed} samples, loss ${"%.3f".format(r.finalLoss)}."
                                }.onFailure { err ->
                                    neuralStatus = err.message ?: "Neural training fail hui."
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp)
                    ) { Text("Train Neural Voice") }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { neuralStore.deleteTrainedVoice() }
                                KayaNeuralVoiceStore.invalidateCache()
                                neuralStatus = withContext(Dispatchers.IO) { neuralStore.describe() }
                                status = "Trained neural voice hata di gayi; default profile chalegi."
                            }
                        },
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
                    voiceModes.forEach { (k, label) -> DropdownMenuItem(text = { Text(label) }, onClick = { mode = k; modeMenu = false }) }
                }
            }
            Box {
                OutlinedButton(onClick = { languageMenu = true }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                    Text("Reply Language: $language")
                }
                DropdownMenu(expanded = languageMenu, onDismissRequest = { languageMenu = false }) {
                    listOf("hinglish" to "Hinglish", "hindi" to "Hindi", "adaptive" to "Auto").forEach { (k, label) ->
                        DropdownMenuItem(text = { Text(label) }, onClick = { language = k; languageMenu = false })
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
    var confirmClear by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val sampleBytes = remember(samples) { store.totalStorageBytes() }
    val modelBytes = remember(models) { modelStore.totalStorageBytes() }
    val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Settings & Storage", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Public Export Folder: ${KayaVoiceTrainingExporter.VISIBLE_FOLDER}/", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            Text("Corpus Storage: ${formatSize(sampleBytes)} (${samples.size} files)", style = MaterialTheme.typography.bodySmall)
            Text("Kaya Models Storage: ${formatSize(modelBytes)} (${models.size} models)", style = MaterialTheme.typography.bodySmall)
            Text("Microphone Permission: ${if (hasMic) "Allowed" else "Not granted"}", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(
                onClick = {
                    val removed = context.cacheDir.listFiles()?.count {
                        it.name.startsWith("kayai-stt-") || it.name.startsWith("kayaai-utterance-") || it.name.startsWith("kaya-")
                    }?.let { _ ->
                        var c = 0
                        context.cacheDir.listFiles()?.forEach { f ->
                            if ((f.name.startsWith("kayai-stt-") || f.name.startsWith("kayaai-utterance-") || f.name.startsWith("kaya-")) && f.delete()) c++
                        }
                        c
                    } ?: 0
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
            text = { Text("Isse saare recorded/imported samples delete ho jayenge.") },
            confirmButton = {
                TextButton(onClick = {
                    store.clearAll()
                    confirmClear = false
                    onCleared()
                    status = "Dataset cleared."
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
    bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}


@Composable
private fun OnlineAiModelsTab() {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val apiClient = remember { com.kayai.assistant.ai.KayaVoiceApiClient(context) }
    val prefs = remember { context.getSharedPreferences("kaya_voice_model_selection", android.content.Context.MODE_PRIVATE) }
    var selectedStt by remember { mutableStateOf(when (com.kayai.assistant.voice.KayaSttBackend.read(context)) { com.kayai.assistant.voice.KayaSttBackend.KAYA_API -> "kaya_api"; com.kayai.assistant.voice.KayaSttBackend.CLOUD -> "gemini"; else -> "offline" }) }
    val voicePrefs = remember { context.getSharedPreferences(KayaOwnTtsEngine.VOICE_PREFS, android.content.Context.MODE_PRIVATE) }
    var selectedTts by remember { mutableStateOf(KayaOwnTtsEngine.resolveBackend(voicePrefs)) }
    var ttsEnabled by remember {
        mutableStateOf(KayaOwnTtsEngine.isBackendEnabled(voicePrefs, selectedTts))
    }
    var cloudVoiceName by remember { mutableStateOf(voicePrefs.getString(KayaOwnTtsEngine.KEY_CLOUD_VOICE, KayaOwnTtsEngine.DEFAULT_CLOUD_VOICE) ?: KayaOwnTtsEngine.DEFAULT_CLOUD_VOICE) }
    var cloudVoiceMenu by remember { mutableStateOf(false) }
    val hasGeminiKey = remember { SecureSecretStore(context).contains("gemini.api_key") }
    var sarvamKey by remember { mutableStateOf("") }
    var hasSarvamKey by remember { mutableStateOf(SecureSecretStore(context).contains("sarvam.api_key")) }
    val ownSttUsable = remember { runCatching { com.kayai.assistant.voice.KayaModelStore(context).hasUsableActiveModel() }.getOrDefault(false) }
    val hasTrainedVoice = remember { runCatching { com.kayai.assistant.voice.KayaNeuralVoiceStore.loadCached(context) }.getOrNull() != null }
    var baseUrl by remember { mutableStateOf(prefs.getString("kaya_api_url_draft", "") ?: "") }
    var token by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }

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
                Text("Ye sirf aapki awaaz ko text banata hai. Ye AI Brain model nahi hai. Abhi reliable choices: Gemini Cloud ya trained Kaya Offline.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    GlassPill(label = "Kaya Offline (Under Training)", accent = colors.primary, active = selectedStt == "offline", onClick = {
                        if (!ownSttUsable) {
                            status = "Apna model Under Training hai - trained + activate model nahi hai, isliye ye abhi DISABLED hai. Pehle model train karke My Models mein Activate karo."
                        } else {
                            selectedStt = "offline"
                            com.kayai.assistant.voice.KayaSttBackend.write(context, com.kayai.assistant.voice.KayaSttBackend.OWN)
                            prefs.edit().putString("online_provider", "offline").apply()
                            status = "Kaya Offline selected - trained model active hai."
                        }
                    })
                     GlassPill(label = "Google Gemini Cloud", accent = colors.primary, active = selectedStt == "gemini", onClick = {
                        selectedStt = "gemini"
                        com.kayai.assistant.voice.KayaSttBackend.write(context, com.kayai.assistant.voice.KayaSttBackend.CLOUD)
                        prefs.edit().putString("online_provider", "gemini").apply()
                        status = if (hasGeminiKey) "Gemini STT selected. API key saved." else "Gemini selected, lekin Settings mein API key save karni hai."
                    })
                    GlassPill(label = "Kaya API (Under Training)", accent = colors.secondary, active = selectedStt == "kaya_api", onClick = {
                        selectedStt = "kaya_api"
                        com.kayai.assistant.voice.KayaSttBackend.write(context, com.kayai.assistant.voice.KayaSttBackend.KAYA_API)
                        prefs.edit().putString("online_provider", "kaya_api").apply()
                        status = "Kaya API STT selected. Server ASR readiness required."
                    })
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Selected voice engine", fontWeight = FontWeight.SemiBold)
                        Text(
                            if (ttsEnabled) "Active — Kaya isi engine se bolne ki koshish karegi."
                            else "Inactive — cloud/training engine nahi chalega; Phone Voice fallback use hoga.",
                            color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(
                        checked = ttsEnabled,
                        onCheckedChange = {
                            ttsEnabled = it
                            KayaOwnTtsEngine.setBackendEnabled(voicePrefs, it)
                            status = if (it) "Selected voice engine activated." else "Selected voice engine deactivated; Phone Voice fallback active rahega."
                        }
                    )
                }
                Text("2. Bolna (TTS)", fontWeight = FontWeight.SemiBold)
                Text("Ye Kaya ke text jawab ko awaaz banata hai. Brain mein chuna hua OpenAI/DeepSeek/Groq model TTS nahi hota; neeche ka voice engine hi sab providers ke jawab bolta hai.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    GlassPill(label = "Phone Voice (Offline • Reliable)", accent = colors.tertiary, active = selectedTts == KayaOwnTtsEngine.VALUE_DEVICE, onClick = {
                        selectTtsBackend(KayaOwnTtsEngine.VALUE_DEVICE)
                        status = "Phone voice selected — internet/API key ki zaroorat nahi."
                    })
                    GlassPill(label = "Kaya Training Voice (Separate)", accent = colors.primary, active = selectedTts == KayaOwnTtsEngine.VALUE_OWN, onClick = {
                        selectTtsBackend(KayaOwnTtsEngine.VALUE_OWN)
                        status = if (hasTrainedVoice) {
                            "Training Voice selected — trained neural profile active hai."
                        } else {
                            "Training Voice selected — base voice abhi chalegi; training complete hone par isi mode mein trained voice use hogi."
                        }
                    })
                    GlassPill(label = "Google Gemini Cloud TTS", accent = colors.primary, active = selectedTts == KayaOwnTtsEngine.VALUE_CLOUD, onClick = {
                        selectTtsBackend(KayaOwnTtsEngine.VALUE_CLOUD)
                        status = if (hasGeminiKey) "Gemini TTS selected. API key saved." else "Gemini selected, lekin Settings mein API key save karni hai."
                    })
                    GlassPill(label = "Kaya Server TTS (Optional)", accent = colors.secondary, active = selectedTts == KayaOwnTtsEngine.VALUE_BACKEND, onClick = {
                        selectTtsBackend(KayaOwnTtsEngine.VALUE_BACKEND)
                        status = "Kaya API TTS selected. Server TTS readiness required."
                    })
                    GlassPill(label = "Sarvam Cloud TTS", accent = colors.tertiary, active = selectedTts == KayaOwnTtsEngine.VALUE_SARVAM, onClick = {
                        selectTtsBackend(KayaOwnTtsEngine.VALUE_SARVAM)
                        status = if (hasSarvamKey) "Sarvam selected — natural Hinglish voice active." else "Sarvam selected — neeche API key save karo."
                    })
                }
                if (selectedTts == KayaOwnTtsEngine.VALUE_CLOUD) {
                    Box {
                        val voice = KayaCloudTts.voiceByName(cloudVoiceName)
                        OutlinedButton(onClick = { cloudVoiceMenu = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                            Text(if (voice != null) "${voice.name} • ${voice.gender} — ${voice.description}" else cloudVoiceName, maxLines = 1)
                        }
                        DropdownMenu(expanded = cloudVoiceMenu, onDismissRequest = { cloudVoiceMenu = false }) {
                            Text("Female voices", Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            KayaCloudTts.FEMALE_VOICES.forEach { item ->
                                DropdownMenuItem(text = { Text("${item.name} — ${item.description}") }, onClick = {
                                    cloudVoiceName = item.name
                                    voicePrefs.edit().putString(KayaOwnTtsEngine.KEY_CLOUD_VOICE, item.name).apply()
                                    cloudVoiceMenu = false
                                })
                            }
                            Text("Male voices", Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            KayaCloudTts.MALE_VOICES.forEach { item ->
                                DropdownMenuItem(text = { Text("${item.name} — ${item.description}") }, onClick = {
                                    cloudVoiceName = item.name
                                    voicePrefs.edit().putString(KayaOwnTtsEngine.KEY_CLOUD_VOICE, item.name).apply()
                                    cloudVoiceMenu = false
                                })
                            }
                        }
                    }
                }
                if (selectedTts == KayaOwnTtsEngine.VALUE_BACKEND) {
                    Box {
                        OutlinedButton(
                            onClick = { cloudVoiceMenu = true },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Text(
                                when (cloudVoiceName.lowercase()) {
                                    "pratham" -> "Piper Pratham • Hindi male voice"
                                    else -> "Piper Priyamvada • Hindi female voice"
                                },
                                maxLines = 1,
                            )
                        }
                        DropdownMenu(expanded = cloudVoiceMenu, onDismissRequest = { cloudVoiceMenu = false }) {
                            DropdownMenuItem(text = { Text("Piper Priyamvada — Hindi female") }, onClick = {
                                cloudVoiceName = "priyamvada"
                                voicePrefs.edit().putString(KayaOwnTtsEngine.KEY_CLOUD_VOICE, cloudVoiceName).apply()
                                cloudVoiceMenu = false
                                status = "Piper Priyamvada selected. Kaya Backend par model installed hona chahiye."
                            })
                            DropdownMenuItem(text = { Text("Piper Pratham — Hindi male") }, onClick = {
                                cloudVoiceName = "pratham"
                                voicePrefs.edit().putString(KayaOwnTtsEngine.KEY_CLOUD_VOICE, cloudVoiceName).apply()
                                cloudVoiceMenu = false
                                status = "Piper Pratham selected. Kaya Backend par model installed hona chahiye."
                            })
                        }
                    }
                }
                if (selectedTts == KayaOwnTtsEngine.VALUE_SARVAM) {
                    Text("Sarvam ${KayaSarvamTts.DEFAULT_SPEAKER} — natural Hindi-English companion voice", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = sarvamKey,
                        onValueChange = { sarvamKey = it.take(300) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(if (hasSarvamKey) "Sarvam key saved (replace if needed)" else "Sarvam API key") },
                        singleLine = true,
                    )
                    Button(onClick = {
                        val key = sarvamKey.trim()
                        if (key.isBlank()) status = "Sarvam API key khaali hai." else runCatching {
                            SecureSecretStore(context).put("sarvam.api_key", key)
                            hasSarvamKey = true
                            sarvamKey = ""
                            status = "Sarvam API key encrypted device mein save ho gayi."
                        }.onFailure { status = "Sarvam key save nahi hui: ${it.message}" }
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (hasSarvamKey) "Update Sarvam key" else "Save Sarvam key")
                    }
                    Text("Free signup credits milte hain; unlimited free nahi hai. Key APK/repo mein nahi jaati.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                KayaTag(
                    text = if (hasGeminiKey) "Gemini key saved" else "Gemini key missing",
                    color = if (hasGeminiKey) colors.tertiary else colors.error
                )
                Text("Gemini STT/TTS dono ko internet aur saved Google API key chahiye. Usage par Google billing lagu ho sakti hai.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Kaya Backend Connection", fontWeight = FontWeight.Bold)
                OutlinedTextField(value = baseUrl, onValueChange = { baseUrl = it.take(300) }, modifier = Modifier.fillMaxWidth(), label = { Text("HTTPS API Base URL") }, placeholder = { Text("https://your-domain.example") }, singleLine = true)
                OutlinedTextField(value = token, onValueChange = { token = it.take(256) }, modifier = Modifier.fillMaxWidth(), label = { Text("Bearer token") }, placeholder = { Text("Token (securely stored on device)") }, singleLine = true)
                Button(onClick = {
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
                }, enabled = !checking && baseUrl.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                    Text(if (checking) "Checking…" else "Save & Check Connection")
                }
                status?.let { Text(it, color = colors.primary, style = MaterialTheme.typography.bodySmall) }
                Text("Token Android Keystore-backed secure storage mein save hota hai. Token ko chat ya public repo mein share mat karna.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
