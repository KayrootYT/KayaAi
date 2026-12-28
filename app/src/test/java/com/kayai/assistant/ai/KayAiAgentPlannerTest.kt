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

    @Test
    fun classifiesHinglishPhoneCommandsAsDeviceActions() {
        listOf(
            "WhatsApp kholo",
            "Bluetooth chalu karo",
            "mujhe 7 baje yaad dila do",
            "Mummy ko call kar do",
            "ek message bhej do"
        ).forEach { command ->
            assertEquals(command, "device_action", KayAiAgentPlanner.plan(command).intent)
        }
    }

    @Test
    fun classifiesHindiResearchAndMathRequests() {
        assertEquals("research", KayAiAgentPlanner.plan("aaj ka mausam batao").intent)
        assertEquals("research", KayAiAgentPlanner.plan("दिल्ली की ताज़ा खबर खोजो").intent)
        assertEquals("math", KayAiAgentPlanner.plan("इन संख्याओं को जोड़ो").intent)
    }

    @Test
    fun classifiesHindiComplexityWithoutChangingShortGreetingBehavior() {
        assertEquals("high", KayAiAgentPlanner.plan("पूरी जानकारी विस्तार से समझाओ").complexity)
        assertEquals("low", KayAiAgentPlanner.plan("Namaste").complexity)
    }
}
