package com.kayai.assistant.core

import android.content.Context
import com.kayai.assistant.ai.KayaScreenTaskState
import com.kayai.assistant.ai.KayaAgentNarration

/**
 * Thin Phase 1 coordinator / authoritative control plane.
 *
 * It classifies the user's intent with [KayaIntentRouter], blocks or confirms
 * consequential state transitions through [KayaScreenTaskState], and records a
 * bounded audit trail. It deliberately does NOT duplicate the existing AI brain,
 * voice engine, memory store or action router — those remain the sole executors.
 */
internal object KayaAssistantCoordinator {
    sealed interface Outcome {
        data class Continue(val intent: KayaIntentRouter.Intent) : Outcome
        data class Handled(val intent: KayaIntentRouter.Intent, val reply: String, val speak: Boolean = true) : Outcome
    }

    /** Called at the single voice/chat entry before any existing executor runs. */
    fun preRoute(context: Context, input: String): Outcome {
        val command = KayaIntentRouter.toCommand(input)
        val task = KayaScreenTaskState.snapshot()
        return when (command) {
            is KayaIntentRouter.KayaCommand.Interrupt -> {
                KayaScreenTaskState.cancel()
                KayaScreenTaskState.persist(context)
                KayaAgentNarration.clear()
                runCatching { com.kayai.assistant.device.KayaScreenCapture.stop() }
                Outcome.Handled(KayaIntentRouter.Intent.INTERRUPT, "Current task stop kar diya.")
            }
            is KayaIntentRouter.KayaCommand.Confirmation -> {
                val pending = task.needsConfirmation || com.kayai.assistant.PhoneControl.hasPendingConfirmation()
                if (!pending) {
                    Outcome.Continue(KayaIntentRouter.Intent.CONFIRMATION)
                } else if (command.approved) {
                    if (task.needsConfirmation) {
                        KayaScreenTaskState.approveConfirmation()
                        KayaScreenTaskState.persist(context)
                    }
                    Outcome.Handled(KayaIntentRouter.Intent.CONFIRMATION, "Theek hai, aage badh rahi hoon.")
                } else {
                    KayaScreenTaskState.cancel()
                    KayaScreenTaskState.persist(context)
                    Outcome.Handled(KayaIntentRouter.Intent.CONFIRMATION, "Theek hai, kaam rok diya.")
                }
            }
            else -> {
                if (task.isActive) {
                    KayaScreenTaskState.recordAudit("User input (${command.javaClass.simpleName}): ${input.take(120)}")
                }
                Outcome.Continue(KayaIntentRouter.classify(input))
            }
        }
    }

    /** Records concise redacted capability/routing diagnostics for the audit timeline. */
    fun recordRoute(intent: KayaIntentRouter.Intent, ok: Boolean, summary: String) {
        if (KayaScreenTaskState.snapshot().isActive) {
            KayaScreenTaskState.recordAudit("Route=${intent.name} ok=$ok :: ${summary.take(120)}")
        }
    }
}
