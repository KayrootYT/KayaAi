package com.kayai.assistant.voicestudio


import java.util.Locale
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kayai.assistant.voice.KayaCtcTrainer
import com.kayai.assistant.voice.KayaModelStore
import com.kayai.assistant.voice.LocalVoiceLearningStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import com.kayai.assistant.*

@Composable
internal fun TrainingCenterTab(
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
