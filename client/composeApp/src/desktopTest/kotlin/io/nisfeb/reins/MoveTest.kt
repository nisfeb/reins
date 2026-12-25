package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.MoveOffer
import io.nisfeb.reins.reins.MovePreflight
import io.nisfeb.reins.reins.MoveProgress
import io.nisfeb.reins.reins.MoveRequest
import io.nisfeb.reins.reins.MoveRow
import io.nisfeb.reins.reins.MoveTarget
import io.nisfeb.reins.reins.MoveTranscript
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.canMove
import io.nisfeb.reins.reins.harnessFeatures
import io.nisfeb.reins.reins.isSignalStatus
import io.nisfeb.reins.reins.movableSessions
import io.nisfeb.reins.reins.moveAsksMore
import io.nisfeb.reins.reins.moveChunk
import io.nisfeb.reins.reins.moveConfirmLines
import io.nisfeb.reins.reins.moveExportOpts
import io.nisfeb.reins.reins.moveImportOpts
import io.nisfeb.reins.reins.moveIsUp
import io.nisfeb.reins.reins.moveOffer
import io.nisfeb.reins.reins.movePreflight
import io.nisfeb.reins.reins.movePrepared
import io.nisfeb.reins.reins.moveRefusal
import io.nisfeb.reins.reins.moveRowsSummary
import io.nisfeb.reins.reins.moveSummary
import io.nisfeb.reins.reins.moveTargetLine
import io.nisfeb.reins.reins.moveTargets
import io.nisfeb.reins.reins.moveTell
import io.nisfeb.reins.reins.moveTempLeft
import io.nisfeb.reins.reins.moveTranscript
import io.nisfeb.reins.reins.moveUntrackedHeading
import io.nisfeb.reins.reins.moveWork
import io.nisfeb.reins.reins.withReady
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val dispatch = Dispatch(
    projects = listOf(ProjectChoice("personal/p", listOf(
        MachineRank("~bus", "/w/a/p", "master", false, 0, 0, emptyList()),
        MachineRank("~nec", "/home/n/p", "master", false, 0, 0, emptyList()),
    ))),
    accounts = emptyList(), hermes = emptyList(),
)
private val machines = listOf("~bus", "~nec", "~tyr", "~old")
private val able: (String) -> Boolean = { it != "~old" }
private fun raw(s: String) = SessionEvent.Output(OutputContent.Raw(s))
private fun log(vararg e: SessionEvent) = e.mapIndexed { i, x -> i.toLong() to x }

private const val PREFLIGHT = """{"movePreflight":{"cwd":"/w/a/p","claudeSession":"cs-1","account":"claude1","live":true,"fresh":false,"project":{"root":"personal","rel":"p"},"remote":"git@github.com:me/p.git","branch":"feat/x","head":"abc","dirty":true,"push":true,"ahead":2,"untracked":{"count":3,"first":["notes.txt","scratch/todo list.md"]},"transcript":{"bytes":3145728,"files":2}}}"""
private val pre = movePreflight(log(raw(PREFLIGHT)))!!

class MoveTest {
    @Test
    fun everyOtherMachineIsATargetWithWhatWillHappenThere() {
        val t = moveTargets("personal/p", "~bus", machines, dispatch, able)
        // the one that has the project first, then one that will clone it, then one that cannot take a move
        assertEquals(listOf(MoveTarget("~nec", "/home/n/p", true), MoveTarget("~tyr", null, true), MoveTarget("~old", null, false)), t)
        assertEquals("has personal/p at /home/n/p", moveTargetLine(t[0], "personal/p"))
        assertEquals("will clone personal/p there", moveTargetLine(t[1], "personal/p"))
        assertEquals("its harness needs an update before it can take a move", moveTargetLine(t[2], "personal/p"))
        // a session with no project still moves: its repo is cloned
        assertEquals("will clone the project there", moveTargetLine(moveTargets(null, "~bus", machines, dispatch, able)[0], null))
    }

    @Test
    fun aMoveIsOfferedOnlyWhereBothEndsListTheFeature() {
        assertTrue(canMove("~bus", machines, able))
        assertFalse(canMove("~old", machines, able))                       // the source cannot
        assertFalse(canMove("~bus", listOf("~bus", "~old"), able))          // nowhere to go
        assertFalse(canMove("~bus", listOf("~bus"), able))
        fun meta(m: String) = listOf(AgentDesc("claude-code", "claude-code", "Claude Code", m))
        assertTrue("move" in harnessFeatures(meta("""{"features":["rollover","move"]}""")))
        assertFalse("move" in harnessFeatures(meta("""{"features":["rollover"]}""")))
        assertFalse("move" in harnessFeatures(null))
    }

