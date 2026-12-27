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
    fun onlyLocalReadOnlyAgentsGetExactlyOneRetry() {
        listOf("device", "memory", "apps").forEach { agentId ->
            assertEquals(2, KayaAgentExecutionPolicy.maxAttempts(agentId))
            assertTrue(KayaAgentExecutionPolicy.shouldRetry(agentId, 1))
            assertFalse(KayaAgentExecutionPolicy.shouldRetry(agentId, 2))
        }
    }

    @Test
    fun remoteOrSideEffectAgentsNeverRetryAutomatically() {
        listOf("research", "vision", "browser", "banking", "voice", "phone", "device-control", "planner").forEach { agentId ->
            assertEquals(1, KayaAgentExecutionPolicy.maxAttempts(agentId))
            assertFalse(KayaAgentExecutionPolicy.shouldRetry(agentId, 1))
        }
    }

    @Test
    fun retryPolicyRejectsInvalidAttemptNumbers() {
        assertFalse(KayaAgentExecutionPolicy.shouldRetry("device", 0))
        assertFalse(KayaAgentExecutionPolicy.shouldRetry("device", 2))
        assertFalse(KayaAgentExecutionPolicy.shouldRetry("device", 3))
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
