package com.kayai.assistant.agent

/**
 * Execution gate for the task DAG. A dependent agent may run only after every
 * prerequisite has produced a successful result in an earlier execution layer.
 */
object KayaAgentExecutionPolicy {
    private const val FAILURE_PREFIX = "Kaam nahi ho paya:"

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
