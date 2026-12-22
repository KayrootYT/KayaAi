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
        val normalized = transcript
            .lowercase()
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
        if (normalized.isEmpty() || !WAKE_PHRASE.containsMatchIn(normalized)) return false
        if (lastActivationMs != Long.MIN_VALUE &&
            (nowMs < lastActivationMs || nowMs - lastActivationMs < cooldownMs)
        ) return false
        lastActivationMs = nowMs
        return true
    }

    companion object {
        private val WAKE_PHRASE = Regex(
            "(?<![\\p{L}\\p{N}])(?:(?:hey|hi|ok|arey) )?(?:kaya|kaia|kaiya|kayaa|काया|कायआ|काय|कया)(?![\\p{L}\\p{N}])|(?<![\\p{L}\\p{N}])(?:wake ?up|वेकअप|वेक अप|जाग)(?![\\p{L}\\p{N}])"
        )
    }
}
