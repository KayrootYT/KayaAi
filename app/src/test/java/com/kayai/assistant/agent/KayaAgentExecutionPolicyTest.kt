package com.kayai.assistant.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaAgentExecutionPolicyTest {
    private fun step(id: String, vararg dependencies: String) =
        KayaAgentStep(id, id, KayaAgents.PLANNER, "task", dependencies.toList())

    @Test
    fun successfulPrerequisitesAllowExecution() {
        val worker = step("research", "plan", "manager")
        val results = mapOf("plan" to "Plan ready", "manager" to "Assignment ready")
        assertTrue(KayaAgentExecutionPolicy.failedDependencies(worker, results).isEmpty())
    }

    @Test
    fun failedPrerequisiteBlocksDependentAgent() {
        val worker = step("voice", "research")
        val results = mapOf("research" to KayaAgentExecutionPolicy.failureResult("network unavailable"))
        assertEquals(listOf("research"), KayaAgentExecutionPolicy.failedDependencies(worker, results))
    }

    @Test
    fun missingPrerequisiteOutputFailsClosed() {
        val worker = step("meeting", "research", "device")
        val results = mapOf("research" to "Found three sources")
        assertEquals(listOf("device"), KayaAgentExecutionPolicy.failedDependencies(worker, results))
    }

    @Test
    fun failureMarkerIsStableAndDetectable() {
        val failure = KayaAgentExecutionPolicy.failureResult("agent crashed")
        assertTrue(KayaAgentExecutionPolicy.isFailure(failure))
        assertFalse(KayaAgentExecutionPolicy.isFailure("Agent completed successfully"))
    }

    @Test
    fun failurePropagatesTransitivelyToFinalVoiceStep() {
        val first = step("research")
        val second = step("meeting", "research")
        val final = step("voice", "meeting")
        val firstResults = mapOf(first.id to KayaAgentExecutionPolicy.failureResult("search failed"))
        val blockedSecond = KayaAgentExecutionPolicy.failedDependencies(second, firstResults)
        assertEquals(listOf("research"), blockedSecond)
        val secondResults = firstResults + (second.id to KayaAgentExecutionPolicy.failureResult("blocked by research"))
        assertEquals(listOf("meeting"), KayaAgentExecutionPolicy.failedDependencies(final, secondResults))
    }
}
