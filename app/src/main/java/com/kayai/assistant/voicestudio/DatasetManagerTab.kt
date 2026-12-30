package com.kayai.assistant.voicestudio


import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kayai.assistant.voice.KayaVoiceTrainingExporter
import com.kayai.assistant.voice.LocalVoiceLearningStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.kayai.assistant.*

@Composable
internal fun DatasetManagerTab(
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
