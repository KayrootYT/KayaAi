package com.kayai.assistant.voice

/**
 * Filters wake-word transcripts and suppresses duplicate activations.
 * Time is injected so cooldown behavior can be tested without Android clocks.
 */
internal class KayAiWakeWordGate(
    private val cooldownMs: Long = 2_500L,
) {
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
        if (tokens.any { it in WAKE_WORDS }) return true
        return tokens.zipWithNext().any { (first, second) ->
            first in WAKE_PREFIXES && (second in WAKE_WORDS || second in PREFIX_ONLY_WORDS)
        } || tokens.zipWithNext().any { (first, second) ->
            first == "wake" && second == "up"
        }
    }

    companion object {
        private val WAKE_WORDS = setOf("kaya", "kaia", "kaiya", "kayaa", "काया", "कायआ")
        // Common Hindi/Marathi words on their own, so they need "hey"/"ok" first.
        private val PREFIX_ONLY_WORDS = setOf("काय", "कया")
        private val WAKE_PREFIXES = setOf("hey", "hi", "ok", "okay", "arey", "हे", "ओके", "अरे")
    }
}
