package com.kayai.assistant

/**
 * Deterministically selects an installed offline Hindi TTS voice.
 * Quality is maximized first; latency is minimized when quality is equal.
 */
internal data class KayAiTtsVoiceCandidate(
    val id: String,
    val language: String,
    val quality: Int,
    val latency: Int,
    val requiresNetwork: Boolean
)

internal object KayAiTtsVoiceSelector {
    /** Keeps offline-only deterministic selection for strict local voice checks. */
    fun select(candidates: Iterable<KayAiTtsVoiceCandidate>): KayAiTtsVoiceCandidate? =
        candidates.asSequence()
            .filter { it.language.equals("hi", ignoreCase = true) && !it.requiresNetwork }
            .sortedWith(compareByDescending<KayAiTtsVoiceCandidate> { it.quality }
                .thenBy { it.latency }
                .thenBy { it.id })
            .firstOrNull()

    /**
     * Picks the most natural-sounding voice available on device.
     * - Honors [preferredId] when still installed and matching.
     * - Prefers higher quality voices (Google neural/network voices when [allowNetwork] is true).
     * - Falls back cleanly from the requested language (e.g. "hi") to "en" if needed.
     */
    fun selectPreferred(
        candidates: Iterable<KayAiTtsVoiceCandidate>,
        languagePrefix: String = "hi",
        preferredId: String? = null,
        allowNetwork: Boolean = true
    ): KayAiTtsVoiceCandidate? {
        val list = candidates.toList()
        if (!preferredId.isNullOrBlank()) {
            list.firstOrNull { it.id == preferredId && (allowNetwork || !it.requiresNetwork) }?.let { return it }
        }
        val filtered = list.filter { allowNetwork || !it.requiresNetwork }
        val langMatches = filtered.filter { it.language.equals(languagePrefix, ignoreCase = true) }
        val pool = langMatches.ifEmpty {
            if (!languagePrefix.equals("hi", ignoreCase = true)) {
                filtered.filter { it.language.equals("hi", ignoreCase = true) }
            } else {
                filtered.filter { it.language.equals("en", ignoreCase = true) }
            }
        }
        return pool.sortedWith(
            compareByDescending<KayAiTtsVoiceCandidate> { it.quality }
                .thenByDescending { voiceNaturalnessScore(it.id) }
                .thenBy { it.latency }
                .thenBy { it.id }
        ).firstOrNull()
    }

    /** Heuristic boost for modern Android/Google neural & high-quality Hindi/Indian voice IDs. */
    private fun voiceNaturalnessScore(id: String): Int {
        val lower = id.lowercase()
        var score = 0
        if ("neural" in lower || "wavenet" in lower || "natural" in lower) score += 40
        if ("hi-in-x-hia" in lower || "hi-in-x-hid" in lower || "hi-in-x-hie" in lower) score += 25
        if ("hi-in-x-cfn" in lower || "hi-in-x-hif" in lower) score += 18
        if ("en-in-x-ena" in lower || "en-in-x-end" in lower || "en-in-x-ene" in lower) score += 20
        if ("network" in lower) score += 10
        if ("compact" in lower || "low" in lower) score -= 20
        return score
    }
}
