package com.kayai.assistant.ai

/**
 * Interprets an optional, model-authored emotion directive.
 * The directive is metadata only; it is always removed before UI/TTS output.
 */
enum class KayAiEmotion {
    NEUTRAL, JOY, SADNESS, ANGER, FRUSTRATION, EXCITEMENT, AFFECTION, PLAYFUL, JEALOUS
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
        val (rateDelta, pitchDelta) = when (emotion) {
            KayAiEmotion.JOY -> 0.08f to 0.08f
            KayAiEmotion.SADNESS -> -0.16f to -0.12f
            KayAiEmotion.ANGER -> 0.10f to 0.12f
            KayAiEmotion.FRUSTRATION -> -0.04f to 0.04f
            KayAiEmotion.EXCITEMENT -> 0.16f to 0.16f
            KayAiEmotion.AFFECTION -> -0.04f to 0.06f
            KayAiEmotion.PLAYFUL -> 0.10f to 0.10f
            KayAiEmotion.JEALOUS -> -0.02f to 0.08f
            KayAiEmotion.NEUTRAL -> 0f to 0f
        }
        return KayAiSpeechStyle(
            emotion = emotion,
            intensity = amount,
            rate = (1.12f + rateDelta * amount).coerceIn(0.82f, 1.35f),
            pitch = (1.02f + pitchDelta * amount).coerceIn(0.82f, 1.30f)
        )
    }
}
