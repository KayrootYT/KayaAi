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
        val paused: Boolean = false,
    )

    @Volatile private var currentTask: String = ""
    @Volatile private var currentStepIndex: Int = 0
    @Volatile private var currentStepCount: Int = 0
    @Volatile private var currentStep: String = ""
    @Volatile private var currentStatus: String = "Idle"
    @Volatile private var currentNeedsConfirmation: Boolean = false
    @Volatile private var currentVerification: String = ""
    @Volatile private var currentPaused: Boolean = false

    @Volatile var cancelled: Boolean = false
        private set

    private const val PREFS = "kayai_screen_task_state"

    fun snapshot(): TaskStatus = TaskStatus(
        task = currentTask,
        stepIndex = currentStepIndex,
        stepCount = currentStepCount,
        step = currentStep,
        status = currentStatus,
        needsConfirmation = currentNeedsConfirmation,
        verification = currentVerification,
        paused = currentPaused,
    )

    @Synchronized fun start(request: String, stepCount: Int = 0) {
        currentTask = request.trim().take(240)
        currentStepIndex = 0
        currentStepCount = stepCount.coerceAtLeast(0)
        currentStep = ""
        currentStatus = "Running"
        currentNeedsConfirmation = false
        currentVerification = ""
        currentPaused = false
        cancelled = false
    }

    @Synchronized fun update(index: Int, count: Int, stepText: String) {
        currentStepIndex = index.coerceAtLeast(0)
        currentStepCount = count.coerceAtLeast(index)
        currentStep = stepText.take(180)
        // Never overwrite a confirmation stop / cancellation with "Running".
        if (!cancelled && currentStatus != "Confirmation required" && currentStatus != "Stopped") {
            currentStatus = if (currentPaused) "Paused" else "Running"
            currentNeedsConfirmation = false
        }
    }

    @Synchronized fun pause() {
        if (currentStatus == "Running") {
            currentPaused = true
            currentStatus = "Paused"
        }
    }

    @Synchronized fun resume() {
        currentPaused = false
        if (currentStatus == "Paused") currentStatus = "Running"
    }

    suspend fun awaitIfPaused() {
        while (currentPaused && !cancelled) kotlinx.coroutines.delay(120L)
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
        currentPaused = false
    }

    @Synchronized fun finish(success: Boolean) {
        currentStatus = when {
            cancelled -> "Stopped"
            success -> "Complete"
            else -> "Needs attention"
        }
        currentNeedsConfirmation = false
    }

    fun persist(context: android.content.Context) {
        val s = snapshot()
        context.applicationContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit()
            .putString("task", s.task)
            .putInt("step_index", s.stepIndex)
            .putInt("step_count", s.stepCount)
            .putString("step", s.step)
            .putString("status", s.status)
            .putBoolean("confirmation", s.needsConfirmation)
            .putString("verification", s.verification)
            .putBoolean("paused", s.paused)
            .putBoolean("cancelled", cancelled)
            .commit()
    }

    fun restore(context: android.content.Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        synchronized(this) {
            val restoredStatus = prefs.getString("status", "Idle").orEmpty()
            val active = restoredStatus == "Running" ||
                restoredStatus == "Paused" ||
                restoredStatus == "Confirmation required"
            if (!active) {
                // Completed/stopped/failed tasks are never restored as a stuck card.
                clearLocked()
                prefs.edit().clear().commit()
                return
            }
            currentTask = prefs.getString("task", "").orEmpty()
            currentStepIndex = prefs.getInt("step_index", 0)
            currentStepCount = prefs.getInt("step_count", 0)
            currentStep = prefs.getString("step", "").orEmpty()
            currentStatus = restoredStatus
            currentNeedsConfirmation = prefs.getBoolean("confirmation", false)
            currentVerification = prefs.getString("verification", "").orEmpty()
            currentPaused = prefs.getBoolean("paused", false)
            cancelled = prefs.getBoolean("cancelled", false)
        }
    }

    @Synchronized fun clear() {
        clearLocked()
    }

    private fun clearLocked() {
        currentTask = ""
        currentStepIndex = 0
        currentStepCount = 0
        currentStep = ""
        currentStatus = "Idle"
        currentNeedsConfirmation = false
        currentVerification = ""
        currentPaused = false
        cancelled = false
    }
}
