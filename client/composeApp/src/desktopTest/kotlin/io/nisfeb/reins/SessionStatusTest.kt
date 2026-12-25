package io.nisfeb.reins

import io.nisfeb.reins.reins.RowStatus
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SidebarGrouping
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.StatusGroup
import io.nisfeb.reins.reins.StatusTone
import io.nisfeb.reins.reins.TurnState
import io.nisfeb.reins.reins.agentMark
import io.nisfeb.reins.reins.rowStatus
import io.nisfeb.reins.reins.sidebarSections
import org.junit.Test
import kotlin.test.assertEquals

/**
 * The sidebar's status model: which group a session sits in, how it is
 * coloured, the one line saying why, and how sections are ordered.
 */
class SessionStatusTest {

    private fun s(
        k: String, status: String = "running", turn: TurnState? = TurnState.Idle, attention: String? = null,
        project: String = "p", host: String = "~zod", active: Long = 0, agent: String = "claude-code",
    ) = SessionSummary(Sid("~zod", k), host, agent, "/w", status, 0, project = project, active = active,
        turn = turn, needsAttention = attention)

    @Test
    fun finishedSessionsAreFinished() {
        assertEquals(RowStatus(StatusGroup.Finished, StatusTone.Done, "done"), rowStatus(s("a", "done"), waiting = false))
        assertEquals(RowStatus(StatusGroup.Finished, StatusTone.Error, "failed"), rowStatus(s("a", "failed"), waiting = true))
    }

    @Test
    fun waitingNeedsYouWithTheReason() {
        assertEquals(RowStatus(StatusGroup.NeedsYou, StatusTone.Attention, "waiting on you"), rowStatus(s("a"), waiting = true))
        assertEquals("permission: Bash", rowStatus(s("a", attention = " permission: Bash "), waiting = true).message)
    }

    @Test
    fun attentionWithoutAPromptNeedsYouAndFailuresAreErrors() {
        assertEquals(RowStatus(StatusGroup.NeedsYou, StatusTone.Error, "turn failed"), rowStatus(s("a", attention = "turn failed"), false))
        assertEquals(RowStatus(StatusGroup.NeedsYou, StatusTone.Error, "queued message undelivered"),
            rowStatus(s("a", attention = "queued message undelivered"), false))
        assertEquals(RowStatus(StatusGroup.NeedsYou, StatusTone.Attention, "review the plan"), rowStatus(s("a", attention = "review the plan"), false))
        // a blank reason is no reason
        assertEquals(StatusGroup.Idle, rowStatus(s("a", attention = "  "), false).group)
    }

    @Test
    fun outOfReachIsAnIdleError() {
        val r = rowStatus(s("a", "unreachable", host = "~sampel-palnet"), false)
        assertEquals(StatusGroup.Idle, r.group)
        assertEquals(StatusTone.Error, r.tone)
        assertEquals(true, r.message!!.endsWith("is out of reach"))
    }

    @Test
    fun workingSaysWhatItIsDoing() {
        assertEquals(RowStatus(StatusGroup.Working, StatusTone.Working, "Running tests"),
            rowStatus(s("a", turn = TurnState.Working), false, activity = "Running tests"))
        assertEquals("working", rowStatus(s("a", turn = TurnState.Working), false, activity = " ").message)
    }

    @Test
    fun idleShowsTheLastPreviewLine() {
        assertEquals(RowStatus(StatusGroup.Idle, StatusTone.Quiet, "last"), rowStatus(s("a"), false, preview = "first\n  last  \n\n"))
        assertEquals(null, rowStatus(s("a"), false).message)
    }

    private val sessions = listOf(
        s("idle-new", project = "x", active = 50),
        s("work", turn = TurnState.Working, project = "y", host = "~dux", active = 30),
        s("need", attention = "permission", project = "z", active = 10),
        s("idle-old", project = "y", host = "~dux", active = 5),
    )
    private val statusOf = { x: SessionSummary -> rowStatus(x, waiting = false) }
    private fun keys(sections: List<Pair<String, List<SessionSummary>>>) = sections.map { (t, ss) -> t to ss.map { it.sid.key } }

    @Test
    fun byStatusMostPressingFirstThenNewest() {
        assertEquals(
            listOf("Needs you" to listOf("need"), "Working" to listOf("work"), "Idle" to listOf("idle-new", "idle-old")),
            keys(sidebarSections(sessions, SidebarGrouping.Status, statusOf)),
        )
    }

    @Test
    fun byProjectTheSectionNeedingYouLeads() {
        assertEquals(
            listOf("z" to listOf("need"), "y" to listOf("work", "idle-old"), "x" to listOf("idle-new")),
            keys(sidebarSections(sessions, SidebarGrouping.Project, statusOf)),
        )
    }

    @Test
    fun anUnreadIdleSessionIsANewResult() {
        val unread = { x: SessionSummary -> rowStatus(x, waiting = false, unread = x.sid.key == "idle-old") }
        assertEquals(true, unread(s("idle-old")).unread)
        assertEquals(
            listOf("Needs you" to listOf("need"), "New results" to listOf("idle-old"), "Working" to listOf("work"), "Idle" to listOf("idle-new")),
            keys(sidebarSections(sessions, SidebarGrouping.Status, unread)),
        )
        // by project, an unread idle session ranks above idle and below working
        assertEquals(
            listOf("z" to listOf("need"), "y" to listOf("work", "idle-old"), "x" to listOf("idle-new")),
            keys(sidebarSections(sessions, SidebarGrouping.Project, unread)),
        )
        val idle = listOf(s("a", project = "a", active = 9), s("b", project = "b", active = 1))
        val bUnread = { x: SessionSummary -> rowStatus(x, waiting = false, unread = x.sid.key == "b") }
        assertEquals(listOf("b", "a"), sidebarSections(idle, SidebarGrouping.Project, bUnread).map { it.first })
    }

    @Test
    fun onlyAnIdleSessionIsUnread() {
        assertEquals(false, rowStatus(s("a"), waiting = true, unread = true).unread)
        assertEquals(false, rowStatus(s("a", turn = TurnState.Working), waiting = false, unread = true).unread)
    }

    @Test
    fun byMachine() {
        assertEquals(listOf("~zod", "~dux"), sidebarSections(sessions, SidebarGrouping.Machine, statusOf).map { it.first })
    }

    @Test
    fun agentMarks() {
        assertEquals(listOf("CC", "He", "AG", "Ge", ">_", "··", "··", "Co"),
            listOf("claude-code", "hermes", "antigravity-cli", "gemini", "shell", "handoff-import", "reclaim", "codex").map(::agentMark))
    }
}
