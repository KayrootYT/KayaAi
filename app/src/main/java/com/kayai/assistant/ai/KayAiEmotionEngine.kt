package com.kayai.assistant.ai

/**
 * Interprets an optional, model-authored emotion directive.
 * The directive is metadata only; it is always removed before UI/TTS output.
 */
enum class KayAiEmotion {
    NEUTRAL, JOY, SADNESS, ANGER, FRUSTRATION, EXCITEMENT, AFFECTION, PLAYFUL, JEALOUS,
    NARAZ, SHY, CARING, TEASING, FAKE_ANGER, SURPRISE, WORRY, PRIDE, BOREDOM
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

    /** Leading persona tag every Kaya reply starts with, e.g. [happy:2] (level 0-3). */
    val LEADING_TAG = Regex("""^\s*\[([a-z_]+):([0-3](?:\.[0-9]+)?)\]\s*""", RegexOption.IGNORE_CASE)

    /**
     * Removes all internal emotion metadata from user-facing text. Older chat
     * history may contain a directive in the middle/start, so this is not
     * limited to the legacy leading tag.
     */
    fun stripLeadingTag(text: String): String =
        text
            .replace(
                Regex("""\[{1,2}\s*KAYA_EMOTION\s*:[^\r\n\]]*\]{1,2}""", RegexOption.IGNORE_CASE),
                ""
            )
            .replace(directiveLike, "")
            .replace(LEADING_TAG, "")
            .trim()

    /** Spec tag name for an emotion (used at the start of every reply). */
    fun tagName(emotion: KayAiEmotion): String = when (emotion) {
        KayAiEmotion.NEUTRAL -> "neutral"
        KayAiEmotion.JOY -> "happy"
        KayAiEmotion.SADNESS -> "sad"
        KayAiEmotion.ANGER -> "angry"
        KayAiEmotion.FRUSTRATION -> "frustrated"
        KayAiEmotion.EXCITEMENT -> "excited"
        KayAiEmotion.AFFECTION -> "love"
        KayAiEmotion.PLAYFUL -> "playful"
        KayAiEmotion.JEALOUS -> "jealous"
        KayAiEmotion.NARAZ -> "naraz"
        KayAiEmotion.SHY -> "shy"
        KayAiEmotion.CARING -> "caring"
        KayAiEmotion.TEASING -> "teasing"
        KayAiEmotion.FAKE_ANGER -> "fakeangry"
        KayAiEmotion.SURPRISE -> "surprised"
        KayAiEmotion.WORRY -> "worried"
        KayAiEmotion.PRIDE -> "proud"
        KayAiEmotion.BOREDOM -> "bored"
    }

    /** Maps a model-written tag/directive word (English or Hinglish alias) to an emotion. */
    fun emotionFromTag(raw: String): KayAiEmotion? {
        val key = raw.trim().lowercase().replace("_", "").replace(" ", "")
        return EMOTION_ALIASES[key] ?: KayAiEmotion.values().firstOrNull { it.name.lowercase() == key }
    }

    private val EMOTION_ALIASES = mapOf(
        "happy" to KayAiEmotion.JOY, "khushi" to KayAiEmotion.JOY, "khush" to KayAiEmotion.JOY,
        "joy" to KayAiEmotion.JOY, "hasi" to KayAiEmotion.PLAYFUL, "laughing" to KayAiEmotion.PLAYFUL,
        "sad" to KayAiEmotion.SADNESS, "udaas" to KayAiEmotion.SADNESS, "sadness" to KayAiEmotion.SADNESS,
        "angry" to KayAiEmotion.ANGER, "gussa" to KayAiEmotion.ANGER,
        "fakeangry" to KayAiEmotion.FAKE_ANGER, "nakligussa" to KayAiEmotion.FAKE_ANGER,
        "nakhre" to KayAiEmotion.NARAZ, "naraz" to KayAiEmotion.NARAZ,
        "excited" to KayAiEmotion.EXCITEMENT, "love" to KayAiEmotion.AFFECTION,
        "pyaar" to KayAiEmotion.AFFECTION, "affection" to KayAiEmotion.AFFECTION,
        "jalan" to KayAiEmotion.JEALOUS, "jealous" to KayAiEmotion.JEALOUS,
        "sharm" to KayAiEmotion.SHY, "shy" to KayAiEmotion.SHY,
        "hairani" to KayAiEmotion.SURPRISE, "surprised" to KayAiEmotion.SURPRISE, "surprise" to KayAiEmotion.SURPRISE,
        "fikar" to KayAiEmotion.WORRY, "worried" to KayAiEmotion.WORRY, "worry" to KayAiEmotion.WORRY,
        "garv" to KayAiEmotion.PRIDE, "proud" to KayAiEmotion.PRIDE, "pride" to KayAiEmotion.PRIDE,
        "boriyat" to KayAiEmotion.BOREDOM, "bored" to KayAiEmotion.BOREDOM, "boredom" to KayAiEmotion.BOREDOM,
        "neutral" to KayAiEmotion.NEUTRAL, "normal" to KayAiEmotion.NEUTRAL,
        "playful" to KayAiEmotion.PLAYFUL, "caring" to KayAiEmotion.CARING,
        "teasing" to KayAiEmotion.TEASING, "frustrated" to KayAiEmotion.FRUSTRATION,
    )

