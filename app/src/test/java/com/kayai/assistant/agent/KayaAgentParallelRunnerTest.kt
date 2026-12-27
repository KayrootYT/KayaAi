package com.kayai.assistant.agent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class KayaAgentParallelRunnerTest {
    @Test
    fun runsIndependentWorkersConcurrentlyAndPreservesOrder() = runBlocking {
        val result = KayaAgentParallelRunner.run(listOf(1, 2, 3)) { value ->
            value * 10
        }
        assertEquals(listOf(10, 20, 30), result)
    }

    @Test
    fun cancellingLayerCancelsEveryRunningWorker() = runBlocking {
        val startedCount = AtomicInteger()
        val cancelledCount = AtomicInteger()
        val allStarted = CompletableDeferred<Unit>()
        val job = launch {
            KayaAgentParallelRunner.run(listOf(1, 2)) {
                if (startedCount.incrementAndGet() == 2) allStarted.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelledCount.incrementAndGet()
                }
            }
        }

        withTimeout(2_000L) { allStarted.await() }
        job.cancelAndJoin()
        assertEquals(2, cancelledCount.get())
    }
}