    @Test
    fun theSourcesLookIsRead() {
        assertEquals(MovePreflight("/w/a/p", "cs-1", live = true, fresh = false, remote = "git@github.com:me/p.git", branch = "feat/x",
            dirty = true, push = true, ahead = 2, untracked = 3, untrackedFirst = listOf("notes.txt", "scratch/todo list.md"), transcriptBytes = 3145728), pre)
        assertNull(movePreflight(log(SessionEvent.Status("running", ""))))
        // a chunk is never parsed while looking for something else
        assertNull(movePreflight(log(raw("""{"handoffChunk":{"i":0,"n":1,"data":"{\"movePreflight\":{}}"}}"""))))
    }

    @Test
    fun theConfirmTextSaysWhatWillBePushedAndWhatWillNotMove() {
        val lines = moveConfirmLines(pre, MoveTarget("~tyr", null, true), "personal/p", "work (a@x.io)")
        assertEquals(listOf(
            "To ~tyr, on the account work (a@x.io). It will clone personal/p there.",
            "Pushes 2 commits of feat/x to git@github.com:me/p.git. Never forced: if the remote refuses, the move stops.",
            "Carries the uncommitted changes through a temporary branch on that remote, deleted once they are restored. They come back uncommitted; what was staged comes back unstaged.",
            "Sends the conversation (3 MB).",
            "Rewind history starts fresh there: file checkpoints do not move.",
            "This session ends here only after the one there is up. Until then nothing here changes.",
        ), lines)
        val clean = pre.copy(dirty = false, push = false, live = false, untracked = 0, untrackedFirst = emptyList(), transcriptBytes = 2048)
        val l2 = moveConfirmLines(clean, MoveTarget("~nec", "/home/n/p", true), "personal/p", "claude1")
        assertEquals("To ~nec, on the account claude1. It has personal/p at /home/n/p.", l2[0])
        assertEquals("feat/x is already on git@github.com:me/p.git.", l2[1])
        assertEquals("No uncommitted changes to carry.", l2[2])
        assertEquals("Sends the conversation (2 KB).", l2[3])
        assertEquals("The session's files and conversation here stay as they are.", l2.last())
        assertTrue(moveConfirmLines(pre.copy(fresh = true, transcriptBytes = null, ahead = 1), MoveTarget("~nec", "/p", true), null, "a")
            .containsAll(listOf("Pushes 1 commit of feat/x to git@github.com:me/p.git. Never forced: if the remote refuses, the move stops.",
                "Starts a fresh session there with this one's summary; the conversation itself stays here.")))
    }

    @Test
    fun untrackedFilesAreAnnouncedWithTheirCount() {
        assertEquals("3 untracked files will be pushed to the remote. The first 2:", moveUntrackedHeading(pre))
        assertEquals("2 untracked files will be pushed to the remote:", moveUntrackedHeading(pre.copy(untracked = 2)))
        assertEquals("1 untracked file will be pushed to the remote:", moveUntrackedHeading(pre.copy(untracked = 1, untrackedFirst = listOf("a"))))
        assertNull(moveUntrackedHeading(pre.copy(untracked = 0, untrackedFirst = emptyList())))
    }

    @Test
    fun aRefusalOffersWhatCanBeDoneInstead() {
        assertEquals(MoveOffer.Handoff, moveOffer("no-remote"))
        assertEquals(MoveOffer.Handoff, moveOffer("no-repo"))
        assertEquals(MoveOffer.Fresh, moveOffer("too-large"))
        assertNull(moveOffer("busy")); assertNull(moveOffer(null))
        assertEquals("too-large", moveRefusal(log(raw("""{"moveRefused":{"reason":"too-large","bytes":300000000}}"""))))
        val failed = log(raw("""{"moveFailed":{"reason":"restore-mismatch","cwd":"/x","tempLeft":"reins/move/0v1"}}"""))
        assertEquals("restore-mismatch", moveRefusal(failed))
        assertEquals("reins/move/0v1", moveTempLeft(failed))
        assertNull(moveTempLeft(log(raw("""{"moveFailed":{"reason":"no-root"}}"""))))
    }

