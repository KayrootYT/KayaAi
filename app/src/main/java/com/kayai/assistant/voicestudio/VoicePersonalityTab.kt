package com.kayai.assistant.voicestudio


import android.speech.tts.TextToSpeech
import java.util.Locale
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kayai.assistant.ai.KayaCloudTts
import com.kayai.assistant.security.SecureSecretStore
import com.kayai.assistant.voice.KayaNeuralVoiceStore
import com.kayai.assistant.voice.KayaOwnTtsEngine
import com.kayai.assistant.voice.KayaVoicePlaybackProfile
import com.kayai.assistant.voice.LocalVoiceLearningStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import com.kayai.assistant.*

@Composable
internal fun VoicePersonalityTab(store: LocalVoiceLearningStore, labeledCount: Int = 0) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("kayai_voice_studio", android.content.Context.MODE_PRIVATE) }
    val featurePrefs = remember { context.getSharedPreferences("kayai_feature_data", android.content.Context.MODE_PRIVATE) }
    val ttsEngine = remember { KayaOwnTtsEngine(context) }
    val scope = rememberCoroutineScope()

    var mode by remember { mutableStateOf(prefs.getString("mode", "CHULBULI") ?: "CHULBULI") }
    var language by remember { mutableStateOf(prefs.getString("language", "hinglish") ?: "hinglish") }
    var personality by remember {
        mutableStateOf(
            prefs.getString(
                "personality",
                com.kayai.assistant.ai.KayAiVoiceProfile.DEFAULT_PERSONALITY
            ).orEmpty()
        )
    }
    var baseRate by remember { mutableFloatStateOf(prefs.getFloat(KayaOwnTtsEngine.KEY_BASE_RATE, KayaOwnTtsEngine.DEFAULT_BASE_RATE)) }
    var basePitch by remember { mutableFloatStateOf(prefs.getFloat(KayaOwnTtsEngine.KEY_BASE_PITCH, KayaOwnTtsEngine.DEFAULT_BASE_PITCH)) }
    var autoLearn by remember { mutableStateOf(store.isAutoLearningEnabled()) }
    var assistantRules by remember { mutableStateOf(featurePrefs.getString("assistant_rules", "").orEmpty()) }
    var characterProfile by remember { mutableStateOf(featurePrefs.getString("character_profile", "").orEmpty()) }
    var soulProfile by remember { mutableStateOf(featurePrefs.getString("soul_profile", "").orEmpty()) }
    var skillsProfile by remember { mutableStateOf(featurePrefs.getString("skills_profile", "").orEmpty()) }
    var modeMenu by remember { mutableStateOf(false) }
    var languageMenu by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val neuralStore = remember { KayaNeuralVoiceStore(context) }
    var neuralStatus by remember { mutableStateOf<String?>(null) }
    var neuralTrained by remember { mutableStateOf(false) }
    var neuralBusy by remember { mutableStateOf(false) }
    var neuralProgress by remember { mutableStateOf("") }
    var neuralFraction by remember { mutableFloatStateOf(0f) }
    val neuralCancel = remember { AtomicBoolean(false) }
    var ttsBackend by remember { mutableStateOf(KayaOwnTtsEngine.resolveBackend(prefs)) }
    var cloudVoiceName by remember { mutableStateOf(prefs.getString(KayaOwnTtsEngine.KEY_CLOUD_VOICE, KayaOwnTtsEngine.DEFAULT_CLOUD_VOICE) ?: KayaOwnTtsEngine.DEFAULT_CLOUD_VOICE) }
    var cloudVoiceMenu by remember { mutableStateOf(false) }
    var deviceTts by remember { mutableStateOf<TextToSpeech?>(null) }
    var deviceTtsReady by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        var engineRef: TextToSpeech? = null
        val engine = TextToSpeech(context) { result ->
            val tts = engineRef
            if (result == TextToSpeech.SUCCESS && tts != null) {
                val locale = if (language == "hindi") Locale("hi", "IN") else Locale("en", "IN")
                val availability = tts.setLanguage(locale)
                deviceTtsReady = availability >= TextToSpeech.LANG_AVAILABLE
                tts.setSpeechRate(baseRate)
                tts.setPitch(basePitch)
                if (!deviceTtsReady) {
                    status = "Device voice selected language ke liye installed nahi hai; default voice use ho sakti hai."
                }
            } else {
                deviceTtsReady = false
                status = "Device voice initialize nahi hui (TTS engine available nahi)."
            }
        }
        engineRef = engine
        deviceTts = engine
        onDispose {
            runCatching { engine.stop() }
            runCatching { engine.shutdown() }
            deviceTts = null
            deviceTtsReady = false
        }
    }
    LaunchedEffect(language, baseRate, basePitch, deviceTtsReady) {
        val engine = deviceTts ?: return@LaunchedEffect
        if (deviceTtsReady) {
            engine.setSpeechRate(baseRate)
            engine.setPitch(basePitch)
            val locale = if (language == "hindi") Locale("hi", "IN") else Locale("en", "IN")
            val availability = engine.setLanguage(locale)
            if (availability < TextToSpeech.LANG_AVAILABLE) {
                status = "Selected language voice is not installed; device default voice may be used."
            }
        }
    }
    LaunchedEffect(Unit) {
        val (desc, trained) = withContext(Dispatchers.IO) {
            neuralStore.describe() to neuralStore.hasTrainedVoice()
        }
        neuralStatus = desc
        neuralTrained = trained
    }

    DisposableEffect(ttsEngine) { onDispose { ttsEngine.release() } }

    GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            KayaCharacterPicker()
            Text("Voice Personality & Own TTS", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "Kaya ke teen voice engines hain: Kaya Own (offline formant synthesizer + tumhare dataset se train hone wali neural-prosody voice), Phone Voice (Android ka installed speech engine) aur online voices (Google Cloud / Sarvam / Kaya API). Yahan speed, pitch aur personality set hoti hai; engine aur output ON/OFF Online AI Models tab mein chunte ho. Formant voice synthetic hai (human clone nahi).",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            Text("Speed: ${"%.2f".format(Locale.US, baseRate)}x (0.80x – 1.25x)", style = MaterialTheme.typography.labelMedium)
            Slider(
                value = baseRate,
                onValueChange = { baseRate = it },
                onValueChangeFinished = { prefs.edit().putFloat(KayaOwnTtsEngine.KEY_BASE_RATE, baseRate).apply() },
                valueRange = 0.80f..1.25f
            )
            Text("Pitch: ${"%.2f".format(Locale.US, basePitch)}x (0.85x – 1.20x)", style = MaterialTheme.typography.labelMedium)
            Slider(
                value = basePitch,
                onValueChange = { basePitch = it },
                onValueChangeFinished = { prefs.edit().putFloat(KayaOwnTtsEngine.KEY_BASE_PITCH, basePitch).apply() },
                valueRange = 0.85f..1.20f
            )
            Text(
                "Test Natural Voice hamesha Phone Voice (installed speech engine) sunata hai. Test Kaya TTS aapke chune hue active voice engine se sunata hai.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    ttsEngine.stop()
                    val engine = deviceTts
                    if (engine == null || !deviceTtsReady) {
                        status = "Device voice abhi load ho rahi hai ya selected language installed nahi hai."
                    } else {
                        engine.setSpeechRate(baseRate)
                        engine.setPitch(basePitch)
                        val previewText = "Namaste! Main Kaya hoon. Kaise ho? Chalo aaj kuch achchi baatein karte hain."
                        val params = KayaVoicePlaybackProfile.resolve(prefs, null, previewText)
                        val availabilityPreview = engine.setLanguage(java.util.Locale.forLanguageTag(params.languageTag))
                        if (availabilityPreview < TextToSpeech.LANG_AVAILABLE) engine.setLanguage(java.util.Locale.getDefault())
                        engine.setSpeechRate(params.rate)
                        engine.setPitch(params.pitch)
                        val result = engine.speak(
                            previewText,
                            TextToSpeech.QUEUE_FLUSH,
                            android.os.Bundle(),
                            "kaya-natural-preview"
                        )
                        status = if (result == TextToSpeech.SUCCESS) "Natural device voice preview…" else "Device voice preview start nahi hua."
                    }
                }, Modifier.weight(1f), enabled = deviceTtsReady, shape = RoundedCornerShape(16.dp)) { Text("Test Natural Voice") }
                OutlinedButton(onClick = {
                    deviceTts?.stop()
                    val backend = KayaOwnTtsEngine.resolveBackend(prefs)
                    ttsBackend = backend
                    val previewText = "Namaste! Main Kaya hoon. Ab batao, meri awaaz kaisi lag rahi hai?"
                    if (!KayaOwnTtsEngine.isBackendEnabled(prefs, backend)) {
                        status = "Voice output Off hai — Online AI Models tab mein pehle ON karo."
                    } else if (backend == KayaOwnTtsEngine.VALUE_DEVICE) {
                        val engine = deviceTts
                        if (engine == null || !deviceTtsReady) {
                            status = "Phone Voice abhi load ho rahi hai ya selected language installed nahi hai."
                        } else {
                            engine.setSpeechRate(baseRate)
                            engine.setPitch(basePitch)
                            val params = KayaVoicePlaybackProfile.resolve(prefs, null, previewText)
                            val availabilityPreview = engine.setLanguage(Locale.forLanguageTag(params.languageTag))
                            if (availabilityPreview < TextToSpeech.LANG_AVAILABLE) engine.setLanguage(Locale.getDefault())
                            engine.setSpeechRate(params.rate)
                            engine.setPitch(params.pitch)
                            val result = engine.speak(previewText, TextToSpeech.QUEUE_FLUSH, android.os.Bundle(), "kaya-selected-preview")
                            status = if (result == TextToSpeech.SUCCESS) "Phone Voice preview…" else "Phone Voice preview start nahi hua."
                        }
                    } else if (backend == KayaOwnTtsEngine.VALUE_CLOUD) {
                        status = "Cloud voice check ho raha hai…"
                        scope.launch {
                            val probeError = withContext(Dispatchers.IO) {
                                val key = runCatching { SecureSecretStore(context).get("gemini.api_key") }.getOrNull()
                                if (key.isNullOrBlank()) {
                                    "Gemini API key saved nahi hai — Settings mein Gemini key daalo, phir cloud voice chalegi."
                                } else {
                                    KayaCloudTts.probe(cloudVoiceName, key)
                                }
                            }
                            if (probeError != null) {
                                status = "Cloud voice error: $probeError"
                            } else {
                                val ok = ttsEngine.speak(
                                    previewText,
                                    applyProfileOffset = false,
                                    finished = { status = "Cloud voice preview done." },
                                    failed = { message -> status = message }
                                )
                                status = if (ok) "Cloud voice speaking…" else "AudioTrack start nahi hua."
                            }
                        }
                    } else {
                        val ok = ttsEngine.speak(
                            previewText,
                            applyProfileOffset = false,
                            finished = { status = "Voice preview done." },
                            failed = { message -> status = message }
                        )
                        status = if (ok) "Selected voice engine speaking…" else "AudioTrack start nahi hua (backend/key check karo)."
                    }
                }, Modifier.weight(1f), shape = RoundedCornerShape(16.dp)) { Text("Test Kaya TTS") }
            }
            if (!deviceTtsReady) {
                Text(
                    "Phone Voice load ho rahi hai ya is device par available nahi hai…",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            OutlinedButton(onClick = {
                deviceTts?.stop()
                ttsEngine.stop()
                baseRate = KayaOwnTtsEngine.DEFAULT_BASE_RATE
                basePitch = KayaOwnTtsEngine.DEFAULT_BASE_PITCH
                prefs.edit()
                    .putFloat(KayaOwnTtsEngine.KEY_BASE_RATE, baseRate)
                    .putFloat(KayaOwnTtsEngine.KEY_BASE_PITCH, basePitch)
                    .apply()
                status = "Speed aur pitch default par reset ho gaye."
            }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) { Text("Stop & Reset Speed/Pitch") }
            // Provider selection is centralized in Online AI Models.
            Text(
                "Provider aur routing settings Online AI Models tab mein ek jagah manage hote hain. Yahan sirf voice personality, speed, pitch aur training controls hain.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            // ---- Neural voice training (speaker profile + prosody MLP from dataset) ----
            Text("Neural Voice (Apne Dataset Se Train Karo)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "Tumhare labeled audio samples se pitch range, bolne ki speed aur intonation (sawaal/upar-neeche sur) seekh kar awaaz tumhari awaaz jaisi pitch/lehar mein bolegi. Kam se kam 3 saaf samples chahiye; zyada samples = behtar result.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            if (labeledCount < 3) {
                Text(
                    "Neural voice training ke liye kam se kam 3 labeled samples chahiye (abhi $labeledCount hain).",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            neuralStatus?.let {
                Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
            }
            if (neuralBusy) {
                LinearProgressIndicator(progress = { neuralFraction.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                if (neuralProgress.isNotBlank()) {
                    Text(neuralProgress, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedButton(
                    onClick = { neuralCancel.set(true) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("Cancel Neural Training") }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            neuralBusy = true
                            neuralCancel.set(false)
                            neuralProgress = "Shuru ho raha hai…"
                            neuralFraction = 0f
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    runCatching {
                                        neuralStore.trainFromDataset(store, neuralCancel) { st, fr ->
                                            scope.launch(Dispatchers.Main.immediate) {
                                                neuralProgress = st
                                                neuralFraction = fr
                                            }
                                        }
                                    }
                                }
                                neuralBusy = false
                                KayaNeuralVoiceStore.invalidateCache()
                                ttsEngine.stop()
                                res.onSuccess { r ->
                                    neuralTrained = true
                                    neuralStatus = withContext(Dispatchers.IO) { neuralStore.describe() }
                                    status = "Neural voice trained! ${(r.profile.medianF0Hz).toInt()} Hz pitch, ${r.samplesUsed} samples, loss ${"%.3f".format(Locale.US, r.finalLoss)}."
                                }.onFailure { err ->
                                    neuralStatus = err.message ?: "Neural training fail hui."
                                }
                            }
                        },
                        enabled = labeledCount >= 3,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp)
                    ) { Text("Train Neural Voice") }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { neuralStore.deleteTrainedVoice() }
                                KayaNeuralVoiceStore.invalidateCache()
                                neuralTrained = false
                                neuralStatus = withContext(Dispatchers.IO) { neuralStore.describe() }
                                status = "Trained neural voice hata di gayi; default profile chalegi."
                            }
                        },
                        enabled = neuralTrained,
                        shape = RoundedCornerShape(16.dp)
                    ) { Text("Remove") }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Auto-learn my style", fontWeight = FontWeight.Medium)
                    Text("${store.learnedTranscriptCount()} saved phrases", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = autoLearn, onCheckedChange = { autoLearn = it; store.setAutoLearningEnabled(it) })
            }
            Box {
                OutlinedButton(onClick = { modeMenu = true }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                    Text("Character Mode: ${voiceModes.firstOrNull { it.first == mode }?.second ?: "Chulbuli"}")
                }
                DropdownMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
                    voiceModes.forEach { (k, label) -> DropdownMenuItem(text = { Text(label) }, onClick = {
                        mode = k
                        modeMenu = false
                    }) }
                }
            }
            Box {
                val languageOptions = listOf("hinglish" to "Hinglish", "hindi" to "Hindi", "adaptive" to "Auto")
                val languageLabel = languageOptions.firstOrNull { it.first == language }?.second ?: "Hinglish"
                OutlinedButton(onClick = { languageMenu = true }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                    Text("Reply Language: $languageLabel")
                }
                DropdownMenu(expanded = languageMenu, onDismissRequest = { languageMenu = false }) {
                    languageOptions.forEach { (k, label) ->
                        DropdownMenuItem(text = { Text(label) }, onClick = {
                            language = k
                            languageMenu = false
                        })
                    }
                }
            }
            OutlinedTextField(personality, { personality = it.take(2_000) }, Modifier.fillMaxWidth(), label = { Text("Kaya Personality") }, minLines = 2, maxLines = 4)
            Button(onClick = {
                prefs.edit().putString("mode", mode).putString("language", language).putString("personality", personality.trim()).apply()
                status = "Personality saved!"
            }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) { Text("Save Personality") }
            // Optional brain-profile overrides read by KayAiAgentRuntime.buildSystemContext.
            // These shape Chat, Voice and Overlay replies together; empty fields are ignored.
            Text("Brain Profile (Chat + Voice + Overlay)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "Yahan likhe rules aur profile har reply mein brain context ke saath jaate hain. Khaali chhodne par default behaviour chalu rehta hai; safety aur confirmation rules hamesha upar rehte hain.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedTextField(assistantRules, { assistantRules = it.take(2_000) }, Modifier.fillMaxWidth(), label = { Text("Assistant Rules") }, minLines = 2, maxLines = 4)
            OutlinedTextField(characterProfile, { characterProfile = it.take(1_500) }, Modifier.fillMaxWidth(), label = { Text("Character Profile") }, minLines = 2, maxLines = 4)
            OutlinedTextField(soulProfile, { soulProfile = it.take(1_500) }, Modifier.fillMaxWidth(), label = { Text("Soul / Values") }, minLines = 2, maxLines = 4)
            OutlinedTextField(skillsProfile, { skillsProfile = it.take(1_500) }, Modifier.fillMaxWidth(), label = { Text("Skills Profile") }, minLines = 2, maxLines = 4)
            Button(onClick = {
                featurePrefs.edit()
                    .putString("assistant_rules", assistantRules.trim())
                    .putString("character_profile", characterProfile.trim())
                    .putString("soul_profile", soulProfile.trim())
                    .putString("skills_profile", skillsProfile.trim())
                    .apply()
                status = "Brain profile saved! Chat, Voice aur Overlay par lagu ho gaya."
            }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) { Text("Save Brain Profile") }
            status?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
