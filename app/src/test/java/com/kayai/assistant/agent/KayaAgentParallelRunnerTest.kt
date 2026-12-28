package com.kayai.assistant.agent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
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

    @Test
    fun workerFailureCancelsItsRunningSibling() = runBlocking {
        val siblingStarted = CompletableDeferred<Unit>()
        val siblingCancelled = CompletableDeferred<Unit>()

        try {
            KayaAgentParallelRunner.run(listOf(1, 2)) { worker ->
                if (worker == 1) {
                    siblingStarted.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        siblingCancelled.complete(Unit)
                    }
                } else {
                    withTimeout(2_000L) { siblingStarted.await() }
                    throw IllegalStateException("worker failed")
                }
            }
            fail("Expected worker failure to escape the parallel layer")
        } catch (error: IllegalStateException) {
            assertEquals("worker failed", error.message)
        }

        withTimeout(2_000L) { siblingCancelled.await() }
    }
    @Test
    fun stuckWorkerIsStoppedByItsOwnTimeout() = runBlocking {
        try {
            KayaAgentParallelRunner.runBounded(30L) { awaitCancellation() }
            fail("Expected worker timeout")
        } catch (_: TimeoutCancellationException) {
            // Orchestrator records this as a failed step; parent cancellation remains distinct.
        }
    }

    @Test
    fun emptyLayerCompletesWithoutWorkers() = runBlocking {
        assertEquals(emptyList<Int>(), KayaAgentParallelRunner.run(emptyList<Int>()) { it })
    }
}
