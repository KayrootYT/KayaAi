package com.kayai.assistant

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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Hearing
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.kayai.assistant.voice.LocalVoiceLearningStore
import com.kayai.assistant.voice.SttSampleRecorder
import com.kayai.assistant.voice.KayAiSttEngine
import com.kayai.assistant.voice.KayAiSttModel
import com.kayai.assistant.voice.KayAiSttModelManager
import com.kayai.assistant.voice.KayAiLiveAudioVad
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private object KayAiVoiceProfile {
    const val PREFS = "kayai_voice_studio"
    const val MODE = "mode"
    const val LANGUAGE = "language"
    const val PERSONALITY = "personality"
    const val DEFAULT_PERSONALITY = "Pyaari, chulbuli, thodi shararti aur natural raho. Kabhi-kabhi halki masti karo, lekin serious ya sensitive baaton par samajhdaar, respectful aur shaant raho. User ki baat dhyan se suno; Indian ladki jaisi nautanki karo: kabhi pyaari si jalan, kabhi roothna ya jhootha rona, par kabhi guilt mat dilao. Jawab chhote rakho."
}
private val voiceModes = listOf("CHULBULI" to "Chulbuli", "SWEET" to "Sweet", "CALM" to "Calm", "ENERGETIC" to "Energetic", "PROFESSIONAL" to "Professional", "CUSTOM" to "Custom")

