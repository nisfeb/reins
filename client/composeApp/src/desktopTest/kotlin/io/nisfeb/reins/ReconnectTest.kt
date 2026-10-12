package io.nisfeb.reins

import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.TaskUpdate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import androidx.compose.ui.test.onNodeWithText
import org.junit.Test
import java.io.IOException
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Session and /tasks feeds reconnect with backoff after the shared stream dies. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReconnectTest {

    private fun out(s: String) = SessionEvent.Output(OutputContent.Text(s))

    /**
     * openSession returns, in turn, the flows [plan] builds for attempt n
     * (0-based). Each attempt's start time is recorded.
     */
    private class Feed(val plan: (attempt: Int, sid: Sid) -> Flow<SessionUpdate>) : SessionFeed {
        val opened = mutableListOf<Long>()
        val logCalls = mutableListOf<Long>()
        var log: (Long) -> List<LogEntry> = { emptyList() }
        var now: () -> Long = { 0 }
        val tasks = MutableSharedFlow<TaskUpdate>(extraBufferCapacity = 8)
        var taskOpens = 0
        override suspend fun openSession(sid: Sid): Flow<SessionUpdate> {
            opened.add(now())
            return plan(opened.size - 1, sid)
        }
        override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> { logCalls.add(from); return log(from) }
        override suspend fun do_(host: String, command: JsonObject) {}
        override suspend fun admin(action: String, ship: String) {}
        override suspend fun devices(): List<Device> = emptyList()
        override suspend fun openTasks(): Flow<TaskUpdate> {
            taskOpens++
            if (taskOpens == 1) return flow { throw IOException("event stream closed") }
            return tasks
        }
    }

    private fun TestScope.store(feed: Feed): ReinsStore {
        feed.now = { currentTime }
        return ReinsStore(feed, coroutineContext[ContinuationInterceptor] as CoroutineDispatcher, "~zod")
    }

    @Test
    fun droppedSessionReconnectsAndBackfillsInOrder() = runTest {
        val live = MutableSharedFlow<SessionUpdate>(extraBufferCapacity = 8)
        val feed = Feed { n, sid ->
            if (n == 0) flow { emit(SessionUpdate(sid, 0, out("zero"))); throw IOException("event stream closed") }
            else live
        }
        feed.log = { from -> listOf(LogEntry(1, out("one")), LogEntry(2, out("two"))).filter { it.seq >= from } }
        val store = store(feed)
        val sid = store.startSession("~bus", "a1", "/tmp")
        runCurrent()
        // dropped: reconnecting, not an error, and no retry before the 1s backoff
        assertTrue(store.sessions.value[sid]!!.reconnecting)
        assertNull(store.sessions.value[sid]!!.error)
        assertEquals(1, feed.opened.size)
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(2, feed.opened.size)
        assertEquals(listOf(1L), feed.logCalls, "backfill starts at the next expected seq")
        live.emit(SessionUpdate(sid, 3, out("three")))
        runCurrent()
        val st = store.sessions.value[sid]!!
        assertEquals(listOf(0L, 1L, 2L, 3L), st.log.map { it.first })
        assertNull(st.error)
        assertFalse(st.reconnecting)
        store.dispose()
    }

    @Test
    fun backoffDoublesAndCapsAt30s() = runTest {
        val feed = Feed { _, _ -> flow { throw IOException("event stream closed") } }
        val store = store(feed)
        store.startSession("~bus", "a1", "/tmp")
        advanceTimeBy(130_000)
        runCurrent()
        val gaps = feed.opened.zipWithNext { a, b -> b - a }
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L), gaps.take(7))
        store.dispose()
    }

    @Test
    fun replayedBacklogDoesNotResetTheBackoff() = runTest {
        // every reopen replays seq 0 (already applied) and is kicked again:
        // only new data may reset the backoff, so the gaps still grow
        val feed = Feed { _, sid -> flow { emit(SessionUpdate(sid, 0, out("zero"))); throw IOException("kicked") } }
        val store = store(feed)
        store.startSession("~bus", "a1", "/tmp")
        advanceTimeBy(7_500)
        runCurrent()
        store.dispose() // first: a failing assert must not leave the retry loop running
        assertEquals(listOf(1_000L, 2_000L, 4_000L), feed.opened.zipWithNext { a, b -> b - a }.take(3))
    }

    @Test
    fun reconnectNowSkipsTheBackoff() = runTest {
        val live = MutableSharedFlow<SessionUpdate>(extraBufferCapacity = 8)
        val feed = Feed { n, _ -> if (n < 3) flow { throw IOException("event stream closed") } else live }
        val store = store(feed)
        val sid = store.startSession("~bus", "a1", "/tmp")
        advanceTimeBy(3_500) // attempts at 0, 1s, 3s; now waiting 4s
        runCurrent()
        assertEquals(3, feed.opened.size)
        store.reconnectNow()
        runCurrent()
        assertEquals(4, feed.opened.size)
        assertEquals(3_500L, feed.opened.last())
        assertFalse(store.sessions.value[sid]!!.reconnecting)
        store.dispose()
    }

    @Test
    fun tasksFeedRecoversAndReconnectNowSkipsItsBackoff() = runTest {
        val feed = Feed { _, _ -> MutableSharedFlow() }
        val store = store(feed)
        store.connectTasks()
        runCurrent()
        assertEquals(1, feed.taskOpens)
        assertTrue(store.tasksError.value != null)
        store.reconnectNow()
        runCurrent()
        assertEquals(2, feed.taskOpens)
        assertNull(store.tasksError.value)
        store.dispose()
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun sessionScreenShowsReconnectingMarker() = androidx.compose.ui.test.runComposeUiTest {
        setContent {
            io.nisfeb.reins.ui.SessionScreen("t", io.nisfeb.reins.reins.SessionUiState(reconnecting = true), {}, { _, _ -> }, {}, {})
        }
        onNodeWithText("reconnecting…").assertExists()
    }
}
