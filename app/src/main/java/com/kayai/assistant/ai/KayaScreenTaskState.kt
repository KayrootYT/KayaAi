package com.kayai.assistant.ai

/**
 * Process-local state for a generic on-screen task.
 * It is only for UI/status and cancellation; actions remain in the authorization-guarded engine.
 */
object KayaScreenTaskState {
    data class TaskStatus(
        val task: String,
        val stepIndex: Int,
        val stepCount: Int,
        val step: String,
        val status: String,
        val needsConfirmation: Boolean = false,
        val verification: String = "",
    )

    @Volatile private var currentTask: String = ""
    @Volatile private var currentStepIndex: Int = 0
    @Volatile private var currentStepCount: Int = 0
    @Volatile private var currentStep: String = ""
    @Volatile private var currentStatus: String = "Idle"
    @Volatile private var currentNeedsConfirmation: Boolean = false
    @Volatile private var currentVerification: String = ""

    @Volatile var cancelled: Boolean = false
        private set

    fun snapshot(): TaskStatus = TaskStatus(
        task = currentTask,
        stepIndex = currentStepIndex,
        stepCount = currentStepCount,
        step = currentStep,
        status = currentStatus,
        needsConfirmation = currentNeedsConfirmation,
        verification = currentVerification,
    )

    @Synchronized fun start(request: String, stepCount: Int = 0) {
        currentTask = request.trim().take(240)
        currentStepIndex = 0
        currentStepCount = stepCount.coerceAtLeast(0)
        currentStep = ""
        currentStatus = "Running"
        currentNeedsConfirmation = false
        currentVerification = ""
        cancelled = false
    }

    @Synchronized fun update(index: Int, count: Int, stepText: String) {
        currentStepIndex = index.coerceAtLeast(0)
        currentStepCount = count.coerceAtLeast(index)
        currentStep = stepText.take(180)
        currentStatus = "Running"
        currentNeedsConfirmation = false
    }

    @Synchronized fun verify(message: String) {
        currentVerification = message.take(220)
    }

    @Synchronized fun requireConfirmation(message: String) {
        currentNeedsConfirmation = true
        currentStatus = "Confirmation required"
        currentVerification = message.take(220)
    }

    @Synchronized fun approveConfirmation() {
        currentNeedsConfirmation = false
        currentStatus = "Running"
    }

    @Synchronized fun cancel() {
        cancelled = true
        currentStatus = "Stopped"
        currentNeedsConfirmation = false
    }

    @Synchronized fun finish(success: Boolean) {
        currentStatus = when {
            cancelled -> "Stopped"
            success -> "Complete"
            else -> "Needs attention"
        }
        currentNeedsConfirmation = false
    }

    @Synchronized fun clear() {
        currentTask = ""
        currentStepIndex = 0
        currentStepCount = 0
        currentStep = ""
        currentStatus = "Idle"
        currentNeedsConfirmation = false
        currentVerification = ""
        cancelled = false
    }
}
