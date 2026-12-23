package com.kayai.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.kayai.assistant.voice.KayaVoiceTrainingExporter
import com.kayai.assistant.voice.LocalVoiceLearningStore
import com.kayai.assistant.voice.SttSampleRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private object VoiceStudioPrefs {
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
    val prefs = remember { context.getSharedPreferences(VoiceStudioPrefs.PREFS, android.content.Context.MODE_PRIVATE) }
    val store = remember { LocalVoiceLearningStore(context) }
    val recorder = remember { SttSampleRecorder(context) }
    val previewEngine = remember { VoiceEngine(context) }

    var mode by remember { mutableStateOf(prefs.getString(VoiceStudioPrefs.MODE, "CHULBULI") ?: "CHULBULI") }
    var language by remember { mutableStateOf(prefs.getString(VoiceStudioPrefs.LANGUAGE, "hinglish") ?: "hinglish") }
    var personality by remember { mutableStateOf(prefs.getString(VoiceStudioPrefs.PERSONALITY, VoiceStudioPrefs.DEFAULT_PERSONALITY) ?: VoiceStudioPrefs.DEFAULT_PERSONALITY) }
    var allowNetworkVoice by remember { mutableStateOf(prefs.getBoolean(VoiceEngine.KEY_ALLOW_NETWORK_VOICE, true)) }
    var selectedVoiceId by remember { mutableStateOf(prefs.getString(VoiceEngine.KEY_VOICE_ID, "").orEmpty()) }
    var baseRate by remember { mutableStateOf(prefs.getFloat(VoiceEngine.KEY_BASE_RATE, VoiceEngine.DEFAULT_BASE_RATE)) }
    var basePitch by remember { mutableStateOf(prefs.getFloat(VoiceEngine.KEY_BASE_PITCH, VoiceEngine.DEFAULT_BASE_PITCH)) }
    var autoLearn by remember { mutableStateOf(store.isAutoLearningEnabled()) }
    var voiceMenu by remember { mutableStateOf(false) }
    var installedVoices by remember { mutableStateOf<List<VoiceEngine.InstalledVoiceOption>>(emptyList()) }
    var voiceTestStatus by remember { mutableStateOf<String?>(null) }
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
    var editingSample by remember { mutableStateOf<LocalVoiceLearningStore.Sample?>(null) }

    DisposableEffect(previewEngine) { onDispose { previewEngine.release() } }
    DisposableEffect(recorder) { onDispose { recorder.cancel() } }

    fun startRecordingNow() {
        runCatching {
            recorder.start()
            recording = true
            status = "Recording chalu hai… natural speed mein bolo, phir 'Stop & Save' dabao."
        }.onFailure {
            recording = false
            status = it.message ?: "Microphone start nahi hua."
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecordingNow()
        else status = "Recording ke liye microphone permission chahiye."
    }

    // Use */* so every Android file manager / DocumentsUI can open; the store validates audio/video.
    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            working = true
            status = "Media import ho raha hai…"
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        runCatching {
                            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        store.importSample(uri, sampleTranscript, speakerId, sampleLanguage)
                    }
                }
                working = false
                result.onSuccess { sample ->
                    samples = store.listSamples()
                    if (sampleTranscript.isBlank()) {
                        editingSample = sample
                        status = "Media save ho gaya! Ab is sample ke exact words add karo."
                    } else {
                        sampleTranscript = ""
                        status = "Media sample local training workspace mein add ho gaya."
                    }
                }.onFailure { status = it.message ?: "Media import nahi hua." }
            }
        }
    }

    fun stopAndSaveRecording() {
        working = true
        status = "Recording save ho rahi hai…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val wav = recorder.stop()
                    store.importRecordedWav(wav, sampleTranscript, speakerId, sampleLanguage)
                }
            }
            working = false
            recording = false
            result.onSuccess { sample ->
                samples = store.listSamples()
                if (sampleTranscript.isBlank()) {
                    editingSample = sample
                    status = "Recording save ho gayi! Ab is sample ke exact words add karo."
                } else {
                    sampleTranscript = ""
                    status = "Labeled WAV sample save ho gaya."
                }
            }.onFailure { status = it.message ?: "Recording save nahi hui." }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        GlassCard(Modifier.fillMaxWidth(), corner = 28.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                VoiceStudioSectionTitle("Natural Human Voice", Icons.Outlined.RecordVoiceOver)
                Text(
                    "Agar awaaz robotic lag rahi hai to phone ki best Hindi neural voice chuno, speed aur pitch adjust karo, aur sunke test karo.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Natural neural voice (online allowed)", fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
                        Text("Google TTS ki natural HD Hindi voice use karega", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                    }
                    Switch(
                        checked = allowNetworkVoice,
                        onCheckedChange = { enabled ->
                            allowNetworkVoice = enabled
                            prefs.edit().putBoolean(VoiceEngine.KEY_ALLOW_NETWORK_VOICE, enabled).apply()
                        }
                    )
                }
                Box {
                    val currentLabel = installedVoices.firstOrNull { it.id == selectedVoiceId }?.label
                        ?: if (selectedVoiceId.isBlank()) "Auto-select best Hindi voice" else "Voice: ${selectedVoiceId.substringAfterLast('-')}"
                    OutlinedButton(
                        onClick = {
                            installedVoices = previewEngine.availableVoices()
                            voiceMenu = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp)
                    ) { Text(currentLabel, maxLines = 1) }
                    DropdownMenu(expanded = voiceMenu, onDismissRequest = { voiceMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Auto-select best Hindi voice") },
                            onClick = {
                                selectedVoiceId = ""
                                prefs.edit().remove(VoiceEngine.KEY_VOICE_ID).apply()
                                voiceMenu = false
                            }
                        )
                        installedVoices.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                onClick = {
                                    selectedVoiceId = option.id
                                    prefs.edit().putString(VoiceEngine.KEY_VOICE_ID, option.id).apply()
                                    voiceMenu = false
                                }
                            )
                        }
                    }
                }
                Column {
                    Text("Bolne ki speed: ${"%.2f".format(baseRate)}x", style = MaterialTheme.typography.labelMedium)
                    Slider(
                        value = baseRate,
                        onValueChange = { baseRate = it },
                        onValueChangeFinished = { prefs.edit().putFloat(VoiceEngine.KEY_BASE_RATE, baseRate).apply() },
                        valueRange = 0.80f..1.25f
                    )
                    Text("Awaaz ka pitch: ${"%.2f".format(basePitch)}x", style = MaterialTheme.typography.labelMedium)
                    Slider(
                        value = basePitch,
                        onValueChange = { basePitch = it },
                        onValueChangeFinished = { prefs.edit().putFloat(VoiceEngine.KEY_BASE_PITCH, basePitch).apply() },
                        valueRange = 0.85f..1.20f
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val started = previewEngine.speak("Namaste! Main Kaya hoon. Ab batao, meri awaaz kaisi lag rahi hai?") {
                                voiceTestStatus = "Preview complete."
                            }
                            voiceTestStatus = if (started) "Bol rahi hoon…" else "Voice engine start ho raha hai, ek second baad try karo."
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(18.dp)
                    ) { Text("Test voice") }
                    OutlinedButton(
                        onClick = {
                            baseRate = VoiceEngine.DEFAULT_BASE_RATE
                            basePitch = VoiceEngine.DEFAULT_BASE_PITCH
                            selectedVoiceId = ""
                            allowNetworkVoice = true
                            prefs.edit()
                                .putFloat(VoiceEngine.KEY_BASE_RATE, baseRate)
                                .putFloat(VoiceEngine.KEY_BASE_PITCH, basePitch)
                                .putBoolean(VoiceEngine.KEY_ALLOW_NETWORK_VOICE, true)
                                .remove(VoiceEngine.KEY_VOICE_ID)
                                .apply()
                            voiceTestStatus = "Natural defaults reset ho gaye."
                        },
                        shape = RoundedCornerShape(18.dp)
                    ) { Text("Reset") }
                }
                voiceTestStatus?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Auto-learn my style", fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
                        Text("Tumhare baat karne ke tareeke se seekhegi (${store.learnedTranscriptCount()} saved)", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                    }
                    Switch(
                        checked = autoLearn,
                        onCheckedChange = { enabled ->
                            autoLearn = enabled
                            store.setAutoLearningEnabled(enabled)
                        }
                    )
                }
            }
        }

        GlassCard(Modifier.fillMaxWidth(), corner = 28.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                VoiceStudioSectionTitle("Kaya Voice Studio", Icons.Outlined.School)
                Text(
                    "Apni awaaz ki recording ya koi audio/video import karo, phir exact words likho taaki Kaya ki Hindi/Hinglish voice aur natural ho jaye.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            if (!recording) {
                                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                    startRecordingNow()
                                } else {
                                    permission.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        },
                        enabled = !recording && !working,
                        modifier = Modifier.weight(1f).height(52.dp),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Icon(Icons.Outlined.Mic, contentDescription = null, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.size(7.dp))
                        Text("Record", fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = { mediaPicker.launch(arrayOf("*/*")) },
                        enabled = !recording && !working,
                        modifier = Modifier.weight(1f).height(52.dp),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Icon(Icons.Outlined.AudioFile, contentDescription = null, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.size(7.dp))
                        Text("Import", fontWeight = FontWeight.SemiBold)
                    }
                }
                Text(
                    "Import audio / video: koi bhi audio ya video file chuno (mp3, wav, m4a, mp4, opus waghera).",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall
                )

                if (recording) {
                    Button(
                        onClick = { stopAndSaveRecording() },
                        enabled = !working,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        )
                    ) {
                        Text(if (working) "Saving…" else "● Stop & Save recording", fontWeight = FontWeight.Bold)
                    }
                    Text(
                        "Recording chal rahi hai… ab sentence bolo aur Stop & Save dabao. Transcript baad mein bhi add kar sakte ho.",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelSmall
                    )
                }

                OutlinedTextField(
                    value = sampleTranscript,
                    onValueChange = { sampleTranscript = it.take(4_000) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Exact transcript (optional abhi)") },
                    supportingText = { Text("Recording/import ke baad bhi add ya edit kar sakte ho. Jaisa suna, waisa likho.") },
                    minLines = 2,
                    maxLines = 5
                )
                OutlinedTextField(
                    value = speakerId,
                    onValueChange = { speakerId = it.trim().take(80) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Speaker ID") },
                    supportingText = { Text("Ek hi speaker ke liye har sample mein same ID rakho.") },
                    singleLine = true
                )
                Box {
                    OutlinedButton(onClick = { sampleLanguageMenu = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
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

                Text(
                    "Saved samples: ${samples.count { it.transcript.isNotBlank() }} labeled / ${samples.size} total",
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodyMedium
                )
                if (samples.isEmpty()) {
                    Text(
                        "Abhi koi sample nahi hai. Upar 'Record' ya 'Import' dabao.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                samples.take(10).forEach { item ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    item.name.take(22) + if (item.name.length > 22) "…" else "",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                                Text(
                                    "${formatSize(item.sizeBytes)} • " + (if (item.transcript.isBlank()) "Transcript pending" else "Labeled"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (item.transcript.isBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    if (item.transcript.isBlank()) "Exact words add karo" else item.transcript,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 3
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                TextButton(onClick = { editingSample = item }) {
                                    Text(if (item.transcript.isBlank()) "Add words" else "Edit")
                                }
                                TextButton(onClick = {
                                    runCatching { store.deleteSample(item.name) }
                                        .onSuccess { samples = store.listSamples(); status = "Sample delete ho gaya." }
                                        .onFailure { status = it.message ?: "Sample delete nahi hua." }
                                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }

                Button(
                    onClick = {
                        working = true
                        status = "Local training files bana raha hoon…"
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { KayaVoiceTrainingExporter.export(context, store) }
                            }
                            working = false
                            result.onSuccess { paths ->
                                status = "Files save ho gayi: " + paths.joinToString(" • ")
                            }.onFailure {
                                status = it.message ?: "Training files export nahi hui."
                            }
                        }
                    },
                    enabled = samples.any { it.transcript.isNotBlank() } && !working && !recording,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(if (working) "Preparing…" else "Save my Kaya training files")
                }
                OutlinedButton(
                    onClick = {
                        val opened = KayaVoiceTrainingExporter.openFolder(context)
                        if (!opened) {
                            Toast.makeText(context, "Folder kholo: Download/KayaAI/VoiceTraining", Toast.LENGTH_LONG).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("Open export folder")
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
            }
        }

        GlassCard(Modifier.fillMaxWidth(), corner = 28.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                VoiceStudioSectionTitle("Voice personality", Icons.Outlined.Tune)
                Box {
                    OutlinedButton(onClick = { modeMenu = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                        Text(voiceModes.firstOrNull { it.first == mode }?.second ?: "Chulbuli")
                    }
                    DropdownMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
                        voiceModes.forEach { item ->
                            DropdownMenuItem(text = { Text(item.second) }, onClick = { mode = item.first; modeMenu = false })
                        }
                    }
                }
                Box {
                    OutlinedButton(onClick = { languageMenu = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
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
                            .putString(VoiceStudioPrefs.MODE, mode)
                            .putString(VoiceStudioPrefs.LANGUAGE, language)
                            .putString(VoiceStudioPrefs.PERSONALITY, personality.trim())
                            .apply()
                        profileStatus = "Voice personality save ho gayi."
                    },
                    enabled = personality.isNotBlank(),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("Save personality")
                }
                profileStatus?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }

    editingSample?.let { sample ->
        TranscriptDialog(
            sample = sample,
            onDismiss = { editingSample = null },
            onSave = { text ->
                runCatching { store.updateSampleTranscript(sample.name, text) }
                    .onSuccess {
                        samples = store.listSamples()
                        editingSample = null
                        status = "Transcript save ho gaya."
                    }
                    .onFailure { status = it.message ?: "Transcript save nahi hua." }
            }
        )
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
private fun VoiceStudioSectionTitle(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            Modifier.size(34.dp).background(
                MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                RoundedCornerShape(12.dp)
            ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(19.dp)
            )
        }
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
