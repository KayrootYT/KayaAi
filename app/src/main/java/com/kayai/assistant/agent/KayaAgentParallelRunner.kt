package com.kayai.assistant.agent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout

/**
 * Runs one dependency layer concurrently with structured cancellation.
 * If the parent or any worker is cancelled/fails, siblings are cancelled too.
 * Results preserve input order so callers can safely associate them with IDs.
 */
internal object KayaAgentParallelRunner {
    /** Bound one worker so a stuck agent cannot hold a task forever. */
    suspend fun <R> runBounded(timeoutMs: Long = KayaAgentExecutionPolicy.STEP_TIMEOUT_MS, block: suspend () -> R): R =
        withTimeout(timeoutMs.coerceAtLeast(1L)) { block() }

    suspend fun <T, R> run(
        items: List<T>,
        worker: suspend (T) -> R,
    ): List<R> = coroutineScope {
        items.map { item ->
            async(Dispatchers.IO) { worker(item) }
        }.awaitAll()
    }
}