    @Test
    fun theExportsAnswersAndItsChunksAreRead() {
        val l = log(
            raw("""{"moveCarried":{"work":{"url":"/r.git","branch":"master","head":"h","tree":"t","root":"personal","rel":"p","prefix":"","key":"0v1"},"pushed":false}}"""),
            raw("""{"moveSummary":{"preamble":"[reins] carries on"}}"""),
            raw("""{"moveTranscript":{"n":20,"sha256":"abc","bytes":999,"window":8,"claudeSession":"cs-1","srcCwd":"/w/a/p"}}"""),
            raw("""{"handoffChunk":{"i":1,"n":20,"data":"BBB"}}"""),
            raw("""{"handoffChunk":{"i":0,"n":20,"data":"AAA"}}"""),
            raw("""{"handoffChunk":{"i":10,"n":20,"data":"KKK"}}"""),
            raw("""{"handoffChunk":{"i":2}}"""),
        )
        val t = moveTranscript(l)!!
        assertEquals(MoveTranscript(20, "abc", 999, 8, "cs-1", "/w/a/p"), t)
        assertEquals("[reins] carries on", moveSummary(l))
        assertEquals("AAA", moveChunk(l, 0)); assertEquals("BBB", moveChunk(l, 1)); assertEquals("KKK", moveChunk(l, 10))
        assertNull(moveChunk(l, 2))   // scrubbed, or as the ship's log keeps it: no data
        assertNull(moveChunk(l, 3))
        // more is asked for at the end of each window but the last
        assertEquals(listOf(7, 15), (0 until 20).filter { moveAsksMore(it, t) })
        assertEquals(emptyList(), (0 until 8).filter { moveAsksMore(it, t.copy(n = 8)) })
        // the work goes to the import as it came
        assertEquals("""{"account":"claude2","claudeSession":"cs-1","srcCwd":"/w/a/p","n":20,"sha256":"abc","bytes":999,"work":{"url":"/r.git","branch":"master","head":"h","tree":"t","root":"personal","rel":"p","prefix":"","key":"0v1"}}""",
            moveImportOpts("claude2", t, moveWork(l)!!))
        val p = movePrepared(log(raw("""{"movePrepared":{"cwd":"/home/n/p-move-1abc","top":"/home/n/p","how":"worktree","branch":"move/1abc","restored":true,"note":"in a new worktree"}}""")))!!
        assertEquals(listOf("/home/n/p-move-1abc", "worktree", "move/1abc", "in a new worktree"), listOf(p.cwd, p.how, p.branch, p.note))
    }

    @Test
    fun theExportIsToldWhichSessionAndTheTargetToSayWhenItIsUp() {
        val r = MoveRequest(Sid("~zod", "0v3.abc"), "~bus", "/w/a/p", "claude1", "personal/p", null, null, toHost = "~nec", toAccount = "claude2")
        assertEquals("""{"of":{"controller":"~zod","key":"0v3.abc"},"cwd":"/w/a/p","account":"claude1","claudeSession":"cs-1"}""", moveExportOpts(r, "cs-1"))
        assertEquals("""{"of":{"controller":"~zod","key":"0v3.abc"},"cwd":"/w/a/p","account":"claude1","fresh":true}""", moveExportOpts(r.copy(fresh = true), null))
        assertEquals("""{"account":"a","sayReady":true}""", withReady("""{"account":"a"}"""))
        // up is the CLI's own word, not the start
        assertFalse(moveIsUp(log(SessionEvent.Status("running", ""))))
        assertFalse(moveIsUp(log(SessionEvent.Status("failed", "ready"))))
        assertTrue(moveIsUp(log(SessionEvent.Status("running", ""), SessionEvent.Status("running", "ready"))))
        // and shows no line in the session's log
        assertTrue(isSignalStatus(SessionEvent.Status("running", "ready")))
        assertTrue("/w/a/p is now at /home/n/p" in moveTell("/w/a/p", "/home/n/p"))
    }

    @Test
    fun aListOfMovesSumsUpAndTakesOnlyRunningClaudeSessions() {
        val r = MoveRequest(Sid("~zod", "0v1"), "~bus", "/w", null, null, null, null, toHost = "~nec", toAccount = "a")
        val rows = listOf(MoveRow(r, MoveProgress.Done(Sid("~zod", "0v2"), "~nec", "n")), MoveRow(r, MoveProgress.Failed("x")), MoveRow(r, null))
        assertEquals("1 of 3 moved, 1 failed", moveRowsSummary(rows))
        assertEquals("0 of 1 moved", moveRowsSummary(listOf(MoveRow(r, MoveProgress.Step("s")))))
        fun s(key: String, host: String, agent: String, status: String) = SessionSummary(Sid("~zod", key), host, agent, "/w", status, 1)
        val all = listOf(s("0v1", "~bus", "claude-code", "running"), s("0v2", "~bus", "claude-code", "done"), s("0v3", "~bus", "shell", "running"),
            s("0v4", "~nec", "claude-code", "running"), s("0v5", "~bus", "handoff-move-export", "running"))
        assertEquals(listOf("0v1"), movableSessions(all, "~bus").map { it.sid.key })
    }
}

