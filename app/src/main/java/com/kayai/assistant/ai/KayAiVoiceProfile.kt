package com.kayai.assistant.ai

import android.content.Context

/**
 * Shared Voice Studio profile loader used by text Chat and voice-transcript handoff.
 * These settings affect response wording; they do not synthesize audio.
 */
object KayAiVoiceProfile {
    private const val PREFS = "kayai_voice_studio"
    private const val DEFAULT_PERSONALITY =
        "Pyaari, chulbuli, thodi shararti aur natural raho. Kabhi-kabhi halki masti karo, lekin serious ya sensitive baaton par samajhdaar, respectful aur shaant raho. User ki baat dhyan se suno; overacting ya forced jokes mat karo."

    fun instructions(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return buildInstructions(
            mode = prefs.getString("mode", "CHULBULI") ?: "CHULBULI",
            language = prefs.getString("language", "hinglish") ?: "hinglish",
            personality = prefs.getString("personality", DEFAULT_PERSONALITY) ?: DEFAULT_PERSONALITY,
        )
    }

    fun speechStyle(context: Context, emotion: KayAiSpeechStyle): KayAiSpeechStyle {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val mode = prefs.getString("mode", "CHULBULI") ?: "CHULBULI"
        return KayAiSpeechStyleResolver.resolve(mode, emotion)
    }

    internal fun buildInstructions(mode: String, language: String, personality: String): String {
        val modeStyle = when (mode) {
            "SWEET" -> "Be warm, gentle and reassuring while staying respectful. Avoid overdoing emojis."
            "CALM" -> "Speak calmly, patiently and soothingly. Avoid exaggerated excitement."
            "ENERGETIC" -> "Be upbeat, lively and optimistic without shouting or distracting the user."
            "PROFESSIONAL" -> "Be composed, precise, mature and helpful. Avoid teasing and unnecessary jokes."
            "CUSTOM" -> "Follow the custom personality instructions supplied below."
            else -> "Be naturally bubbly, playful, witty and sweet, with light harmless teasing when appropriate. Be sensible and serious for important topics; never force jokes."
        }
        val languageStyle = when (language) {
            "hindi" -> "Reply in natural Hindi using Devanagari script. Keep technical terms, product names and common English phrases in Latin script."
            "adaptive" -> "Mirror the user's language and script naturally. Use Hindi when the user speaks Hindi, English when they speak English, and a natural mix when they code-switch."
            else -> "Use natural Indian Hinglish, not stiff translation. Write Hindi words in Devanagari and English words in Latin script; keep the sentence conversational and code-switched."
        }
        val custom = personality.trim().take(2_000)
        val shouldAppendCustom = custom.isNotBlank() && (mode == "CUSTOM" || custom != DEFAULT_PERSONALITY)
        return buildString {
            append(modeStyle)
            append(' ')
            append(languageStyle)
            append(" Speak like a warm, real person in a phone call: short natural sentences, natural pauses, no robotic list-dumping or newsreader tone.")
            if (shouldAppendCustom) {
                append(" Additional Voice Studio personality instructions: ")
                append(custom)
            }
        }
    }
}