    fun intensityForLevel(level: Int): Float = when (level.coerceIn(0, 3)) {
        0 -> 0f; 1 -> 0.35f; 2 -> 0.65f; else -> 1f
    }

    fun levelForIntensity(intensity: Float): Int = when {
        !intensity.isFinite() || intensity <= 0.05f -> 0
        intensity <= 0.45f -> 1
        intensity <= 0.82f -> 2
        else -> 3
    }

    /**
     * Parses the first valid [[KAYA_EMOTION]] directive (preferred) or a leading
     * [mood:level] persona tag. The [[...]] directive is always stripped; a leading
     * [mood:level] tag is kept in the returned text for display (TTS strips it later).
     */
    fun interpret(response: String): KayAiEmotionResult {
        val match = directive.find(response)
        val tagMatch = LEADING_TAG.find(response)
        val directiveEmotion = match?.groupValues?.getOrNull(1)
            ?.let { emotionFromTag(it) }
        val emotion: KayAiEmotion
        val intensity: Float
        if (directiveEmotion != null) {
            emotion = directiveEmotion
            intensity = match?.groupValues?.getOrNull(2)?.toFloatOrNull()
                ?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        } else if (tagMatch != null) {
            emotion = emotionFromTag(tagMatch.groupValues[1]) ?: KayAiEmotion.NEUTRAL
            val rawLevel = tagMatch.groupValues[2].toFloatOrNull() ?: 0f
            intensity = if (rawLevel <= 1f && tagMatch.groupValues[2].contains('.')) {
                rawLevel.coerceIn(0f, 1f)
            } else {
                intensityForLevel(rawLevel.toInt())
            }
        } else {
            emotion = KayAiEmotion.NEUTRAL
            intensity = 0f
        }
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
            KayAiEmotion.FAKE_ANGER -> 0.05f to 0.05f
            KayAiEmotion.SURPRISE -> 0.06f to 0.08f
            KayAiEmotion.WORRY -> -0.06f to -0.02f
            KayAiEmotion.PRIDE -> 0.03f to 0.04f
            KayAiEmotion.BOREDOM -> -0.10f to -0.04f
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
        KayAiEmotion.FAKE_ANGER -> "Nakli Gussa"
        KayAiEmotion.SURPRISE -> "Hairan"
        KayAiEmotion.WORRY -> "Fikar"
        KayAiEmotion.PRIDE -> "Garv"
        KayAiEmotion.BOREDOM -> "Bore"
    }

    /** Visual-only mood marker; mood words are intentionally not spoken in replies. */
    fun displayIcon(emotion: KayAiEmotion): String = when (emotion) {
        KayAiEmotion.JOY, KayAiEmotion.EXCITEMENT -> "😊"
        KayAiEmotion.SADNESS -> "😔"
        KayAiEmotion.ANGER, KayAiEmotion.FAKE_ANGER -> "😠"
        KayAiEmotion.FRUSTRATION -> "😤"
        KayAiEmotion.JEALOUS -> "😒"
        KayAiEmotion.NARAZ -> "🙃"
        KayAiEmotion.AFFECTION, KayAiEmotion.CARING -> "💗"
        KayAiEmotion.PLAYFUL, KayAiEmotion.TEASING -> "😏"
        KayAiEmotion.SHY -> "☺️"
        KayAiEmotion.SURPRISE -> "😮"
        KayAiEmotion.WORRY -> "😟"
        KayAiEmotion.PRIDE -> "🙂"
        KayAiEmotion.BOREDOM -> "😑"
        KayAiEmotion.NEUTRAL -> "🙂"
    }
}
