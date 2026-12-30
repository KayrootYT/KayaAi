package com.kayai.assistant.voicestudio


import java.util.Locale
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.ModelTraining
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.kayai.assistant.voice.LocalVoiceLearningStore

internal enum class StudioTab(val key: String, val title: String, val icon: ImageVector) {
    DASHBOARD("overview", "Overview", Icons.Outlined.Dashboard),
    LIVE("live", "Live Voice", Icons.Outlined.GraphicEq),
    TRAINING_DATA("language", "Language Training", Icons.Outlined.Mic),
    DATASET("dataset", "My Dataset", Icons.Outlined.Folder),
    TRAIN("train", "Training Center", Icons.Outlined.ModelTraining),
    ONLINE_MODELS("online-models", "Online Voice", Icons.Outlined.Cloud),
    OFFLINE_MODELS("offline-models", "Offline Voice", Icons.Outlined.Memory),
    MODELS("models", "Kaya Models", Icons.Outlined.Memory),
    PERSONALITY("personality", "Voice Personality", Icons.Outlined.RecordVoiceOver),
    STORAGE("storage", "Settings & Storage", Icons.Outlined.Storage)
}

internal val studioLanguages = listOf(
    "hindi" to "Hindi (हिंदी)",
    "desi_hindi" to "देसी हिंदी",
    "khadi_boli" to "खड़ी बोली",
    "hinglish" to "Hinglish",
    "english" to "English"
)

internal val voiceModes = listOf(
    "CHULBULI" to "Chulbuli",
    "SWEET" to "Sweet",
    "CALM" to "Calm",
    "ENERGETIC" to "Energetic",
    "PROFESSIONAL" to "Professional",
    "CUSTOM" to "Custom"
)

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

