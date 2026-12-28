package com.kayai.assistant.ai

import android.content.Context
import java.util.Locale

/** How the user seems right now, read from their own words before Kaya replies. */
enum class KayaUserMood {
    NEUTRAL, TIRED, HAPPY, SAD, ANGRY, AFFECTIONATE, WORRIED, PLAYFUL, CRISIS
}

/** Lightweight Hinglish/Hindi/English keyword reader for the user's current mood. */
object KayaUserMoodDetector {
    fun detect(rawText: String): KayaUserMood {
        val text = rawText.lowercase(Locale.ROOT)
        fun any(vararg words: String) = words.any { text.contains(it) }
        return when {
            any(
                "suicide", "khudkushi", "khud ko mar", "khudko mar", "marne ka man", "marne ka mann",
                "jaan dena chahta", "jaan dene ka", "jeena nahi chahta", "jeene ka man nahi",
                "zinda nahi rehna", "khatam kar dunga apne", "hurt myself", "end my life", "kill myself",
                "mar jana chahta", "marna chahta",
            ) -> KayaUserMood.CRISIS
            any("thak gaya", "thak gayi", "bahut thaka", "bahut thaki", "tired", "neend aa rahi", "sona hai", "thakan") ->
                KayaUserMood.TIRED
            any("udaas", "ro raha", "ro rahi", "akela", "lonely", "dil dukh", "rona aa raha", "sad hoon", "bahut sad") ->
                KayaUserMood.SAD
            any("fikar", "chinta", "pareshan", "tension ho rahi", "worried", "dar lag raha", "ghabra") ->
                KayaUserMood.WORRIED
            any("gussa", "bakwas", "chup karo", "pagal ho kya", "irritate", "faltu baat") -> KayaUserMood.ANGRY
            any(
                "pyaar", "miss kar raha", "miss kar rahi", "miss you", "love you", "sorry", "maaf kar",
                "man jao", "maan jao", "naraz mat ho", "gussa mat ho",
            ) -> KayaUserMood.AFFECTIONATE
            any("khush", "happy", "yay", "mast hai", "badhiya hai", "jeet gaya", "select ho gaya", "party") ->
                KayaUserMood.HAPPY
            any("haha", "joke sunao", "mazaak", "shararti", "hasi aa") -> KayaUserMood.PLAYFUL
            else -> KayaUserMood.NEUTRAL
        }
    }

    fun isCrisis(text: String): Boolean = detect(text) == KayaUserMood.CRISIS
}

data class KayaPersonaState(
    val emotion: KayAiEmotion = KayAiEmotion.NEUTRAL,
    val level: Int = 0,
)

/**
 * Keeps Kaya's mood believable across turns:
 *  - moods change gradually (max one level step, no sudden flips from a strong mood),
 *  - nakli/naraz mood manane par dheere-dheere pighalta hai (one level per kind turn),
 *  - tired/sad user ke saath awaaz dheemi, khush user ke saath thodi tez,
 *  - crisis par caring + halki raftar, aur 112 safety line (FeatureAiService lagata hai).
 * Pure logic is in [adjustPure] so it is JVM-testable; Android wrapper persists to prefs.
 */
object KayaPersonaTracker {
    private const val PREFS = "kayai_persona_state"
    private const val PROGRESS_FALLBACK = "Abhi iska actual result verify nahi ho paya."

    @Synchronized
    fun adjust(context: Context, userText: String, modelStyle: KayAiSpeechStyle): KayAiSpeechStyle {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previous = KayaPersonaState(
            emotion = runCatching {
                KayAiEmotion.valueOf(prefs.getString("emotion", KayAiEmotion.NEUTRAL.name) ?: KayAiEmotion.NEUTRAL.name)
            }.getOrDefault(KayAiEmotion.NEUTRAL),
            level = prefs.getInt("level", 0).coerceIn(0, 3),
        )
        val (next, style) = adjustPure(previous, userText, modelStyle)
        prefs.edit().putString("emotion", next.emotion.name).putInt("level", next.level).apply()
        return style
    }

    fun adjustPure(
        previous: KayaPersonaState,
        userText: String,
        modelStyle: KayAiSpeechStyle,
    ): Pair<KayaPersonaState, KayAiSpeechStyle> {
        val userMood = KayaUserMoodDetector.detect(userText)
        val targetLevel = KayAiEmotionEngine.levelForIntensity(modelStyle.intensity)
        val angryLike = previous.emotion in setOf(
            KayAiEmotion.ANGER, KayAiEmotion.FAKE_ANGER, KayAiEmotion.NARAZ, KayAiEmotion.FRUSTRATION,
        )

        val (emotion, level) = when {
            userMood == KayaUserMood.CRISIS -> KayAiEmotion.CARING to 2
            angryLike && userMood == KayaUserMood.AFFECTIONATE -> {
                val melted = (previous.level - 1).coerceAtLeast(0)
                (if (melted == 0) modelStyle.emotion else previous.emotion) to melted
            }
            previous.emotion == modelStyle.emotion -> {
                val stepped = when {
                    targetLevel > previous.level -> previous.level + 1
                    targetLevel < previous.level -> previous.level - 1
                    else -> previous.level
                }
                previous.emotion to stepped.coerceIn(0, 3)
            }
            previous.level >= 2 && modelStyle.emotion != KayAiEmotion.NEUTRAL -> {
                // Strong mood does not flip suddenly: stay and cool down one notch first.
                previous.emotion to (previous.level - 1).coerceAtLeast(1)
            }
            else -> modelStyle.emotion to targetLevel
        }

        val base = KayAiEmotionEngine.styleFor(emotion, KayAiEmotionEngine.intensityForLevel(level))
        val (rateFactor, pitchFactor) = when (userMood) {
            KayaUserMood.TIRED, KayaUserMood.SAD, KayaUserMood.WORRIED, KayaUserMood.CRISIS -> 0.93f to 0.99f
            KayaUserMood.HAPPY, KayaUserMood.PLAYFUL -> 1.04f to 1.01f
            else -> 1f to 1f
        }
        val style = base.copy(
            rate = (base.rate * rateFactor).coerceIn(0.78f, 1.42f),
            pitch = (base.pitch * pitchFactor).coerceIn(0.75f, 1.35f),
        )
        return KayaPersonaState(emotion, level) to style
    }

