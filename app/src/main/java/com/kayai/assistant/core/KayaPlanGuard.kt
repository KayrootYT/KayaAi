package com.kayai.assistant.core

import com.kayai.assistant.ai.KayaTaskSafety
import com.kayai.assistant.ai.KayaTodoItem
import com.kayai.assistant.ai.KayaTaskTodoState
import java.util.Locale

/**
 * Phase 6 structured plan validator & idempotency guard.
 * Turns advisory checklist items into a bounded, risk-classified plan whose
 * preconditions are checked against [KayaCapabilityRegistry] before execution.
 * It never executes actions itself — [KayAiActionEngine] remains the executor.
 */
internal object KayaPlanGuard {
    data class PlanStep(
        val index: Int,
        val action: String,
        val target: String,
        val expectedObservation: String,
        val risk: KayaTaskSafety.Risk,
        val idempotent: Boolean,
    )

    data class TaskPlan(
        val request: String,
        val preconditions: List<String>,
        val steps: List<PlanStep>,
    ) {
        val needsConfirmation: Boolean get() = steps.any { it.risk == KayaTaskSafety.Risk.CONFIRMATION_REQUIRED }
    }

    data class ValidationResult(val ok: Boolean, val reasons: List<String>)

    private val CONSEQUENTIAL = setOf(
        "SEND_SMS", "SEND_WHATSAPP", "CALL", "SET_ALARM", "REMINDER",
        "CONFIRM_ACTION", "PLACE_ORDER", "PAY", "CHECKOUT", "DELETE"
    )

    fun isConsequential(actionType: String): Boolean = actionType.uppercase(Locale.ROOT) in CONSEQUENTIAL

    /** Stable signature for duplicate-send protection within one task. */
    fun stepSignature(actionType: String, payload: String): String =
        actionType.uppercase(Locale.ROOT) + "|" + payload.lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ").trim().take(160)

    fun planFromTodo(request: String, items: List<KayaTodoItem>): TaskPlan {
        val steps = items.take(18).mapIndexed { idx, item ->
            val risk = KayaTaskSafety.classify(item.content)
            val action = inferAction(item.content)
            PlanStep(
                index = idx + 1,
                action = action,
                target = item.content.take(140),
                expectedObservation = if (item.status == KayaTaskTodoState.COMPLETED) "Verified complete" else "Step visible on screen",
                risk = risk,
                idempotent = !isConsequential(action),
            )
        }
        val preconditions = buildList {
            if (steps.any { it.action in setOf("TAP_ID", "CLICK_TEXT", "TYPE_TEXT", "SCROLL", "VISION_TAP") }) add("SCREEN_AGENT")
            if (steps.any { it.action == "CAPTURE_AND_ANALYZE" }) add("SCREEN_CAPTURE")
        }
        return TaskPlan(request = request.take(200), preconditions = preconditions, steps = steps)
    }

    fun validate(plan: TaskPlan, capabilities: List<KayaCapabilityRegistry.Status>): ValidationResult {
        val reasons = mutableListOf<String>()
        if (plan.steps.isEmpty()) reasons += "Empty plan"
        if (plan.steps.size > 18) reasons += "Too many steps (>18)"
        plan.preconditions.forEach { needed ->
            val cap = capabilities.firstOrNull { it.capability.name.equals(needed, ignoreCase = true) }
            if (cap == null || !cap.available) reasons += "Precondition unavailable: $needed (${cap?.detail ?: "unknown"})"
        }
        plan.steps.forEach { step ->
            if (!KayaIntentRouter.isValidAction(step.action, step.target)) {
                reasons += "Invalid or sensitive action at step ${step.index}: ${step.action}"
            }
        }
        return ValidationResult(reasons.isEmpty(), reasons)
    }

    private fun inferAction(text: String): String {
        val q = text.lowercase(Locale.ROOT)
        return when {
            "read_screen" in q || "screen" in q && "read" in q -> "READ_SCREEN"
            "add" in q || "cart" in q || "select" in q || "choose" in q || "chuno" in q -> "CLICK_TEXT"
            "search" in q || "dhoondh" in q -> "BROWSER_SEARCH"
            "open" in q || "khol" in q -> "OPEN_APP"
            "type" in q || "likho" in q || "likh" in q -> "TYPE_TEXT"
            "tap" in q || "click" in q || "dabao" in q -> "CLICK_TEXT"
            "scroll" in q -> "SCROLL"
            "send" in q || "bhejo" in q -> "SEND_WHATSAPP"
            "call" in q || "phone" in q -> "CALL"
            "confirm" in q || "place order" in q || "pay" in q -> "CONFIRM_ACTION"
            else -> "READ_SCREEN"
        }
    }
}