@OptIn(ExperimentalTestApi::class)
class MoveDialogTest {
    private val targets = moveTargets("personal/p", "~bus", machines, dispatch, able)

    @Test
    fun pickAMachineReadTheLookThenConfirm() = runComposeUiTest {
        var progress by mutableStateOf<MoveProgress?>(null)
        var went: Pair<String, String>? = null
        var answer: Boolean? = null
        val req = MoveRequest(Sid("~zod", "0v1"), "~bus", "/w/a/p", "claude1", "personal/p", null, null, toHost = "~tyr", toAccount = "tyr-only")
        setContent {
            io.nisfeb.reins.ui.MoveDialog(project = "personal/p", account = "claude1", targets = targets, progress = progress,
                onGo = { h, a -> went = h to a }, onConfirm = { answer = it }, onDismiss = {},
                accountsOf = { ship -> if (ship == "~tyr") listOf("tyr-only") else listOf("claude1", "claude2") })
        }
        // every machine with what will happen there
        onNodeWithText("has personal/p at /home/n/p").assertExists()
        onNodeWithText("will clone personal/p there").assertExists()
        onNodeWithText("its harness needs an update before it can take a move").assertExists()
        onNodeWithText("~tyr").performClick()
        // the target's own accounts
        onNodeWithText("tyr-only").assertExists()
        onNodeWithText("claude2").assertDoesNotExist()
        onNodeWithText("Move").performClick()
        assertEquals("~tyr" to "tyr-only", went)
        progress = MoveProgress.Step("looking at the session on ~bus")
        waitForIdle()
        onNodeWithText("looking at the session on ~bus").assertExists()
        onNodeWithText("Move").assertIsNotEnabled()
        // the look: what will be pushed, and each untracked file by name
        progress = MoveProgress.Confirm(req, pre)
        waitForIdle()
        onNodeWithText("Move it to ~tyr?").assertExists()
        onNodeWithText("To ~tyr, on the account tyr-only. It will clone personal/p there.").assertExists()
        onNodeWithText("3 untracked files will be pushed to the remote. The first 2:").assertExists()
        onNodeWithTag("moveUntracked").assertExists()
        onNodeWithText("notes.txt").assertExists()
        onNodeWithText("scratch/todo list.md").assertExists()
        onNodeWithText("Move it").performClick()
        assertEquals(true, answer)
        onNodeWithText("Cancel").performClick()
        assertEquals(false, answer)
    }

    @Test
    fun aFailureSaysWhyAndOffersTheWayRound() = runComposeUiTest {
        var progress by mutableStateOf<MoveProgress?>(MoveProgress.Failed("looking at the session on ~bus: the project has no git remote to carry its work through", MoveOffer.Handoff))
        var handoff = 0
        var fresh: Pair<String, String>? = null
        setContent {
            io.nisfeb.reins.ui.MoveDialog(project = "personal/p", account = "claude1", targets = targets, progress = progress,
                onGo = { _, _ -> }, onConfirm = {}, onDismiss = {}, onHandoff = { handoff++ }, onFresh = { h, a -> fresh = h to a })
        }
        onNodeWithText("Not moved: looking at the session on ~bus: the project has no git remote to carry its work through").assertExists()
        onNodeWithText("Try again").assertIsEnabled()
        onNodeWithText("Continue in a fresh session there").assertDoesNotExist()
        onNodeWithText("Hand off transcript only…").performClick()
        assertEquals(1, handoff)
        progress = MoveProgress.Failed("the transcript is too large to move (300 MB, at most 200 MB); continue in a fresh session there instead", MoveOffer.Fresh)
        waitForIdle()
        onNodeWithText("Continue in a fresh session there").performClick()
        assertEquals("~nec" to "claude1", fresh)
    }

