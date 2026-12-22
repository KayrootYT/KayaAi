package com.kayai.assistant.ai

/**
 * Combines the selected Voice Studio character with the emotion chosen for one reply.
 * Values are Android TTS rate/pitch multipliers, not neural prosody controls.
 */
object KayAiSpeechStyleResolver {
    fun resolve(mode: String, emotion: KayAiSpeechStyle): KayAiSpeechStyle {
        val (rateOffset, pitchOffset) = when (mode.uppercase()) {
            "SWEET" -> -0.025f to 0.025f
            "CALM" -> -0.075f to -0.015f
            "ENERGETIC" -> 0.075f to 0.025f
            "PROFESSIONAL" -> -0.045f to -0.025f
            "CUSTOM" -> 0f to 0f
            else -> 0f to 0f // CHULBULI
        }
        return emotion.copy(
            rate = (emotion.rate + rateOffset).coerceIn(0.82f, 1.35f),
            pitch = (emotion.pitch + pitchOffset).coerceIn(0.82f, 1.30f)
        )
    }
}
