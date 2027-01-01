package com.kayai.assistant.voice

import android.content.Context

/**
 * Filters wake-word transcripts, suppresses duplicate activations, and applies
 * a user-selectable sensitivity. Time is injected so cooldown/strictness can be
 * tested without Android clocks.
 */
internal class KayAiWakeWordGate(
    private val cooldownMs: Long = 2_500L,
    private val sensitivity: Sensitivity = Sensitivity.BALANCED,
) {
    enum class Sensitivity(val label: String, val cooldownMs: Long) {
        LOW("Responsive", 1_200L),
        BALANCED("Balanced", 2_500L),
        STRICT("Strict", 3_500L),
    }

    private var lastActivationMs = Long.MIN_VALUE

    init {
        require(cooldownMs >= 0L) { "Wake-word cooldown cannot be negative." }
    }

    fun shouldActivate(transcript: String, nowMs: Long): Boolean {
        val tokens = transcript
            .lowercase()
            .split(Regex("[^\\p{L}\\p{M}\\p{N}]+"))
            .filter(String::isNotBlank)
        if (!containsWakePhrase(tokens)) return false
        if (lastActivationMs != Long.MIN_VALUE &&
            (nowMs < lastActivationMs || nowMs - lastActivationMs < cooldownMs)
        ) return false
        lastActivationMs = nowMs
        return true
    }

    private fun containsWakePhrase(tokens: List<String>): Boolean {
        val prefix = tokens.zipWithNext().any { (first, second) ->
            first in WAKE_PREFIXES && (second in WAKE_WORDS || second in PREFIX_ONLY_WORDS)
        }
        val wakeUp = tokens.zipWithNext().any { (first, second) -> first == "wake" && second == "up" }
        return when (sensitivity) {
            Sensitivity.STRICT -> prefix || wakeUp
            Sensitivity.BALANCED -> prefix || wakeUp || tokens.any { it in WAKE_WORDS }
            Sensitivity.LOW -> prefix || wakeUp || tokens.any { it in WAKE_WORDS || it in PREFIX_ONLY_WORDS }
        }
    }

    companion object {
        private const val PREFS = "kayai_voice_state"
        private const val KEY_SENSITIVITY = "wake_sensitivity"

        private val WAKE_WORDS = setOf("kaya", "kaia", "kaiya", "kayaa", "काया", "कायआ")
        // Common Hindi/Marathi words on their own, so they need "hey"/"ok" first.
        private val PREFIX_ONLY_WORDS = setOf("काय", "कया")
        private val WAKE_PREFIXES = setOf("hey", "hi", "ok", "okay", "arey", "हे", "ओके", "अरे")

        fun savedSensitivity(context: Context): Sensitivity {
            val raw = runCatching {
                context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_SENSITIVITY, Sensitivity.BALANCED.name)
            }.getOrDefault(Sensitivity.BALANCED.name)
            return runCatching { Sensitivity.valueOf(raw.orEmpty()) }.getOrDefault(Sensitivity.BALANCED)
        }

        fun saveSensitivity(context: Context, sensitivity: Sensitivity) {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_SENSITIVITY, sensitivity.name).apply()
        }

        /** Creates a gate matching the user's saved sensitivity and its cooldown. */
        fun forContext(context: Context): KayAiWakeWordGate {
            val s = savedSensitivity(context)
            return KayAiWakeWordGate(cooldownMs = s.cooldownMs, sensitivity = s)
        }
    }
}
