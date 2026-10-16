package io.nisfeb.reins

import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.handoffChunks
import io.nisfeb.reins.reins.handoffRefusal
import io.nisfeb.reins.reins.handoffTargets
import org.junit.Test
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HandoffTest {
    private val dispatch = Dispatch(
        projects = listOf(ProjectChoice("personal/p", listOf(
            MachineRank("~bus", "/w/a/p", "master", false, 0, 0, emptyList()),
            MachineRank("~nec", "/home/n/p", "master", false, 0, 0, emptyList()),
        ))),
        accounts = emptyList(), hermes = emptyList(),
    )

    @Test
    fun targetsAreTheMachinesWithTheCheckout() {
        assertEquals(listOf("~bus" to "/w/a/p", "~nec" to "/home/n/p"), handoffTargets("personal/p", dispatch))
        assertEquals(emptyList(), handoffTargets("other", dispatch))
        assertEquals(emptyList(), handoffTargets(null, dispatch))
    }

    @Test
    fun refusals() {
        assertEquals("personal/p is not checked out on ~tyr", handoffRefusal("personal/p", dispatch, "~bus", "claude1", "~tyr", "claude1"))
        assertEquals("it is already there", handoffRefusal("personal/p", dispatch, "~bus", "claude1", "~bus", "claude1"))
        assertNull(handoffRefusal("personal/p", dispatch, "~bus", "claude1", "~bus", "claude2"))
        assertNull(handoffRefusal("personal/p", dispatch, "~bus", "claude1", "~nec", "claude1"))
        assertEquals("the session has no project to find on another machine", handoffRefusal(null, dispatch, "~bus", "a", "~nec", "a"))
    }

    @Test
    fun chunksCollectInOrderOnceAllAreIn() {
        fun raw(s: String) = SessionEvent.Output(OutputContent.Raw(s))
        val log = listOf(
            0L to SessionEvent.Status("running", ""),
            1L to raw("""{"handoffChunk":{"i":1,"n":2,"data":"BBB"}}"""),
            2L to raw("""{"handoffChunk":{"i":0,"n":2,"data":"AAA"}}"""),
            3L to raw("""{"handoffReady":{"n":2,"sha256":"abc","bytes":6}}"""),
        )
        assertEquals(Triple(listOf("AAA", "BBB"), "abc", 6L), handoffChunks(log))
        assertNull(handoffChunks(log.take(3)))         // no checksum yet
        assertNull(handoffChunks(log.filter { it.first != 2L }))   // a chunk missing
        // what a ship's log keeps of a chunk (no data) never counts as one
        val kept = log.map { (s, e) -> s to if (s == 2L) raw("""{"handoffChunk":{"i":0,"n":2}}""") else e }
        assertNull(handoffChunks(kept))
    }
}

@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
class HandoffDialogTest {
    private val dispatch = Dispatch(
        projects = listOf(ProjectChoice("personal/p", listOf(
            MachineRank("~bus", "/w/a/p", "master", false, 0, 0, emptyList()),
            MachineRank("~nec", "/home/n/p", "master", false, 0, 0, emptyList()),
        ))),
        accounts = listOf(io.nisfeb.reins.reins.AccountRank("claude1", 0, false, emptyList()),
            io.nisfeb.reins.reins.AccountRank("claude2", 0, false, emptyList())),
        hermes = emptyList(),
    )

    @Test
    fun pickAMachineAndAccountThenHandOff() = androidx.compose.ui.test.runComposeUiTest {
        var went: Triple<String, String, String>? = null
        setContent {
            io.nisfeb.reins.ui.HandoffDialog(project = "personal/p", host = "~bus", account = "claude1", dispatch = dispatch,
                progress = null, onGo = { h, cwd, a -> went = Triple(h, cwd, a) }, onDismiss = {},
                accountsOf = { ship -> if (ship == "~nec") listOf("nec-only") else null })
        }
        // already there: refused until something changes
        onNodeWithText("it is already there", substring = true).assertExists()
        onNodeWithText("~nec").performClick()
        // the target's own accounts, from its inventory
        onNodeWithText("nec-only").performClick()
        onNodeWithText("claude2").assertDoesNotExist()
        onNodeWithText("Hand off").performClick()
        assertEquals(Triple("~nec", "/home/n/p", "nec-only"), went)
    }

    @Test
    fun progressAndFailureShow() = androidx.compose.ui.test.runComposeUiTest {
        var progress by androidx.compose.runtime.mutableStateOf<io.nisfeb.reins.reins.HandoffProgress?>(
            io.nisfeb.reins.reins.HandoffProgress.Step("sending it to ~nec (2 of 5)"))
        setContent {
            io.nisfeb.reins.ui.HandoffDialog(project = "personal/p", host = "~bus", account = "claude1", dispatch = dispatch,
                progress = progress, onGo = { _, _, _ -> }, onDismiss = {}, onRestartSource = {})
        }
        onNodeWithText("sending it to ~nec (2 of 5)").assertExists()
        progress = io.nisfeb.reins.reins.HandoffProgress.Failed("reading the transcript on ~bus: no transcript /x", stopped = true)
        waitForIdle()
        onNodeWithText("reading the transcript on ~bus: no transcript /x").assertExists()
        onNodeWithText("Restart it").assertExists()
    }
}

class ClaudeAccountsTest {
    @Test
    fun accountsComeFromTheClaudeAgentsMeta() {
        assertEquals(listOf("claude1", "claude2"), io.nisfeb.reins.ui.claudeAccounts(listOf(
            io.nisfeb.reins.reins.AgentDesc("claude-code", "claude-code", "Claude Code", """{"accounts":["claude1","claude2"]}"""))))
        assertNull(io.nisfeb.reins.ui.claudeAccounts(null))
        assertNull(io.nisfeb.reins.ui.claudeAccounts(listOf(io.nisfeb.reins.reins.AgentDesc("echo", "echo", "Echo", "{}"))))
    }

    @Test
    fun loginsComeFromTheClaudeAgentsMeta() {
        fun meta(m: String) = listOf(io.nisfeb.reins.reins.AgentDesc("claude-code", "claude-code", "Claude Code", m))
        assertEquals(mapOf("claude1" to "a@x.io"),
            io.nisfeb.reins.ui.claudeLogins(meta("""{"accounts":["claude1","claude2"],"logins":{"claude1":"a@x.io","claude2":7}}""")))
        // a token login with no email: in (present), named by nobody (blank)
        assertEquals(mapOf("claude1" to ""),
            io.nisfeb.reins.ui.claudeLogins(meta("""{"accounts":["claude1"],"logins":{"claude1":""}}""")))
        // checked, all logged out: empty, which is not the same as unknown
        assertEquals(emptyMap(), io.nisfeb.reins.ui.claudeLogins(meta("""{"accounts":["claude1"],"logins":{}}""")))
        // an older harness (no logins), no agent, or bad meta: unknown
        assertNull(io.nisfeb.reins.ui.claudeLogins(meta("""{"accounts":["claude1"]}""")))
        assertNull(io.nisfeb.reins.ui.claudeLogins(null))
        assertNull(io.nisfeb.reins.ui.claudeLogins(meta("not json")))
    }
}