    /**
     * Replies carry [mood:level] only as INTERNAL metadata (parsed for voice/avatar);
     * the user-visible text never shows the tag. The model's own tag is stripped here.
     */
    fun applyTag(text: String, style: KayAiSpeechStyle): String {
        @Suppress("UNUSED_PARAMETER") val unusedStyle = style
        return KayAiEmotionEngine.stripLeadingTag(text.trim())
    }

    /**
     * Serious-moment guard: if the user sounds in danger and the reply has no emergency
     * number, append a calm 112/pas-bula-lo line. Never lectures, never guilt-trips.
     */
    fun ensureSafetyLine(text: String, userText: String): String {
        if (!KayaUserMoodDetector.isCrisis(userText)) return text
        if (text.contains("112")) return text
        val line = "Agar turant khatra hai to 112 par call karo, aur kisi apne ko paas bula lo. Main yahin hoon — pehle tum sunao, kya hua?"
        return if (text.isBlank()) line else text.trimEnd() + "\n\n" + line
    }

    /**
     * Removes sentences containing lines Kaya must never say
     * ("Main aapki kaise madad kar sakti hoon?", guilt lines like "mujhe chhod ke mat jao").
     */
    fun sanitizeForbidden(text: String): String {
        val forbidden = listOf(
            "kaise madad kar sakti hoon", "aapki madad kaise kar sakti", "main aapki seva",
            "mujhe chhod ke mat jao", "mujhe chhodkar mat jao", "chhod ke mat jana", "chhod kar mat jao",
            "bina mere jee nahi sakte", "tumhare bina main adhuri",
        )
        val lower = text.lowercase(Locale.ROOT)
        if (forbidden.none { lower.contains(it) }) return text
        val sentences = text.split(Regex("(?<=[.!?।,])\\s+|\\n+")).filter { it.isNotBlank() }
        val kept = sentences.filter { sentence ->
            val s = sentence.lowercase(Locale.ROOT)
            forbidden.none { s.contains(it) }
        }
        return kept.joinToString(" ").trim().ifBlank { "Mujhe iska sahi jawab nahi mila." }
    }

    /** Removes status narration so only a completed answer reaches the user. */
    fun sanitizeProgress(text: String): String {
        val progress = listOf(
            "ruko", "ruk jao", "ruk ja", "ek minute", "wait",
            "abhi batati hoon", "abhi batata hoon", "abhi batati hun", "abhi batata hun",
            "abhi bataungi", "abhi bataunga",
            "bata rahi hoon", "bata raha hoon", "bata rahi hun", "bata raha hun",
            "dekh rahi hoon", "dekh raha hoon", "dekh rahi hun", "dekh raha hun",
            "search kar rahi", "search kar raha", "check kar rahi", "check kar raha",
            "abhi dekh rahi", "abhi check kar rahi", "abhi check karke batati hoon",
            "abhi check karke batata hoon", "abhi check karke", "phir batati hoon", "phir batata hoon", "phir batati hun", "phir batata hun", "check karke batati",
            "check karke batata", "dekh kar batati", "dekh kar batata", "main dekh rahi",
            "i am checking", "i'm checking", "let me check", "one moment",
        )
        val sanitized = text.split(Regex("(?<=[.!?।,])\\s+|\\n+"))
            .mapNotNull { sentence ->
                var value = sentence.trim()
                val comparable = value.lowercase(Locale.ROOT).trimEnd('.', '!', '?', '।', ',').trim()
                val phrase = progress.firstOrNull {
                    comparable == it || comparable.startsWith("$it ")
                }
                if (phrase == null) value
                else {
                    val start = value.lowercase(Locale.ROOT).indexOf(phrase)
                    value.substring((start + phrase.length).coerceAtMost(value.length))
                        .trimStart(' ', ',', ':', '—', '-', '.', '!', '?', '।')
                        .takeIf { it.isNotBlank() }
                }
            }
            .joinToString(" ").trim()
        return sanitized.ifBlank { PROGRESS_FALLBACK }
    }

    /** True when the provider only acknowledged the request instead of answering it. */
    fun isProgressOnly(text: String): Boolean {
        val original = KayAiEmotionEngine.stripLeadingTag(text.trim())
        return original.isNotEmpty() && original != PROGRESS_FALLBACK &&
            sanitizeProgress(original) == PROGRESS_FALLBACK
    }
}
