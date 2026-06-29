package io.nisfeb.reins

import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Test
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ReinsStoreTest {

    private val controller = "~zod"
    private val sid = Sid(controller, "0v3.abcde.fghij")

    /** Records the call order and lets the test drive the per-session feed flow. */
    private class FakeFeed : SessionFeed {
        val feed = MutableSharedFlow<SessionUpdate>(extraBufferCapacity = 64)
        val calls = mutableListOf<String>()
        var logResponse: (Long) -> List<LogEntry> = { emptyList() }
        var deviceResponse: List<Device> = emptyList()

        // F2: gate do_ on openSession having returned. If a poke ever runs
        // before the subscribe completes, this flips and the test fails.
        var subscribed = false
        var pokeBeforeSubscribe = false

        override suspend fun openSession(sid: Sid): Flow<SessionUpdate> {
            calls.add("openSession")
            subscribed = true
            return feed
        }

        override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> {
            calls.add("sessionLog($from)")
            return logResponse(from)
        }

        override suspend fun do_(host: String, command: JsonObject) {
            if (!subscribed) pokeBeforeSubscribe = true
            calls.add("do_")
        }

        override suspend fun admin(action: String, ship: String) {
            calls.add("admin")
        }

        override suspend fun devices(): List<Device> {
            calls.add("devices")
            return deviceResponse
        }
    }

    private fun output(text: String): SessionEvent =
        SessionEvent.Output(OutputContent.Text(text))

    /**
     * The dispatcher [runTest] already installs (a StandardTestDispatcher backed
     * by the test scheduler). We inject it into the store so `advanceUntilIdle`
     * deterministically drains the store's launched coroutines — and so the test
     * never has to reference the dispatcher *factory* functions, which live in a
     * coroutines-test source set not visible to common metadata compilation.
     */
    private fun TestScope.testDispatcher(): CoroutineDispatcher =
        coroutineContext[ContinuationInterceptor] as CoroutineDispatcher

    private fun TestScope.newStore(feed: SessionFeed) =
        ReinsStore(feed, testDispatcher(), controller)

    @Test
    fun inOrderUpdatesAppend() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)

        store.startSession("~bus", "a1", "/tmp")
        advanceUntilIdle()

        for (seq in 0L..3L) feed.feed.emit(SessionUpdate(sid, seq, output("e$seq")))
        advanceUntilIdle()

        val log = store.sessions.value[sid]!!.log
        assertEquals(4, log.size)
        assertEquals(listOf(0L, 1L, 2L, 3L), log.map { it.first })
        store.dispose()
    }

    @Test
    fun duplicateSeqIgnored() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.startSession("~bus", "a1", "/tmp")
        advanceUntilIdle()

        feed.feed.emit(SessionUpdate(sid, 0L, output("zero")))
        feed.feed.emit(SessionUpdate(sid, 1L, output("one")))
        feed.feed.emit(SessionUpdate(sid, 0L, output("zero-again")))
        advanceUntilIdle()

        val log = store.sessions.value[sid]!!.log
        assertEquals(listOf(0L, 1L), log.map { it.first })
        assertEquals(OutputContent.Text("zero"), (log[0].second as SessionEvent.Output).content)
        store.dispose()
    }

    @Test
    fun gapTriggersBackfillAndHeals() = runTest {
        val feed = FakeFeed()
        // Backfill from seq 2 returns the missing 2 and 3.
        feed.logResponse = { from ->
            if (from == 2L) listOf(LogEntry(2L, output("two")), LogEntry(3L, output("three")))
            else emptyList()
        }
        val store = newStore(feed)
        store.startSession("~bus", "a1", "/tmp")
        advanceUntilIdle()

        // Arrives 0, 1, then 4 (gap at 2,3).
        feed.feed.emit(SessionUpdate(sid, 0L, output("zero")))
        feed.feed.emit(SessionUpdate(sid, 1L, output("one")))
        feed.feed.emit(SessionUpdate(sid, 4L, output("four")))
        advanceUntilIdle()

        assertTrue("sessionLog(2)" in feed.calls, feed.calls.toString())
        val log = store.sessions.value[sid]!!.log
        assertEquals(listOf(0L, 1L, 2L, 3L, 4L), log.map { it.first })
        store.dispose()
    }

    @Test
    fun backlogReplayFromZero() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.startSession("~bus", "a1", "/tmp")
        advanceUntilIdle()

        // First fact is seq 3 with next-expected 0: gap triggers backfill 0..3.
        feed.logResponse = { from ->
            if (from == 0L) (0L..3L).map { LogEntry(it, output("e$it")) } else emptyList()
        }
        feed.feed.emit(SessionUpdate(sid, 3L, output("e3")))
        advanceUntilIdle()

        val log = store.sessions.value[sid]!!.log
        assertEquals(listOf(0L, 1L, 2L, 3L), log.map { it.first })
        store.dispose()
    }

    @Test
    fun permissionRequestSetAndCleared() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.startSession("~bus", "a1", "/tmp")
        advanceUntilIdle()

        feed.feed.emit(
            SessionUpdate(sid, 0L, SessionEvent.PermissionRequest("r1", "bash", "ls")),
        )
        advanceUntilIdle()
        assertEquals("r1", store.sessions.value[sid]!!.pendingPermission?.reqId)

        store.answerPermission(sid, "r1", "~bus", true)
        advanceUntilIdle()
        assertNull(store.sessions.value[sid]!!.pendingPermission)
        store.dispose()
    }

    @Test
    fun terminalStatusFlipsStatus() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.startSession("~bus", "a1", "/tmp")
        advanceUntilIdle()

        feed.feed.emit(SessionUpdate(sid, 0L, SessionEvent.Status("done", "exited")))
        advanceUntilIdle()
        assertEquals("done", store.sessions.value[sid]!!.status)
        store.dispose()
    }

    @Test
    fun subscribePrecedesPoke() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)

        store.startSession("~bus", "a1", "/tmp")
        advanceUntilIdle()

        val openIdx = feed.calls.indexOf("openSession")
        val pokeIdx = feed.calls.indexOf("do_")
        assertTrue(openIdx >= 0 && pokeIdx >= 0, feed.calls.toString())
        assertTrue(openIdx < pokeIdx, "openSession must precede do_: ${feed.calls}")
        // F2: not just call order — the poke must observe a completed subscribe.
        // do_ flips pokeBeforeSubscribe if it runs before openSession returned.
        assertTrue(!feed.pokeBeforeSubscribe, "poke ran before subscribe completed")
        store.dispose()
    }

    @Test
    fun feedErrorMarksSessionDegraded() = runTest {
        // F4: a feed whose flow errors (an SSE drop) must not silently freeze —
        // the session's UiState.error reflects the break.
        val feed = object : SessionFeed {
            override suspend fun openSession(sid: Sid): Flow<SessionUpdate> =
                flow { throw RuntimeException("sse dropped") }
            override suspend fun sessionLog(sid: Sid, from: Long) = emptyList<LogEntry>()
            override suspend fun do_(host: String, command: JsonObject) {}
            override suspend fun admin(action: String, ship: String) {}
            override suspend fun devices() = emptyList<Device>()
        }
        val store = ReinsStore(feed, testDispatcher(), controller)
        val sid = store.startSession("~bus", "a1", "/tmp")
        advanceUntilIdle()

        val err = store.sessions.value[sid]!!.error
        assertTrue(err != null && "sse dropped" in err, "expected degraded marker, got $err")
        store.dispose()
    }

    @Test
    fun exhaustedBackfillLatchesAndStopsScrying() = runTest {
        // F5: sessionLog returns a short/still-gapped list. After the retry cap
        // is hit the session is marked degraded AND later facts must NOT trigger
        // further sessionLog scries (no permanent scry-storm/wedge).
        val feed = FakeFeed()
        // Gap at 1..4 but backfill from 1 never returns the missing entries.
        feed.logResponse = { emptyList() }
        val store = newStore(feed)
        store.startSession("~bus", "a1", "/tmp")
        advanceUntilIdle()

        feed.feed.emit(SessionUpdate(sid, 0L, output("zero")))
        feed.feed.emit(SessionUpdate(sid, 5L, output("five"))) // gap -> backfill exhausts
        advanceUntilIdle()

        // Degraded marker set.
        assertTrue(store.sessions.value[sid]!!.error != null, "expected degraded marker")
        val scriesAfterGiveUp = feed.calls.count { it.startsWith("sessionLog") }
        assertTrue(scriesAfterGiveUp > 0, "expected at least one backfill attempt")

        // Further facts must not re-scry.
        feed.feed.emit(SessionUpdate(sid, 6L, output("six")))
        feed.feed.emit(SessionUpdate(sid, 7L, output("seven")))
        advanceUntilIdle()
        assertEquals(
            scriesAfterGiveUp,
            feed.calls.count { it.startsWith("sessionLog") },
            "backfill must stop after giving up: ${feed.calls}",
        )
        store.dispose()
    }

    @Test
    fun refreshDevicesPopulatesDevices() = runTest {
        val feed = FakeFeed()
        feed.deviceResponse = listOf(Device("~bus", true, "claude"))
        val store = newStore(feed)

        store.refreshDevices()
        advanceUntilIdle()
        assertEquals(listOf(Device("~bus", true, "claude")), store.devices.value)
        store.dispose()
    }
}
