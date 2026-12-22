package com.kayai.assistant.voice

/**
 * Guards the hands-free conversation loop against duplicate speech callbacks and
 * stale results arriving after the user has interrupted or stopped a turn.
 *
 * This controller intentionally contains no Android APIs so its transitions can
 * be covered by local JVM unit tests.
 */
internal class KayAiConversationTurnController {
    enum class State { IDLE, LISTENING, THINKING, SPEAKING }

    data class ListeningTurn(val generation: Long)

    private var generation = 0L
    private var state = State.IDLE

    @Synchronized
    fun beginListening(): ListeningTurn {
        generation += 1
        state = State.LISTENING
        return ListeningTurn(generation)
    }

    /** Accepts exactly one non-empty final transcript for the current listening turn. */
    @Synchronized
    fun acceptFinalResult(turn: ListeningTurn, transcript: String): Boolean {
        if (turn.generation != generation || state != State.LISTENING) return false
        if (transcript.isBlank()) return false
        state = State.THINKING
        return true
    }

    @Synchronized
    fun beginThinking() {
        if (state != State.SPEAKING) state = State.THINKING
    }

    @Synchronized
    fun beginSpeaking(): Boolean {
        if (state != State.THINKING) return false
        state = State.SPEAKING
        return true
    }

    /** Completes the active speech output without invalidating the completed turn. */
    @Synchronized
    fun finishSpeaking(): Boolean {
        if (state != State.SPEAKING) return false
        state = State.IDLE
        return true
    }

    /** Interrupts any in-flight work and starts a fresh listening generation. */
    @Synchronized
    fun interruptAndListen(): ListeningTurn {
        generation += 1
        state = State.LISTENING
        return ListeningTurn(generation)
    }

    @Synchronized
    fun stop() {
        generation += 1
        state = State.IDLE
    }

    @Synchronized
    fun isCurrent(turn: ListeningTurn): Boolean = turn.generation == generation && state != State.IDLE

    @Synchronized
    fun currentState(): State = state
}
