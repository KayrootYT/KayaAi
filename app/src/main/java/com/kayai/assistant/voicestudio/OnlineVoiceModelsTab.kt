package com.kayai.assistant.voicestudio


import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.ai.KayaSarvamTts
import com.kayai.assistant.security.SecureSecretStore
import com.kayai.assistant.voice.KayaOwnTtsEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.kayai.assistant.*

@Composable
internal fun OnlineVoiceModelsTab() {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val apiClient = remember { com.kayai.assistant.ai.KayaVoiceApiClient(context) }
    val prefs = remember { context.getSharedPreferences("kaya_voice_model_selection", android.content.Context.MODE_PRIVATE) }
    var selectedStt by remember {
        mutableStateOf(
            when (com.kayai.assistant.voice.KayaSttBackend.read(context)) {
                com.kayai.assistant.voice.KayaSttBackend.KAYA_API -> "kaya_api"
                com.kayai.assistant.voice.KayaSttBackend.CLOUD -> "gemini"
                com.kayai.assistant.voice.KayaSttBackend.WHISPER -> "gemini"
                else -> "gemini"
            }
        )
    }
    var sttStatus by remember { mutableStateOf<String?>(null) }
    val voicePrefs = remember { context.getSharedPreferences(KayaOwnTtsEngine.VOICE_PREFS, android.content.Context.MODE_PRIVATE) }
    var selectedTts by remember {
        mutableStateOf(
            KayaOwnTtsEngine.resolveBackend(voicePrefs).let { backend ->
                if (backend == KayaOwnTtsEngine.VALUE_DEVICE || backend == KayaOwnTtsEngine.VALUE_OWN) KayaOwnTtsEngine.VALUE_CLOUD
                else backend
            }
        )
    }
    var ttsEnabled by remember {
        mutableStateOf(KayaOwnTtsEngine.isBackendEnabled(voicePrefs, selectedTts))
    }
    var ttsStatus by remember { mutableStateOf<String?>(null) }
    val hasGeminiKey = remember { SecureSecretStore(context).contains("gemini.api_key") }
    var hasSarvamKey by remember { mutableStateOf(SecureSecretStore(context).contains("sarvam.api_key")) }
    var sarvamKey by remember { mutableStateOf("") }
    var sarvamStatus by remember { mutableStateOf<String?>(null) }
    var sarvamWorking by remember { mutableStateOf(false) }
    var baseUrl by remember { mutableStateOf(prefs.getString("kaya_api_url_draft", "") ?: "") }
    var token by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }

    val ttsBackendLabel = when (selectedTts) {
        KayaOwnTtsEngine.VALUE_DEVICE -> "Phone Voice"
        KayaOwnTtsEngine.VALUE_CLOUD -> "Google Cloud TTS"
        KayaOwnTtsEngine.VALUE_SARVAM -> "Sarvam AI TTS"
        KayaOwnTtsEngine.VALUE_BACKEND -> "Kaya API TTS"
        else -> "Google Cloud TTS"
    }

    fun selectTtsBackend(backend: String) {
        selectedTts = backend
        ttsEnabled = KayaOwnTtsEngine.isBackendEnabled(voicePrefs, backend)
        voicePrefs.edit().putString(KayaOwnTtsEngine.KEY_BACKEND, backend).apply()
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp, strong = true) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Online Voice Engine", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("1. Sunna (STT)", fontWeight = FontWeight.SemiBold)
                Text(
                    "Ye sirf aapki awaaz ko text banata hai. Online choices: Gemini Transcribe Live (Cloud) ya Kaya API server. Offline models ke liye alag Offline Voice tab hai.",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    GlassPill(label = "Gemini Transcribe Live (Cloud)", accent = colors.primary, active = selectedStt == "gemini", onClick = {
                        selectedStt = "gemini"
                        com.kayai.assistant.voice.KayaSttBackend.write(context, com.kayai.assistant.voice.KayaSttBackend.CLOUD)
                        sttStatus = if (hasGeminiKey) "Gemini Transcribe Live STT selected. API key saved." else "Gemini Transcribe Live selected, lekin Settings mein API key save karni hai."
                    })
                    GlassPill(label = "Kaya API (Server)", accent = colors.secondary, active = selectedStt == "kaya_api", onClick = {
                        selectedStt = "kaya_api"
                        com.kayai.assistant.voice.KayaSttBackend.write(context, com.kayai.assistant.voice.KayaSttBackend.KAYA_API)
                        sttStatus = "Kaya API STT selected. Neeche server URL/token save karke health check karo (asr_ready hona chahiye)."
                    })
                }
                sttStatus?.let { Text(it, color = colors.primary, style = MaterialTheme.typography.bodySmall) }

                Text("2. Bolna (TTS)", fontWeight = FontWeight.SemiBold)
                Text(
                    "Jo engine select karoge wahi voice output use karega. Cloud, Sarvam ya Kaya API fail hone par Phone Voice fallback chalta hai (agar output ON hai). Shruti model install ya use nahi hota.",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    GlassPill(label = "Google Cloud TTS (Gemini)", accent = colors.secondary, active = selectedTts == KayaOwnTtsEngine.VALUE_CLOUD, onClick = {
                        selectTtsBackend(KayaOwnTtsEngine.VALUE_CLOUD)
                        ttsStatus = if (hasGeminiKey) "Google Cloud TTS selected." else "Google Cloud selected; pehle Settings mein Gemini API key save karo."
                    })
                    GlassPill(label = "Sarvam AI TTS", accent = colors.secondary, active = selectedTts == KayaOwnTtsEngine.VALUE_SARVAM, onClick = {
                        selectTtsBackend(KayaOwnTtsEngine.VALUE_SARVAM)
                        ttsStatus = if (hasSarvamKey) "Sarvam AI TTS selected — API key saved hai." else "Sarvam AI TTS selected; Sarvam API key save karna baaki hai."
                    })
                    GlassPill(label = "Kaya API TTS (Server)", accent = colors.secondary, active = selectedTts == KayaOwnTtsEngine.VALUE_BACKEND, onClick = {
                        selectTtsBackend(KayaOwnTtsEngine.VALUE_BACKEND)
                        ttsStatus = "Kaya API TTS selected — neeche backend connection aur tts_ready check karo."
                    })
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Voice output: $ttsBackendLabel", fontWeight = FontWeight.SemiBold)
                        Text(
                            if (ttsEnabled) "ON — Kaya isi engine se bolne ki koshish karegi."
                            else "OFF — koi engine nahi bolega; pehle ON karo.",
                            color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(
                        checked = ttsEnabled,
                        onCheckedChange = {
                            ttsEnabled = it
                            KayaOwnTtsEngine.setBackendEnabled(voicePrefs, it)
                            ttsStatus = if (it) "Voice output ON — $ttsBackendLabel active." else "Voice output OFF."
                        }
                    )
                }
                ttsStatus?.let { Text(it, color = colors.primary, style = MaterialTheme.typography.bodySmall) }
                KayaTag(
                    text = if (hasGeminiKey) "Gemini key saved" else "Gemini key missing",
                    color = if (hasGeminiKey) colors.tertiary else colors.error
                )
                Text(
                    "Gemini Transcribe Live sirf speech recognition (STT) ke liye hai — streaming WebSocket (gemini-transcribe-live-1). Iske liye internet aur saved Google API key chahiye; usage par Google billing lagu ho sakti hai. Speech output aapke chune hue TTS engine se hota hai.",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KayaIconBadge(Icons.Outlined.Key, listOf(Color(0xFF4CE3B2), Color(0xFF2FA8C9)), size = 36.dp, iconSize = 17.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Sarvam AI API key", color = colors.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("Sarvam AI • sarvam-105b-conversations", color = colors.onSurfaceVariant, fontSize = 11.sp)
                    }
                    KayaTag(if (hasSarvamKey) "Saved" else "Not set", if (hasSarvamKey) colors.tertiary else colors.onSurfaceVariant)
                }
                Text(
                    "Apni Sarvam API key paste karo. Ye Android Keystore se encrypt hokar sirf is device par rehti hai; Sarvam usage par charges lag sakte hain.",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(
                    onClick = {
                        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://dashboard.sarvam.ai/"))
                        runCatching { context.startActivity(intent) }
                            .onFailure { sarvamStatus = "Sarvam key page nahi khul paaya: ${it.message}" }
                    },
                    shape = RoundedCornerShape(16.dp)
                ) { Text("Get Sarvam API key") }
                KayaTextField(
                    value = sarvamKey,
                    onValueChange = { sarvamKey = it },
                    label = "Sarvam API key",
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    leadingIcon = Icons.Outlined.Key,
                    visualTransformation = PasswordVisualTransformation()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    KayaGradientButton(
                        text = "Save securely",
                        enabled = sarvamKey.isNotBlank() && !sarvamWorking,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            runCatching { SecureSecretStore(context).put("sarvam.api_key", sarvamKey.trim()) }
                                .onSuccess {
                                    hasSarvamKey = true; sarvamKey = ""
                                    sarvamStatus = "Sarvam API key encrypted and saved on this device."
                                }
                                .onFailure { sarvamStatus = it.message ?: "Could not save Sarvam API key." }
                        }
                    )
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                sarvamWorking = true
                                sarvamStatus = null
                                try {
                                    val candidate = sarvamKey.trim().ifBlank {
                                        SecureSecretStore(context).get("sarvam.api_key").orEmpty()
                                    }
                                    if (candidate.isBlank()) error("Pehle Sarvam API key enter ya save karo.")
                                    val reply = withContext(Dispatchers.IO) {
                                        com.kayai.assistant.ai.KayaSarvamTts.testConnection(candidate)
                                    }
                                    sarvamStatus = "Connection successful: $reply"
                                } catch (failure: Exception) {
                                    sarvamStatus = failure.message ?: "Sarvam connection test failed."
                                } finally {
                                    sarvamWorking = false
                                }
                            }
                        },
                        enabled = !sarvamWorking && (sarvamKey.isNotBlank() || hasSarvamKey),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (sarvamWorking) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        else Text("Test connection", maxLines = 1)
                    }
                }
                if (hasSarvamKey) TextButton(onClick = {
                    runCatching { SecureSecretStore(context).remove("sarvam.api_key") }
                        .onSuccess { hasSarvamKey = false; sarvamStatus = "Saved Sarvam API key removed from this device." }
                        .onFailure { sarvamStatus = it.message ?: "Could not remove Sarvam API key." }
                }) { Text("Remove saved key", color = colors.error) }
                sarvamStatus?.let {
                    Text(
                        it,
                        color = if (it.startsWith("Connection successful") || it.startsWith("Sarvam API key encrypted") ||
                            it.startsWith("Saved Sarvam API key removed")
                        ) colors.tertiary else colors.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Kaya Backend Connection", fontWeight = FontWeight.Bold)
                Text(
                    "Kaya API STT/TTS ke liye HTTPS server URL aur bearer token. Health check batayega ki server par ASR/TTS model ready hai ya nahi.",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                KayaTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it.take(300) },
                    label = "HTTPS API Base URL",
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !checking
                )
                KayaTextField(
                    value = token,
                    onValueChange = { token = it.take(256) },
                    label = "Bearer token",
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !checking,
                    visualTransformation = PasswordVisualTransformation()
                )
                KayaGradientButton(
                    text = if (checking) "Checking…" else "Save & Check Connection",
                    onClick = {
                        checking = true
                        status = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    apiClient.configure(baseUrl)
                                    if (token.isNotBlank()) apiClient.saveToken(token)
                                    apiClient.health()
                                }
                            }
                            checking = false
                            result.onSuccess { health ->
                                prefs.edit().putString("kaya_api_url_draft", baseUrl.trim()).apply()
                                token = ""
                                val asrReady = health.optBoolean("asr_ready", false)
                                val ttsReady = health.optBoolean("tts_ready", false)
                                status = "Kaya API connected • STT: ${if (asrReady) "Ready" else "Model missing"} • TTS: ${if (ttsReady) "Ready" else "Model missing"}"
                            }.onFailure { status = it.message ?: "Kaya API connection fail hua." }
                        }
                    },
                    enabled = !checking && baseUrl.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                )
                status?.let { Text(it, color = colors.primary, style = MaterialTheme.typography.bodySmall) }
                Text("Token Android Keystore-backed secure storage mein save hota hai. Token ko chat ya public repo mein share mat karna.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
