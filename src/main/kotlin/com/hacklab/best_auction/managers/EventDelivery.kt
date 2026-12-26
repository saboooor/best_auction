package com.hacklab.best_auction.managers

import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

/** Serialize sends, including retries, without polling or blocking a server tick. */
internal class EventDelivery<T>(
    private val retries: Int,
    private val retryExecutor: Executor,
    private val send: (T) -> CompletableFuture<Boolean>,
    private val failed: (T) -> Unit,
    private val worker: Executor = ForkJoinPool.commonPool()
) {
    private var tail = CompletableFuture.completedFuture(Unit)
    private var accepting = true
    @Volatile private var stopped = false
    private val pending = AtomicInteger()
    val size get() = pending.get()

    @Synchronized fun offer(event: T) {
        if (!accepting) return
        pending.incrementAndGet()
        tail = tail.thenComposeAsync({ attempt(event, retries) }, worker)
            .whenComplete { success, _ ->
                if (success != true && !stopped) failed(event)
            }.handle { _, _ ->
                // A failing reporter must not leave an exceptional tail and skip the next event.
                pending.decrementAndGet()
                Unit
            }
    }

    private fun attempt(event: T, remaining: Int): CompletableFuture<Boolean> {
        if (stopped) return CompletableFuture.completedFuture(false)
        val response = try {
            send(event)
        } catch (e: Exception) {
            CompletableFuture.failedFuture<Boolean>(e)
        }
        return response.handle { success, _ -> success == true }.thenCompose { success ->
            if (success || remaining <= 0 || stopped) CompletableFuture.completedFuture(success)
            else CompletableFuture.completedFuture(Unit)
                .thenComposeAsync({ attempt(event, remaining - 1) }, retryExecutor)
        }
    }

    /** Give accepted events a bounded chance to finish during plugin disable. */
    fun close(timeoutMillis: Long): Int {
        val last = synchronized(this) {
            accepting = false
            tail
        }
        try {
            last.get(timeoutMillis, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            // A delayed retry or slow HTTP response must not stall shutdown.
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            stopped = true
        }
        return size
    }
}
