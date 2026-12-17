package io.nisfeb.reins

import io.nisfeb.reins.reins.ReadMarks
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.TurnState
import io.nisfeb.reins.urbit.MemoryPrefs
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What this device has read of each session's turns. */
class ReadMarksTest {

    private fun s(
        k: String,
        active: Long,
        turn: TurnState? = TurnState.Idle,
        status: String = "running",
        seen: Long? = null,
        events: Long = 0,
    ) = SessionSummary(Sid("~zod", k), "~zod", "claude-code", "/w", status, events, active = active, turn = turn, seen = seen)

    @Test
    fun sessionsQuietBeforeTheFirstRunAreRead() {
        val marks = ReadMarks(MemoryPrefs()) { 100 }
        assertFalse(marks.unread(s("a", 90)))
        assertTrue(marks.unread(s("a", 110)))
    }

    @Test
    fun seeingASessionReadsItUntilItActsAgain() {
        val marks = ReadMarks(MemoryPrefs()) { 100 }
        marks.see(s("a", 110))
        assertFalse(marks.unread(s("a", 110)))
        assertTrue(marks.unread(s("a", 120)))
        // an older summary does not take the mark back
        marks.see(s("a", 105))
        assertFalse(marks.unread(s("a", 110)))
    }

    @Test
    fun onlyAnIdleLiveSessionIsUnread() {
        val marks = ReadMarks(MemoryPrefs()) { 100 }
        assertFalse(marks.unread(s("a", 110, turn = TurnState.Working)))
        assertFalse(marks.unread(s("a", 110, status = "done")))
    }

    @Test
    fun marksOutliveARestart() {
        val prefs = MemoryPrefs()
        ReadMarks(prefs) { 100 }.see(s("a", 110))
        val again = ReadMarks(prefs) { 500 }
        assertFalse(again.unread(s("a", 110)))
        // the baseline is the first run's, not this one's
        assertTrue(again.unread(s("b", 200)))
    }

    @Test
    fun aSessionReadOnAnotherDeviceIsRead() {
        val marks = ReadMarks(MemoryPrefs()) { 100 }
        assertFalse(marks.unread(s("a", 110, seen = 110)))
        assertTrue(marks.unread(s("a", 120, seen = 110)))
    }

    @Test
    fun seeingASessionTellsTheShipOnce() {
        val shared = mutableListOf<Pair<String, Long>>()
        val marks = ReadMarks(MemoryPrefs(), share = { sid, at, _ -> shared += sid.key to at }) { 100 }
        marks.see(s("a", 110))
        marks.see(s("a", 110))
        // the ship already has it: nothing to send
        marks.see(s("b", 110, seen = 110))
        // read here before the ship knew: still sent
        marks.see(s("a", 120, seen = 110))
        assertEquals(listOf("a" to 110L, "a" to 120L), shared)
    }

    @Test
    fun aFailedSendIsSentAgain() {
        val shared = mutableListOf<Long>()
        var fail: () -> Unit = {}
        val marks = ReadMarks(MemoryPrefs(), share = { _, at, onFail -> shared += at; fail = onFail }) { 100 }
        marks.see(s("a", 110))
        fail()
        marks.see(s("a", 110))
        assertEquals(listOf(110L, 110L), shared)
    }

    @Test
    fun reconcileRetriesUnsyncedLocalMarksEvenAfterRestart() {
        val prefs = MemoryPrefs()
        val firstShared = mutableListOf<Pair<String, Long>>()
        var fail: () -> Unit = {}
        val mobile = ReadMarks(prefs, share = { sid, at, onFail -> firstShared += sid.key to at; fail = onFail }) { 100 }
        mobile.see(s("a", 150))
        fail()
        // Reconciling fresh summaries where the ship still lacks the mark pushes it again
        mobile.reconcile(listOf(s("a", 150, seen = null)))
        assertEquals(listOf("a" to 150L, "a" to 150L), firstShared)

        // Even after a full app restart, an unsynced local mark in prefs syncs on reconcile
        val restartedShared = mutableListOf<Pair<String, Long>>()
        val afterRestart = ReadMarks(prefs, share = { sid, at, _ -> restartedShared += sid.key to at }) { 500 }
        afterRestart.reconcile(listOf(s("a", 150, seen = 110)))
        assertEquals(listOf("a" to 150L), restartedShared)
        // Once confirmed on the ship, nothing is sent again
        afterRestart.reconcile(listOf(s("a", 150, seen = 150)))
        assertEquals(listOf("a" to 150L), restartedShared)
    }

    @Test
    fun reconcilePullsNewerShipMarksAndNeverPushesUnseenSessions() {
        val prefs = MemoryPrefs()
        val shared = mutableListOf<Pair<String, Long>>()
        val desktop = ReadMarks(prefs, share = { sid, at, _ -> shared += sid.key to at }) { 100 }
        // Ship reports mobile read "a" up to 180; desktop never saw "b"
        desktop.reconcile(listOf(s("a", 180, seen = 180), s("b", 190, seen = null)))
        assertFalse(desktop.unread(s("a", 180, seen = 180)))
        assertTrue(desktop.unread(s("b", 190, seen = null)))
        assertEquals(emptyList(), shared, "desktop never pushes marks for sessions it did not read")
        // Ship mark persisted locally too
        assertFalse(ReadMarks(prefs) { 500 }.unread(s("a", 180, seen = null)))
    }

