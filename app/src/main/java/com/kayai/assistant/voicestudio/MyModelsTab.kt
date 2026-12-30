package com.kayai.assistant.voicestudio


import java.util.Locale
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import com.kayai.assistant.voice.KayaModelStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.kayai.assistant.*

@Composable
internal fun MyModelsTab(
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
