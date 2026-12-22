package com.kayai.assistant

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import com.kayai.assistant.voice.KayaVoiceTrainingExporter
import com.kayai.assistant.voice.LocalVoiceLearningStore
import com.kayai.assistant.voice.SttSampleRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private object KayAiVoiceProfile {
    const val PREFS = "kayai_voice_studio"
    const val MODE = "mode"
    const val LANGUAGE = "language"
    const val PERSONALITY = "personality"
    const val DEFAULT_PERSONALITY = "Pyaari, chulbuli aur natural raho. Hindi, desi bolchaal aur Hinglish ko samjho. Serious baaton par shaant aur respectful raho. Jawab seedhe aur natural rakho."
}

private val voiceModes = listOf(
    "CHULBULI" to "Chulbuli",
    "SWEET" to "Sweet",
    "CALM" to "Calm",
    "ENERGETIC" to "Energetic",
    "PROFESSIONAL" to "Professional",
    "CUSTOM" to "Custom"
)

@Composable
internal fun VoiceStudioSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences(KayAiVoiceProfile.PREFS, android.content.Context.MODE_PRIVATE) }
    val store = remember { LocalVoiceLearningStore(context) }
    val recorder = remember { SttSampleRecorder(context) }

    var mode by remember { mutableStateOf(prefs.getString(KayAiVoiceProfile.MODE, "CHULBULI") ?: "CHULBULI") }
    var language by remember { mutableStateOf(prefs.getString(KayAiVoiceProfile.LANGUAGE, "hinglish") ?: "hinglish") }
    var personality by remember { mutableStateOf(prefs.getString(KayAiVoiceProfile.PERSONALITY, KayAiVoiceProfile.DEFAULT_PERSONALITY) ?: KayAiVoiceProfile.DEFAULT_PERSONALITY) }
    var modeMenu by remember { mutableStateOf(false) }
    var languageMenu by remember { mutableStateOf(false) }
    var sampleLanguage by remember { mutableStateOf("hinglish") }
    var sampleLanguageMenu by remember { mutableStateOf(false) }
    var sampleTranscript by remember { mutableStateOf("") }
    var speakerId by remember { mutableStateOf("speaker_01") }
    var samples by remember { mutableStateOf(store.listSamples()) }
    var recording by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var profileStatus by remember { mutableStateOf<String?>(null) }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            runCatching {
                recorder.start()
                recording = true
                status = "Recording started. Natural speed mein bolo; phir Stop & Save dabao."
            }.onFailure { status = it.message ?: "Microphone start nahi hua." }
        } else status = "Recording ke liye microphone permission chahiye."
    }
    DisposableEffect(recorder) { onDispose { recorder.cancel() } }

    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { store.importSample(uri, sampleTranscript, speakerId, sampleLanguage) }
                .onSuccess {
                    samples = store.listSamples()
                    sampleTranscript = ""
                    status = "Media sample local training workspace mein add ho gaya."
                }
                .onFailure { status = it.message ?: "Media import nahi hua." }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(30.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            VoiceStudioSectionTitle("Kaya Voice Studio", Icons.Outlined.RecordVoiceOver)
            Text(
                "Yahan koi external speech model download nahi hota. Kaya apne Hindi, desi bolchaal aur Hinglish speech corpus ke examples collect karega. Abhi ye dataset preparation hai; acoustic model weights ki actual training alag engine phase hai.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )

            VoiceStudioSectionTitle("Apna speech dataset banao", Icons.Outlined.School)
            Text(
                "Audio ya video select karo aur usme bole gaye exact words likho. Ek sample mein ek speaker aur jitna mumkin ho utna clear transcript rakho.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedTextField(
                value = sampleTranscript,
                onValueChange = { sampleTranscript = it.take(4_000) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Recording mein exact kya bola gaya?") },
                supportingText = { Text("Hindi, Hinglish, khadi boli, local words aur English words jaisa suna, waisa likho.") },
                minLines = 3,
                maxLines = 6
            )
            OutlinedTextField(
                value = speakerId,
                onValueChange = { speakerId = it.trim().take(80) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Speaker ID") },
                supportingText = { Text("Ek hi speaker ke liye har sample mein same ID rakho.") },
                singleLine = true
            )
            androidx.compose.foundation.layout.Box {
                OutlinedButton(onClick = { sampleLanguageMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Sample language: " + when (sampleLanguage) {
                        "hindi" -> "Hindi / देसी हिंदी"
                        "english" -> "English"
                        "other" -> "Other / mixed"
                        else -> "Hinglish"
                    })
                }
                DropdownMenu(expanded = sampleLanguageMenu, onDismissRequest = { sampleLanguageMenu = false }) {
                    listOf("hindi" to "Hindi / देसी हिंदी", "hinglish" to "Hinglish", "english" to "English", "other" to "Other / mixed").forEach { item ->
                        DropdownMenuItem(text = { Text(item.second) }, onClick = {
                            sampleLanguage = item.first
                            sampleLanguageMenu = false
                        })
                    }
                }
            }
            Button(
                onClick = { mediaPicker.launch(arrayOf("audio/*", "video/*")) },
                enabled = sampleTranscript.isNotBlank() && speakerId.isNotBlank() && !working && !recording,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Outlined.AudioFile, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text("Import audio / video")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                            runCatching {
                                recorder.start()
                                recording = true
                                status = "Mic recording • ab apna sentence bolo."
                            }.onFailure { status = it.message ?: "Recording start nahi hui." }
                        } else permission.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    enabled = !recording && !working && sampleTranscript.isNotBlank() && speakerId.isNotBlank(),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.Mic, contentDescription = null)
                    Spacer(Modifier.size(6.dp))
                    Text("Record")
                }
                Button(
                    onClick = {
                        runCatching {
                            val wav = recorder.stop()
                            store.importRecordedWav(wav, sampleTranscript, speakerId, sampleLanguage)
                        }.onSuccess {
                            recording = false
                            samples = store.listSamples()
                            sampleTranscript = ""
                            status = "Labeled WAV sample save ho gaya."
                        }.onFailure {
                            recording = false
                            status = it.message ?: "Recording save nahi hui."
                        }
                    },
                    enabled = recording,
                    modifier = Modifier.weight(1f)
                ) { Text("Stop & Save") }
            }
            Text("Labeled samples: ${samples.count { it.transcript.isNotBlank() }} / ${samples.size}", fontWeight = FontWeight.SemiBold)
            samples.take(8).forEach { item ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                ) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(item.name, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            Text("${item.sizeBytes / (1024 * 1024)} MB", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(item.transcript, style = MaterialTheme.typography.bodySmall, maxLines = 3)
                        }
                        TextButton(onClick = {
                            runCatching { store.deleteSample(item.name) }
                                .onSuccess { samples = store.listSamples(); status = "Sample delete ho gaya." }
                                .onFailure { status = it.message ?: "Sample delete nahi hua." }
                        }) { Text("Remove") }
                    }
                }
            }
            Button(
                onClick = {
                    working = true
                    status = "Local training files bana raha hoon…"
                    scope.launch {
                        try {
                            val paths = withContext(Dispatchers.IO) { KayaVoiceTrainingExporter.export(context, store) }
                            status = "Files save ho gayi: " + paths.joinToString(" • ")
                        } catch (failure: Exception) {
                            status = failure.message ?: "Training files export nahi hui."
                        } finally { working = false }
                    }
                },
                enabled = samples.any { it.transcript.isNotBlank() } && !working && !recording,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Outlined.FolderOpen, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text(if (working) "Preparing…" else "Save my Kaya training files")
            }
            Text(
                "Save location: Download/KayaAI/VoiceTraining/",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                "ZIP mein original media aur transcript manifest hoga. JSON file mein approved words aur phrase examples honge. Ye files inspect karne layak training artifacts hain, trained neural weights nahi.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            status?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }

            VoiceStudioSectionTitle("Voice personality", Icons.Outlined.Tune)
            androidx.compose.foundation.layout.Box {
                OutlinedButton(onClick = { modeMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(voiceModes.firstOrNull { it.first == mode }?.second ?: "Chulbuli")
                }
                DropdownMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
                    voiceModes.forEach { item ->
                        DropdownMenuItem(text = { Text(item.second) }, onClick = { mode = item.first; modeMenu = false })
                    }
                }
            }
            androidx.compose.foundation.layout.Box {
                OutlinedButton(onClick = { languageMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Conversation language: " + when (language) {
                        "hindi" -> "Hindi"
                        "adaptive" -> "Auto"
                        else -> "Hinglish"
                    })
                }
                DropdownMenu(expanded = languageMenu, onDismissRequest = { languageMenu = false }) {
                    listOf("hinglish" to "Hinglish", "hindi" to "Hindi", "adaptive" to "Auto").forEach { item ->
                        DropdownMenuItem(text = { Text(item.second) }, onClick = { language = item.first; languageMenu = false })
                    }
                }
            }
            OutlinedTextField(
                value = personality,
                onValueChange = { personality = it.take(2_000) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Kaya ka bolne ka andaaz") },
                minLines = 3,
                maxLines = 6
            )
            Button(
                onClick = {
                    prefs.edit()
                        .putString(KayAiVoiceProfile.MODE, mode)
                        .putString(KayAiVoiceProfile.LANGUAGE, language)
                        .putString(KayAiVoiceProfile.PERSONALITY, personality.trim())
                        .apply()
                    profileStatus = "Voice personality save ho gayi."
                },
                enabled = personality.isNotBlank()
            ) {
                Icon(Icons.Outlined.Save, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text("Save personality")
            }
            profileStatus?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun VoiceStudioSectionTitle(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    val pulse = rememberInfiniteTransition(label = "kaya-voice-icon")
    val alpha = pulse.animateFloat(
        initialValue = 0.68f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_200), repeatMode = RepeatMode.Reverse),
        label = "kaya-voice-pulse"
    ).value
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.graphicsLayer { this.alpha = alpha })
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
    }
}
