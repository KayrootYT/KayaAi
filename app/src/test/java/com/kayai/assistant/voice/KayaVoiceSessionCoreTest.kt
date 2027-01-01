package com.kayai.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaVoiceSessionCoreTest {
    @Test
    fun callAudioModesPauseMicrophoneForCellularVoipAndRinging() {
        assertTrue(KayaCallAudioMonitor.isCallAudioMode(android.media.AudioManager.MODE_IN_CALL))
        assertTrue(KayaCallAudioMonitor.isCallAudioMode(android.media.AudioManager.MODE_IN_COMMUNICATION))
        assertTrue(KayaCallAudioMonitor.isCallAudioMode(android.media.AudioManager.MODE_RINGTONE))
        assertFalse(KayaCallAudioMonitor.isCallAudioMode(android.media.AudioManager.MODE_NORMAL))
    }

    @Test
    fun fullTurnFollowsExplicitStateMachine() {
        val core = KayaVoiceSessionCore()
        assertEquals(KayaVoiceState.IDLE, core.state())
        val turn = core.startListening()
        assertEquals(KayaVoiceState.LISTENING, core.state())
        assertTrue(core.isCurrent(turn))

        assertTrue(core.acceptFinalTranscript(turn, "Kaya, weather batao"))
        assertEquals(KayaVoiceState.THINKING, core.state())
        // Only one final transcript per listening turn.
        assertFalse(core.acceptFinalTranscript(turn, "duplicate"))

        assertTrue(core.acceptAiResult(turn, "Aaj mausam saaf hai."))
        assertEquals(KayaVoiceState.SPEAKING, core.state())
        assertFalse(core.acceptAiResult(turn, "stale second answer"))

        assertTrue(core.finishSpeaking(turn))
        assertEquals(KayaVoiceState.IDLE, core.state())
        assertFalse(core.finishSpeaking(turn))
    }

    @Test
    fun interruptionInvalidatesStaleRecognitionAndAiCallbacks() {
        val core = KayaVoiceSessionCore()
        val first = core.startListening()
        assertTrue(core.acceptFinalTranscript(first, "ek kaam karo"))
        assertEquals(KayaVoiceState.THINKING, core.state())

        // User speaks again while AI is thinking: interrupt cancels this generation.
        val interrupted = core.interrupt()
        assertTrue(core.state() == KayaVoiceState.INTERRUPTED)
        assertEquals(first, interrupted)
        assertFalse(core.isCurrent(first))

        // Stale AI answer from the cancelled turn must be rejected.
        assertFalse(core.acceptAiResult(first, "purana jawab"))
        assertEquals(KayaVoiceState.INTERRUPTED, core.state())

        val fresh = core.listenAfterInterrupt()
        assertEquals(KayaVoiceState.LISTENING, core.state())
        assertTrue(fresh.id != first.id)
        assertFalse(core.acceptFinalTranscript(first, "purani awaaz"))
        assertTrue(core.acceptFinalTranscript(fresh, "naya command"))
        assertEquals(KayaVoiceState.THINKING, core.state())
        assertTrue(core.acceptAiResult(fresh, "naya jawab"))
        assertTrue(core.finishSpeaking(fresh))
    }

    @Test
    fun speakingTurnBargeInStopsStaleTtsCompletionFromChangingNewTurn() {
        val core = KayaVoiceSessionCore()
        val turn = core.startListening()
        assertTrue(core.acceptFinalTranscript(turn, "mitra"))
        assertTrue(core.acceptAiResult(turn, "bahut lamba jawab"))
        assertEquals(KayaVoiceState.SPEAKING, core.state())

        core.interrupt()
        assertEquals(KayaVoiceState.INTERRUPTED, core.state())
        val next = core.listenAfterInterrupt()
        // Old TTS "finished" callback must not move the fresh listening turn to IDLE.
        assertFalse(core.finishSpeaking(turn))
        assertEquals(KayaVoiceState.LISTENING, core.state())
        assertTrue(core.isCurrent(next))
    }

    @Test
    fun staleTranscriptFromOlderListeningTurnIsRejected() {
        val core = KayaVoiceSessionCore()
        val old = core.startListening()
        core.interrupt()
        val fresh = core.listenAfterInterrupt()
        assertFalse(core.acceptFinalTranscript(old, "stale"))
        assertEquals(KayaVoiceState.LISTENING, core.state())
        assertTrue(core.acceptFinalTranscript(fresh, "fresh"))
    }

    @Test
    fun blankTranscriptDoesNotMoveToThinking() {
        val core = KayaVoiceSessionCore()
        val turn = core.startListening()
        assertFalse(core.acceptFinalTranscript(turn, "   "))
        assertEquals(KayaVoiceState.LISTENING, core.state())
        assertFalse(core.acceptAiResult(turn, "x"))
        assertFalse(core.finishSpeaking(turn))
    }

    @Test
    fun listeningTimeoutOnlyAppliesToCurrentListeningTurn() {
        val core = KayaVoiceSessionCore()
        val turn = core.startListening()
        assertTrue(core.onListeningTimeout(turn))
        assertEquals(KayaVoiceState.IDLE, core.state())
        assertFalse(core.onListeningTimeout(turn))
        assertNull(core.currentTurn())

        val next = core.startListening()
        assertTrue(core.acceptFinalTranscript(next, "hello"))
        assertFalse(core.onListeningTimeout(next))
        assertEquals(KayaVoiceState.THINKING, core.state())
    }

    @Test
    fun errorInvalidatesPendingCallbacksAndCanBeCleared() {
        val core = KayaVoiceSessionCore()
        val turn = core.startListening()
        core.fail()
        assertEquals(KayaVoiceState.ERROR, core.state())
        assertFalse(core.acceptFinalTranscript(turn, "late"))
        assertNull(core.currentTurn())
        assertTrue(core.clearError())
        assertEquals(KayaVoiceState.IDLE, core.state())
        assertFalse(core.clearError())
    }

    @Test
    fun stopCancelsSpeakingTurn() {
        val core = KayaVoiceSessionCore()
        val turn = core.startListening()
        core.acceptFinalTranscript(turn, "hello")
        core.acceptAiResult(turn, "hi")
        core.stop()
        assertEquals(KayaVoiceState.IDLE, core.state())
        assertFalse(core.finishSpeaking(turn))
    }

    @Test
    fun micTapPolicyHandlesEveryState() {
        val policy = KayaMicTapPolicy(debounceMs = 350L)
        assertEquals(KayaMicTapAction.START_LISTENING, policy.decide(KayaVoiceState.IDLE, 1_000L))
        assertEquals(KayaMicTapAction.STOP, policy.decide(KayaVoiceState.LISTENING, 2_000L))
        assertEquals(KayaMicTapAction.INTERRUPT_AND_LISTEN, policy.decide(KayaVoiceState.THINKING, 3_000L))
        assertEquals(KayaMicTapAction.INTERRUPT_AND_LISTEN, policy.decide(KayaVoiceState.SPEAKING, 4_000L))
        assertEquals(KayaMicTapAction.INTERRUPT_AND_LISTEN, policy.decide(KayaVoiceState.INTERRUPTED, 5_000L))
        assertEquals(KayaMicTapAction.START_LISTENING, policy.decide(KayaVoiceState.ERROR, 6_000L))
    }

    @Test
    fun doubleTapWithinDebounceIsIgnoredThenAcceptedAfterWindow() {
        val policy = KayaMicTapPolicy(debounceMs = 350L)
        assertEquals(KayaMicTapAction.START_LISTENING, policy.decide(KayaVoiceState.IDLE, 10_000L))
        // Accidental double tap 120 ms later must not immediately stop the mic that just opened.
        assertEquals(KayaMicTapAction.IGNORED, policy.decide(KayaVoiceState.LISTENING, 10_120L))
        assertEquals(KayaMicTapAction.IGNORED, policy.decide(KayaVoiceState.LISTENING, 10_340L))
        assertEquals(KayaMicTapAction.STOP, policy.decide(KayaVoiceState.LISTENING, 10_351L))
    }

    @Test
    fun overlayWakeGateRequiresWakeWordOrArmedWindow() {
        val gate = KayaOverlayWakeGate(autoArmMs = 15_000L, confirmArmMs = 25_000L)
        assertNull(gate.commandFor("kuch bhi bolo", 1_000L))
        assertEquals("weather batao", gate.commandFor("Hey Kaya, weather batao", 1_000L))
        assertTrue(gate.isArmed(1_000L))
        assertTrue(gate.isArmed(15_999L))
        assertFalse(gate.isArmed(16_001L))
        // Still inside the auto-arm window opened by the wake phrase: command without wake word is accepted.
        assertEquals("alarm laga do", gate.commandFor("alarm laga do", 2_000L))
        assertNull(gate.commandFor("random background baat", 20_000L))
    }

    @Test
    fun overlayWakeGateEmptyWakePhraseArmsForConfirmation() {
        val gate = KayaOverlayWakeGate(autoArmMs = 15_000L, confirmArmMs = 25_000L)
        assertEquals("", gate.commandFor("Kaya", 100L))
        assertTrue(gate.isArmed(100L))
        gate.armAfterConfirmation(100L)
        assertTrue(gate.isArmed(25_099L))
        assertFalse(gate.isArmed(25_101L))
        gate.disarm()
        assertFalse(gate.isArmed(101L))
        assertNull(gate.commandFor("bolo", 102L))
    }

    @Test
    fun overlayWakeGateHindiAndEnglishWakePhrases() {
        val gate = KayaOverlayWakeGate()
        assertTrue(gate.matchesWake("अरे काया, समय क्या है"))
        assertEquals("समय क्या है", gate.stripWake("अरे काया, समय क्या है"))
        assertTrue(gate.matchesWake("hey kaya"))
        assertTrue(gate.matchesWake("ok kay ai please"))
        assertFalse(gate.matchesWake("maya settings kholo"))
    }

    @Test
    fun asrGateAcceptsClearSpeechAndRejectsJunk() {
        assertTrue(KayaAsrGate.isAcceptable("namaste kaya", 0.5f, 120))
        assertTrue(KayaAsrGate.isAcceptable("hello", KayaAsrGate.MIN_CONFIDENCE, 40))
        assertFalse(KayaAsrGate.isAcceptable("", 0.9f, 120))
        assertFalse(KayaAsrGate.isAcceptable("   ", 0.9f, 120))
        assertFalse(KayaAsrGate.isAcceptable("thoda sa", 0.05f, 120))
        assertFalse(KayaAsrGate.isAcceptable("namaste", Float.NaN, 120))
        assertFalse(KayaAsrGate.isAcceptable("namaste", 0.9f, 0))
        assertTrue(KayaAsrGate.isUnclear("", 0f, 0))
        assertFalse(KayaAsrGate.isUnclear("namaste kaya", 0.8f, 200))
    }

    @Test
    fun spokenStopControlReturnsThinkingTurnToListeningWithoutAnAiReply() {
        val core = KayaVoiceSessionCore()
        val first = core.startListening()
        assertTrue(core.acceptFinalTranscript(first, "open settings"))
        assertEquals(KayaVoiceState.THINKING, core.state())

        // A user barges in with a spoken control phrase; the old generation is invalidated.
        core.interrupt()
        val stopTurn = core.listenAfterInterrupt()
        assertTrue(core.acceptFinalTranscript(stopTurn, "ruk jao"))
        assertTrue(com.kayai.assistant.ai.KayaAgentLoop.isInterruptCommand("ruk jao"))

        // The live session's stop-command branch skips the AI responder and resumes capture.
        core.interrupt()
        val resumed = core.listenAfterInterrupt()
        assertEquals(KayaVoiceState.LISTENING, core.state())
        assertTrue(core.isCurrent(resumed))
        assertFalse(core.isCurrent(stopTurn))
    }
}
