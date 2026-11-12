package io.nisfeb.reins

import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.StartInfo
import io.nisfeb.reins.reins.canRemove
import io.nisfeb.reins.reins.displayTitle
import io.nisfeb.reins.reins.sessionSummaryTitle
import io.nisfeb.reins.reins.groupSessions
import io.nisfeb.reins.reins.isLive
import io.nisfeb.reins.reins.toStartInfo
import io.nisfeb.reins.reins.resumeInfo
import io.nisfeb.reins.reins.toFollow
import io.nisfeb.reins.ui.sessionDetails
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SessionListTest {

    private fun s(
        key: String, status: String = "running", active: Long = 0, title: String = "",
        project: String = "", host: String = "~tyr",
    ) = SessionSummary(
        sid = Sid("~zod", key), host = host, agentId = "claude-code", cwd = "/w",
        status = status, events = 3, title = title, project = project, active = active,
    )

    @Test
    fun liveIsAnythingNotFinished() {
        listOf("starting", "running", "orphaned", "unreachable").forEach { assertTrue(s("a", it).isLive(), it) }
        listOf("done", "failed", "killed").forEach { assertFalse(s("a", it).isLive(), it) }
    }

    @Test
    fun onlyUnreachableAndOrphanedCanBeRemovedAndTheyStayLive() {
        listOf("orphaned", "unreachable").forEach {
            assertTrue(s("a", it).canRemove(), it)
            assertTrue(s("a", it).isLive(), it) // removable but still in the active list
        }
        listOf("running", "starting", "done", "failed", "killed").forEach {
            assertFalse(s("a", it).canRemove(), it)
        }
    }

    @Test
    fun summaryTitleStripsMarkdownKeepsFirstSentenceAndFallsBack() {
        // markdown dropped, first sentence kept
        assertEquals("Fix the login bug.", s("a", title = "**Fix the login bug.** It crashes on submit.").sessionSummaryTitle())
        // whitespace collapsed, no sentence end: whole flattened line
        assertEquals("add a dark mode toggle", s("a", title = "add a dark\n  mode toggle").sessionSummaryTitle())
        // a long first line is trimmed with an ellipsis
        val long = "a".repeat(80)
        assertTrue(s("a", title = long).sessionSummaryTitle().endsWith("…"))
        assertEquals(60, s("a", title = long).sessionSummaryTitle().length)
        // a slash command has no summary: falls back like displayTitle
        assertEquals("p/x", s("a", title = "/compact", project = "p/x").sessionSummaryTitle())
        // empty turn: falls back to agent and machine
        assertEquals("claude-code @ ~tyr", s("a", title = "").sessionSummaryTitle())
    }

    @Test
    fun groupsOfProjectsFilterTheList() {
        val brave = SessionSummary(Sid("~zod", "m"), "~tyr", "claude-code", "/home/x/mnt/brave/payments-service", "running", 1)
        val update = SessionSummary(Sid("~zod", "u"), "~tyr", "update-harness", "", "done", 1)
        val all = listOf(s("a", project = "personal/reins"), s("b", project = "personal/talon"), s("c", project = "brave/bat-go"), brave, update)
        assertEquals("personal", io.nisfeb.reins.reins.sessionGroup(all[0]))
        // no project: the directory its own sits in; neither: other
        assertEquals("brave", io.nisfeb.reins.reins.sessionGroup(brave))
        assertEquals("other", io.nisfeb.reins.reins.sessionGroup(update))
        // most sessions first, ties by name
        assertEquals(listOf("brave", "personal", "other"), io.nisfeb.reins.reins.sessionGroups(all))
        // one group needs no filter
        assertEquals(emptyList(), io.nisfeb.reins.reins.sessionGroups(all.take(2)))
        val (live, finished) = groupSessions(all, "", "brave")
        assertEquals(setOf("c", "m"), live.map { it.sid.key }.toSet())
        assertEquals(emptyList(), finished)
        assertEquals(5, groupSessions(all, "", null).let { it.first.size + it.second.size })
    }

    @Test
    fun rolloverAndTaskStopHelpers() {
        val opts = io.nisfeb.reins.reins.rolloverOpts("""{"account":"a","model":"m"}""", Sid("~zod", "0va"))
        val o = kotlinx.serialization.json.Json.parseToJsonElement(opts) as kotlinx.serialization.json.JsonObject
        assertEquals("\"~zod/0va\"", o["rolloverFrom"].toString())
        assertEquals("\"m\"", o["model"].toString())
        // opts that do not parse still carry the key
        assertTrue(io.nisfeb.reins.reins.rolloverOpts("", Sid("~zod", "0va")).contains("rolloverFrom"))
        assertTrue(io.nisfeb.reins.reins.isLongSession(6000))
        assertTrue(!io.nisfeb.reins.reins.isLongSession(5999) && !io.nisfeb.reins.reins.isLongSession(null))
        assertEquals("/stop-task t-1", io.nisfeb.reins.reins.stopTaskText("t-1"))
        assertTrue(io.nisfeb.reins.reins.isStopTask(" /stop-task t-1 "))
        assertTrue(!io.nisfeb.reins.reins.isStopTask("please /stop-task t-1") && !io.nisfeb.reins.reins.isStopTask("/stop-task a b"))
        assertEquals("background task", io.nisfeb.reins.reins.taskKind("local_bash"))
        assertEquals("Explore", io.nisfeb.reins.reins.taskKind("Explore"))
    }

    @Test
    fun groupsLiveAndFinishedNewestActivityFirst() {
        val all = listOf(
            s("a", "done", 100), s("b", "running", 50), s("c", "running", 300),
            s("d", "failed", 400), s("e", "orphaned", 10),
        )
        val (live, finished) = groupSessions(all, "")
        assertEquals(listOf("c", "b", "e"), live.map { it.sid.key })
        assertEquals(listOf("d", "a"), finished.map { it.sid.key })
    }

    @Test
    fun searchMatchesTitleProjectOrMachine() {
        val all = listOf(
            s("a", title = "fix the build", project = "personal/reins", host = "~tyr"),
            s("b", title = "write docs", project = "work/api", host = "~bus"),
            s("c", title = "", project = "", host = "~nec"),
        )
        assertEquals(listOf("a"), groupSessions(all, "build").first.map { it.sid.key })
        assertEquals(listOf("b"), groupSessions(all, "api").first.map { it.sid.key })
        assertEquals(listOf("c"), groupSessions(all, "~nec").first.map { it.sid.key })
        assertEquals(listOf("a"), groupSessions(all, "reins").first.map { it.sid.key })
        assertEquals(3, groupSessions(all, "  ").first.size)
    }

    @Test
    fun titleFallsBackToAgentAndMachine() {
        assertEquals("fix it", s("a", title = "fix it").displayTitle())
        // a titled session in a project: the project's name, then what it works on
        assertEquals("reins · task parking", s("a", title = "task parking", project = "personal/reins").displayTitle())
        // never the whole first turn: its first sentence
        assertEquals("x · Fix the login bug.", s("a", title = "Fix the login bug. It crashes on submit.", project = "p/x").displayTitle())
        // only a whole leading word counts as the project's name
        assertEquals("app · apple pay bug", s("a", title = "apple pay bug", project = "p/app").displayTitle())
        // a bidi override or a zero-width character never reaches a name
        assertEquals("x · task parking", s("a", title = "task\u202E par\u200Bking", project = "p/x").displayTitle())
        // a label that already leads with the project is not doubled
        assertEquals("reins release notes", s("a", title = "reins release notes", project = "personal/reins").displayTitle())
        assertEquals("claude-code @ ~tyr", s("a").displayTitle())
        assertEquals("p/x", s("a", project = "p/x").displayTitle()) // untitled: its project
        // a slash command is no title: the project, or agent and machine
        assertEquals("p/x", s("a", title = "/model opus", project = "p/x").displayTitle())
        assertEquals("claude-code @ ~tyr", s("a", title = "/compact").displayTitle())
        val comet = "~dozbud-ricsul-bilwyt-dozzod--nisfeb-mister-botter-dozzod"
        assertEquals("claude-code @ ~dozbud--dozzod", s("b", host = comet).displayTitle())
    }

    @Test
    fun detailsUseTheShortMachineName() {
        val comet = "~dozbud-ricsul-bilwyt-dozzod--nisfeb-mister-botter-dozzod"
        val row = s("a", project = "p/x", host = comet).copy(account = "work", mode = "plan")
        assertEquals("p/x · ~dozbud--dozzod · work · Plan", sessionDetails(row))
    }

    @Test
    fun startInfoFromStoredOptions() {
        val sum = s("a", project = "p/x").copy(account = "work", mode = "plan")
        assertEquals(StartInfo("~tyr", "/w", "work", "p/x", "plan"), sum.toStartInfo())
        assertEquals(StartInfo("~tyr", "/w", null, null, null), s("b").toStartInfo())
    }

    @Test
    fun followsOnlyStartingOrRunningSessionsNotYetFollowed() {
        val all = listOf(
            s("a", "running"), s("b", "starting"), s("c", "orphaned"),
            s("d", "unreachable"), s("e", "done"), s("f", "running"),
        )
        assertEquals(listOf("a", "b"), toFollow(all, setOf(Sid("~zod", "f"))).map { it.sid.key })
    }

    @Test
    fun resumePrefersTheShipOptionsOnlyWhenItHasThem() {
        val saved = StartInfo("~bus", "/saved", "home", "p/saved")
        val stored = s("a", project = "p/x").copy(account = "work", opts = "{\"account\":\"work\"}")
        assertEquals(stored.toStartInfo(), resumeInfo(stored, saved))
        assertEquals(saved, resumeInfo(s("b"), saved)) // a pre-v0.1.8 row: no opts
        assertEquals(saved, resumeInfo(null, saved))
        assertEquals(stored.toStartInfo(), resumeInfo(stored, null))
        assertEquals(null, resumeInfo(s("b"), null))
    }
}
