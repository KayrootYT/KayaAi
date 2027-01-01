package com.kayai.assistant.core

import com.kayai.assistant.data.KayaSkillEntity
import com.kayai.assistant.data.KayaSkillSafety

/**
 * Phase 9 Skill Manifest / permission policy validation.
 * Skills are user-authored instruction text (never downloaded executable code).
 * Every skill's declared action tags and risky capabilities are validated before
 * it can be saved or run; the main coordinator remains the sole authority.
 */
internal object KayaSkillManifest {
    data class Manifest(
        val name: String,
        val description: String,
        val inputs: List<String>,
        val outputs: List<String>,
        val permissions: List<String>,
        val networkUse: Boolean,
        val risk: KayaSkillSafetyRisk,
        val actionTypes: List<String>,
    )

    enum class KayaSkillSafetyRisk { SAFE, REVIEW, CONFIRMATION_REQUIRED }

    data class Validation(val ok: Boolean, val reasons: List<String>, val manifest: Manifest?)

    private val ACTION_TAG = Regex("""\[\[KAYA_ACTION:([A-Z_]+):([^\]]*)\]\]""")
    private val FORBIDDEN = listOf("EXECUTE_SHELL", "RUN_CODE", "DOWNLOAD_EXECUTE", "INSTALL_APK", "BYPASS_CONFIRM")

    fun of(skill: KayaSkillEntity): Validation {
        val reasons = mutableListOf<String>()
        val text = listOf(skill.name, skill.description, skill.instructions).joinToString("\n")
        if (skill.name.isBlank()) reasons += "Skill name required"
        if (skill.instructions.isBlank()) reasons += "Skill instructions required"
        if (skill.name.length > 80 || skill.instructions.length > 8_000) reasons += "Skill exceeds size limits"
        FORBIDDEN.forEach { bad ->
            if (text.contains(bad, ignoreCase = true)) reasons += "Forbidden capability: $bad"
        }
        val actions = ACTION_TAG.findAll(skill.instructions).toList()
        actions.forEach { m ->
            val type = m.groupValues[1]
            val payload = m.groupValues[2]
            if (!KayaIntentRouter.isValidAction(type, payload)) reasons += "Invalid/sensitive skill action: $type"
        }
        val permissions = buildList {
            if (actions.any { it.groupValues[1] in setOf("OPEN_APP", "TAP_ID", "CLICK_TEXT", "TYPE_TEXT", "SCROLL") }) add("Screen Agent")
            if (actions.any { it.groupValues[1] in setOf("SEND_SMS", "SEND_WHATSAPP", "CALL") }) add("Contacts / Messaging (confirmation)")
            if (actions.any { it.groupValues[1] == "BROWSER_SEARCH" }) add("Internet")
        }
        val risk = when {
            KayaSkillSafety.skillIsRisky(skill) || actions.any { KayaPlanGuard.isConsequential(it.groupValues[1]) } ->
                KayaSkillSafetyRisk.CONFIRMATION_REQUIRED
            permissions.isNotEmpty() -> KayaSkillSafetyRisk.REVIEW
            else -> KayaSkillSafetyRisk.SAFE
        }
        val manifest = if (reasons.isEmpty()) Manifest(
            name = skill.name.trim(),
            description = skill.description.trim(),
            inputs = listOf("user request"),
            outputs = listOf("verified action / answer"),
            permissions = permissions,
            networkUse = "http" in text.lowercase() || "Internet" in permissions,
            risk = risk,
            actionTypes = actions.map { it.groupValues[1] }.distinct(),
        ) else null
        return Validation(reasons.isEmpty(), reasons, manifest)
    }
}
