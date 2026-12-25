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
        // Layer 0: Manager day-plan. Layer 1: Planner decomposes.
        // Layer 2: research + device in parallel (each reports to Manager).
        // Layer 3: Manager meeting. Layer 4: Trainer improvement plan. Layer 5: voice.
        assertEquals(6, layers.size)
        assertEquals(listOf("managerplan"), layers[0].map { it.id })
        assertEquals(listOf("plan"), layers[1].map { it.id })
        assertEquals(setOf("research", "device"), layers[2].map { it.id }.toSet())
        assertEquals(listOf("meeting"), layers[3].map { it.id })
        assertEquals("manager", layers[3][0].agent.id)
        assertEquals(setOf("research", "device"), layers[3][0].dependsOn.toSet())
        assertEquals(listOf("trainer"), layers[4].map { it.id })
        assertEquals(listOf("meeting"), layers[4][0].dependsOn)
        assertEquals(listOf("voice"), layers[5].map { it.id })
        assertEquals(setOf("research", "device", "meeting", "trainer"), layers[5][0].dependsOn.toSet())
    }

    @Test
    fun simpleTaskStillGetsPlannerAndVoice() {
        val plan = KayaAgentOrchestrator.plan("namaste kaya")
        assertEquals(listOf("managerplan", "plan", "voice"), plan.steps.map { it.id })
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
        assertTrue("trainer" in ids)
    }

    @Test
    fun managerIsFirstAndTrainerFollowsMeeting() {
        val plan = KayaAgentOrchestrator.plan("aaj ki khabar batao aur battery check karo")
        assertEquals("managerplan", plan.steps.first().id)
        assertEquals("manager", plan.steps.first().agent.id)
        val ids = plan.steps.map { it.id }
        assertTrue(ids.indexOf("meeting") < ids.indexOf("trainer"))
        assertTrue(ids.indexOf("trainer") < ids.indexOf("voice"))
        assertEquals(15, KayaAgents.ALL.size)
        assertTrue(KayaAgents.ALL.any { it.id == "manager" })
        assertTrue(KayaAgents.ALL.any { it.id == "trainer" })
    }

    @Test
    fun freeRotationCoversEveryActivity() {
        val ids = (0 until 14).map { KayaAgentOrchestrator.freeActivityForRound(it) }
        assertTrue(ids.containsAll(KayaAgentOrchestrator.FREE_ACTIVITY_IDS))
        assertEquals("device", KayaAgentOrchestrator.freeActivityForRound(0))
        assertEquals("device", KayaAgentOrchestrator.freeActivityForRound(7))
    }

    @Test
    fun brainSuggestionMapsToRealActivities() {
        assertEquals("research", KayaAgentOrchestrator.brainSuggestionActivity("Aaj ki khabar aur mausam dekho"))
        assertEquals("device", KayaAgentOrchestrator.brainSuggestionActivity("Battery aur storage check karo"))
        assertEquals("memory", KayaAgentOrchestrator.brainSuggestionActivity("Purani yaadein review karo"))
        assertEquals("trainer", KayaAgentOrchestrator.brainSuggestionActivity("Model ko train karke improve karo"))
        assertEquals("banking", KayaAgentOrchestrator.brainSuggestionActivity("Banking apps ki list dekho"))
        assertEquals("vision", KayaAgentOrchestrator.brainSuggestionActivity("Camera se photo dekho"))
        assertEquals(null, KayaAgentOrchestrator.brainSuggestionActivity("Bas aaram karo"))
    }

    @Test
    fun fiveFreeAgentsExistWithNoFixedSpecialty() {
        assertEquals(5, KayaAgents.FREE_ROAMERS.size)
        assertEquals(listOf("free1", "free2", "free3", "free4", "free5"), KayaAgents.FREE_ROAMERS.map { it.id })
        assertEquals(
            listOf("Jugadu (Free)", "Raju (Free)", "Babli (Free)", "Kanha (Free)", "Shanti (Free)"),
            KayaAgents.FREE_ROAMERS.map { it.name },
        )
        assertTrue(KayaAgents.FREE_ROAMERS.all { it in KayaAgents.ALL })
        assertTrue(KayaAgentOrchestrator.FREE_ROAM_LINES.isNotEmpty())
    }

    @Test
    fun everyNamedAgentCanBeAddressedByPersonalName() {
        KayaAgents.ALL.forEach { agent ->
            val name = agent.name.substringBefore(" ")
            assertEquals(listOf(agent.id), KayaAgentOrchestrator.matchedAgents("$name, tumse baat karni hai").map { it.id })
            val plan = KayaAgentOrchestrator.plan("$name aaj kya kar rahe ho?")
            val addressed = plan.steps.singleOrNull { it.id == "addressed" }
            assertEquals("addressed step missing for $name", agent.id, addressed?.agent?.id)
            assertEquals(listOf("addressed"), plan.steps.last().dependsOn)
        }
    }

    @Test
    fun plainRoleWordsDoNotHijackNormalCommands() {
        assertTrue(KayaAgentOrchestrator.matchedAgents("mera banking app kholo").isEmpty())
        assertTrue(KayaAgentOrchestrator.matchedAgents("device health dikhao").isEmpty())
        assertTrue(KayaAgentOrchestrator.matchedAgents("aaj ki khabar batao aur battery check karo").isEmpty())
        assertEquals(listOf("device"), KayaAgentOrchestrator.matchedAgents("device agent, battery check karo").map { it.id })
    }

    @Test
    fun groupAddressMakesAllAgentsAnswerTogether() {
        listOf("sab bolo", "sabko baat karne do", "sab ek saath bolo", "sab agents jawab do").forEach { text ->
            assertTrue("group address missed: $text", KayaAgentOrchestrator.isGroupAddress(text))
            val plan = KayaAgentOrchestrator.plan(text)
            assertEquals(15, plan.steps.count { it.id.startsWith("greet-") })
            assertEquals(15, plan.steps.last().dependsOn.size)
            assertEquals("voice", plan.steps.last().id)
        }
        assertTrue(!KayaAgentOrchestrator.isGroupAddress("aaj ki khabar batao"))
        assertTrue(!KayaAgentOrchestrator.isGroupAddress("agent room kholo"))
    }

    @Test
    fun multipleNamedAgentsAreNotMistakenForSingleAddress() {
        assertEquals(2, KayaAgentOrchestrator.matchedAgents("Aarav aur Rohan dono batao").size)
        assertTrue(KayaAgentOrchestrator.plan("Aarav aur Rohan dono batao").steps.none { it.id == "addressed" })
    }

    @Test
    fun allAgentsHaveDistinctIdsAndColors() {
        assertEquals(KayaAgents.ALL.size, KayaAgents.ALL.map { it.id }.distinct().size)
        assertEquals(KayaAgents.ALL.size, KayaAgents.ALL.map { it.colorHex }.distinct().size)
        assertEquals(KayaAgents.ALL.size, KayaAgents.ALL.map { it.name }.distinct().size)
        assertTrue(KayaAgents.ALL.all { it.name.contains("(") })
    }
}
