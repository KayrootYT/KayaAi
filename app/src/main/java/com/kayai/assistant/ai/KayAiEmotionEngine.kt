package com.kayai.assistant.ai

/**
 * Interprets an optional, model-authored emotion directive.
 * The directive is metadata only; it is always removed before UI/TTS output.
 */
enum class KayAiEmotion {
    NEUTRAL, JOY, SADNESS, ANGER, FRUSTRATION, EXCITEMENT, AFFECTION, PLAYFUL, JEALOUS,
    NARAZ, SHY, CARING, TEASING
}

data class KayAiSpeechStyle(
    val emotion: KayAiEmotion,
    val intensity: Float,
    val rate: Float,
    val pitch: Float
) {
    companion object {
        val NEUTRAL = KayAiSpeechStyle(KayAiEmotion.NEUTRAL, 0f, 1.12f, 1.02f)
    }
}

data class KayAiEmotionResult(
    val text: String,
    val style: KayAiSpeechStyle
)

object KayAiEmotionEngine {
    private val directive = Regex(
        """\[\[KAYA_EMOTION:([A-Z_]+):([0-9]*\.?[0-9]+)\]\]""",
        RegexOption.IGNORE_CASE
    )
    private val directiveLike = Regex("""\[\[KAYA_EMOTION:[^\]\r\n]{0,80}\]\]""", RegexOption.IGNORE_CASE)

    /** Parses the first valid directive and strips all directive-like metadata. */
    fun interpret(response: String): KayAiEmotionResult {
        val match = directive.find(response)
        val emotion = match?.groupValues?.getOrNull(1)
            ?.uppercase()
            ?.let { value -> KayAiEmotion.values().firstOrNull { it.name == value } }
            ?: KayAiEmotion.NEUTRAL
        val intensity = match?.groupValues?.getOrNull(2)?.toFloatOrNull()
            ?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        // Strip malformed and unknown metadata too, so model formatting mistakes never leak into UI/TTS.
        val clean = response.replace(directiveLike, "").trim()
        return KayAiEmotionResult(clean, styleFor(emotion, intensity))
    }

    fun styleFor(emotion: KayAiEmotion, intensity: Float): KayAiSpeechStyle {
        val amount = intensity.coerceIn(0f, 1f)
        // Gentle, human-sounding deltas: wide enough to feel emotion, never robotic or squeaky.
        val (rateDelta, pitchDelta) = when (emotion) {
            KayAiEmotion.JOY -> 0.065f to 0.065f
            KayAiEmotion.SADNESS -> -0.125f to -0.075f
            KayAiEmotion.ANGER -> 0.085f to 0.065f
            KayAiEmotion.FRUSTRATION -> -0.045f to 0.03f
            KayAiEmotion.EXCITEMENT -> 0.11f to 0.09f
            KayAiEmotion.AFFECTION -> -0.05f to 0.045f
            KayAiEmotion.PLAYFUL -> 0.07f to 0.07f
            KayAiEmotion.JEALOUS -> -0.03f to 0.06f
            KayAiEmotion.NARAZ -> -0.09f to -0.03f
            KayAiEmotion.SHY -> -0.07f to 0.055f
            KayAiEmotion.CARING -> -0.065f to 0.025f
            KayAiEmotion.TEASING -> 0.055f to 0.075f
            KayAiEmotion.NEUTRAL -> 0f to 0f
        }
        return KayAiSpeechStyle(
            emotion = emotion,
            intensity = amount,
            rate = (1.12f + rateDelta * amount).coerceIn(0.82f, 1.35f),
            pitch = (1.02f + pitchDelta * amount).coerceIn(0.82f, 1.30f)
        )
    }

    /** Human-readable Hindi/English mood badge for UI & overlay glow. */
    fun displayLabel(emotion: KayAiEmotion): String = when (emotion) {
        KayAiEmotion.JOY -> "Happy"
        KayAiEmotion.SADNESS -> "Sad"
        KayAiEmotion.ANGER -> "Gussa"
        KayAiEmotion.FRUSTRATION -> "Irritated"
        KayAiEmotion.EXCITEMENT -> "Excited"
        KayAiEmotion.AFFECTION -> "Sweet"
        KayAiEmotion.PLAYFUL -> "Chulbuli"
        KayAiEmotion.JEALOUS -> "Jealous"
        KayAiEmotion.NARAZ -> "Naraz"
        KayAiEmotion.SHY -> "Shy"
        KayAiEmotion.CARING -> "Caring"
        KayAiEmotion.TEASING -> "Teasing"
        KayAiEmotion.NEUTRAL -> "Normal"
    }
}
