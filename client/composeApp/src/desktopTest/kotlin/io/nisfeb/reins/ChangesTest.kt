package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.ChangeCommit
import io.nisfeb.reins.reins.ChangesList
import io.nisfeb.reins.reins.DiffLine
import io.nisfeb.reins.reins.DiffText
import io.nisfeb.reins.reins.HIDDEN_AGENTS
import io.nisfeb.reins.reins.Look
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.canShowChanges
import io.nisfeb.reins.reins.changesListOf
import io.nisfeb.reins.reins.changesOpts
import io.nisfeb.reins.reins.diffLineKind
import io.nisfeb.reins.reins.diffOf
import io.nisfeb.reins.ui.ChangesScreen
import io.nisfeb.reins.ui.WORKTREE
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The read-only Changes panel: its looks' parsing and the screen. */
@OptIn(ExperimentalTestApi::class)
class ChangesTest {
    private fun st(vararg raw: String, status: String = "done", detail: String = "") = SessionUiState(
        log = raw.mapIndexed { i, r -> i.toLong() to SessionEvent.Output(OutputContent.Raw(r)) } +
            (raw.size.toLong() to SessionEvent.Status(status, detail)),
        status = status,
    )

    @Test
    fun aListLookParses() {
        val l = changesListOf(st("""{"changes":{"commits":[{"sha":"${"a".repeat(40)}","subject":"fix","author":"T","at":5}],"since":"start","dirty":[" M a.txt"]}}"""))
        assertEquals(Look.Ready(ChangesList(listOf(ChangeCommit("a".repeat(40), "fix", "T", 5)), true, listOf(" M a.txt"))), l)
        // by count when the harness lost the start
        val c = changesListOf(st("""{"changes":{"commits":[],"since":"count","dirty":[]}}""")) as Look.Ready
        assertEquals(false, c.value.sinceStart)
    }

    @Test
    fun aLookIsLoadingUntilItsOutputAndFailedWithTheHarnessesReason() {
        assertEquals(Look.Loading, changesListOf(null))
        assertEquals(Look.Loading, changesListOf(SessionUiState(status = "running")))
        assertEquals(Look.Failed("not a git repository"), changesListOf(st(status = "failed", detail = "not a git repository")))
        assertEquals(Look.Failed("the look failed"), diffOf(st(status = "killed")))
    }

    @Test
    fun aCommitDiffAndTheWorkingTreeBothParse() {
        assertEquals(Look.Ready(DiffText("+a\n", true)), diffOf(st("""{"diff":{"sha":"abc1234","text":"+a\n","truncated":true}}""")))
        assertEquals(Look.Ready(DiffText("-b\n", false, listOf("?? n.txt"))),
            diffOf(st("""{"worktree":{"status":["?? n.txt"],"text":"-b\n","truncated":false}}""")))
    }

    @Test
    fun linesAreKindedByTheirLead() {
        assertEquals(DiffLine.File, diffLineKind("diff --git a/x b/x"))
        assertEquals(DiffLine.File, diffLineKind("+++ b/x"))
        assertEquals(DiffLine.File, diffLineKind("--- a/x"))
        assertEquals(DiffLine.Hunk, diffLineKind("@@ -1 +1 @@"))
        assertEquals(DiffLine.Added, diffLineKind("+new"))
        assertEquals(DiffLine.Removed, diffLineKind("-old"))
        assertEquals(DiffLine.Context, diffLineKind(" same"))
    }

    @Test
    fun optsAndAvailability() {
        val o = Json.parseToJsonElement(changesOpts("list", Sid("~zod", "0v1"), 3)) as JsonObject
        assertEquals("list", o["action"]!!.jsonPrimitive.content)
        assertEquals("3", o["count"]!!.jsonPrimitive.content)
        assertEquals("0v1", (o["of"] as JsonObject)["key"]!!.jsonPrimitive.content)
        val show = Json.parseToJsonElement(changesOpts("show", sha = "abc1234")) as JsonObject
        assertEquals(setOf("action", "sha"), show.keys)
        assertTrue(canShowChanges(listOf(AgentDesc("changes", "changes", "Session changes", "{}"))))
        assertEquals(false, canShowChanges(listOf(AgentDesc("claude-code", "claude-code", "Claude", "{}"))))
        assertTrue("changes" in HIDDEN_AGENTS)
    }

    private val list = Look.Ready(ChangesList(
        listOf(ChangeCommit("b".repeat(40), "add two", "T", 0), ChangeCommit("c".repeat(40), "add b", "T", 0)),
        sinceStart = true, dirty = listOf(" M a.txt"),
    ))

