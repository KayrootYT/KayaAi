package com.kayai.assistant.voicestudio


import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.kayai.assistant.voice.KayaModelStore
import com.kayai.assistant.voice.KayaVoiceTrainingExporter
import com.kayai.assistant.voice.LocalVoiceLearningStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.kayai.assistant.*

@Composable
internal fun VoiceStorageSettingsTab(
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
internal fun MetricBox(label: String, value: String, accent: Color, modifier: Modifier) {
    GlassCard(modifier, corner = 18.dp, strong = true) {
        Column(Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = accent, maxLines = 1)
            Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}
