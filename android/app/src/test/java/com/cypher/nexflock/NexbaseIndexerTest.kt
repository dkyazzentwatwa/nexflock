package com.cypher.nexflock

import com.cypher.nexflock.ui.state.NexbaseSyncState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * NexbaseIndexer scheduling logic — runs entirely on kotlinx-coroutines-test's
 * virtual dispatcher (no real time, no real subprocess). The clock passed to
 * NexbaseIndexer is a manual `virtualClock` var advanced in lock-step with
 * [advanceTimeBy] because TestScope.currentTime is an experimental extension
 * that has proven brittle across coroutine versions.
 *
 * Only the debounce/flush behaviour is asserted; the on-device `nexbase
 * --json index` invocation is smoke-tested manually.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NexbaseIndexerTest {

    @Test
    fun `tickLive coalesces multiple bursts into one debounced fire`() = runTest {
        val runs = AtomicInteger(0)
        var virtualClock = 0L
        val indexer = NexbaseIndexer(
            scope = CoroutineScope(coroutineContext),
            debounceMs = 60_000L,
            runner = {
                runs.incrementAndGet()
                NexbaseIndexer.IndexResult(ok = true, networks = 1, alerts = 0)
            },
            clock = { virtualClock },
        )
        // Fire five ticks in the first second.
        repeat(5) {
            indexer.tickLive()
            virtualClock += 200
            advanceTimeBy(200)
        }
        // Debounce hasn't fired yet.
        assertEquals(0, runs.get())
        // After the 60s debounce fires: exactly one run.
        virtualClock += 60_000
        advanceTimeBy(60_000)
        assertEquals(1, runs.get())
    }

    @Test
    fun `flushNow cancels pending debounce and runs synchronously`() = runTest {
        val runs = AtomicInteger(0)
        val indexer = NexbaseIndexer(
            scope = CoroutineScope(coroutineContext),
            debounceMs = 60_000L,
            runner = {
                runs.incrementAndGet()
                NexbaseIndexer.IndexResult(ok = true, networks = 1, alerts = 0)
            },
            clock = { 0L },
        )
        indexer.tickLive()
        advanceTimeBy(1_000)   // still deep inside the debounce
        indexer.flushNow()
        advanceTimeBy(1)       // let the coroutine complete
        assertEquals(1, runs.get())
    }

    @Test
    fun `state transitions Idle to Running to OkAt on success`() = runTest {
        val indexer = NexbaseIndexer(
            scope = CoroutineScope(coroutineContext),
            debounceMs = 100L,
            runner = {
                NexbaseIndexer.IndexResult(ok = true, networks = 17, alerts = 3)
            },
            clock = { 0L },
        )
        assertEquals(NexbaseSyncState.Idle, indexer.state.value)
        indexer.flushNow()
        advanceTimeBy(1)
        val s = indexer.state.value
        assertTrue("state = $s", s is NexbaseSyncState.OkAt)
        val ok = s as NexbaseSyncState.OkAt
        assertEquals(17, ok.networks)
        assertEquals(3, ok.alerts)
    }

    @Test
    fun `state transitions to Failed on runner error`() = runTest {
        val indexer = NexbaseIndexer(
            scope = CoroutineScope(coroutineContext),
            debounceMs = 100L,
            runner = {
                NexbaseIndexer.IndexResult(ok = false, networks = 0, alerts = 0,
                    message = "nexbase index rc=1")
            },
            clock = { 0L },
        )
        indexer.flushNow()
        advanceTimeBy(1)
        val s = indexer.state.value as NexbaseSyncState.Failed
        assertTrue(s.message.contains("rc=1"))
    }

    @Test
    fun `runner exception surfaces as Failed state`() = runTest {
        val indexer = NexbaseIndexer(
            scope = CoroutineScope(coroutineContext),
            debounceMs = 100L,
            runner = { throw RuntimeException("su denied") },
            clock = { 0L },
        )
        indexer.flushNow()
        advanceTimeBy(1)
        assertTrue(indexer.state.value is NexbaseSyncState.Failed)
    }
}
