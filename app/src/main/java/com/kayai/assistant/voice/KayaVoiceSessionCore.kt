package com.kayai.assistant.voice

/**
 * Shared hands-free voice state machine used by the in-app Jarvis screen, the floating
 * overlay service and the wake-word service.
 *
 * All transitions are generation-guarded so stale recognition callbacks, stale AI responses
 * and stale TTS completions can never mutate a newer conversation turn. No Android APIs are
 * used here so every transition is covered by local JVM unit tests.
 */
enum class KayaVoiceState { IDLE, LISTENING, THINKING, SPEAKING, INTERRUPTED, ERROR }

data class KayaVoiceTurn(val id: Long)

class KayaVoiceSessionCore {
    private var generation = 0L
    private var state = KayaVoiceState.IDLE

    @Synchronized
    fun state(): KayaVoiceState = state

    @Synchronized
    fun currentTurn(): KayaVoiceTurn? =
        if (state == KayaVoiceState.IDLE || state == KayaVoiceState.ERROR) null else KayaVoiceTurn(generation)

    @Synchronized
    fun isCurrent(turn: KayaVoiceTurn): Boolean =
        turn.id == generation && state != KayaVoiceState.IDLE && state != KayaVoiceState.ERROR

    /** Opens a fresh microphone turn; any older callback becomes stale. */
    @Synchronized
    fun startListening(): KayaVoiceTurn {
        generation += 1
        state = KayaVoiceState.LISTENING
        return KayaVoiceTurn(generation)
    }

    /**
     * Explicit interruption: invalidates every in-flight callback (STT, AI, TTS) and moves to
     * [KayaVoiceState.INTERRUPTED]. Callers then open a new listening turn with
     * [listenAfterInterrupt]. Returns the turn that was interrupted (or null if idle).
     */
    @Synchronized
    fun interrupt(): KayaVoiceTurn? {
        val previous = if (state == KayaVoiceState.IDLE) null else KayaVoiceTurn(generation)
        generation += 1
        state = KayaVoiceState.INTERRUPTED
        return previous
    }

    @Synchronized
    fun listenAfterInterrupt(): KayaVoiceTurn {
        generation += 1
        state = KayaVoiceState.LISTENING
        return KayaVoiceTurn(generation)
    }

    /** Accepts exactly one non-blank final transcript for the active listening turn. */
    @Synchronized
    fun acceptFinalTranscript(turn: KayaVoiceTurn, transcript: String): Boolean {
        if (turn.id != generation || state != KayaVoiceState.LISTENING) return false
        if (transcript.isBlank()) return false
        state = KayaVoiceState.THINKING
        return true
    }

    /** Accepts an AI answer only for the still-current thinking turn. */
    @Synchronized
    fun acceptAiResult(turn: KayaVoiceTurn, text: String): Boolean {
        if (turn.id != generation || state != KayaVoiceState.THINKING) return false
        if (text.isBlank()) return false
        state = KayaVoiceState.SPEAKING
        return true
    }

    /** Marks the current speaking turn as finished. Returns false for stale TTS callbacks. */
    @Synchronized
    fun finishSpeaking(turn: KayaVoiceTurn): Boolean {
        if (turn.id != generation || state != KayaVoiceState.SPEAKING) return false
        state = KayaVoiceState.IDLE
        return true
    }

    @Synchronized
    fun onListeningTimeout(turn: KayaVoiceTurn): Boolean {
        if (turn.id != generation || state != KayaVoiceState.LISTENING) return false
        generation += 1
        state = KayaVoiceState.IDLE
        return true
    }

    /** Stops listening / thinking / speaking and returns the previous turn if any. */
    @Synchronized
    fun stop(): KayaVoiceTurn? {
        val previous = if (state == KayaVoiceState.IDLE) null else KayaVoiceTurn(generation)
        generation += 1
        state = KayaVoiceState.IDLE
        return previous
    }

    /** Enters the explicit error state and invalidates every pending callback. */
    @Synchronized
    fun fail(): KayaVoiceTurn? {
        val previous = if (state == KayaVoiceState.IDLE) null else KayaVoiceTurn(generation)
        generation += 1
        state = KayaVoiceState.ERROR
        return previous
    }

