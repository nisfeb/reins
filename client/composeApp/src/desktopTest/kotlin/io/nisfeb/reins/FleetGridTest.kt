package io.nisfeb.reins

import io.nisfeb.reins.reins.GitState
import io.nisfeb.reins.reins.SessionSpend
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.TurnState
import io.nisfeb.reins.reins.fleetRows
import io.nisfeb.reins.reins.sessionModel
import androidx.compose.ui.test.performClick
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FleetGridTest {

    private fun s(
        key: String, host: String, status: String = "running", active: Long = 0,
        turn: TurnState? = null, opts: String = "", title: String = "", project: String = "",
        account: String = "", events: Long = 3, spend: SessionSpend = SessionSpend(),
        git: GitState? = null, needsAttention: String? = null,
    ) = SessionSummary(
        sid = Sid("~zod", key), host = host, agentId = "claude-code", cwd = "/w",
        status = status, events = events, title = title, project = project, account = account,
        opts = opts, active = active, turn = turn, spend = spend, git = git,
        needsAttention = needsAttention,
    )

    @Test
    fun rowCarriesNeedsAttention() {
        // F3: a reason rides the row (drives the loud marker); null when none
        val row = fleetRows(listOf(s("a", "~tyr", needsAttention = "turn failed"))).single().rows.single()
        assertEquals("turn failed", row.needsAttention)
        val bare = fleetRows(listOf(s("b", "~tyr"))).single().rows.single()
        assertNull(bare.needsAttention)
    }

    @Test
    fun rowCarriesCompactGitLabel() {
        val row = fleetRows(listOf(s("a", "~tyr", git = GitState("main", ahead = 2, dirty = 3, commits = 1))))
            .single().rows.single()
        assertEquals("main +2 ~3 c1", row.git)
        // a clean, level tree shows just the branch
        val clean = fleetRows(listOf(s("b", "~tyr", git = GitState("dev")))).single().rows.single()
        assertEquals("dev", clean.git)
        // no git (older harness/desk or a non-git cwd) shows an empty label
        val bare = fleetRows(listOf(s("c", "~tyr"))).single().rows.single()
        assertEquals("", bare.git)
    }

    @Test
    fun rowCarriesCompactSpendLabel() {
        val row = fleetRows(listOf(s("a", "~tyr", spend = SessionSpend(usdMicros = 420000, tokens = 15000))))
            .single().rows.single()
        assertEquals("$0.42", row.spend)
        // a session with no spend (older harness/desk) shows an empty label
        val bare = fleetRows(listOf(s("b", "~tyr"))).single().rows.single()
        assertEquals("", bare.spend)
    }

    @Test
    fun groupsByHostAndOrdersGroupsByNewestActivity() {
        val all = listOf(
            s("a", "~tyr", active = 10),
            s("b", "~bus", active = 500),
            s("c", "~tyr", active = 20),
        )
        val groups = fleetRows(all)
        // ~bus (active 500) leads ~tyr (newest 20)
        assertEquals(listOf("~bus", "~tyr"), groups.map { it.host })
        assertEquals(listOf("a", "c").sorted(), groups.first { it.host == "~tyr" }.rows.map { it.sid.key }.sorted())
        assertEquals(listOf("b"), groups.first { it.host == "~bus" }.rows.map { it.sid.key })
    }

    @Test
    fun withinAHostWorkingComesFirstThenNewestActive() {
        val all = listOf(
            s("idle-old", "~tyr", status = "running", active = 100, turn = TurnState.Idle),
            s("idle-new", "~tyr", status = "running", active = 300, turn = TurnState.Idle),
            s("working", "~tyr", status = "running", active = 50, turn = TurnState.Working),
        )
        val rows = fleetRows(all).single().rows
        // the working one leads despite the oldest active; then newest active among the rest
        assertEquals(listOf("working", "idle-new", "idle-old"), rows.map { it.sid.key })
        assertTrue(rows.first().working)
    }

    @Test
    fun modelParsedFromOpts() {
        assertEquals("opus", s("a", "~tyr", opts = "{\"model\":\"opus\"}").sessionModel())
        assertEquals("", s("b", "~tyr").sessionModel())
        val row = fleetRows(listOf(s("a", "~tyr", opts = "{\"model\":\"sonnet\"}"))).single().rows.single()
        assertEquals("sonnet", row.model)
    }

    @Test
    fun activityLabelUsedWhenProvidedElseNull() {
        val all = listOf(s("a", "~tyr"), s("b", "~tyr"))
        val rows = fleetRows(all) { if (it.key == "a") "editing Foo.kt" else null }.single().rows
        assertEquals("editing Foo.kt", rows.first { it.sid.key == "a" }.activity)
        assertNull(rows.first { it.sid.key == "b" }.activity)
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun fleetBacksOutWithTheSameArrowAsEveryScreen() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 400, height = 800) {
        var backs = 0
        setContent { io.nisfeb.reins.ui.FleetScreen(emptyList(), { _, _ -> }, { _, _ -> }, onBack = { backs++ }) }
        assertEquals(0, onAllNodes(androidx.compose.ui.test.hasText("Back", substring = true)).fetchSemanticsNodes().size)
        onNode(androidx.compose.ui.test.hasContentDescription("Back")).performClick()
        assertEquals(1, backs)
    }
}
