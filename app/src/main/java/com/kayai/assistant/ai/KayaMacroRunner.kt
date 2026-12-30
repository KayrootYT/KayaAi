package com.kayai.assistant.ai

import android.accessibilityservice.AccessibilityService
import android.content.Context
import com.kayai.assistant.KayAiAccessibilityService
import com.kayai.assistant.PhoneActionDispatcher
import com.kayai.assistant.device.KayaScreenAgentPolicy
import kotlinx.coroutines.delay

data class MacroRunResult(
    val ok: Boolean,
    val notes: List<String>,
    val capturedText: String = "",
    val failedStep: String? = null,
    val cancelled: Boolean = false,
)

/**
 * Deterministic executor for [KayaBuiltinMacros].
 * Runs one macro step at a time against the accessibility service; optional steps are skipped
 * when their target is absent, required steps fail fast so the caller can fall back to the AI agent.
 */
object KayaMacroRunner {
    private const val POLL_MS = 700L
    private const val MIN_WAIT_MS = 200L
    private const val MAX_SINGLE_WAIT_SECONDS = 20

    suspend fun run(
        context: Context,
        match: MacroMatch,
        onProgress: (String) -> Unit = {},
        trackTaskState: Boolean = true,
    ): MacroRunResult {
        val macro = match.macro
        val notes = mutableListOf<String>()
        val renderedParams = match.params.mapValues { (_, value) -> value.trim() }
        var capturedText = ""
        var failedStep: String? = null
        var cancelled = false
        val taskLabel = (macro.name + ": " + renderedParams.values.filter { it.isNotBlank() }.joinToString(" "))
            .trim().take(200)

        if (trackTaskState) {
            runCatching { KayaScreenTaskState.restore(context) }
            KayaScreenTaskState.start(taskLabel, macro.steps.size)
            KayaScreenTaskState.persist(context)
            KayaScreenAgentPolicy.record(context, taskLabel, "Running", "0/${macro.steps.size}: ${macro.name}")
        }

        for ((index, step) in macro.steps.withIndex()) {
            if (KayaScreenTaskState.cancelled) {
                cancelled = true
                break
            }
            val args = step.args.mapValues { (_, value) ->
                KayaBuiltinMacros.render(value, renderedParams)
            }
            val argPreview = args.values.joinToString(" ").take(100)
            onProgress("${macro.name} (${index + 1}/${macro.steps.size}): ${step.tool}")
            if (trackTaskState) {
                KayaScreenTaskState.update(index + 1, macro.steps.size, "${step.tool}: $argPreview")
                KayaScreenTaskState.persist(context)
            }
            val error = runStep(context, step.tool, args, notes) { capturedText = it }
            if (error != null) {
                if (step.optional) {
                    notes += "Optional step skipped (${step.tool} ${argPreview.take(60)}): $error"
                    continue
                }
                failedStep = "${step.tool} (${argPreview.take(80)}): $error"
                break
            }
        }

        val ok = failedStep == null && !cancelled
        if (trackTaskState) {
            when {
                cancelled -> KayaScreenTaskState.cancel()
                ok -> KayaScreenTaskState.finish(true)
                else -> KayaScreenTaskState.finish(false)
            }
            KayaScreenTaskState.persist(context)
            KayaScreenAgentPolicy.record(
                context,
                taskLabel,
                if (ok) "Complete" else if (cancelled) "Stopped" else "Needs attention",
                failedStep ?: if (cancelled) "user stopped" else "done"
            )
        }
        return MacroRunResult(
            ok = ok,
            notes = notes.toList(),
            capturedText = capturedText,
            failedStep = failedStep,
            cancelled = cancelled,
        )
    }

