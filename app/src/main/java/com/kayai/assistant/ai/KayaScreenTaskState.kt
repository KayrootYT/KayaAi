package com.kayai.assistant.ai

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Authoritative, persisted state for one on-screen task (Phase 1 control plane).
 * It is the single source of truth for queued/running/paused/awaiting-confirmation/
 * completed/failed/cancelled status, cancellation and the bounded audit trail.
 * Actions remain in the authorization-guarded [KayAiActionEngine].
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
        val taskId: String = "",
        val createdAtMs: Long = 0L,
        val audit: List<String> = emptyList(),
    ) {
        val isActive: Boolean get() = status in ACTIVE_STATUSES
    }

    /** Flow stream of state transitions for UI, overlay and notification consumers. */
    sealed interface TaskEvent {
        data class Started(val taskId: String, val request: String) : TaskEvent
        data class Step(val taskId: String, val index: Int, val step: String) : TaskEvent
        data class ConfirmationRequired(val taskId: String, val reason: String) : TaskEvent
        data class Completed(val taskId: String, val success: Boolean, val status: String) : TaskEvent
        data class Cancelled(val taskId: String) : TaskEvent
        data class Audit(val taskId: String, val entry: String) : TaskEvent
    }

    val ACTIVE_STATUSES = setOf("Running", "Paused", "Confirmation required")
    private const val PREFS = "kayai_screen_task_state"
    private const val MAX_AUDIT = 30

    @Volatile private var currentTask: String = ""
    @Volatile private var currentStepIndex: Int = 0
    @Volatile private var currentStepCount: Int = 0
    @Volatile private var currentStep: String = ""
    @Volatile private var currentStatus: String = "Idle"
    @Volatile private var currentNeedsConfirmation: Boolean = false
    @Volatile private var currentVerification: String = ""
    @Volatile private var currentPaused: Boolean = false
    @Volatile private var currentTaskId: String = ""
    @Volatile private var createdAtMs: Long = 0L
    private val auditLog = ArrayDeque<String>()
    @Volatile private var committedSignatures: Set<String> = emptySet()

    @Volatile var cancelled: Boolean = false
        private set

    private val _state = MutableStateFlow(snapshot())
    val state: StateFlow<TaskStatus> = _state.asStateFlow()
    private val _events = MutableSharedFlow<TaskEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<TaskEvent> = _events.asSharedFlow()

    fun snapshot(): TaskStatus = TaskStatus(
        task = currentTask,
        stepIndex = currentStepIndex,
        stepCount = currentStepCount,
        step = currentStep,
        status = currentStatus,
        needsConfirmation = currentNeedsConfirmation,
        verification = currentVerification,
        paused = currentPaused,
        taskId = currentTaskId,
        createdAtMs = createdAtMs,
        audit = auditLog.toList(),
    )

    private fun emit() {
        _state.value = snapshot()
    }

    private fun emitEvent(event: TaskEvent) {
        _events.tryEmit(event)
    }

    /** Redacts OTPs, card-like numbers and long digit runs before recording audit lines. */
    internal fun redact(text: String): String = text
        .replace(Regex("""\b(?:\d[ -]?){6,}\b"""), "[redacted]")
        .replace(Regex("""(?i)\b(otp|cvv|pin|password|passcode)\s*[:=]?\s*\S+"""), "[secret redacted]")
        .take(180)

    @Synchronized fun recordAudit(entry: String) {
        val clean = redact(entry)
        if (clean.isBlank()) return
        auditLog.addLast(clean)
        while (auditLog.size > MAX_AUDIT) auditLog.removeFirst()
        emit()
        emitEvent(TaskEvent.Audit(currentTaskId, clean))
    }

    /**
     * Idempotency guard for consequential steps (send/call/order/pay): returns false
     * if the exact signature was already committed during this task.
     */
    @Synchronized fun markCommitted(signature: String): Boolean {
        if (signature.isBlank() || signature in committedSignatures) return false
        committedSignatures = (committedSignatures + signature).toList().takeLast(12).toSet()
        return true
    }

    fun wasCommitted(signature: String): Boolean = signature in committedSignatures

    /** Starts a task with a unique ID, creation time and a bounded audit trail. */
    @Synchronized fun startTask(request: String, stepCount: Int = 0): String {
        start(request, stepCount)
        return currentTaskId
    }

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
        currentTaskId = "t-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(6)}"
        createdAtMs = System.currentTimeMillis()
        committedSignatures = emptySet()
        auditLog.clear()
        auditLog.addLast("Task started: ${redact(currentTask)}")
        emit()
        emitEvent(TaskEvent.Started(currentTaskId, currentTask))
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
        recordAudit("Step $currentStepIndex/$currentStepCount: $currentStep")
        emitEvent(TaskEvent.Step(currentTaskId, currentStepIndex, currentStep))
        emit()
    }

    @Synchronized fun pause() {
        if (currentStatus == "Running") {
            currentPaused = true
            currentStatus = "Paused"
            recordAudit("Paused by user")
            emit()
        }
    }

    @Synchronized fun resume() {
        currentPaused = false
        if (currentStatus == "Paused") {
            currentStatus = "Running"
            recordAudit("Resumed by user")
            emit()
        }
    }

    suspend fun awaitIfPaused() {
        while (currentPaused && !cancelled) kotlinx.coroutines.delay(120L)
    }

    @Synchronized fun verify(message: String) {
        currentVerification = message.take(220)
        recordAudit("Verified: $currentVerification")
        emit()
    }

    @Synchronized fun requireConfirmation(message: String) {
        currentNeedsConfirmation = true
        currentStatus = "Confirmation required"
        currentVerification = message.take(220)
        recordAudit("Confirmation required: $currentVerification")
        emit()
        emitEvent(TaskEvent.ConfirmationRequired(currentTaskId, currentVerification))
    }

    @Synchronized fun approveConfirmation() {
        currentNeedsConfirmation = false
        currentStatus = "Running"
        recordAudit("Confirmation approved")
        emit()
    }

    @Synchronized fun cancel() {
        cancelled = true
        currentStatus = "Stopped"
        currentNeedsConfirmation = false
        currentPaused = false
        recordAudit("Cancelled by user")
        emit()
        emitEvent(TaskEvent.Cancelled(currentTaskId))
    }

    @Synchronized fun finish(success: Boolean) {
        currentStatus = when {
            cancelled -> "Stopped"
            success -> "Complete"
            else -> "Needs attention"
        }
        currentNeedsConfirmation = false
        recordAudit("Finished: $currentStatus")
        emit()
        emitEvent(TaskEvent.Completed(currentTaskId, success, currentStatus))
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
            .putString("task_id", s.taskId)
            .putLong("created_at", s.createdAtMs)
            .putString("audit", s.audit.joinToString("\n"))
            .putString("committed", committedSignatures.joinToString("\n"))
            .commit()
    }

    fun restore(context: android.content.Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        synchronized(this) {
            val restoredStatus = prefs.getString("status", "Idle").orEmpty()
            if (restoredStatus !in ACTIVE_STATUSES) {
                // Completed/stopped/failed tasks are never restored as a stuck card.
                clearLocked()
                prefs.edit().clear().commit()
                emit()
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
            currentTaskId = prefs.getString("task_id", "").orEmpty()
            createdAtMs = prefs.getLong("created_at", 0L)
            auditLog.clear()
            prefs.getString("audit", "").orEmpty().lineSequence().filter { it.isNotBlank() }.forEach { auditLog.addLast(it) }
            committedSignatures = prefs.getString("committed", "").orEmpty()
                .lineSequence().filter { it.isNotBlank() }.toSet()
            emit()
        }
    }

    @Synchronized fun clear() {
        clearLocked()
        emit()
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
        currentTaskId = ""
        createdAtMs = 0L
        committedSignatures = emptySet()
        auditLog.clear()
    }
}
