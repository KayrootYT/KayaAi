package com.kayai.assistant.ai

/**
 * Small process-local state channel for the screen agent.
 * UI/overlay code can display or cancel the current task without granting
 * another component direct access to AccessibilityService internals.
 */
object KayaScreenTaskState {
    @Volatile var task: String = ""
        private set
    @Volatile var step: String = ""
        private set
    @Volatile var status: String = "Idle"
        private set
    @Volatile var cancelled: Boolean = false
        private set

    @Synchronized
    fun start(request: String) {
        task = request.trim().take(240)
        step = ""
        status = "Running"
        cancelled = false
    }

    @Synchronized
    fun update(stepText: String) {
        step = stepText.take(180)
        status = "Running"
    }

    @Synchronized
    fun cancel() {
        cancelled = true
        status = "Stopped"
    }

    @Synchronized
    fun finish(success: Boolean) {
        status = if (success) "Complete" else if (cancelled) "Stopped" else "Needs attention"
    }

    @Synchronized
    fun clear() {
        task = ""
        step = ""
        status = "Idle"
        cancelled = false
    }
}
