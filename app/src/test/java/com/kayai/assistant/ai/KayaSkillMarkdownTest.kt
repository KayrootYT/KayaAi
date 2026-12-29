package com.kayai.assistant.ai

import com.kayai.assistant.data.KayaSkillEntity
import com.kayai.assistant.data.KayaSkillMarkdown
import com.kayai.assistant.data.KayaSkillMatcher
import com.kayai.assistant.data.KayaSkillSafety
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaSkillMarkdownTest {
    @Test
    fun parsesYamlFrontMatterAndBody() {
        val text = """
            ---
            name: Morning Brief
            description: "Weather aur reminders ka short summary"
            ---
            # Steps
            1. Weather batao
            2. Aaj ke reminders batao
        """.trimIndent()
        val result = KayaSkillMarkdown.parse("SKILL.md", text) as KayaSkillMarkdown.Result.Success
        assertEquals("Morning Brief", result.skill.name)
        assertEquals("Weather aur reminders ka short summary", result.skill.description)
        assertTrue(result.skill.instructions.startsWith("# Steps"))
        assertTrue(result.skill.instructions.contains("Aaj ke reminders batao"))
    }

    @Test
    fun fallsBackToFileNameWhenFrontMatterMissing() {
        val result = KayaSkillMarkdown.parse(
            "travel-planner.md",
            "Flight aur hotel options compare karo, phir user se confirm karo."
        ) as KayaSkillMarkdown.Result.Success
        assertEquals("travel-planner", result.skill.name)
        assertTrue(result.skill.description.startsWith("Flight aur hotel"))
        assertTrue(result.skill.instructions.contains("options compare karo"))
    }

    @Test
    fun rejectsInvalidFilesWithClearMessages() {
        assertTrue(KayaSkillMarkdown.parse("notes.txt", "hello") is KayaSkillMarkdown.Result.Failure)
        assertTrue(KayaSkillMarkdown.parse("empty.md", "   ") is KayaSkillMarkdown.Result.Failure)
        assertTrue(KayaSkillMarkdown.parse("big.md", "a".repeat(100 * 1024 + 1)) is KayaSkillMarkdown.Result.Failure)
        assertTrue(
            KayaSkillMarkdown.parse("broken.md", "---\nname: Broken\nbody without closing") is KayaSkillMarkdown.Result.Failure
        )
        val bodyOnly = "---\nname: Empty Body\n---\n"
        assertTrue(KayaSkillMarkdown.parse("empty-body.md", bodyOnly) is KayaSkillMarkdown.Result.Failure)
    }

    @Test
    fun batchOfThreeFilesStaysSeparate() {
        val files = listOf(
            "morning-brief.md" to "---\nname: Morning Brief\ndescription: Subah ka summary\n---\nWeather aur reminders batao.",
            "travel-planner.md" to "---\nname: Travel Planner\ndescription: Trip plan karo\n---\nBudget ke hisaab se itinerary banao.",
            "email-drafter.md" to "---\nname: Email Drafter\ndescription: Email draft likho\n---\nFormal email draft karo.",
        )
        val parsed = files.map { (name, body) ->
            (KayaSkillMarkdown.parse(name, body) as KayaSkillMarkdown.Result.Success).skill
        }
        assertEquals(3, parsed.size)
        assertEquals(setOf("Morning Brief", "Travel Planner", "Email Drafter"), parsed.map { it.name }.toSet())
        assertTrue(parsed[0].instructions.contains("Weather"))
        assertTrue(parsed[1].instructions.contains("itinerary"))
        assertTrue(parsed[2].instructions.contains("Formal email"))
        // A fourth file with the same name must be detectable as duplicate rather than merged.
        val duplicate = (KayaSkillMarkdown.parse(
            "morning-brief-copy.md",
            "---\nname: Morning Brief\ndescription: Updated summary\n---\nNaya summary batao."
        ) as KayaSkillMarkdown.Result.Success).skill
        assertEquals(duplicate.name, parsed[0].name)
    }

    @Test
    fun matcherPicksOnlyBestEnabledSkill() {
        val skills = listOf(
            KayaSkillEntity(1, "Morning Brief", "Subah ka weather aur reminders summary", "Weather aur reminders batao", enabled = true),
            KayaSkillEntity(2, "Travel Planner", "Trip itinerary aur budget plan", "Budget ke hisaab se itinerary banao", enabled = true),
            KayaSkillEntity(3, "Old Skill", "Email draft likho", "Formal email draft karo", enabled = false),
        )
        assertEquals(1L, KayaSkillMatcher.match(skills, "skill morning brief")?.id)
        assertEquals(1L, KayaSkillMatcher.match(skills, "aaj ka weather aur reminders summary do")?.id)
        assertEquals(2L, KayaSkillMatcher.match(skills, "trip itinerary budget plan banao")?.id)
        assertNull(KayaSkillMatcher.match(skills, "email draft likho"))
        assertNull(KayaSkillMatcher.match(skills, "hello kaise ho"))
    }

    @Test
    fun riskySkillRequiresConfirmationForDeviceActions() {
        val skill = KayaSkillEntity(
            1,
            "Email Sender",
            "Client ko email bhejo",
            "Gmail kholo aur email send karo",
        )
        assertTrue(KayaSkillSafety.skillIsRisky(skill))
        assertTrue(KayaSkillSafety.actionsNeedConfirmation(skill, listOf("OPEN_APP")))
        assertFalse(KayaSkillSafety.actionsNeedConfirmation(skill, listOf("TODO", "REMEMBER")))
        val safeSkill = KayaSkillEntity(2, "Study Notes", "Notes summarize karo", "Points mein summary do")
        assertFalse(KayaSkillSafety.skillIsRisky(safeSkill))
        assertFalse(KayaSkillSafety.actionsNeedConfirmation(safeSkill, listOf("OPEN_APP")))
    }

    @Test
    fun confirmationGateAcceptsOnlyExplicitApproval() {
        val entity = KayaSkillEntity(1, "Travel Planner", "Trip plan", "Cab book karo")
        KayaSkillConfirmationGate.remember(entity, "trip plan", listOf(KayAiActionCommand("OPEN_APP", "Uber")))
        val pending = KayaSkillConfirmationGate.current()
        assertNotNull(pending)
        assertEquals(
            KayaSkillConfirmationGate.Reply.CONFIRM,
            KayaSkillConfirmationGate.classify("haan", pending!!, pending.createdAt + 1000),
        )
        assertEquals(
            KayaSkillConfirmationGate.Reply.CANCEL,
            KayaSkillConfirmationGate.classify("nahi", pending, pending.createdAt + 1000),
        )
        assertEquals(
            KayaSkillConfirmationGate.Reply.EXPIRED,
            KayaSkillConfirmationGate.classify("haan", pending, pending.createdAt + KayaSkillConfirmationGate.TIMEOUT_MS + 1),
        )
        KayaSkillConfirmationGate.clear()
    }
}