    @Test
    fun wideShowsTheListBesideTheDiff() = runDesktopComposeUiTest(width = 1200, height = 700) {
        val picked = mutableListOf<String?>()
        setContent {
            ChangesScreen("fix the build", list, selected = "b".repeat(40),
                diff = Look.Ready(DiffText("@@ -1 +1 @@\n-one\n+two\n", truncated = true)),
                onSelect = { picked += it }, onRefresh = {}, onBack = {}, now = 100)
        }
        onNodeWithText("Commits this session").assertIsDisplayed()
        onNodeWithText("+two").assertIsDisplayed()
        onNodeWithText("-one").assertIsDisplayed()
        onNodeWithText("… cut here", substring = true).assertIsDisplayed()
        onNodeWithText("1 changed file").assertIsDisplayed()
        onNodeWithContentDescription("Working tree").performClick()
        assertEquals(listOf<String?>(WORKTREE), picked)
    }

    @Test
    fun aPhoneShowsTheListThenTheDiffWithBackToTheList() = runDesktopComposeUiTest(width = 400, height = 800) {
        val picked = mutableListOf<String?>()
        var sel: String? by androidx.compose.runtime.mutableStateOf(null)
        setContent {
            ChangesScreen("t", list, selected = sel, diff = sel?.let { Look.Ready(DiffText("+x\n", false)) },
                onSelect = { picked += it; sel = it }, onRefresh = {}, onBack = {}, now = 0)
        }
        onNodeWithText("+x").assertDoesNotExist()
        onNodeWithContentDescription("${"c".repeat(7)}  add b").performClick()
        waitForIdle()
        onNodeWithText("+x").assertIsDisplayed()
        onNodeWithText("Commits this session").assertDoesNotExist()   // the diff has the screen
        onNodeWithContentDescription("Back").performClick()
        waitForIdle()
        assertEquals(listOf("c".repeat(40), null), picked)
        onNodeWithText("Commits this session").assertIsDisplayed()
    }

    @Test
    fun diffLinesDropTheTrailingNewlineAndReadInBothThemes() {
        assertEquals(listOf("+a", "-b"), io.nisfeb.reins.ui.diffLines("+a\n-b\n"))
        for (dark in listOf(false, true)) {
            val s = io.nisfeb.reins.ui.theme.talonColors(dark)
            val p = io.nisfeb.reins.ui.terminalPalette(s)
            for (c in listOf(p.add, p.remove)) {
                val ratio = io.nisfeb.reins.ui.theme.contrast(c, androidx.compose.ui.graphics.lerp(p.bg, c, io.nisfeb.reins.ui.DIFF_WASH))
                kotlin.test.assertTrue(ratio >= 4.5f, "dark=$dark: $ratio")
            }
        }
    }

    @Test
    fun theDiffPanePaintsTheBackgroundItsColoursWereCheckedOn() = runDesktopComposeUiTest(width = 400, height = 800) {
        // a custom theme whose surface is far from its background
        val scheme = androidx.compose.material3.darkColorScheme(
            background = androidx.compose.ui.graphics.Color(0xFF101010),
            surface = androidx.compose.ui.graphics.Color(0xFF9A9A9A))
        setContent {
            androidx.compose.material3.MaterialTheme(colorScheme = scheme) {
                ChangesScreen("t", list, selected = "c".repeat(40), diff = Look.Ready(DiffText("+x\n", false)),
                    onSelect = {}, onRefresh = {}, onBack = {}, now = 0)
            }
        }
        val b = onNodeWithText("+x").fetchSemanticsNode().boundsInRoot
        val px = onRoot().captureToImage().toPixelMap()[(b.right - 4).toInt(), b.center.y.toInt()]
        // what lies under the line is the palette's background with the line's own wash, not the surface
        val p = io.nisfeb.reins.ui.terminalPalette(scheme)
        val under = androidx.compose.ui.graphics.lerp(p.bg, p.add, io.nisfeb.reins.ui.DIFF_WASH)
        assertTrue(listOf(px.red - under.red, px.green - under.green, px.blue - under.blue).all { kotlin.math.abs(it) < 0.02f }, "$px, not $under")
        val ratio = io.nisfeb.reins.ui.theme.contrast(io.nisfeb.reins.ui.terminalPalette(scheme).add, px)
        assertTrue(ratio >= 4.5f, "add on the pane: $ratio")
    }
}
