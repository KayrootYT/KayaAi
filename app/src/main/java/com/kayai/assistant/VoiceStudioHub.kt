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
import com.kayai.assistant.voicestudio.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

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
            StudioTab.ONLINE_MODELS -> OnlineVoiceModelsTab()
            StudioTab.OFFLINE_MODELS -> OfflineVoiceModelsTab()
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