    @Synchronized
    fun clearError(): Boolean {
        if (state != KayaVoiceState.ERROR) return false
        state = KayaVoiceState.IDLE
        return true
    }
}

enum class KayaMicTapAction { START_LISTENING, STOP, INTERRUPT_AND_LISTEN, IGNORED }

/**
 * Resolves a microphone tap from the current state and debounces rapid double taps so the
 * mic is never opened/closed twice in a row by an accidental double tap.
 */
class KayaMicTapPolicy(private val debounceMs: Long = 350L) {
    private var lastTapAtMs: Long? = null

    init {
        require(debounceMs >= 0L) { "Debounce cannot be negative." }
    }

    @Synchronized
    fun decide(state: KayaVoiceState, nowMs: Long): KayaMicTapAction {
        val previous = lastTapAtMs
        if (previous != null && nowMs >= previous && nowMs - previous < debounceMs) {
            return KayaMicTapAction.IGNORED
        }
        lastTapAtMs = nowMs
        return when (state) {
            KayaVoiceState.IDLE, KayaVoiceState.ERROR -> KayaMicTapAction.START_LISTENING
            KayaVoiceState.LISTENING -> KayaMicTapAction.STOP
            KayaVoiceState.THINKING, KayaVoiceState.SPEAKING, KayaVoiceState.INTERRUPTED ->
                KayaMicTapAction.INTERRUPT_AND_LISTEN
        }
    }

    @Synchronized
    fun reset() {
        lastTapAtMs = null
    }
}

/**
 * Wake-word + armed-window policy shared by the overlay and wake-word service.
 * Time is injected so arming/expiry can be unit-tested without Android clocks.
 */
class KayaOverlayWakeGate(
    private val autoArmMs: Long = 12_000L,
    private val confirmArmMs: Long = 25_000L,
) {
    private var armedUntilMs: Long = Long.MIN_VALUE

    /** Returns the command text when [transcript] contains a wake phrase, otherwise null. */
    fun stripWake(transcript: String): String? {
        val match = wakeRegex.find(transcript.trim()) ?: return null
        return transcript.trim().substring(match.range.last + 1).trim()
    }

    fun matchesWake(transcript: String): Boolean = stripWake(transcript) != null

    /**
     * Returns the command to execute, or null when the transcript should be ignored.
     * An empty string means the wake phrase was heard without a command (acknowledge + arm).
     */
    @Synchronized
    fun commandFor(transcript: String, nowMs: Long): String? {
        val clean = transcript.trim()
        if (clean.isEmpty()) return null
        val afterWake = stripWake(clean)
        if (afterWake != null) {
            armFor(autoArmMs, nowMs)
            return afterWake
        }
        return if (isArmed(nowMs)) clean else null
    }

    @Synchronized
    fun armFor(durationMs: Long, nowMs: Long) {
        if (durationMs > 0L) armedUntilMs = nowMs + durationMs
    }

    @Synchronized
    fun armAfterConfirmation(nowMs: Long) {
        armedUntilMs = nowMs + confirmArmMs
    }

    @Synchronized
    fun disarm() {
        armedUntilMs = Long.MIN_VALUE
    }

    @Synchronized
    fun isArmed(nowMs: Long): Boolean = nowMs <= armedUntilMs

    companion object {
        private val wakeRegex = Regex(
            "^(?:(?:hey|hi|ok|okay|arey|अरे|हे|हाय)[\\s,]*)?(?:(?:kaya|kaia|kaiya|kayaa|काया|काय)(?:\\s*(?:ai|एआई))?|kay\\s+ai)(?=$|[\\s,!.?।])[\\s,!.?।]*",
            RegexOption.IGNORE_CASE
        )
    }
}

/** Acceptance gate for one decoded utterance: blank/low-confidence/noise results are rejected. */
object KayaAsrGate {
    const val MIN_CONFIDENCE = 0.18f

    fun isAcceptable(text: String, confidence: Float, frames: Int): Boolean =
        text.isNotBlank() && frames > 0 && confidence.isFinite() && confidence >= MIN_CONFIDENCE

    /** True when the result carries no usable speech (silence/noise/low confidence). */
    fun isUnclear(text: String, confidence: Float, frames: Int): Boolean = !isAcceptable(text, confidence, frames)
}
