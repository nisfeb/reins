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

    private fun s(k: String, active: Long, turn: TurnState? = TurnState.Idle, status: String = "running", seen: Long? = null) =
        SessionSummary(Sid("~zod", k), "~zod", "claude-code", "/w", status, 0, active = active, turn = turn, seen = seen)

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
}
