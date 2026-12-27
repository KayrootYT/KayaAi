package com.kayai.assistant.agent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Runs one dependency layer concurrently with structured cancellation.
 * If the parent or any worker is cancelled/fails, siblings are cancelled too.
 * Results preserve input order so callers can safely associate them with IDs.
 */
internal object KayaAgentParallelRunner {
    suspend fun <T, R> run(
        items: List<T>,
        worker: suspend (T) -> R,
    ): List<R> = coroutineScope {
        items.map { item ->
            async(Dispatchers.IO) { worker(item) }
        }.awaitAll()
    }
}
