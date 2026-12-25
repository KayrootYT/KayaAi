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
        // Layer 0: planner. Layer 1: research + device in parallel.
        // Layer 2: Meeting Room review (hosted by Planner). Layer 3: voice.
        assertEquals(4, layers.size)
        assertEquals(setOf("research", "device"), layers[1].map { it.id }.toSet())
        assertEquals(listOf("meeting"), layers[2].map { it.id })
        assertEquals(setOf("research", "device"), layers[2][0].dependsOn.toSet())
        assertEquals(listOf("voice"), layers[3].map { it.id })
        assertEquals(setOf("research", "device", "meeting"), layers[3][0].dependsOn.toSet())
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
    fun meetingKeywordForcesMeetingEvenForSingleWorker() {
        val plan = KayaAgentOrchestrator.plan("battery par meeting karo")
        assertTrue(plan.steps.any { it.id == "meeting" })
        assertTrue(plan.steps.last().dependsOn.contains("meeting"))
    }

    @Test
    fun simpleTaskHasNoMeeting() {
        val plan = KayaAgentOrchestrator.plan("namaste kaya")
        assertTrue(plan.steps.none { it.id == "meeting" })
    }

    @Test
    fun improveTaskAddsDeviceAndMemoryWorkers() {
        val plan = KayaAgentOrchestrator.plan("assistant ko improve karo")
        val ids = plan.steps.map { it.id }
        assertTrue("device" in ids)
        assertTrue("memory" in ids)
        assertTrue("meeting" in ids)
    }

    @Test
    fun allAgentsHaveDistinctIdsAndColors() {
        assertEquals(KayaAgents.ALL.size, KayaAgents.ALL.map { it.id }.distinct().size)
        assertEquals(KayaAgents.ALL.size, KayaAgents.ALL.map { it.colorHex }.distinct().size)
    }
}
