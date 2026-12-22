package com.kayai.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KayAiAgentPlannerTest {
    @Test
    fun classifiesDeviceActionsWithoutExecutingThem() {
        val plan = KayAiAgentPlanner.plan("Open WhatsApp")
        assertEquals("device_action", plan.intent)
        assertTrue(plan.shouldRetrieveMemory)
    }

    @Test
    fun classifiesCodingRequests() {
        val plan = KayAiAgentPlanner.plan("Debug this Kotlin function")
        assertEquals("coding", plan.intent)
    }

    @Test
    fun detectsHighComplexityRequests() {
        val plan = KayAiAgentPlanner.plan("Explain the complete architecture step by step")
        assertEquals("high", plan.complexity)
    }

    @Test
    fun shortGreetingsSkipMemoryRetrieval() {
        val plan = KayAiAgentPlanner.plan("Hi")
        assertEquals("conversation", plan.intent)
        assertEquals(false, plan.shouldRetrieveMemory)
    }
}
