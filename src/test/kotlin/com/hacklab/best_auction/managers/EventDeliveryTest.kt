package com.hacklab.best_auction.managers

import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import kotlin.test.*

class EventDeliveryTest {
    private val delayed = ArrayDeque<Runnable>()
    private val failures = mutableListOf<Int>()
    private val calls = mutableListOf<Int>()

    private fun delivery(send: (Int) -> CompletableFuture<Boolean>) = EventDelivery<Int>(
        2, Executor { delayed.addLast(it) }, { calls.add(it); send(it) }, { failures.add(it) }, Executor { it.run() }
    )

    @Test
    fun transportAndStatusFailuresWaitBeforeRetryingInOrder() {
        val queue = delivery {
            when (calls.size) {
                1 -> CompletableFuture.failedFuture(IllegalStateException())
                2 -> CompletableFuture.completedFuture(false)
                else -> CompletableFuture.completedFuture(true)
            }
        }
        queue.offer(1)
        queue.offer(2)
        assertEquals(listOf(1), calls)
        assertEquals(2, queue.size)
        delayed.removeFirst().run()
        assertEquals(listOf(1, 1), calls)
        delayed.removeFirst().run()
        assertEquals(listOf(1, 1, 1, 2), calls)
        assertTrue(failures.isEmpty())
        assertEquals(0, queue.close(0))
    }

    @Test
    fun exhaustedRetriesAllowTheNextEventThrough() {
        val queue = delivery { if (it == 1) error("Offline") else CompletableFuture.completedFuture(true) }
        queue.offer(1)
        queue.offer(2)
        repeat(2) { delayed.removeFirst().run() }
        assertEquals(listOf(1), failures)
        assertEquals(listOf(1, 1, 1, 2), calls)
        assertTrue(delayed.isEmpty())
    }

    @Test
    fun failureReportingCannotSkipTheNextSendOrBreakShutdown() {
        val direct = Executor { it.run() }
        val queue = EventDelivery<Int>(0, direct, {
            calls.add(it)
            CompletableFuture.completedFuture(it == 2)
        }, { error("Reporter unavailable") }, direct)
        queue.offer(1)
        queue.offer(2)
        assertEquals(listOf(1, 2), calls)
        queue.offer(3)
        assertEquals(0, queue.close(0))
    }

    @Test
    fun shutdownStopsQueuedSendsAndLateRetries() {
        val queue = delivery { CompletableFuture.completedFuture(false) }
        queue.offer(1)
        queue.offer(2)
        assertEquals(2, queue.close(0))
        delayed.removeFirst().run()
        queue.offer(3)
        assertEquals(listOf(1), calls)
        assertEquals(0, queue.size)
    }
}
