package io.nisfeb.reins

import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.boundStamps
import io.nisfeb.reins.reins.parseStamps
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Test
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** When each transcript row happened: the ship's stamps, the live clock, and how they read. */
@OptIn(ExperimentalCoroutinesApi::class)
class StampsTest {

    private val sid = Sid("~zod", "0v3.abcde.fghij")

    private class Feed : SessionFeed {
        val facts = MutableSharedFlow<SessionUpdate>(extraBufferCapacity = 64)
        val calls = mutableListOf<String>()
        var log: List<LogEntry> = emptyList()
        var stamps: (Long) -> Map<Long, Long> = { emptyMap() }

        override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = facts
        override suspend fun openSessionFrom(sid: Sid, from: Long): Flow<SessionUpdate> = facts
        override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> = log.filter { it.seq >= from }
        override suspend fun sessionStamps(sid: Sid, from: Long): Map<Long, Long> {
            calls += "stamps($from)"
            return stamps(from)
        }
        override suspend fun do_(host: String, command: JsonObject) {}
        override suspend fun admin(action: String, ship: String) {}
        override suspend fun devices(): List<Device> = emptyList()
    }

    private fun out(t: String) = SessionEvent.Output(OutputContent.Text(t))

    private fun TestScope.store(feed: Feed, now: () -> Long, maxLog: Int = 5_000) = ReinsStore(
        feed, coroutineContext[ContinuationInterceptor] as CoroutineDispatcher, "~zod",
        clock = now, maxLog = maxLog,
    )

    // -- the wire ------------------------------------------------------------

    @Test
    fun parsesStamps() {
        val el = Json.parseToJsonElement(
            """[{"seq":0,"at":1700000000000},{"seq":1,"at":1700000001},{"seq":2},{"at":5},"x",{"seq":3,"at":0}]""")
        assertEquals(mapOf(0L to 1_700_000_000_000L, 1L to 1_700_000_001_000L), parseStamps(el))
        assertEquals(emptyMap(), parseStamps(Json.parseToJsonElement("""{"seq":1}""")))
    }

    // -- the store -----------------------------------------------------------

    @Test
    fun theShipsStampBeatsTheLiveClock() = runTest {
        val feed = Feed()
        var now = 9_000L
        feed.log = listOf(LogEntry(0, out("a")), LogEntry(1, out("b")))
        feed.stamps = { from -> mapOf(0L to 100L, 1L to 200L, 2L to 500L).filterKeys { it >= from } }
        val s = store(feed, { now })
        s.openExisting(sid, quietBelow = 2)
        advanceUntilIdle()
        // asked once, from the oldest held
        assertEquals(listOf("stamps(0)"), feed.calls)
        assertEquals(mapOf(0L to 100L, 1L to 200L, 2L to 500L), s.sessions.value[sid]!!.stamps)

        // stamped by the ship before it arrived: the ship's stands
        feed.facts.emit(SessionUpdate(sid, 2, out("c")))
        advanceUntilIdle()
        assertEquals(500L, s.sessions.value[sid]!!.stamps[2])

        // no ship stamp known: the clock's, at arrival
        now = 20_000L
        feed.facts.emit(SessionUpdate(sid, 3, out("d")))
        advanceUntilIdle()
        assertEquals(20_000L, s.sessions.value[sid]!!.stamps[3])

        // a gap: backfill, then ask from past the last ask; the ship's replaces the clock's
        feed.log = feed.log + (2L..5L).map { LogEntry(it, out("$it")) }
        feed.stamps = { from -> mapOf(3L to 600L, 5L to 800L, 6L to 900L).filterKeys { it >= from } }
        feed.facts.emit(SessionUpdate(sid, 6, out("g")))
        advanceUntilIdle()
        assertEquals(listOf("stamps(0)", "stamps(3)"), feed.calls)
        val st = s.sessions.value[sid]!!
        assertEquals(600L, st.stamps[3])
        assertNull(st.stamps[4], "a backfilled entry is not stamped by the clock")
        assertEquals(800L, st.stamps[5])
        assertEquals(900L, st.stamps[6])
        s.dispose()
    }

    @Test
    fun anOlderShipIsAskedOnceUntilReconnect() = runTest {
        val f = Feed()
        var asks = 0
        val failing = object : SessionFeed by f {
            override suspend fun sessionStamps(sid: Sid, from: Long): Map<Long, Long> {
                asks++
                error("scry reins/session: HTTP 404")
            }
        }
        f.log = listOf(LogEntry(0, out("a")))
        val s = ReinsStore(failing, coroutineContext[ContinuationInterceptor] as CoroutineDispatcher, "~zod",
            clock = { 1_000L })
        s.openExisting(sid, quietBelow = 1)
        advanceUntilIdle()
        assertEquals(1, asks)
        // a gap would ask again: it does not, and the live clock still stamps
        f.log = f.log + LogEntry(1, out("b"))
        f.facts.emit(SessionUpdate(sid, 2, out("c")))
        advanceUntilIdle()
        assertEquals(1, asks)
        val st = s.sessions.value[sid]!!
        assertNull(st.error)
        assertEquals(mapOf(2L to 1_000L), st.stamps)
        // a reconnect may have brought a newer desk: asked once more
        s.reconnectNow()
        advanceUntilIdle()
        f.log = f.log + listOf(LogEntry(2, out("c")), LogEntry(3, out("d")))
        f.facts.emit(SessionUpdate(sid, 4, out("e")))
        advanceUntilIdle()
        assertEquals(2, asks)
        s.dispose()
    }

    @Test
    fun stampsAreBoundedWithTheLogAndGoWithTheSession() = runTest {
        val feed = Feed()
        var now = 0L
        val s = store(feed, { now }, maxLog = 10)
        s.openExisting(sid)
        advanceUntilIdle()
        for (i in 0L until 40L) {
            now = 1_000 * i
            feed.facts.emit(SessionUpdate(sid, i, out("$i")))
            advanceUntilIdle()
        }
        val st = s.sessions.value[sid]!!
        val held = st.log.map { it.first }.toSet()
        assertTrue(st.stamps.keys.all { it in held }, "${st.stamps.keys} vs $held")
        assertTrue(st.stamps.size <= 11)
        assertEquals(39_000L, st.stamps[39])
        s.forget(sid, "~zod")
        advanceUntilIdle()
        assertNull(s.sessions.value[sid])
        s.dispose()
    }

    @Test
    fun boundStampsKeepsHeldAndComing() {
        val log = listOf(5L to out("a"), 6L to out("b"))
        assertEquals(mapOf(5L to 1L, 9L to 3L), boundStamps(mapOf(1L to 0L, 5L to 1L, 9L to 3L), log))
    }
}
