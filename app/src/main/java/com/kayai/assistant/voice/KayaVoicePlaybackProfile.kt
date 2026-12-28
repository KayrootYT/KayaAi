package com.kayai.assistant.voice

import android.content.SharedPreferences
import com.kayai.assistant.ai.KayAiSpeechStyle
import com.kayai.assistant.ai.KayAiSpeechStyleResolver

/**
 * Bridges the Voice Personality screen settings (speed, pitch, character mode,
 * reply language, AI character) into every live speech path, including the
 * Android device-TTS fallback used by the live voice session and overlay.
 */
object KayaVoicePlaybackProfile {
    data class Params(
        val rate: Float,
        val pitch: Float,
        val languageTag: String,
    )

    fun resolve(
        prefs: SharedPreferences,
        emotion: KayAiSpeechStyle? = null,
        text: String = "",
    ): Params = compute(
        mode = prefs.getString("mode", "CHULBULI") ?: "CHULBULI",
        language = prefs.getString("language", "hinglish") ?: "hinglish",
        baseRate = prefs.getFloat(KayaOwnTtsEngine.KEY_BASE_RATE, KayaOwnTtsEngine.DEFAULT_BASE_RATE),
        basePitch = prefs.getFloat(KayaOwnTtsEngine.KEY_BASE_PITCH, KayaOwnTtsEngine.DEFAULT_BASE_PITCH),
        characterMale = prefs.getString("avatar_character", "FEMALE") == "MALE",
        emotion = emotion,
        text = text,
    )

    fun compute(
        mode: String,
        language: String,
        baseRate: Float,
        basePitch: Float,
        characterMale: Boolean,
        emotion: KayAiSpeechStyle? = null,
        text: String = "",
    ): Params {
        val style = KayAiSpeechStyleResolver.resolve(mode, emotion ?: KayAiSpeechStyle.NEUTRAL)
        val relativeRate = (style.rate / KayAiSpeechStyle.NEUTRAL.rate)
            .takeIf { it.isFinite() }?.coerceIn(0.72f, 1.38f) ?: 1f
        val relativePitch = (style.pitch / KayAiSpeechStyle.NEUTRAL.pitch)
            .takeIf { it.isFinite() }?.coerceIn(0.75f, 1.32f) ?: 1f
        val malePitchFactor = if (characterMale) 0.88f else 1f
        val rate = (baseRate.takeIf { it.isFinite() }?.coerceIn(0.80f, 1.25f) ?: KayaOwnTtsEngine.DEFAULT_BASE_RATE) * relativeRate
        val pitch = (basePitch.takeIf { it.isFinite() }?.coerceIn(0.85f, 1.20f) ?: KayaOwnTtsEngine.DEFAULT_BASE_PITCH) * relativePitch * malePitchFactor
        val hasDevanagari = text.any { it.code in 0x0900..0x097F }
        val languageTag = when {
            language.equals("hindi", ignoreCase = true) || hasDevanagari -> "hi-IN"
            else -> "en-IN"
        }
        return Params(
            rate = rate.coerceIn(0.5f, 2f),
            pitch = pitch.coerceIn(0.5f, 2f),
            languageTag = languageTag,
        )
    }
}
