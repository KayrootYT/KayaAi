package com.kayai.assistant.voicestudio


import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.kayai.assistant.voice.KayaLinkImporter
import com.kayai.assistant.voice.LocalVoiceLearningStore
import com.kayai.assistant.voice.SttSampleRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import com.kayai.assistant.*

@Composable
internal fun LanguageTrainingTab(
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
    var linkChecking by remember { mutableStateOf(false) }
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
                enabled = !working && !recording && !linkBusy && !linkChecking && speakerId.isNotBlank(),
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
                    enabled = !recording && !working && !linkBusy && !linkChecking && speakerId.isNotBlank(),
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("Record Mic") }
                Button(
                    onClick = {
                        working = true
                        recording = false
                        status = "Recording save & import ho rahi hai…"
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                runCatching {
                                    val wav = recorder.stop()
                                    store.importRecordedWav(wav, transcript, speakerId, lang)
                                }
                            }
                            working = false
                            res.onSuccess {
                                transcript = ""
                                onSamplesUpdated()
                                status = "16 kHz WAV sample save ho gaya!"
                            }.onFailure { status = it.message ?: "Save fail hua." }
                        }
                    },
                    enabled = recording && !working,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("Stop & Save") }
            }
            if (recording) {
                Text(
                    "Recording… ${recordingElapsedSec / 60}:${"%02d".format(recordingElapsedSec % 60)} — bolte raho, khatam karke Stop & Save dabao. Training lambi recording ko chunks mein auto-split karegi.",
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
                            linkChecking = true
                            scope.launch {
                                linkInfoText = "Link check ho raha hai…"
                                val res = withContext(Dispatchers.IO) { runCatching { linkImporter.inspect(linkUrl) } }
                                linkChecking = false
                                res.onSuccess { info ->
                                    linkInfoText = "Type: ${info.kind.name}" +
                                        (info.title?.let { " \u2022 $it" } ?: "") +
                                        "\n${info.note}" +
                                        if (info.resolvedMediaUrl != null) "\nMedia mila \u2014 Download + Import dabao." else ""
                                }.onFailure { err -> linkInfoText = err.message }
                            }
                        },
                        enabled = linkUrl.isNotBlank() && !working && !recording && !linkChecking && !linkBusy,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp)
                    ) { Text(if (linkChecking) "Checking…" else "Link Check") }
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
                        enabled = linkUrl.isNotBlank() && speakerId.isNotBlank() && !working && !recording && !linkChecking && !linkBusy,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp)
                    ) { Text("Download + Import") }
                }
            }
            status?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
