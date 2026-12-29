package com.kayai.assistant.ai

import com.kayai.assistant.PhoneConfirmationPolicy
import com.kayai.assistant.data.KayaSkillEntity
import java.util.Locale

/**
 * One-turn confirmation gate for actions proposed while an uploaded skill is active.
 * Nothing is executed until the user explicitly confirms on a later turn.
 */
internal object KayaSkillConfirmationGate {
    data class Pending(
        val skillId: Long,
        val skillName: String,
        val userRequest: String,
        val actions: List<KayAiActionCommand>,
        val createdAt: Long,
    )

    enum class Reply { CONFIRM, CANCEL, OTHER, EXPIRED }

    @Volatile
    private var pending: Pending? = null

    fun remember(skill: KayaSkillEntity, userRequest: String, actions: List<KayAiActionCommand>) {
        pending = Pending(
            skillId = skill.id,
            skillName = skill.name,
            userRequest = userRequest,
            actions = actions.toList(),
            createdAt = System.currentTimeMillis(),
        )
    }

    fun current(): Pending? {
        val value = pending ?: return null
        if (System.currentTimeMillis() - value.createdAt > TIMEOUT_MS) {
            pending = null
            return null
        }
        return value
    }

    fun pendingFor(request: String, skillId: Long): Pending? {
        val value = current() ?: return null
        return value.takeIf { it.skillId == skillId && it.userRequest == request }
    }

    fun clear() {
        pending = null
    }

    fun classify(input: String, item: Pending, nowMs: Long = System.currentTimeMillis()): Reply {
        if (nowMs < item.createdAt || nowMs - item.createdAt > TIMEOUT_MS) return Reply.EXPIRED
        val normalized = input.lowercase(Locale.ROOT).trim().trimEnd('.', '!', '?', '।')
        val extraConfirm = setOf(
            "confirm", "haan karo", "ha kar do", "haan kar do", "karo", "yes do it", "ok karo",
            "theek hai karo", "aage badho", "go ahead", "haan bhejo", "haan chalao",
            "हाँ करो", "हां करो", "आगे बढ़ो", "पुष्टि",
        )
        val extraCancel = setOf(
            "mat karo", "cancel karo", "cancel kar do", "na karo", "nahi karo", "rehne do",
            "मत करो", "कैंसल करो", "रहने दो",
        )
        if (normalized in extraConfirm) return Reply.CONFIRM
        if (normalized in extraCancel) return Reply.CANCEL
        return when (PhoneConfirmationPolicy.classify(input, item.createdAt, nowMs, TIMEOUT_MS)) {
            PhoneConfirmationPolicy.Reply.CONFIRM -> Reply.CONFIRM
            PhoneConfirmationPolicy.Reply.CANCEL -> Reply.CANCEL
            PhoneConfirmationPolicy.Reply.EXPIRED -> Reply.EXPIRED
            PhoneConfirmationPolicy.Reply.OTHER -> Reply.OTHER
        }
    }

    const val TIMEOUT_MS = 120_000L
}
