package com.hacklab.best_auction.managers

import com.hacklab.best_auction.data.SyncResult
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/** Both startup and admin syncs publish the same server's auction snapshot. */
internal class CloudSync(
    private val executor: Executor = ForkJoinPool.commonPool(),
    private val busyMessage: () -> String
) {
    private val running = AtomicBoolean()

    fun start(work: () -> SyncResult): CompletableFuture<SyncResult> {
        if (!running.compareAndSet(false, true)) {
            return CompletableFuture.completedFuture(SyncResult(false, 0, 0, busyMessage()))
        }
        val task = try {
            CompletableFuture.supplyAsync(work, executor)
        } catch (e: RejectedExecutionException) {
            running.set(false)
            return CompletableFuture.failedFuture(e)
        }
        // Cancelling a caller's future must not release the slot while its upload is still running.
        return task.whenComplete { _, _ -> running.set(false) }.copy()
    }
}
