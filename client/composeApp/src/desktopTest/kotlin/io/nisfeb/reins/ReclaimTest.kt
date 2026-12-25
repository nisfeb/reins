package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.PSEUDO_AGENTS
import io.nisfeb.reins.reins.ReclaimItem
import io.nisfeb.reins.reins.ReclaimKept
import io.nisfeb.reins.reins.ReclaimResult
import io.nisfeb.reins.reins.ReclaimScan
import io.nisfeb.reins.reins.ReclaimView
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.canReclaim
import io.nisfeb.reins.reins.humanBytes
import io.nisfeb.reins.reins.parseReclaimResult
import io.nisfeb.reins.reins.parseReclaimScan
import io.nisfeb.reins.reins.reclaimChosenBytes
import io.nisfeb.reins.reins.reclaimCleanOpts
import io.nisfeb.reins.reins.reclaimConfirmLabel
import io.nisfeb.reins.reins.reclaimGroups
import io.nisfeb.reins.reins.reclaimSummary
import io.nisfeb.reins.reins.reclaimView
import io.nisfeb.reins.ui.DevicesScreen
import io.nisfeb.reins.ui.ReclaimDialog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ReclaimTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private fun raw(s: String) = SessionEvent.Output(OutputContent.Raw(s))
    private val tree = ReclaimItem("worktree:/p/reins-x", "worktree", "/p/reins-x", 2_400_000_000, "clean worktree of reins (x); its commits are on the main checkout")
    private val target = ReclaimItem("rust-target:/p/hunt/target", "rust-target", "/p/hunt/target", 5_800_000_000, "Rust build output, not built for 9 days")
    private val small = ReclaimItem("tmp:/tmp/a.log", "tmp", "/tmp/a.log", 4096, "in the temp directory, untouched for 5 days")
    private val big = ReclaimItem("tmp:/tmp/go-build", "tmp", "/tmp/go-build", 36_000_000, "in the temp directory, untouched for 4 days")
    private val all = listOf(tree, target, big, small)
    private val scanJson = """{"reclaim":{"items":[""" +
        """{"id":"worktree:/p/reins-x","kind":"worktree","path":"/p/reins-x","bytes":2400000000,"why":"clean worktree of reins (x); its commits are on the main checkout"},""" +
        """{"id":"rust-target:/p/hunt/target","kind":"rust-target","path":"/p/hunt/target","bytes":5800000000,"why":"Rust build output, not built for 9 days"},""" +
        """{"id":"tmp:/tmp/go-build","kind":"tmp","path":"/tmp/go-build","bytes":36000000,"why":"in the temp directory, untouched for 4 days"},""" +
        """{"id":"tmp:/tmp/a.log","kind":"tmp","path":"/tmp/a.log","bytes":4096,"why":"in the temp directory, untouched for 5 days"}],""" +
        """"totalBytes":8236004096}}"""
    private val cleanJson = """{"reclaimed":{"items":[""" +
        """{"id":"rust-target:/p/hunt/target","kind":"rust-target","path":"/p/hunt/target","bytes":5800000000,"why":"Rust build output, not built for 9 days"}],""" +
        """"kept":[{"path":"/p/reins-x","why":"uncommitted changes"}],"bytes":5800000000}}"""

    @Test
    fun aHarnessOffersItOnlyWhenItListsTheAgent() {
        assertFalse(canReclaim(null))
        assertFalse(canReclaim(listOf(AgentDesc("echo", "echo", "Echo", "{}"), AgentDesc("harness-config", "harness-config", "Harness settings", "{}"))))
        assertTrue(canReclaim(listOf(AgentDesc("reclaim", "reclaim", "Free up space", "{}"))))
        // no turns: never counted as a working session
        assertTrue("reclaim" in PSEUDO_AGENTS)
    }

    @Test
    fun aScanParses() {
        assertEquals(ReclaimScan(all, 8_236_004_096), parseReclaimScan(scanJson))
        assertNull(parseReclaimScan(cleanJson))
        assertNull(parseReclaimScan("""{"text":"hello"}"""))
        assertNull(parseReclaimScan("not json"))
        // a total left out is the sum; an item without an id or a path is dropped, a bad size is 0
        val loose = parseReclaimScan("""{"reclaim":{"items":[{"id":"tmp:/a","kind":"tmp","path":"/a","bytes":10,"why":"w"},""" +
            """{"kind":"tmp","path":"/b","bytes":5},{"id":"tmp:/c","path":"/c","bytes":-4},"junk"]}}""")!!
        assertEquals(listOf("tmp:/a", "tmp:/c"), loose.items.map { it.id })
        assertEquals(10, loose.totalBytes)
        assertEquals(ReclaimScan(emptyList(), 0), parseReclaimScan("""{"reclaim":{"items":[],"totalBytes":0}}"""))
    }

    @Test
    fun aCleanParses() {
        assertEquals(ReclaimResult(listOf(target), listOf(ReclaimKept("/p/reins-x", "uncommitted changes")), 5_800_000_000),
            parseReclaimResult(cleanJson))
        assertNull(parseReclaimResult(scanJson))
        assertEquals(ReclaimResult(emptyList(), emptyList(), 0), parseReclaimResult("""{"reclaimed":{}}"""))
    }

    @Test
    fun theSessionIsTheView() {
        assertTrue(reclaimView(null).loading)
        assertTrue(reclaimView(SessionUiState()).loading)
        val working = reclaimView(SessionUiState(status = "running", log = listOf(0L to SessionEvent.Status("running", "looking for space to free"))))
        assertTrue(working.loading)
        assertEquals("looking for space to free", working.progress)
        val scanned = reclaimView(SessionUiState(status = "done", log = listOf(0L to raw(scanJson), 1L to SessionEvent.Status("done", "8.2 GB in 4 things could be freed"))))
        assertFalse(scanned.loading)
        assertEquals(all, scanned.scan!!.items)
        assertNull(scanned.result)
        val cleaned = reclaimView(SessionUiState(status = "done", log = listOf(0L to raw(cleanJson))))
        assertEquals(5_800_000_000, cleaned.result!!.bytes)
        assertNull(cleaned.scan)
    }

    @Test
    fun refusalsSayWhy() {
        val old = reclaimView(SessionUiState(status = "failed", error = "unknown agent reclaim"))
        assertTrue("Update" in old.error!!)
        val nacked = reclaimView(SessionUiState(status = "unreachable", log = listOf(0L to SessionEvent.Status("unreachable", "command rejected by host"))))
        assertTrue("refused" in nacked.error!!)
        val busy = reclaimView(SessionUiState(status = "failed",
            log = listOf(0L to SessionEvent.Status("failed", "free up space refused: a clean is already running here"))))
        assertEquals("free up space refused: a clean is already running here", busy.error)
        assertFalse(busy.loading)
        // done, yet the output never arrived
        assertFalse(reclaimView(SessionUiState(status = "done")).loading)
    }

    @Test
    fun sizesReadAsPeopleSayThem() {
        assertEquals("0 B", humanBytes(0))
        assertEquals("0 B", humanBytes(-5))
        assertEquals("999 B", humanBytes(999))
        assertEquals("1 kB", humanBytes(1000))
        assertEquals("4.1 kB", humanBytes(4096))
        assertEquals("36 MB", humanBytes(36_000_000))
        assertEquals("1.5 MB", humanBytes(1_531_904))
        assertEquals("5.8 GB", humanBytes(5_788_483_584))
        assertEquals("10 GB", humanBytes(9_960_000_000))
        assertEquals("120 GB", humanBytes(120_400_000_000))
        assertEquals("1 MB", humanBytes(999_990))
        assertEquals("2.5 TB", humanBytes(2_500_000_000_000))
    }

    @Test
    fun itemsGroupByKindLargestFirst() {
        val odd = ReclaimItem("cache:/x", "cache", "/x", 7, "")
        val groups = reclaimGroups(listOf(small, odd, big, target, tree))
        assertEquals(listOf("worktree", "rust-target", "tmp", "cache"), groups.map { it.kind })
        assertEquals(listOf("Finished git worktrees", "Rust build output", "Old temp files", "cache"), groups.map { it.label })
        assertEquals(listOf(big, small), groups[2].items)
        assertEquals(36_004_096, groups[2].bytes)
        // old sessions' checkpoints: a kind of their own, after the others the app knows
        val ckpt = ReclaimItem("checkpoints:/c/file-history/s1", "checkpoints", "/c/file-history/s1", 9, "")
        val withCkpt = reclaimGroups(listOf(odd, ckpt, small))
        assertEquals(listOf("tmp", "checkpoints", "cache"), withCkpt.map { it.kind })
        assertEquals("File checkpoints of old sessions", withCkpt[1].label)
        assertEquals(emptyList(), reclaimGroups(emptyList()))
    }

    @Test
    fun theButtonSaysWhatWillGo() {
        val ids = all.map { it.id }.toSet()
        assertEquals(8_236_004_096, reclaimChosenBytes(all, ids))
        assertEquals("Free 8.2 GB", reclaimConfirmLabel(all, ids))
        assertEquals("Free 36 MB", reclaimConfirmLabel(all, setOf(big.id, small.id)))
        assertEquals("Nothing chosen", reclaimConfirmLabel(all, emptySet()))
        // an id the scan never offered counts for nothing
        assertEquals("Nothing chosen", reclaimConfirmLabel(all, setOf("tmp:/etc")))
        assertEquals(Json.parseToJsonElement("""{"action":"clean","ids":["tmp:/tmp/a.log","worktree:/p/reins-x"]}""").jsonObject,
            Json.parseToJsonElement(reclaimCleanOpts(listOf(small.id, tree.id))).jsonObject)
        assertEquals("Freed 5.8 GB: 1 removed, 1 kept", reclaimSummary(parseReclaimResult(cleanJson)!!))
        assertEquals("Freed 0 B: 0 removed", reclaimSummary(ReclaimResult(emptyList(), emptyList(), 0)))
    }

    @Test
    fun theDialogListsEverythingChosenAndCleansWhatIsLeftTicked() = runComposeUiTest {
        var asked: List<String>? = null
        setContent {
            ReclaimDialog("~zod", ReclaimView(false, scan = ReclaimScan(all, 8_236_004_096)), null, onClean = { asked = it }, onDismiss = {})
        }
        onNodeWithText("Finished git worktrees").assertExists()
        onNodeWithText("Rust build output").assertExists()
        onNodeWithText("Old temp files").assertExists()
        onNodeWithText("/p/hunt/target").assertExists()
        onNodeWithText("Free 8.2 GB").assertExists()
        onNodeWithTag("reclaim:${tree.id}").performClick()
        onNodeWithText("Free 5.8 GB").assertExists()
        onNodeWithTag("reclaimConfirm").assertIsEnabled().performClick()
        assertEquals(listOf(target.id, big.id, small.id), asked)
    }

    @Test
    fun theDialogWithNothingTickedCannotClean() = runComposeUiTest {
        setContent {
            ReclaimDialog("~zod", ReclaimView(false, scan = ReclaimScan(listOf(small), 4096)), null, onClean = {}, onDismiss = {})
        }
        onNodeWithTag("reclaim:${small.id}").performClick()
        onNodeWithTag("reclaimConfirm").assertIsNotEnabled()
        onNodeWithText("Nothing chosen").assertExists()
    }

    @Test
    fun theDialogShowsProgressNothingAndTheResult() = runComposeUiTest {
        var view by androidx.compose.runtime.mutableStateOf(ReclaimView(true) to null as ReclaimView?)
        setContent { ReclaimDialog("~zod", view.first, view.second, onClean = {}, onDismiss = {}) }
        onNodeWithText("Looking for space to free...").assertExists()
        view = ReclaimView(false, scan = ReclaimScan(emptyList(), 0)) to null
        onNodeWithText("Nothing to free", substring = true).assertExists()
        view = ReclaimView(false, scan = ReclaimScan(all, 1)) to ReclaimView(true)
        onNodeWithText("Freeing space...").assertExists()
        view = ReclaimView(false, scan = ReclaimScan(all, 1)) to ReclaimView(false, result = parseReclaimResult(cleanJson))
        onNodeWithText("Freed 5.8 GB: 1 removed, 1 kept").assertExists()
        onNodeWithText("Removed").assertExists()
        onNodeWithText("/p/hunt/target").assertExists()
        onNodeWithText("Kept").assertExists()
        onNodeWithText("uncommitted changes").assertExists()
        view = ReclaimView(false, error = "free up space failed: boom") to null
        onNodeWithText("free up space failed: boom").assertExists()
    }

    @Test
    fun aMachineOffersItOnlyWhereItsHarnessDoes() = runComposeUiTest {
        var opened: String? = null
        mainClock.autoAdvance = false   // DevicesScreen polls forever
        setContent {
            DevicesScreen("~zod", listOf(Device("~nec", true, "up"), Device("~bud", true, "up")), null, {}, onHarnessSettings = {},
                freeSpaceOf = { ship -> if (ship == "~nec") ({ opened = ship }) else null })
        }
        fun menu(ship: String) { onNodeWithContentDescription("More for $ship").performClick(); mainClock.advanceTimeBy(500) }
        menu("~bud")
        onNodeWithTag("harnessSettings:~bud").assertExists()
        onNodeWithTag("freeSpace:~bud").assertDoesNotExist()
        onNodeWithTag("harnessSettings:~bud").performClick()
        mainClock.advanceTimeBy(500)
        menu("~nec")
        onNodeWithTag("freeSpace:~nec").performClick()
        mainClock.advanceTimeBy(200)
        assertEquals("~nec", opened)
    }
}