    private suspend fun runStep(
        context: Context,
        tool: String,
        args: Map<String, String>,
        notes: MutableList<String>,
        onCapturedText: (String) -> Unit
    ): String? = when (tool) {
        "open_app_by_name" -> {
            val name = args["name"].orEmpty().trim()
            if (name.isBlank()) "App name missing"
            else {
                val res = PhoneActionDispatcher.execute(context, "open $name")
                if (!res.opened) {
                    res.message.ifBlank { "'$name' app khol nahi paya" }
                } else {
                    notes += res.message.ifBlank { "Opened $name" }
                    null
                }
            }
        }

        "wait" -> {
            val seconds = args["seconds"]?.toDoubleOrNull()
                ?.coerceIn(0.0, MAX_SINGLE_WAIT_SECONDS.toDouble()) ?: 1.0
            val error = sleepCancellable((seconds * 1000).toLong().coerceAtLeast(MIN_WAIT_MS))
            if (error == null) notes += "Waited ${seconds.toInt()}s"
            error
        }

        "tap_text" -> {
            val wanted = args["text"].orEmpty().trim()
            if (wanted.isBlank()) {
                "tap_text text missing"
            } else {
                val svc = KayAiAccessibilityService.instance
                when {
                    svc == null -> "Accessibility service ON nahi hai"
                    else -> {
                        val blocked = svc.screenAgentBlockReason()
                        if (blocked != null) blocked
                        else if (svc.clickByText(wanted)) {
                            notes += "Tapped '$wanted'"
                            null
                        } else {
                            "screen par '$wanted' control nahi mila"
                        }
                    }
                }
            }
        }

        "type_text" -> {
            val text = args["text"].orEmpty()
            if (text.isBlank()) {
                "type_text text empty"
            } else {
                val svc = KayAiAccessibilityService.instance
                when {
                    svc == null -> "Accessibility service ON nahi hai"
                    else -> {
                        val blocked = svc.screenAgentBlockReason()
                        if (blocked != null) blocked
                        else if (svc.typeText(text)) {
                            notes += "Typed text (${text.length} chars)"
                            null
                        } else {
                            "safe input field nahi mila ya text sensitive hai"
                        }
                    }
                }
            }
        }

        "wait_for_screen_text" -> {
            val wanted = args["text"].orEmpty().trim()
            if (wanted.isBlank()) {
                "wait_for_screen_text text missing"
            } else {
                val appear = !args["mode"].orEmpty().trim().equals("disappear", ignoreCase = true)
                val timeoutSeconds = args["timeout_seconds"]?.filter(Char::isDigit)?.toLongOrNull()
                    ?.coerceIn(1L, 600L) ?: 60L
                val svc = KayAiAccessibilityService.instance
                when {
                    svc == null -> "Accessibility service ON nahi hai"
                    else -> {
                        val blocked = svc.screenAgentBlockReason()
                        if (blocked != null) blocked
                        else {
                            val deadline = System.currentTimeMillis() + timeoutSeconds * 1000L
                            var outcome: String? = "timeout ${timeoutSeconds}s — '$wanted' " +
                                if (appear) "nahi dikha" else "abhi bhi screen par hai"
                            while (true) {
                                if (KayaScreenTaskState.cancelled) {
                                    outcome = "task stop ho gaya"
                                    break
                                }
                                val screenText = svc.captureScreenContext(4_000).orEmpty()
                                val visible = screenText.isNotBlank() &&
                                    screenText.contains(wanted, ignoreCase = true)
                                if (screenText.isNotBlank() && visible == appear) {
                                    notes += if (appear) "Text appeared: '$wanted'" else "Text disappeared: '$wanted'"
                                    outcome = null
                                    break
                                }
                                if (System.currentTimeMillis() >= deadline) break
                                delay(POLL_MS)
                            }
                            outcome
                        }
                    }
                }
            }
        }

        "go_back" -> {
            val svc = KayAiAccessibilityService.instance
            when {
                svc == null -> "Accessibility service ON nahi hai"
                else -> {
                    val blocked = svc.screenAgentBlockReason()
                    if (blocked != null) blocked
                    else if (svc.runGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)) {
                        notes += "Went back"
                        null
                    } else {
                        "back nahi ho paya"
                    }
                }
            }
        }

        "read_screen_text" -> {
            val svc = KayAiAccessibilityService.instance
            if (svc == null) {
                "Accessibility service ON nahi hai"
            } else {
                val blocked = svc.screenAgentBlockReason()
                if (blocked != null) blocked
                else {
                    val text = svc.captureScreenContext(4_000).orEmpty().trim()
                    if (text.isBlank()) {
                        "screen text nahi mila (Screen awareness/Accessibility check karo)"
                    } else {
                        onCapturedText(text)
                        notes += "Screen text read (${text.length} chars)"
                        null
                    }
                }
            }
        }

        else -> "unsupported macro tool '$tool'"
    }

    private suspend fun sleepCancellable(ms: Long): String? {
        var remaining = ms
        while (remaining > 0) {
            if (KayaScreenTaskState.cancelled) return "task stop ho gaya"
            val chunk = minOf(remaining, 200L)
            delay(chunk)
            remaining -= chunk
        }
        return null
    }
}
