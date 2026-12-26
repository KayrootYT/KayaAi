package com.kayai.assistant.voice

import kotlin.math.max

/**
 * Echo-aware barge-in gate used while Kaya's own TTS is playing.
 *
 * The live microphone stays open during speech output so the user can interrupt instantly.
 * To stop Kaya's own voice from interrupting itself:
 *  - the first [guardMs] after playback starts is treated as an echo calibration window,
 *  - the residual echo floor is tracked and the barge-in threshold is derived from it,
 *  - barge-in requires several consecutive frames above that threshold (or a loud escape),
 *  - a short release window after playback ends ignores the echo tail.
 *
 * Pure Kotlin (no Android APIs) so behaviour is locally unit-testable.
 */
class KayaEchoGate(
    private val frameMs: Long = 20L,
    private val calibrateFromMs: Long = 60L,
    private val guardMs: Long = 320L,
    private val releaseMs: Long = 220L,
    private val minRms: Double = 520.0,
    private val echoFloorFactor: Double = 1.9,
    private val loudBargeRms: Double = 3800.0,
    private val speechStartFrames: Int = 4,
) {
    enum class Decision { IGNORE, TRACK, BARGE_IN }

    private var ttsActive = false
    private var ttsStartedAtMs = 0L
    private var ttsEndedAtMs = Long.MIN_VALUE
    private var echoFloor = 0.0
    private var calibratedFrames = 0
    private var speechRun = 0

    init {
        require(frameMs > 0L) { "Frame duration must be positive." }
        require(speechStartFrames >= 1) { "At least one frame is needed." }
        require(guardMs >= calibrateFromMs) { "Guard must cover the calibration window." }
    }

    @Synchronized
    fun setTtsActive(active: Boolean, nowMs: Long) {
        if (active && !ttsActive) {
            ttsStartedAtMs = nowMs
            echoFloor = 0.0
            calibratedFrames = 0
            speechRun = 0
        } else if (!active && ttsActive) {
            ttsEndedAtMs = nowMs
            speechRun = 0
        }
        ttsActive = active
    }

    @Synchronized
    fun isSpeaking(): Boolean = ttsActive

    @Synchronized
    fun echoFloorRms(): Double = echoFloor

    /**
     * Feeds one 20 ms RMS frame. [Decision.TRACK] means the caller may run its normal VAD;
     * [Decision.IGNORE] means the frame belongs to TTS/echo and must not count as user speech;
     * [Decision.BARGE_IN] means the user has spoken over Kaya and playback must stop now.
     */
    @Synchronized
    fun observe(rms: Double, nowMs: Long, speechConfidence: Float = 1f): Decision {
        if (!ttsActive) {
            if (ttsEndedAtMs != Long.MIN_VALUE && nowMs >= ttsEndedAtMs && nowMs - ttsEndedAtMs < releaseMs) {
                return Decision.IGNORE
            }
            speechRun = 0
            return Decision.TRACK
        }
        val elapsed = nowMs - ttsStartedAtMs
        if (elapsed < calibrateFromMs) {
            return Decision.IGNORE
        }
        if (elapsed < guardMs) {
            // Calibrate the echo floor from what Kaya's own playback produces at the mic.
            echoFloor = max(echoFloor, rms)
            calibratedFrames++
            return Decision.IGNORE
        }
        if (calibratedFrames == 0) {
            // Defensive: if no calibration frame arrived, seed with the current level.
            echoFloor = max(echoFloor, 0.0)
            calibratedFrames = 1
        }
        val threshold = max(minRms, echoFloor * echoFloorFactor)
        val confidentSpeech = speechConfidence.isFinite() && speechConfidence >= 0.58f
        val loudEscape = confidentSpeech && speechConfidence >= 0.70f && rms >= loudBargeRms && rms >= max(minRms, echoFloor * 1.15)
        if (loudEscape) {
            // A clearly loud user voice over TTS must interrupt immediately, not wait for a run.
            speechRun = 0
            return Decision.BARGE_IN
        }
        if (confidentSpeech && rms >= threshold) {
            speechRun++
        } else {
            speechRun = 0
            // Slow envelope tracking of residual echo without letting one spike raise the gate.
            echoFloor = echoFloor * 0.995 + rms * 0.005
        }
        if (speechRun >= speechStartFrames) {
            speechRun = 0
            return Decision.BARGE_IN
        }
        return Decision.IGNORE
    }

    @Synchronized
    fun reset() {
        ttsActive = false
        ttsStartedAtMs = 0L
        ttsEndedAtMs = Long.MIN_VALUE
        echoFloor = 0.0
        calibratedFrames = 0
        speechRun = 0
    }

    /**
     * Called as soon as the gate confirms a real user barge-in. Playback is stopping because
     * the user is already speaking, so do not suppress the next frames with the post-TTS
     * echo release window.
     */
    @Synchronized
    fun onBargeInAccepted() {
        ttsActive = false
        ttsEndedAtMs = Long.MIN_VALUE
        speechRun = 0
    }
}
