package com.kayai.assistant.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaAgentPlanTest {
    @Test
    fun multiIntentTaskDecomposesIntoParallelAgents() {
        val plan = KayaAgentOrchestrator.plan("aaj ki khabar batao aur battery check karo")
        val ids = plan.steps.map { it.id }
        assertTrue("research" in ids)
        assertTrue("device" in ids)
        val layers = plan.layers()
        // Layer 0: planner. Layer 1: research + device in parallel. Layer 2: voice.
        assertEquals(3, layers.size)
        assertEquals(setOf("research", "device"), layers[1].map { it.id }.toSet())
        assertEquals(listOf("voice"), layers[2].map { it.id })
        assertEquals(setOf("research", "device"), layers[2][0].dependsOn.toSet())
    }

    @Test
    fun simpleTaskStillGetsPlannerAndVoice() {
        val plan = KayaAgentOrchestrator.plan("namaste kaya")
        assertEquals(listOf("plan", "voice"), plan.steps.map { it.id })
        assertEquals(listOf("plan"), plan.steps.last().dependsOn)
    }

    @Test
    fun bankingTaskRoutesToBankingAgentNotVision() {
        val plan = KayaAgentOrchestrator.plan("mera banking app kholo")
        assertTrue(plan.steps.any { it.agent.id == "banking" })
        assertTrue(plan.steps.none { it.agent.id == "vision" })
    }

    @Test
    fun visionTaskRoutesToVisionAgent() {
        val plan = KayaAgentOrchestrator.plan("kaya mujhe dekho main kaisa lag raha hoon")
        assertTrue(plan.steps.any { it.agent.id == "vision" })
    }

    @Test
    fun memoryTaskRoutesToMemoryAgent() {
        val plan = KayaAgentOrchestrator.plan("wo interview ka kya hua tha yaad hai?")
        assertTrue(plan.steps.any { it.agent.id == "memory" })
    }

    @Test
    fun allAgentsHaveDistinctIdsAndColors() {
        assertEquals(KayaAgents.ALL.size, KayaAgents.ALL.map { it.id }.distinct().size)
        assertEquals(KayaAgents.ALL.size, KayaAgents.ALL.map { it.colorHex }.distinct().size)
    }
}
