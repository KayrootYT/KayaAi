package com.kayai.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayAiConversationTurnControllerTest {
    @Test
    fun acceptsOnlyOneFinalTranscriptPerListeningTurn() {
        val controller = KayAiConversationTurnController()
        val turn = controller.beginListening()

        assertTrue(controller.acceptFinalResult(turn, "hello kaya"))
        assertFalse(controller.acceptFinalResult(turn, "duplicate result"))
        assertEquals(KayAiConversationTurnController.State.THINKING, controller.currentState())
    }

    @Test
    fun rejectsResultFromAnOlderListeningTurn() {
        val controller = KayAiConversationTurnController()
        val oldTurn = controller.beginListening()
        val currentTurn = controller.beginListening()

        assertFalse(controller.acceptFinalResult(oldTurn, "stale transcript"))
        assertTrue(controller.acceptFinalResult(currentTurn, "current transcript"))
    }

    @Test
    fun blankTranscriptDoesNotConsumeListeningTurn() {
        val controller = KayAiConversationTurnController()
        val turn = controller.beginListening()

        assertFalse(controller.acceptFinalResult(turn, "  "))
        assertTrue(controller.acceptFinalResult(turn, "valid transcript"))
    }

    @Test
    fun speakingCanFinishAndReturnToIdle() {
        val controller = KayAiConversationTurnController()
        val turn = controller.beginListening()
        assertTrue(controller.acceptFinalResult(turn, "hello"))
        assertTrue(controller.beginSpeaking())
        assertTrue(controller.finishSpeaking())
        assertEquals(KayAiConversationTurnController.State.IDLE, controller.currentState())
        assertFalse(controller.finishSpeaking())
    }

    @Test
    fun interruptionInvalidatesOldTurnAndStartsFreshListening() {
        val controller = KayAiConversationTurnController()
        val oldTurn = controller.beginListening()
        val newTurn = controller.interruptAndListen()

        assertFalse(controller.acceptFinalResult(oldTurn, "late result"))
        assertTrue(controller.acceptFinalResult(newTurn, "new request"))
    }

    @Test
    fun speakingCanOnlyFinishFromSpeakingState() {
        val controller = KayAiConversationTurnController()
        assertFalse(controller.finishSpeaking())
        assertEquals(KayAiConversationTurnController.State.IDLE, controller.currentState())
    }

    @Test
    fun stopInvalidatesPendingRecognitionAndSpeakingRequiresThinking() {
        val controller = KayAiConversationTurnController()
        val turn = controller.beginListening()
        controller.stop()

        assertFalse(controller.acceptFinalResult(turn, "late transcript"))
        assertFalse(controller.beginSpeaking())
        assertEquals(KayAiConversationTurnController.State.IDLE, controller.currentState())
    }
    @Test
    fun currentTurnCheckRejectsInterruptedAndFinishedTurns() {
        val controller = KayAiConversationTurnController()
        val turn = controller.beginListening()
        assertTrue(controller.isCurrent(turn))
        assertTrue(controller.acceptFinalResult(turn, "hello"))
        assertTrue(controller.isCurrent(turn))
        assertTrue(controller.beginSpeaking())
        assertTrue(controller.finishSpeaking())
        assertFalse(controller.isCurrent(turn))
    }

    @Test
    fun interruptionMakesPreviousTurnStale() {
        val controller = KayAiConversationTurnController()
        val turn = controller.beginListening()
        controller.interruptAndListen()
        assertFalse(controller.isCurrent(turn))
    }

}
