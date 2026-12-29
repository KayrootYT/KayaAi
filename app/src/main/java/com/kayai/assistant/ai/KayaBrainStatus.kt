package com.kayai.assistant.ai

import android.content.Context
import com.kayai.assistant.LocalSkills
import com.kayai.assistant.MayaOverlayService
import com.kayai.assistant.data.ChatStore
import com.kayai.assistant.data.MemoryStore
import com.kayai.assistant.voice.KayaModelStore
import com.kayai.assistant.voice.KayaNeuralVoiceStore

/** Snapshot of Kaya's connected "body system" — every sense/capability in one place. */
data class KayaBodyStatus(
    val hearing: String,
    val voice: String,
    val memory: String,
    val skills: String,
    val vision: String,
    val web: String,
    val orb: String,
)

/**
 * The human-body analogy, made literal in code: brain (AI provider + persona)
 * connects senses — kaan (mic + own STT model), zubaan (own TTS voice),
 * yaad (chat + memories), hunar (skills + phone actions), aankhein (screen-aware),
 * internet (web search), and the floating orb presence. [snapshot] reads the live
 * state of each; [describe] feeds it into the brain context so Kaya knows what
 * her own body can currently do, and Settings shows the same dashboard.
 */
object KayaBrainStatus {
    fun snapshot(context: Context): KayaBodyStatus {
        val app = context.applicationContext
        val modelStore = KayaModelStore(app)
        val activeModel = runCatching { modelStore.listModels().firstOrNull { it.isActive } }.getOrNull()
        val sttBackend = runCatching { com.kayai.assistant.voice.KayaSttBackend.read(app) }.getOrDefault(com.kayai.assistant.voice.KayaSttBackend.CLOUD)
        val sttLabel = when (sttBackend) {
            com.kayai.assistant.voice.KayaSttBackend.OWN -> if (activeModel != null) {
                "Kaya Offline trained model active (${activeModel.id}), ${activeModel.trainingSteps} steps"
            } else "Kaya Offline selected hai lekin koi trained + active model nahi"
            com.kayai.assistant.voice.KayaSttBackend.CLOUD -> "Gemini Transcribe Live (cloud streaming; internet + Gemini key)"
            com.kayai.assistant.voice.KayaSttBackend.WHISPER -> "Whisper Tiny Offline (on-device Voice Model)"
            com.kayai.assistant.voice.KayaSttBackend.KAYA_API -> "Kaya API server STT (health par asr_ready hona chahiye)"
            else -> "Speech-to-text backend selected"
        }
        val hearing = sttLabel
        val ownVoice = runCatching { KayaNeuralVoiceStore(app).describe() }
            .getOrDefault("Apni offline TTS awaaz (default profile)")
        val ttsPrefs = app.getSharedPreferences(com.kayai.assistant.voice.KayaOwnTtsEngine.VOICE_PREFS, Context.MODE_PRIVATE)
        val ttsBackend = runCatching { com.kayai.assistant.voice.KayaOwnTtsEngine.resolveBackend(ttsPrefs) }
            .getOrDefault(com.kayai.assistant.voice.KayaOwnTtsEngine.VALUE_DEVICE)
        val ttsEnabled = runCatching { com.kayai.assistant.voice.KayaOwnTtsEngine.isBackendEnabled(ttsPrefs, ttsBackend) }.getOrDefault(false)
        val engineLabel = when (ttsBackend) {
            com.kayai.assistant.voice.KayaOwnTtsEngine.VALUE_CLOUD -> "Google Cloud Gemini TTS (${ttsPrefs.getString(com.kayai.assistant.voice.KayaOwnTtsEngine.KEY_CLOUD_VOICE, "Kore")}) — internet par chalti hai"
            com.kayai.assistant.voice.KayaOwnTtsEngine.VALUE_SARVAM -> "Sarvam AI TTS — internet par chalti hai"
            com.kayai.assistant.voice.KayaOwnTtsEngine.VALUE_BACKEND -> "Kaya API server TTS — internet par chalti hai"
            com.kayai.assistant.voice.KayaOwnTtsEngine.VALUE_OWN -> "Kaya Own experimental voice — offline; $ownVoice"
            else -> "Phone Voice (Android installed speech engine); $ownVoice"
        }
        val voice = if (ttsEnabled) engineLabel else "Voice output OFF hai (selected: $engineLabel)"
        val chatCount = runCatching { ChatStore(app).load().size }.getOrDefault(0)
        val memoryCount = runCatching { MemoryStore(app).all().size }.getOrDefault(0)
        val memory = "$chatCount chat messages, $memoryCount saved yaadein (dono local save hain)"
        val skillCount = runCatching { LocalSkills.listSkills(app).size }.getOrDefault(0)
        val skills = "$skillCount saved skills + phone actions (call, SMS, alarm, camera, apps)"
        val screenAware = runCatching {
            val prefs = app.getSharedPreferences(com.kayai.assistant.KayAiAccessibilityService.SCREEN_AWARE_PREFS, Context.MODE_PRIVATE)
            prefs.getBoolean(com.kayai.assistant.KayAiAccessibilityService.KEY_SCREEN_AWARE, false) ||
                prefs.getBoolean(com.kayai.assistant.KayAiAccessibilityService.KEY_SCREEN_AGENT, false)
        }.getOrDefault(false)
        val vision = if (screenAware) "Screen-aware aankhein ON (accessibility se screen context milta hai)" else "Screen-aware aankhein OFF"
        val web = "Internet web search ready hai (research/latest/news par auto-search, sources jawab ke saath aate hain)"
        val orb = if (MayaOverlayService.isRunning) "Floating orb ON hai — app kholte hi banda ho jayega" else "Floating orb OFF hai"
        return KayaBodyStatus(hearing, voice, memory, skills, vision, web, orb)
    }

    fun describe(status: KayaBodyStatus): String = buildString {
        appendLine("[KAYA BODY STATUS — tumhara apna connected system, fact ke roop mein]:")
        appendLine("- Sunaai (kaan/mic + own STT): ${status.hearing}")
        appendLine("- Awaaz (zubaan/own TTS): ${status.voice}")
        appendLine("- Yaad (dimaag): ${status.memory}")
        appendLine("- Hunar (skills/actions): ${status.skills}")
        appendLine("- Aankhein (screen): ${status.vision}")
        appendLine("- Internet: ${status.web}")
        appendLine("- Floating orb: ${status.orb}")
        appendLine("Inhi connected hisso se sochkar jawab do; jo hissa band/nhai hai uska jhootha daava mat karo.")
    }
}