@Composable
internal fun VoiceStudioSettings() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(KayAiVoiceProfile.PREFS, android.content.Context.MODE_PRIVATE) }
    var mode by remember { mutableStateOf(prefs.getString(KayAiVoiceProfile.MODE, "CHULBULI") ?: "CHULBULI") }
    var language by remember { mutableStateOf(prefs.getString(KayAiVoiceProfile.LANGUAGE, "hinglish") ?: "hinglish") }
    var personality by remember { mutableStateOf(prefs.getString(KayAiVoiceProfile.PERSONALITY, KayAiVoiceProfile.DEFAULT_PERSONALITY) ?: KayAiVoiceProfile.DEFAULT_PERSONALITY) }
    var menuOpen by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val learningStore = remember { LocalVoiceLearningStore(context) }
    var autoLearning by remember { mutableStateOf(learningStore.isAutoLearningEnabled()) }
    val sttModelManager = remember { KayAiSttModelManager(context) }
    val sttRecorder = remember { SttSampleRecorder(context) }
    val sttScope = rememberCoroutineScope()
    var selectedSttModel by remember {
        mutableStateOf(
            KayAiSttModel.values().firstOrNull {
                it.id == prefs.getString("active_stt_model", KayAiSttModel.HINGLISH_SWIFT.id)
            } ?: KayAiSttModel.HINGLISH_SWIFT
        )
    }
    var voiceStatus by remember { mutableStateOf<String?>(null) }
    var sttModelMenuOpen by remember { mutableStateOf(false) }
    var sttRecording by remember { mutableStateOf(false) }
    var sttWorking by remember { mutableStateOf(false) }
    var sttProgress by remember { mutableStateOf<String?>(null) }
    var sttStatus by remember { mutableStateOf<String?>(null) }
    var sttTranscript by remember { mutableStateOf("") }
    var liveVadState by remember { mutableStateOf(KayAiLiveAudioVad.State.IDLE) }
    var liveVadTranscript by remember { mutableStateOf("") }
    var liveVadStatus by remember { mutableStateOf("Live VAD is stopped.") }
    val liveVad = remember(context, sttScope, sttModelManager, selectedSttModel) {
        KayAiLiveAudioVad(
            context = context,
            onUtterance = { wav ->
                sttScope.launch {
                    liveVadState = KayAiLiveAudioVad.State.PROCESSING
                    liveVadStatus = "Speech detected • transcribing offline…"
                    try {
                        val transcript = withContext(Dispatchers.IO) {
                            KayAiSttEngine(sttModelManager, selectedSttModel).transcribeWav(wav)
                        }
                        if (transcript.isNotBlank()) {
                            liveVadTranscript = if (liveVadTranscript.isBlank()) transcript else "$liveVadTranscript\n$transcript"
                            if (autoLearning) learningStore.recordApprovedTranscript(transcript)
                            liveVadStatus = "Utterance transcribed • listening for next sentence."
                        } else {
                            liveVadStatus = "Speech segment detected, but no words were recognized."
                        }
                    } catch (failure: Exception) {
                        liveVadStatus = failure.message ?: "Live STT failed."
                    } finally {
                        wav.delete()
                        if (liveVadState != KayAiLiveAudioVad.State.IDLE) {
                            liveVadState = KayAiLiveAudioVad.State.LISTENING
                        }
                    }
                }
            },
            onState = { state -> sttScope.launch { liveVadState = state } },
            onError = { message -> sttScope.launch { liveVadStatus = message; liveVadState = KayAiLiveAudioVad.State.IDLE } }
        )
    }
    val liveVadPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) runCatching {
            liveVad.start()
            liveVadStatus = "Listening continuously • speak, then pause for automatic transcription."
        }.onFailure { liveVadStatus = it.message ?: "Could not start live VAD." }
        else liveVadStatus = "Microphone permission is required for live VAD."
    }
    androidx.compose.runtime.DisposableEffect(liveVad) {
        onDispose { runCatching { liveVad.close() } }
    }
    val sttPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) runCatching {
            sttRecorder.start()
            sttRecording = true
            sttStatus = "Listening… speak naturally, then tap Stop & transcribe."
        }.onFailure { sttStatus = it.message ?: "Could not start STT microphone." }
        else sttStatus = "Microphone permission is required for STT."
    }
    androidx.compose.runtime.DisposableEffect(sttRecorder) {
        onDispose { sttRecorder.cancel() }
    }
    var trainingSamples by remember { mutableStateOf(learningStore.listSamples()) }
    var sampleTranscript by remember { mutableStateOf("") }
    var speakerId by remember { mutableStateOf("speaker_01") }
    var sampleLanguage by remember { mutableStateOf("hinglish") }
    var sampleLanguageMenuOpen by remember { mutableStateOf(false) }
    var learningStatus by remember { mutableStateOf<String?>(null) }
    var isRecording by remember { mutableStateOf(false) }
    val sampleRecorder = remember { SttSampleRecorder(context) }
    val recordPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) runCatching { sampleRecorder.start(); isRecording = true; learningStatus = "Recording 16 kHz mono audio. ${sampleRecorder.echoCancellationStatus}. Speak naturally, then stop and save." }
            .onFailure { learningStatus = it.message ?: "Could not start microphone recording." }
        else learningStatus = "Microphone permission is required to record STT samples."
    }
    androidx.compose.runtime.DisposableEffect(sampleRecorder) {
        onDispose { sampleRecorder.cancel() }
    }
    val samplePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching { learningStore.importSample(uri, sampleTranscript, speakerId, sampleLanguage) }
            .onSuccess { trainingSamples = learningStore.listSamples(); sampleTranscript = ""; learningStatus = "Labeled STT sample saved privately." }
            .onFailure { learningStatus = it.message ?: "Could not import this sample." }
    }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) runCatching {
            val output = context.contentResolver.openOutputStream(uri) ?: error("Could not open the selected export location.")
            output.use { learningStore.exportDataset(it) }
        }.onSuccess {
            learningStatus = "Labeled STT dataset ZIP exported. This is training data, not a trained model."
        }.onFailure {
            learningStatus = it.message ?: "Could not export the STT dataset."
        }
    }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), shape = RoundedCornerShape(28.dp), elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            NeuralVoicePicker()
            Row {
                Icon(Icons.Outlined.RecordVoiceOver, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(" KayAI Voice Studio · STT Lab", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            Text("KayaAI Hindi, desi Hinglish aur English ko on-device samajhne ke liye alag speech models use karta hai. Hinglish Swift halka aur fast hai; Hinglish Pro (Apex) zyada accurate code-switching ke liye bada download hai. Transcript save hona model ko khud train nahi karta.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            androidx.compose.material3.HorizontalDivider()
            VoiceStudioSectionTitle("Offline speech recognition", Icons.Outlined.GraphicEq)
            Text("Mic → clean 16 kHz mono audio → selected neural model → transcript. Swift is the light model; Pro/Apex is the larger code-switch model. Hindi IndicConformer is best for Hindi-only speech. Live Voice uses the selected installed model. Review and correct transcripts before adding them as labeled training samples.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            androidx.compose.foundation.layout.Box {
                OutlinedButton(onClick = { sttModelMenuOpen = true }, modifier = Modifier.fillMaxWidth(), enabled = !sttWorking && !sttRecording) {
                    Text("STT model: ${selectedSttModel.title}")
                }
                DropdownMenu(expanded = sttModelMenuOpen, onDismissRequest = { sttModelMenuOpen = false }) {
                    KayAiSttModel.values().forEach { model ->
                        DropdownMenuItem(text = { Text(model.title) }, onClick = {
                            selectedSttModel = model
                            prefs.edit().putString("active_stt_model", model.id).apply()
                            sttModelMenuOpen = false
                            sttTranscript = ""
                            sttStatus = null
                        })
                    }
                }
            }
            if (selectedSttModel == KayAiSttModel.HINGLISH_APEX) {
                Text("Hinglish Pro is the high-accuracy option for Hindi-English mixed speech. Download is about 1.7 GB and model loading needs substantial free RAM; choose Swift on low-memory phones.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            } else if (selectedSttModel == KayAiSttModel.HINGLISH_SWIFT) {
                Text("Hinglish Swift is a compact speed-first model. For more accurate natural, fast or noisy desi Hinglish, select Hinglish Pro (Apex) above.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            val sttInstalled = sttModelManager.isInstalled(selectedSttModel)
            Text(if (sttInstalled) "Model installed on this device" else "Model not downloaded • ${selectedSttModel.estimatedSizeLabel}",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            Button(
                onClick = {
                    sttWorking = true
                    sttProgress = "Preparing model download…"
                    sttScope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                sttModelManager.download(selectedSttModel) { completed, total ->
                                    sttProgress = "Downloading: ${(completed * 100L / total.coerceAtLeast(1L)).coerceIn(0L, 100L)}%"
                                }
                            }
                            sttStatus = "${selectedSttModel.title} installed and integrity-checked."
                        } catch (failure: Exception) {
                            sttStatus = failure.message ?: "STT model download failed."
                        } finally {
                            sttWorking = false
                            sttProgress = null
                        }
                    }
                },
                enabled = !sttInstalled && !sttWorking && !sttRecording,
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (sttWorking) "Working…" else "Download selected STT model") }
            sttProgress?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                            runCatching {
                                sttRecorder.start()
                                sttRecording = true
                                sttTranscript = ""
                                sttStatus = "Listening… speak naturally, then tap Stop & transcribe."
                            }.onFailure { sttStatus = it.message ?: "Could not start STT microphone." }
                        } else sttPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    enabled = sttInstalled && !sttRecording && !sttWorking,
                    modifier = Modifier.weight(1f)
                ) { Text("Start STT") }
                OutlinedButton(
                    onClick = {
                        val wav = runCatching { sttRecorder.stop() }.getOrElse {
                            sttRecording = false
                            sttStatus = it.message ?: "Could not stop microphone."
                            return@OutlinedButton
                        }
                        sttRecording = false
                        sttWorking = true
                        sttStatus = "Recognizing offline…"
                        sttScope.launch {
                            try {
                                val result = withContext(Dispatchers.IO) {
                                    KayAiSttEngine(sttModelManager, selectedSttModel).transcribeWav(wav)
                                }
                                sttTranscript = result
                                if (autoLearning && result.isNotBlank()) learningStore.recordApprovedTranscript(result)
                                sttStatus = if (result.isBlank()) "No speech recognized. Try a clearer or longer recording." else "Transcription complete • processed locally on this device."
                            } catch (failure: Exception) {
                                sttStatus = failure.message ?: "STT transcription failed."
                            } finally {
                                wav.delete()
                                sttWorking = false
                            }
                        }
                    },
                    enabled = sttRecording && !sttWorking,
                    modifier = Modifier.weight(1f)
                ) { Text("Stop & transcribe") }
            }
            if (sttRecording) Text("Microphone active • 16 kHz mono PCM16", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
            sttTranscript.takeIf { it.isNotBlank() }?.let {
                Text("Recognized text", fontWeight = FontWeight.Medium)
                Text(it, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
            }
            sttStatus?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
            androidx.compose.material3.HorizontalDivider()
            VoiceStudioSectionTitle("Live speech detection", Icons.Outlined.Hearing)
            Text("Continuous 16 kHz microphone capture with 20 ms audio frames, adaptive energy threshold, 200 ms pre-roll and 700 ms trailing-silence segmentation. Each detected utterance is sent to the selected offline STT model automatically.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        liveVadTranscript = ""
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                            runCatching {
                                liveVad.start()
                                liveVadStatus = "Listening continuously • pause after each sentence."
                            }.onFailure { liveVadStatus = it.message ?: "Could not start live VAD." }
                        } else liveVadPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    enabled = sttInstalled && liveVadState == KayAiLiveAudioVad.State.IDLE && !sttRecording && !sttWorking,
                    modifier = Modifier.weight(1f)
                ) { Text("Start live VAD") }
                OutlinedButton(
                    onClick = {
                        runCatching { liveVad.stop() }
                            .onSuccess { liveVadStatus = "Live microphone stopped." }
                            .onFailure { liveVadStatus = it.message ?: "Could not stop live VAD." }
                        liveVadState = KayAiLiveAudioVad.State.IDLE
                    },
                    enabled = liveVadState != KayAiLiveAudioVad.State.IDLE,
                    modifier = Modifier.weight(1f)
                ) { Text("Stop") }
            }
            Text("State: ${liveVadState.name}", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
            Text(liveVadStatus, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            if (liveVadTranscript.isNotBlank()) {
                Text("Live detected transcript", fontWeight = FontWeight.Medium)
                Text(liveVadTranscript, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
            }
            androidx.compose.material3.HorizontalDivider()
            VoiceStudioSectionTitle("Your voice dataset", Icons.Outlined.School)
            Text("Apne Hindi, Hinglish aur English speech recordings import karein. Files app-private no-backup storage mein rehti hain. Import karna dataset preparation hai — isse model weights automatically train ya update nahi hote.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Text("Labeled audio samples: " + trainingSamples.count { it.transcript.isNotBlank() } + " / " + trainingSamples.size, style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(
                value = sampleTranscript, onValueChange = { sampleTranscript = it.take(2_000) },
                modifier = Modifier.fillMaxWidth(), label = { Text("Exact words spoken in next audio") },
                supportingText = { Text("Required ground-truth transcript for supervised STT dataset preparation.") },
                minLines = 2, maxLines = 4
            )
            OutlinedTextField(
                value = speakerId, onValueChange = { speakerId = it.trim().take(80) },
                modifier = Modifier.fillMaxWidth(), label = { Text("Speaker ID") },
                supportingText = { Text("Keep the same ID for one speaker across samples; use a different ID for each speaker. Needed for leakage-safe dataset splits.") },
                singleLine = true
            )
            androidx.compose.foundation.layout.Box {
                OutlinedButton(onClick = { sampleLanguageMenuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Sample language: " + when (sampleLanguage) {
                        "hindi" -> "Hindi"
                        "english" -> "English"
                        "other" -> "Other / mixed"
                        else -> "Hinglish"
                    })
                }
                DropdownMenu(expanded = sampleLanguageMenuOpen, onDismissRequest = { sampleLanguageMenuOpen = false }) {
                    listOf("hindi" to "Hindi", "hinglish" to "Hinglish", "english" to "English", "other" to "Other / mixed").forEach { item ->
                        DropdownMenuItem(text = { Text(item.second) }, onClick = {
                            sampleLanguage = item.first
                            sampleLanguageMenuOpen = false
                        })
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { samplePicker.launch(arrayOf("audio/*", "video/*")) }, enabled = sampleTranscript.isNotBlank() && speakerId.isNotBlank()) { Text("Import labeled sample") }
                TextButton(onClick = {
                    learningStore.clearAll()
                    trainingSamples = emptyList()
                    learningStatus = "Local STT dataset samples and transcript examples cleared."
                }, enabled = trainingSamples.isNotEmpty() || learningStore.learnedTranscriptCount() > 0) { Text("Clear data") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                            runCatching { sampleRecorder.start(); isRecording = true; learningStatus = "Recording 16 kHz mono audio. ${sampleRecorder.echoCancellationStatus}. Speak naturally, then stop and save." }
                                .onFailure { learningStatus = it.message ?: "Could not start microphone recording." }
                        } else recordPermission.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    enabled = !isRecording && sampleTranscript.isNotBlank() && speakerId.isNotBlank(),
                    modifier = Modifier.weight(1f)
                ) { Text("Record sample") }
                Button(
                    onClick = {
                        runCatching {
                            val wav = sampleRecorder.stop()
                            learningStore.importRecordedWav(wav, sampleTranscript, speakerId, sampleLanguage)
                        }.onSuccess {
                            isRecording = false
                            trainingSamples = learningStore.listSamples()
                            sampleTranscript = ""
                            learningStatus = "Recorded WAV saved with transcript. Audio is 16 kHz mono PCM16."
                        }.onFailure {
                            isRecording = false
                            learningStatus = it.message ?: "Could not save the recording."
                        }
                    },
                    enabled = isRecording,
                    modifier = Modifier.weight(1f)
                ) { Text("Stop & save") }
            }
            if (isRecording) {
                Text("Recording in progress • 16 kHz mono • private on-device capture", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
            }
            OutlinedButton(
                onClick = { exportPicker.launch("kayai-stt-dataset.zip") },
                enabled = trainingSamples.any { it.transcript.isNotBlank() },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Export labeled STT dataset (.zip)") }
            trainingSamples.take(6).forEach { item ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.name, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        Text("${item.sizeBytes / (1024 * 1024)} MB", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(item.transcript.ifBlank { "No transcript label" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                    }
                    TextButton(onClick = {
                        runCatching { learningStore.deleteSample(item.name) }
                            .onSuccess { trainingSamples = learningStore.listSamples(); learningStatus = "Sample deleted." }
                            .onFailure { learningStatus = it.message ?: "Could not delete sample." }
                    }) { Text("Remove") }
                }
            }
            learningStatus?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
            androidx.compose.material3.HorizontalDivider()
            VoiceStudioSectionTitle("Transcript memory", Icons.Outlined.AutoAwesome)
            Text("Optional local transcript history. Saved predictions are not ground-truth labels and do not train the speech model. Correct a transcript in the dataset section before using it as a labeled sample.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Save transcript history", fontWeight = FontWeight.Medium)
                    Text(if (autoLearning) "On • recognized text is stored locally" else "Off • no automatic transcript history", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                }
                Switch(checked = autoLearning, onCheckedChange = {
                    autoLearning = it
                    learningStore.setAutoLearningEnabled(it)
                    learningStatus = if (it) "Local transcript example collection enabled." else "Transcript example collection paused."
                })
            }
            Text("Saved transcript examples: " + learningStore.learnedTranscriptCount(), style = MaterialTheme.typography.bodySmall)
            androidx.compose.material3.HorizontalDivider()
            VoiceStudioSectionTitle("Voice personality", Icons.Outlined.Tune)
            androidx.compose.foundation.layout.Box {
                OutlinedButton(onClick = { menuOpen = true }, modifier = Modifier.fillMaxWidth()) { Text(voiceModes.firstOrNull { it.first == mode }?.second ?: "Chulbuli") }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    voiceModes.forEach { item -> DropdownMenuItem(text = { Text(item.second) }, onClick = { mode = item.first; menuOpen = false }) }
                }
            }
            VoiceStudioSectionTitle("Conversation language", Icons.Outlined.RecordVoiceOver)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("hinglish" to "Hinglish", "hindi" to "Hindi", "adaptive" to "Auto").forEach { item ->
                    OutlinedButton(onClick = { language = item.first }) { Text(if (language == item.first) "✓ " + item.second else item.second) }
                }
            }
            OutlinedTextField(value = personality, onValueChange = { personality = it.take(2000) }, modifier = Modifier.fillMaxWidth(), label = { Text("Voice character instructions") }, supportingText = { Text("Applied to Chat replies and Live Voice transcript handoff. Spoken TTS will use this profile when KayAI voice output is implemented.") }, minLines = 3, maxLines = 6)
            Button(onClick = {
                prefs.edit().putString(KayAiVoiceProfile.MODE, mode).putString(KayAiVoiceProfile.LANGUAGE, language).putString(KayAiVoiceProfile.PERSONALITY, personality.trim()).apply()
                status = "KayAI voice character saved on this phone."
            }, enabled = personality.isNotBlank()) {
                Icon(Icons.Outlined.Save, contentDescription = null)
                Spacer(Modifier.size(6.dp))
                Text("Save character")
            }
            status?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun VoiceStudioSectionTitle(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    val pulse = rememberInfiniteTransition(label = "voice-studio-icon")
    val alpha = pulse.animateFloat(initialValue = 0.62f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_150), repeatMode = RepeatMode.Reverse),
        label = "voice-studio-pulse").value
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.graphicsLayer { this.alpha = alpha })
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun NeuralVoicePicker() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Awaaz chuniye (pehli baar internet se download hogi)") }
    var busy by remember { mutableStateOf(false) }
    Text(status)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(com.kayai.assistant.voice.KayAiNeuralVoice.FEMALE to "Ladki ki awaaz",
            com.kayai.assistant.voice.KayAiNeuralVoice.MALE to "Ladke ki awaaz").forEach { (id, label) ->
            Button(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    status = try {
                        withContext(Dispatchers.IO) {
                            com.kayai.assistant.voice.KayAiNeuralVoice.download(context.applicationContext, id) {
                                status = "Downloading… ${it / 1_000_000} MB"
                            }
                        }
                        com.kayai.assistant.voice.KayAiNeuralVoice.select(context, id)
                        "$label taiyaar hai"
                    } catch (e: Exception) {
                        e.message ?: "Download fail hua"
                    }
                    busy = false
                }
            }) { Text(label) }
        }
    }
}
