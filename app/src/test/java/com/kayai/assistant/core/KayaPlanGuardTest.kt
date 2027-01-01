package com.kayai.assistant.core

import com.kayai.assistant.ai.KayaScreenTaskState
import com.kayai.assistant.ai.KayaTaskSafety
import com.kayai.assistant.ai.KayaTaskTodoState
import com.kayai.assistant.ai.KayaTodoItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaPlanGuardTest {
    @Test
    fun buildsRiskClassifiedPlanFromChecklist() {
        val items = listOf(
            KayaTodoItem("Open Domino's app", KayaTaskTodoState.COMPLETED),
            KayaTodoItem("Search pizza and add regular to cart", KayaTaskTodoState.IN_PROGRESS),
            KayaTodoItem("Place order and pay", KayaTaskTodoState.PENDING),
        )
        val plan = KayaPlanGuard.planFromTodo("Domino's regular pizza order", items)
        assertEquals(3, plan.steps.size)
        assertTrue(plan.steps.any { it.risk == KayaTaskSafety.Risk.CONFIRMATION_REQUIRED })
        assertTrue(plan.needsConfirmation)
        assertTrue("SCREEN_AGENT" in plan.preconditions)
    }

    @Test
    fun validatesInvalidActionsAndPreconditions() {
        val plan = KayaPlanGuard.TaskPlan(
            request = "test",
            preconditions = listOf("SCREEN_AGENT"),
            steps = listOf(
                KayaPlanGuard.PlanStep(1, "CLICK_TEXT", "Add +", "Cart updated", KayaTaskSafety.Risk.SAFE, true),
                KayaPlanGuard.PlanStep(2, "EXECUTE_SHELL", "rm -rf /", "none", KayaTaskSafety.Risk.CONFIRMATION_REQUIRED, false),
            ),
        )
        val result = KayaPlanGuard.validate(plan, listOf(KayaCapabilityRegistry.Status(KayaCapabilityRegistry.Capability.SCREEN_AGENT, false, "OFF")))
        assertFalse(result.ok)
        assertTrue(result.reasons.any { "SCREEN_AGENT" in it })
        assertTrue(result.reasons.any { "Invalid" in it })
    }

    @Test
    fun idempotencyGuardBlocksDuplicateConsequentialCommit() {
        KayaScreenTaskState.clear()
        KayaScreenTaskState.startTask("send message to Rahul", 2)
        val sig = KayaPlanGuard.stepSignature("SEND_WHATSAPP", "Main 10 min mein aa raha hoon")
        assertTrue(KayaScreenTaskState.markCommitted(sig))
        assertFalse(KayaScreenTaskState.markCommitted(sig))
        assertTrue(KayaScreenTaskState.wasCommitted(sig))
        assertTrue(KayaPlanGuard.isConsequential("SEND_WHATSAPP"))
        assertFalse(KayaPlanGuard.isConsequential("CLICK_TEXT"))
        KayaScreenTaskState.clear()
    }
}
