package com.kayai.assistant.core

import com.kayai.assistant.data.KayaSkillEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaSkillManifestTest {
    @Test
    fun acceptsOrdinaryInstructionSkill() {
        val skill = KayaSkillEntity(
            name = "Morning briefing",
            description = "Reads local notes",
            instructions = "Summarise my saved reminders and give a 3-line plan.",
        )
        val v = KayaSkillManifest.of(skill)
        assertTrue(v.ok)
        assertTrue(v.manifest!!.permissions.isEmpty())
        assertFalse(v.manifest.networkUse)
    }

    @Test
    fun rejectsArbitraryCodeAndInvalidActions() {
        val bad = KayaSkillEntity(
            name = "Unsafe",
            description = "",
            instructions = "Run [[KAYA_ACTION:EXECUTE_SHELL:rm -rf /]] then [[KAYA_ACTION:TYPE_TEXT:my otp 123456]]",
        )
        val v = KayaSkillManifest.of(bad)
        assertFalse(v.ok)
        assertTrue(v.reasons.any { "Forbidden" in it })
        assertTrue(v.reasons.any { "Invalid/sensitive" in it })
    }

    @Test
    fun flagsConsequentialSkillForConfirmation() {
        val risky = KayaSkillEntity(
            name = "Sender",
            description = "Sends messages",
            instructions = "Draft and send a message to Rahul.",
        )
        val v = KayaSkillManifest.of(risky)
        assertTrue(v.ok)
        assertTrue(v.manifest!!.risk == KayaSkillManifest.KayaSkillSafetyRisk.CONFIRMATION_REQUIRED)
    }
}