    @Test
    fun liveEventsAheadOfStaleSummaryResolveAfterNavigatingAway() {
        val shared = mutableListOf<Pair<String, Long>>()
        var refreshes = 0
        val marks = ReadMarks(
            MemoryPrefs(),
            share = { sid, at, _ -> shared += sid.key to at },
            requestRefresh = { refreshes++ },
        ) { 100 }
        // User views session "a" whose summary is stale (events=10, active=120) while live stream shows 12 events
        marks.see(Sid("~zod", "a"), s("a", active = 120, events = 10, seen = 120), seenEvents = 12)
        assertEquals(1, refreshes)
        assertEquals(emptyList(), shared)
        // User leaves before /x/sessions returns; then refresh returns events=12, active=145
        marks.reconcile(listOf(s("a", active = 145, events = 12, seen = 120)))
        assertFalse(marks.unread(s("a", active = 145, events = 12, seen = 120)))
        assertEquals(listOf("a" to 145L), shared)
        // A later genuinely new event (events=13, active=160) is still unread
        assertTrue(marks.unread(s("a", active = 160, events = 13, seen = 145)))
    }

    @Test
    fun pendingLiveEventsDoNotSwallowNewerUnseenTurns() {
        val shared = mutableListOf<Pair<String, Long>>()
        val marks = ReadMarks(MemoryPrefs(), share = { sid, at, _ -> shared += sid.key to at }) { 100 }
        marks.see(Sid("~zod", "a"), s("a", active = 120, events = 10, seen = 120), seenEvents = 12)
        // Refresh returns events=14 (newer turn arrived after what user viewed at 12)
        marks.reconcile(listOf(s("a", active = 160, events = 14, seen = 120)))
        assertTrue(marks.unread(s("a", active = 160, events = 14, seen = 120)))
        assertEquals(emptyList(), shared)
    }

    @Test
    fun brandNewSessionWithoutSummaryResolvesWhenFirstSummaryArrives() {
        val shared = mutableListOf<Pair<String, Long>>()
        var refreshes = 0
        val marks = ReadMarks(
            MemoryPrefs(),
            share = { sid, at, _ -> shared += sid.key to at },
            requestRefresh = { refreshes++ },
        ) { 100 }
        marks.see(Sid("~zod", "new1"), null, seenEvents = 4)
        assertEquals(1, refreshes)
        marks.reconcile(listOf(s("new1", active = 130, events = 4, seen = null)))
        assertFalse(marks.unread(s("new1", active = 130, events = 4, seen = null)))
        assertEquals(listOf("new1" to 130L), shared)
    }

    @Test
    fun resetInFlightRetriesOnNextReconcile() {
        val shared = mutableListOf<Long>()
        val marks = ReadMarks(MemoryPrefs(), share = { _, at, _ -> shared += at }) { 100 }
        marks.see(s("a", 110))
        marks.reconcile(listOf(s("a", 110, seen = null)))
        assertEquals(listOf(110L), shared, "still in flight")
        marks.resetInFlight()
        marks.reconcile(listOf(s("a", 110, seen = null)))
        assertEquals(listOf(110L, 110L), shared, "retried after reconnect")
    }

    @Test
    fun streamingLiveEventsOnlyRequestsRefreshOnceUntilResolved() {
        var refreshes = 0
        val marks = ReadMarks(MemoryPrefs(), requestRefresh = { refreshes++ }) { 100 }
        val stale = s("a", active = 120, events = 10, seen = 120)
        marks.see(Sid("~zod", "a"), stale, seenEvents = 11)
        marks.see(Sid("~zod", "a"), stale, seenEvents = 12)
        marks.see(Sid("~zod", "a"), stale, seenEvents = 13)
        assertEquals(1, refreshes, "must not fire one scry per streamed event")
        // Once reconciled to 13, a later turn can request a fresh refresh again
        marks.reconcile(listOf(s("a", active = 140, events = 13, seen = 120)))
        marks.see(Sid("~zod", "a"), s("a", active = 140, events = 13, seen = 140), seenEvents = 14)
        assertEquals(2, refreshes)
    }

    @Test
    fun stuckPendingEventsExpiresInsteadOfSwallowingFutureActivity() {
        var nowSec = 100L
        val shared = mutableListOf<Long>()
        val marks = ReadMarks(MemoryPrefs(), share = { _, at, _ -> shared += at }, now = { nowSec })
        // Suppose client log seq is ahead of summary.events permanently (e.g. skew)
        marks.see(Sid("~zod", "a"), s("a", active = 120, events = 10, seen = 120), seenEvents = 20)
        // A stale poll with no event progress does not swallow a later active bump
        marks.reconcile(listOf(s("a", active = 125, events = 10, seen = 120)))
        assertTrue(marks.unread(s("a", active = 125, events = 10, seen = 120)))
        // Past the 30s TTL, pending expires cleanly so future turns remain unread
        nowSec = 200L
        marks.reconcile(listOf(s("a", active = 180, events = 12, seen = 120)))
        assertTrue(marks.unread(s("a", active = 180, events = 12, seen = 120)))
        assertEquals(emptyList(), shared)
    }
}
