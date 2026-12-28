package com.kayai.assistant.agent

/**
 * Execution gate for the task DAG. A dependent agent may run only after every
 * prerequisite has produced a successful result in an earlier execution layer.
 */
object KayaAgentExecutionPolicy {
    private const val FAILURE_PREFIX = "Kaam nahi ho paya:"
    private const val MAX_READ_ONLY_ATTEMPTS = 2
    const val STEP_TIMEOUT_MS = 90_000L

    // Explicit allowlist: these workers only read local data or analyze local state.
    // Vision/research are excluded because a retry can repeat billable remote requests.
    // Browser, banking, phone/device-control, voice and other side-effect agents
    // are intentionally excluded to prevent duplicate actions on retry.
    private val RETRYABLE_READ_ONLY_AGENTS = setOf(
        "device", "memory", "apps",
    )

    fun maxAttempts(agentId: String): Int =
        if (agentId in RETRYABLE_READ_ONLY_AGENTS) MAX_READ_ONLY_ATTEMPTS else 1

    fun shouldRetry(agentId: String, currentAttempt: Int): Boolean =
        currentAttempt in 1 until maxAttempts(agentId)

    fun failureResult(reason: String): String =
        "$FAILURE_PREFIX ${reason.trim().ifBlank { "unknown error" }}".take(260)

    fun isFailure(result: String): Boolean =
        result.startsWith(FAILURE_PREFIX, ignoreCase = true)

    /**
     * Returns prerequisite IDs that are missing or explicitly failed.
     * Missing output is treated as failure (fail closed), never as empty context.
     */
    fun failedDependencies(
        step: KayaAgentStep,
        results: Map<String, String>,
    ): List<String> = step.dependsOn.filter { dependencyId ->
        val result = results[dependencyId]
        result == null || isFailure(result)
    }
}
