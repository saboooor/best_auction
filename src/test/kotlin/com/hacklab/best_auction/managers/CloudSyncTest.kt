package com.hacklab.best_auction.managers

import com.hacklab.best_auction.data.SyncResult
import java.util.concurrent.CompletionException
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import kotlin.test.*

class CloudSyncTest {
    private val jobs = ArrayDeque<Runnable>()
    private val sync = CloudSync(Executor { jobs.add(it) }) { "busy" }
    private val completed = SyncResult(true, 10, 15)

    @Test
    fun blocksOverlappingSyncUntilTheLastBatchFinishes() {
        val initial = sync.start {
            assertEquals("busy", sync.start { fail() }.join().errorMessage)
            completed
        }
        val manual = sync.start { fail() }.join()
        assertFalse(manual.success)
        assertEquals("busy", manual.errorMessage)
        assertEquals(1, jobs.size)
        jobs.removeFirst().run()
        assertEquals(completed, initial.join())
        val next = sync.start { completed }
        jobs.removeFirst().run()
        assertEquals(completed, next.join())
    }

    @Test
    fun cancellingReturnedFutureCannotReleaseOrStrandTheWorker() {
        val first = sync.start { completed }
        assertTrue(first.cancel(false))
        assertFalse(sync.start { fail() }.join().success)
        jobs.removeFirst().run()
        val next = sync.start { completed }
        jobs.removeFirst().run()
        assertTrue(next.join().success)
    }

    @Test
    fun exceptionsAndRejectedSubmissionReleaseTheSlot() {
        var reject = true
        val worker = CloudSync(Executor {
            if (reject) throw RejectedExecutionException()
            it.run()
        }) { "busy" }
        assertFailsWith<CompletionException> { worker.start { completed }.join() }
        reject = false
        assertFailsWith<CompletionException> { worker.start { error("failed to read snapshot") }.join() }
        assertEquals(completed, worker.start { completed }.join())
    }
}
