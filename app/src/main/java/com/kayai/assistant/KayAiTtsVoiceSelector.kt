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
    fun select(candidates: Iterable<KayAiTtsVoiceCandidate>): KayAiTtsVoiceCandidate? =
        candidates.asSequence()
            .filter { it.language.equals("hi", ignoreCase = true) && !it.requiresNetwork }
            .sortedWith(compareByDescending<KayAiTtsVoiceCandidate> { it.quality }
                .thenBy { it.latency }
                .thenBy { it.id })
            .firstOrNull()
}
