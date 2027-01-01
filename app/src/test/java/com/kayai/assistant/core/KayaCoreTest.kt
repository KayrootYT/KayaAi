package com.kayai.assistant.core

import com.kayai.assistant.ai.KayaScreenTaskState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaCoreTest {

    @Test
    fun routesIntentsWithoutCallingAiBrain() {
        assertEquals(KayaIntentRouter.Intent.WEATHER, KayaIntentRouter.classify("aaj mausam kaisa hai?"))
        assertEquals(KayaIntentRouter.Intent.WEATHER, KayaIntentRouter.classify("mere area mein AQI kitna hai?"))
        assertEquals(KayaIntentRouter.Intent.PHONE_ACTION, KayaIntentRouter.classify("subah 7 baje ka alarm set karo"))
        assertEquals(KayaIntentRouter.Intent.INTERRUPT, KayaIntentRouter.classify("ruko"))
        assertEquals(KayaIntentRouter.Intent.CONFIRMATION, KayaIntentRouter.classify("haan, order confirm karo"))
        assertEquals(KayaIntentRouter.Intent.CHAT, KayaIntentRouter.classify("namaste, kaise ho?"))
    }

    @Test
    fun approvalDetectionDoesNotTreatEveryKaroAsConfirmation() {
        assertTrue(KayaIntentRouter.isApproval("haan"))
        assertTrue(KayaIntentRouter.isApproval("yes, confirm karo"))
        assertFalse(KayaIntentRouter.isApproval("alarm set karo"))
        assertFalse(KayaIntentRouter.isApproval("pizza order karo"))
    }

    @Test
    fun typedWeatherCommandExtractsCity() {
        val cmd = KayaIntentRouter.toCommand("Delhi ka weather batao")
        assertTrue(cmd is KayaIntentRouter.KayaCommand.Weather)
        assertEquals("Delhi", (cmd as KayaIntentRouter.KayaCommand.Weather).city)
    }

    @Test
    fun validatesActionAllowlistAndSensitivePayloads() {
        assertTrue(KayaIntentRouter.isValidAction("CLICK_TEXT", "ADD +"))
        assertFalse(KayaIntentRouter.isValidAction("EXECUTE_SHELL", "rm -rf"))
        assertFalse(KayaIntentRouter.isValidAction("TYPE_TEXT", "my otp is 123456"))
        assertFalse(KayaIntentRouter.isValidAction("TYPE_TEXT", "a".repeat(700)))
    }

    @Test
    fun taskStateTracksIdAuditAndRedaction() {
        KayaScreenTaskState.clear()
        val id = KayaScreenTaskState.startTask("test order flow", 4)
        assertTrue(id.startsWith("t-"))
        assertTrue(KayaScreenTaskState.snapshot().isActive)
        KayaScreenTaskState.update(1, 4, "OPEN_APP Domino's")
        KayaScreenTaskState.recordAudit("entered OTP 123456 and card 4111 1111 1111 1111")
        KayaScreenTaskState.requireConfirmation("Total ₹289.80 — place order?")
        assertTrue(KayaScreenTaskState.snapshot().needsConfirmation)
        assertFalse(KayaScreenTaskState.snapshot().audit.any { it.contains("123456") })
        KayaScreenTaskState.cancel()
        assertEquals("Stopped", KayaScreenTaskState.snapshot().status)
        assertFalse(KayaScreenTaskState.snapshot().isActive)
        KayaScreenTaskState.clear()
    }

    @Test
    fun phase2BargeInPhrasesAreRecognised() {
        assertTrue(com.kayai.assistant.ai.KayaAgentLoop.isInterruptCommand("Bas"))
        assertTrue(com.kayai.assistant.ai.KayaAgentLoop.isInterruptCommand("बस"))
        assertTrue(com.kayai.assistant.ai.KayaAgentLoop.isInterruptCommand("Ruko"))
        assertTrue(com.kayai.assistant.ai.KayaAgentLoop.isInterruptCommand("stop"))
        assertFalse(com.kayai.assistant.ai.KayaAgentLoop.isInterruptCommand("bas batao aaj mausam kaisa hai"))
    }

    @Test
    fun stateFlowPublishesAuthoritativeSnapshots() {
        KayaScreenTaskState.clear()
        KayaScreenTaskState.startTask("voice turn", 2)
        assertEquals("Running", KayaScreenTaskState.state.value.status)
        assertTrue(KayaScreenTaskState.state.value.taskId.isNotBlank())
        KayaScreenTaskState.update(1, 2, "STEP_1")
        assertEquals(1, KayaScreenTaskState.state.value.stepIndex)
        assertEquals("STEP_1", KayaScreenTaskState.state.value.step)
        KayaScreenTaskState.finish(true)
        assertEquals("Complete", KayaScreenTaskState.state.value.status)
        KayaScreenTaskState.clear()
    }

    @Test
    fun auditTrailIsBounded() {
        KayaScreenTaskState.clear()
        KayaScreenTaskState.startTask("bounded audit", 1)
        repeat(50) { KayaScreenTaskState.recordAudit("step-$it") }
        assertTrue(KayaScreenTaskState.snapshot().audit.size <= 31)
        KayaScreenTaskState.clear()
    }
}
