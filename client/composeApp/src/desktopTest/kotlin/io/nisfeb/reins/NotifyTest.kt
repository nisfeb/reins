package io.nisfeb.reins

import io.nisfeb.reins.reins.Notice
import io.nisfeb.reins.reins.NotifyPrefs
import io.nisfeb.reins.reins.ServiceAction
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.noticeFor
import io.nisfeb.reins.reins.noticeText
import io.nisfeb.reins.reins.runningCount
import io.nisfeb.reins.reins.serviceAction
import io.nisfeb.reins.urbit.MemoryPrefs
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NotifyTest {

    private val a = Sid("~zod", "0v1.aaaaa")
    private val b = Sid("~zod", "0v2.bbbbb")
    private val on = NotifyPrefs()
    private val perm = SessionEvent.PermissionRequest("r1", "Bash", "{}")
    private val turnDone = SessionEvent.Status("running", "turn done")

    @Test
    fun permissionRequestNotifiesUnlessFocusedOrOff() {
        assertEquals(Notice.Permission(a, "Bash", "r1", "{}"), noticeFor(a, perm, null, 0, null, on))
        assertEquals(Notice.Permission(a, "Bash", "r1", "{}"), noticeFor(a, perm, null, 0, b, on))
        assertNull(noticeFor(a, perm, null, 0, a, on))
        assertNull(noticeFor(a, perm, null, 0, null, on.copy(permission = false)))
    }

    @Test
    fun turnDoneOnlyAfterMoreThanThirtySeconds() {
        assertEquals(Notice.TurnDone(a, "turn done"), noticeFor(a, turnDone, 1_000, 31_001, null, on))
        assertNull(noticeFor(a, turnDone, 1_000, 31_000, null, on)) // exactly 30 s: no
        assertNull(noticeFor(a, turnDone, null, 99_000, null, on)) // no turn seen sent
        assertNull(noticeFor(a, turnDone, 0, 99_000, a, on)) // focused
        assertNull(noticeFor(a, turnDone, 0, 99_000, null, on.copy(turnDone = false)))
        val failed = SessionEvent.Status("running", "turn failed: error_max_turns")
        assertEquals(Notice.TurnDone(a, failed.detail), noticeFor(a, failed, 0, 99_000, null, on))
        // a plain running status is no turn end
        assertNull(noticeFor(a, SessionEvent.Status("running", ""), 0, 99_000, null, on))
    }

    @Test
    fun sessionEndNotifiesForDoneAndFailedButNotKilled() {
        listOf("done", "failed").forEach { st ->
            assertEquals(Notice.Ended(a, st), noticeFor(a, SessionEvent.Status(st, ""), null, 0, null, on))
        }
        // a kill is the user's own doing: nothing to tell them
        assertNull(noticeFor(a, SessionEvent.Status("killed", ""), null, 0, null, on))
        assertNull(noticeFor(a, SessionEvent.Status("done", ""), null, 0, a, on))
        assertNull(noticeFor(a, SessionEvent.Status("done", ""), null, 0, null, on.copy(ended = false)))
        assertNull(noticeFor(a, SessionEvent.Status("orphaned", ""), null, 0, null, on))
    }

    @Test
    fun noticeTextNamesTheSession() {
        assertEquals("fix it" to "Wants to use Bash", noticeText(Notice.Permission(a, "Bash"), "fix it"))
        assertEquals("fix it" to "Turn done", noticeText(Notice.TurnDone(a, "turn done"), "fix it"))
        assertEquals("fix it" to "Session failed", noticeText(Notice.Ended(a, "failed"), "fix it"))
        assertEquals("fix it" to "Needs attention: turn failed",
            noticeText(Notice.NeedsAttention(a, "turn failed"), "fix it"))
    }

    @Test
    fun needsAttentionNotifiesOnlyOnTheFalseToTrueEdge() {
        fun sum(sid: Sid, reason: String?) =
            SessionSummary(sid, "~tyr", "claude-code", "/w", "running", 1, needsAttention = reason)
        // a reason now where there was none: a notice fires, and the seen map carries it
        val (raised, seen) = io.nisfeb.reins.reins.needsAttentionNotices(
            emptyMap(), listOf(sum(a, "stuck"), sum(b, null)), null, on)
        assertEquals(listOf(Notice.NeedsAttention(a, "stuck")), raised)
        assertEquals(mapOf(a to "stuck"), seen)
        // still set on the next list: no second notice (it is in the seen map)
        val (again, _) = io.nisfeb.reins.reins.needsAttentionNotices(seen, listOf(sum(a, "stuck")), null, on)
        assertEquals(emptyList(), again)
        // the focused session never notifies
        val (focusedOut, _) = io.nisfeb.reins.reins.needsAttentionNotices(
            emptyMap(), listOf(sum(a, "stuck")), a, on)
        assertEquals(emptyList(), focusedOut)
        // the pref off: nothing
        val (off, _) = io.nisfeb.reins.reins.needsAttentionNotices(
            emptyMap(), listOf(sum(a, "stuck")), null, on.copy(needsAttention = false))
        assertEquals(emptyList(), off)
    }

    @Test
    fun prefsPersistAndDefaultOn() {
        val p = MemoryPrefs()
        assertEquals(NotifyPrefs(true, true, true), NotifyPrefs.load(p))
        NotifyPrefs(permission = true, turnDone = false, ended = true).save(p)
        assertEquals(NotifyPrefs(true, false, true), NotifyPrefs.load(p))
    }

    @Test
    fun runningCountPrefersTheLiveFeedStatus() {
        val rows = listOf(
            SessionSummary(a, "~tyr", "x", "/", "running", 1),
            SessionSummary(b, "~tyr", "x", "/", "running", 1),
        )
        assertEquals(2, runningCount(rows, emptyMap()))
        assertEquals(1, runningCount(rows, mapOf(b to "done")))
        // a session started here, not yet in the list, counts
        assertEquals(3, runningCount(rows, mapOf(Sid("~zod", "0v3.ccccc") to "starting")))
        assertEquals(2, runningCount(rows, mapOf(a to ""))) // no status yet: the list's
    }

    @Test
    fun serviceRunsOnlyWhileSomethingRuns() {
        assertEquals(ServiceAction.Start, serviceAction(running = 1, up = false))
        assertEquals(ServiceAction.Update, serviceAction(running = 2, up = true))
        assertEquals(ServiceAction.Stop, serviceAction(running = 0, up = true))
        assertEquals(ServiceAction.None, serviceAction(running = 0, up = false))
    }
}
