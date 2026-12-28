package com.kayai.assistant.guardian

import android.Manifest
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private val guardianRoles = listOf(
    "boss" to "Boss / Owner",
    "family" to "Family",
    "friend" to "Friend",
    "guest" to "Guest",
    "blocked" to "Blocked"
)

private fun guardianRoleLabel(role: String): String =
    guardianRoles.firstOrNull { it.first == role }?.second ?: role

@Composable
internal fun VoiceGuardianSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val modelStore = remember { GuardianModelStore(context) }
    val profileStore = remember { GuardianProfileStore(context) }

    var selectedModel by remember { mutableStateOf(GuardianAutoSettings.selectedModel(context)) }
    var autoIdentify by remember { mutableStateOf(GuardianAutoSettings.isEnabled(context)) }
    var installed by remember { mutableStateOf(modelStore.isInstalled(selectedModel)) }
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var resultText by remember { mutableStateOf<String?>(null) }
    var profileName by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("boss") }
    var roleMenu by remember { mutableStateOf(false) }
    var profiles by remember { mutableStateOf(profileStore.list(selectedModel.id)) }
    var pendingMic by remember { mutableStateOf(0) }
    var confirmDeleteModel by remember { mutableStateOf(false) }
    var confirmRemoveProfile by remember { mutableStateOf<GuardianProfile?>(null) }

    LaunchedEffect(selectedModel) {
        GuardianAutoSettings.setSelectedModel(context, selectedModel)
        installed = modelStore.isInstalled(selectedModel)
        profiles = profileStore.list(selectedModel.id)
        status = null
        resultText = null
        progress = 0f
    }

    val runEnroll: () -> Unit = {
        if (!busy && !downloading) {
            val name = profileName.trim()
            if (name.isEmpty()) {
                status = "Pehle profile ka naam likhein."
            } else if (!modelStore.isInstalled(selectedModel)) {
                status = "Pehle ${selectedModel.displayName} model download karein."
            } else {
                val model = selectedModel
                val selectedRole = role
                val seconds = model.windowSec
                busy = true
                scope.launch {
                    resultText = null
                    status = "Recording ${seconds}s… microphone ke paas naturally boliye."
                    val outcome = withContext(Dispatchers.IO) {
                        runCatching {
                            val samples = GuardianRecorder.record(context, seconds)
                            val engine = GuardianRuntime.engine(context, model)
                            val embedding = engine.embed(samples)
                                ?: error("Awaaz clear nahi mili — thoda paas aur naturally boliye.")
                            profileStore.addSample(name, selectedRole, model.id, embedding)
                            val count = profileStore.list(model.id)
                                .firstOrNull { it.name.equals(name, ignoreCase = true) }
                                ?.embeddings?.size ?: 1
                            "Voice Guardian: '$name' (${guardianRoleLabel(selectedRole)}) enroll ho gaya • samples: $count"
                        }
                    }
                    busy = false
                    outcome.onSuccess {
                        status = it
                        profiles = profileStore.list(model.id)
                    }.onFailure {
                        status = it.message ?: "Enroll fail ho gaya."
                    }
                }
            }
        }
    }

    val runIdentify: () -> Unit = {
        if (!busy && !downloading) {
            if (!modelStore.isInstalled(selectedModel)) {
                status = "Pehle ${selectedModel.displayName} model download karein."
                resultText = null
            } else {
                val model = selectedModel
                val seconds = model.windowSec
                busy = true
                scope.launch {
                    status = "Recording ${seconds}s… pehchan ke liye boliye."
                    resultText = null
                    val outcome = withContext(Dispatchers.IO) {
                        runCatching {
                            val samples = GuardianRecorder.record(context, seconds)
                            val engine = GuardianRuntime.engine(context, model)
                            val enrolled = profileStore.list(model.id)
                            if (enrolled.isEmpty()) error("Pehle koi voice profile enroll karein.")
                            val match = engine.identify(samples, enrolled)
                                ?: error("Awaaz clear nahi mili — dobara try karein.")
                            val best = match.best
                            val pct = (best.score * 100).toInt()
                            val cos = String.format(Locale.US, "%.2f", best.cosine)
                            val title = if (match.accepted) "Match: ${best.profile.name}" else "Unknown voice"
                            val extra = if (match.accepted) {
                                if (match.tie) " • close to ${match.second?.profile?.name ?: "another profile"}" else ""
                            } else {
                                " • best: ${best.profile.name}"
                            }
                            "$title • ${guardianRoleLabel(best.profile.role)} • score $pct% (cos $cos)$extra"
                        }
                    }
                    busy = false
                    outcome.onSuccess {
                        resultText = it
                        status = null
                    }.onFailure {
                        resultText = null
                        status = it.message ?: "Identify fail ho gaya."
                    }
                }
            }
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = pendingMic
        pendingMic = 0
        if (granted) {
            when (action) {
                1 -> runEnroll()
                2 -> runIdentify()
            }
        } else {
            status = "Microphone permission ke bina voice enroll/identify nahi ho sakta."
        }
    }

    fun requireMic(action: Int, block: () -> Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            block()
        } else {
            pendingMic = action
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun downloadSelected() {
        if (downloading) return
        val model = selectedModel
        downloading = true
        progress = 0f
        resultText = null
        status = "Download + SHA-256 verify ho raha hai…"
        scope.launch {
            var lastPercent = -1
            val failure = withContext(Dispatchers.IO) {
                runCatching {
                    modelStore.download(model) { p ->
                        val percent = (p * 100).toInt()
                        if (percent != lastPercent) {
                            lastPercent = percent
                            scope.launch(Dispatchers.Main) {
                                if (selectedModel == model) progress = p
                            }
                        }
                    }
                }.exceptionOrNull()
            }
            downloading = false
            installed = modelStore.isInstalled(model)
            if (installed && failure == null) {
                progress = 1f
                status = "${model.displayName} model verified aur ready hai."
            } else {
                status = failure?.message ?: "Download fail ho gaya."
            }
        }
    }

    fun deleteSelectedModel() {
        if (busy || downloading) return
        val model = selectedModel
        busy = true
        scope.launch {
            val failure = withContext(Dispatchers.IO) {
                runCatching {
                    GuardianRuntime.close()
                    modelStore.delete(model)
                    profileStore.clearModel(model.id)
                }.exceptionOrNull()
            }
            busy = false
            installed = modelStore.isInstalled(model)
            profiles = profileStore.list(model.id)
            progress = 0f
            resultText = null
            status = when {
                failure != null -> failure.message ?: "Model delete fail hua."
                !installed -> "${model.displayName} model aur uske enrolled profiles delete ho gaye."
                else -> "Model files abhi delete nahi hui — dobara try karo."
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Voice Guardian", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
        Text(
            "On-device speaker recognition — Maya jaisa Voice Guardian, KayaAI ke liye. Aap apni awaaz enroll karke check kar sakte hain ki microphone par aap hain ya koi aur.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
        val guardianReady = installed && profiles.isNotEmpty()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Live voice mein automatic pehchaan", fontWeight = FontWeight.Medium)
                Text(
                    if (guardianReady) "Har live utterance par enrolled voice profile check hogi. Match na mile to normal ASR chalta rahega."
                    else "Effective state: OFF/Inactive — pehle model download karo aur kam se kam ek profile enroll karo, tabhi ye kaam karega.",
                    color = if (guardianReady) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Switch(checked = autoIdentify, onCheckedChange = { enabled ->
                autoIdentify = enabled
                GuardianAutoSettings.setEnabled(context, enabled)
            })
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GuardianModel.values().forEach { model ->
                val selected = model == selectedModel
                if (selected) {
                    Button(
                        onClick = { selectedModel = model },
                        enabled = !downloading && !busy,
                        modifier = Modifier.weight(1f)
                    ) { Text(model.displayName) }
                } else {
                    OutlinedButton(
                        onClick = { selectedModel = model },
                        enabled = !downloading && !busy,
                        modifier = Modifier.weight(1f)
                    ) { Text(model.displayName) }
                }
            }
        }
        Text(
            selectedModel.subtitle + " • files: KAYROOT/kayavoice (Hugging Face)",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (installed) "Model: Downloaded & SHA-256 verified" else "Model: Not downloaded",
                color = if (installed) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            if (!installed) {
                Button(onClick = { downloadSelected() }, enabled = !downloading && !busy) {
                    if (downloading) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(" ${(progress * 100).toInt()}%")
                    } else {
                        Text("Download")
                    }
                }
            } else {
                OutlinedButton(
                    onClick = { confirmDeleteModel = true },
                    enabled = !downloading && !busy,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Delete model")
                }
            }
        }
        if (downloading) {
            Text(
                "Downloading + verifying… ${(progress * 100).toInt()}%",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }

        if (installed) {
            OutlinedTextField(
                value = profileName,
                onValueChange = { profileName = it.take(60) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Voice profile name (e.g. Kaya / Boss)") },
                singleLine = true,
                enabled = !busy && !downloading
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box {
                    OutlinedButton(onClick = { roleMenu = true }, enabled = !busy && !downloading) {
                        Text("Role: ${guardianRoleLabel(role)}")
                    }
                    DropdownMenu(expanded = roleMenu, onDismissRequest = { roleMenu = false }) {
                        guardianRoles.forEach { (value, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = {
                                    role = value
                                    roleMenu = false
                                }
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = { requireMic(1) { runEnroll() } },
                    enabled = !busy && !downloading && profileName.isNotBlank()
                ) {
                    Icon(Icons.Outlined.Mic, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(" Enroll (${selectedModel.windowSec}s)")
                }
                OutlinedButton(
                    onClick = { requireMic(2) { runIdentify() } },
                    enabled = !busy && !downloading && profiles.isNotEmpty()
                ) {
                    Text("Identify (${selectedModel.windowSec}s)")
                }
            }

            if (profiles.isEmpty()) {
                val otherModelCount = remember(selectedModel, profiles) {
                    runCatching { profileStore.list().count { it.modelId != selectedModel.id } }.getOrDefault(0)
                }
                Text(
                    if (otherModelCount > 0) "Is model ke liye koi profile enroll nahi hai. Doosre Guardian model mein $otherModelCount profile(s) saved hain — unhe use karne ke liye woh model select karo."
                    else "Abhi koi profile enroll nahi hai. Naam likhkar apni awaaz record karein (3s Powerful / 6s Medium).",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                profiles.forEach { profile ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(profile.name, fontWeight = FontWeight.Medium)
                            Text(
                                "${guardianRoleLabel(profile.role)} • ${profile.embeddings.size} voice sample(s) • ${profile.modelId}",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        TextButton(
                            onClick = { if (!busy && !downloading) confirmRemoveProfile = profile },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) { Text("Remove") }
                    }
                }
            }
        }

        resultText?.let {
            Text(it, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
        }
        status?.let {
            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Text(
            "Models sirf Hugging Face (KAYROOT/kayavoice) se download hote hain aur SHA-256 verify ke baad phone par rehte hain. Enrollment aur identification sab on-device hai; koi audio cloud par upload nahi hota.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall
        )
    }

    if (confirmDeleteModel) {
        val model = selectedModel
        AlertDialog(
            onDismissRequest = { confirmDeleteModel = false },
            title = { Text("Model delete karein?") },
            text = { Text("${model.displayName} model download aur uske saare enrolled voice profiles delete ho jayenge. Ye action wapas nahi hoga.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteModel = false
                    deleteSelectedModel()
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteModel = false }) { Text("Cancel") } }
        )
    }

    confirmRemoveProfile?.let { profile ->
        AlertDialog(
            onDismissRequest = { confirmRemoveProfile = null },
            title = { Text("Voice profile remove karein?") },
            text = { Text("'${profile.name}' ke saare enrolled voice samples delete ho jayenge.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemoveProfile = null
                    scope.launch {
                        withContext(Dispatchers.IO) { profileStore.delete(profile.id) }
                        profiles = profileStore.list(selectedModel.id)
                        status = "'${profile.name}' voice profile remove ho gaya."
                    }
                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmRemoveProfile = null }) { Text("Cancel") } }
        )
    }
}