    @Test
    fun aListOfMovesShowsEachSessionAndStopsForALook() = runComposeUiTest {
        var rows by mutableStateOf<List<MoveRow>>(emptyList())
        var went: Pair<String, String>? = null
        var answer: Boolean? = null
        fun req(k: String, title: String) = MoveRequest(Sid("~zod", k), "~bus", "/w/a/p", "claude1", "personal/p", null, null, toHost = "~nec", toAccount = "claude1", title = title)
        setContent {
            io.nisfeb.reins.ui.MoveAllDialog(host = "~bus", titles = listOf("fix the parser", "write docs"), targets = moveTargets(null, "~bus", machines, dispatch, able),
                rows = rows, targetsFor = { p -> moveTargets(p, "~bus", machines, dispatch, able) },
                onGo = { h, a -> went = h to a }, onConfirm = { answer = it }, onDismiss = {}, accountsOf = { listOf("claude1") })
        }
        onNodeWithText("Move 2 sessions from ~bus").assertExists()
        onNodeWithText("· fix the parser").assertExists()
        onNodeWithText("Move 2").performClick()
        assertEquals("~nec" to "claude1", went)
        rows = listOf(MoveRow(req("0v1", "fix the parser"), MoveProgress.Done(Sid("~zod", "0v9"), "~nec", "in /home/n/p, on master")),
            MoveRow(req("0v2", "write docs"), MoveProgress.Confirm(req("0v2", "write docs"), pre)),
            MoveRow(req("0v3", "third"), null))
        waitForIdle()
        onNodeWithText("1 of 3 moved").assertExists()
        onNodeWithText("moved: in /home/n/p, on master").assertExists()
        onNodeWithText("waiting").assertExists()
        // the one with untracked files waits on its look, with where its project is on the target
        onNodeWithText("To ~nec, on the account claude1. It has personal/p at /home/n/p.").assertExists()
        onNodeWithText("notes.txt").assertExists()
        onNodeWithText("Close").assertIsNotEnabled()
        onNodeWithText("Skip it").performClick()
        assertEquals(false, answer)
        rows = rows.map { if (it.state is MoveProgress.Done) it else it.copy(state = MoveProgress.Failed("the session is in the middle of a turn")) }
        waitForIdle()
        onNodeWithText("1 of 3 moved, 2 failed").assertExists()
        onNodeWithText("Close").assertIsEnabled()
    }

    @Test
    fun theDetailsOfferAMoveInPlaceOfTheHandoffWhereItCan() = runComposeUiTest {
        var movable by mutableStateOf(true)
        var moved = 0
        setContent {
            io.nisfeb.reins.ui.SessionScreen("t", io.nisfeb.reins.reins.SessionUiState(), {}, { _, _ -> }, {}, {},
                details = emptyList(), onHandoff = {}, onMove = if (movable) ({ moved++ }) else null)
        }
        onNodeWithContentDescription("Session details").performClick()
        onNodeWithText("Hand off to another agent…").assertDoesNotExist()
        onNodeWithText("Move to another machine…").performClick()
        assertEquals(1, moved)
        // an older harness at either end: the transcript-only handoff stays
        movable = false
        waitForIdle()
        if (onAllNodesWithContentDescription("Close details").fetchSemanticsNodes().isEmpty()) onNodeWithContentDescription("Session details").performClick()
        onNodeWithText("Move to another machine…").assertDoesNotExist()
        onNodeWithText("Hand off to another agent…").assertExists()
    }

    @Test
    fun aMachineOffersToMoveAllItsSessionsOnlyWhereItCan() = runComposeUiTest {
        var from: String? = null
        mainClock.autoAdvance = false   // DevicesScreen polls forever
        setContent {
            io.nisfeb.reins.ui.DevicesScreen("~zod", listOf(io.nisfeb.reins.reins.Device("~nec", true, "up"), io.nisfeb.reins.reins.Device("~bud", true, "up")), null, {},
                onHarnessSettings = {},
                moveAllOf = { ship -> if (ship == "~nec") ({ from = ship }) else null })
        }
        onNodeWithContentDescription("More for ~bud").performClick()
        mainClock.advanceTimeBy(500)
        onNodeWithTag("moveAll:~bud").assertDoesNotExist()
        onNodeWithTag("harnessSettings:~bud").performClick()
        mainClock.advanceTimeBy(500)
        onNodeWithContentDescription("More for ~nec").performClick()
        mainClock.advanceTimeBy(500)
        onNodeWithTag("moveAll:~nec").performClick()
        mainClock.advanceTimeBy(200)
        assertEquals("~nec", from)
    }
}
