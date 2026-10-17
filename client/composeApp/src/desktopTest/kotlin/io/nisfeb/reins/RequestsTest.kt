package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.nisfeb.reins.reins.AccountRank
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.Request
import io.nisfeb.reins.reins.RequestRun
import io.nisfeb.reins.reins.RequestStatus
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.parseRequests
import io.nisfeb.reins.reins.queuePlace
import io.nisfeb.reins.reins.requestMove
import io.nisfeb.reins.reins.requestRun
import io.nisfeb.reins.reins.requestStart
import io.nisfeb.reins.reins.requestsByApp
import io.nisfeb.reins.ui.RequestsScreen
import io.nisfeb.reins.ui.requestStatusLabel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Feature requests on the client: the wire, the queue's order and the screen. */
@OptIn(ExperimentalTestApi::class)
class RequestsTest {
    private val wire = """
      [{"id":"0v1","app":"personal/feeds","text":"dark mode","status":"running","created":10,"queued":20,
        "run":{"host":"~nec","agent":"claude-code","cwd":"/n/feeds","opts":"{}"},"sid":{"controller":"~zod","key":"0v9"},"note":""},
       {"id":"0v2","app":"personal/feeds","text":"export csv","status":"queued","created":11,"queued":30,"run":{"host":"~nec","agent":"claude-code","cwd":"/n/feeds","opts":"{}"},"sid":null,"note":""},
       {"id":"0v3","app":"personal/feeds","text":"search","status":"queued","created":12,"queued":40,"run":null,"sid":null,"note":"waiting: the harness is down"},
       {"id":"0v4","app":"personal/armillary","text":"streaming","status":"held","created":13,"queued":null,"run":null,"sid":null,"note":""},
       {"id":"0v5","app":"x","text":"bad","status":"paused","created":1}]
    """
    private val all = parseRequests(Json.parseToJsonElement(wire))

    @Test
    fun theListParsesAndDropsAnUnknownStatus() {
        assertEquals(listOf("0v1", "0v2", "0v3", "0v4"), all.map { it.id })
        assertEquals(RequestStatus.Running, all[0].status)
        assertEquals(Sid("~zod", "0v9"), all[0].sid)
        assertEquals(RequestRun("~nec", "claude-code", "/n/feeds", "{}"), all[0].run)
        assertNull(all[3].queued)
    }

    @Test
    fun queuePlacesAndGrouping() {
        assertEquals(1, queuePlace(all[1], all))       // next after the running one
        assertEquals(2, queuePlace(all[2], all))
        assertNull(queuePlace(all[0], all))            // running: not in the queue
        assertEquals(listOf("personal/armillary", "personal/feeds"), requestsByApp(all).map { it.first })
        assertEquals("Queued · next", requestStatusLabel(all[1], 1))
        assertEquals("Queued · #2", requestStatusLabel(all[2], 2))
    }

    @Test
    fun theWireShapesMatchTheDesk() {
        val run = requestRun("personal/feeds", "~nec", "/n/feeds", "claude1", "default", "auto")
        val opts = Json.parseToJsonElement(run.opts) as JsonObject
        assertEquals(setOf("account", "project", "permissionMode"), opts.keys)   // no model for default, no resume
        val start = requestStart("0v2", run)
        assertEquals("start", start["action"]!!.jsonPrimitive.content)
        assertEquals("/n/feeds", ((start["run"] as JsonObject)["cwd"])!!.jsonPrimitive.content)
        assertEquals("true", requestMove("0v2", true)["up"]!!.jsonPrimitive.content)
    }

    private val dispatch = Dispatch(
        projects = listOf(ProjectChoice("personal/feeds", listOf(MachineRank("~nec", "/n/feeds", "main", false, 0, 0, emptyList())))),
        accounts = listOf(AccountRank("claude1", 0, false, emptyList())), hermes = emptyList(),
    )

    private fun screen(
        requests: List<Request>?,
        added: MutableList<Pair<String, String>> = mutableListOf(),
        started: MutableList<Pair<String, RequestRun>> = mutableListOf(),
        moved: MutableList<Pair<String, Boolean>> = mutableListOf(),
    ) = @androidx.compose.runtime.Composable {
        RequestsScreen(requests, dispatch,
            onAdd = { a, t -> added += a to t }, onEdit = { _, _, _ -> }, onStart = { r, run -> started += r.id to run },
            onUnqueue = {}, onMove = { r, up -> moved += r.id to up }, onStop = {}, onRemove = {}, onOpen = {}, onBack = {})
    }

    @Test
    fun aDeskWithoutRequestsSaysToUpdate() = runDesktopComposeUiTest(width = 900, height = 700) {
        setContent { screen(null)() }
        onNodeWithText("Update it", substring = true).assertIsDisplayed()
    }

    @Test
    fun eachStatusOffersItsActions() = runDesktopComposeUiTest(width = 900, height = 1200) {
        val moved = mutableListOf<Pair<String, Boolean>>()
        setContent { screen(all, moved = moved)() }
        onNodeWithText("Running").assertIsDisplayed()
        onNodeWithText("Stop").assertIsDisplayed()
        onNodeWithText("Queued · next").assertIsDisplayed()
        onNodeWithText("waiting: the harness is down").assertIsDisplayed()
        onNodeWithText("Held").assertIsDisplayed()
        onAllNodesWithText("Move up")
        onNodeWithText("Queued · #2").assertIsDisplayed()
        onAllNodesWithText("↑")[1].performClick()
        assertEquals(listOf("0v3" to true), moved)
    }

    @Test
    fun writingOneThenStartingIt() = runDesktopComposeUiTest(width = 900, height = 900) {
        val added = mutableListOf<Pair<String, String>>()
        val started = mutableListOf<Pair<String, RequestRun>>()
        val held = Request("0v4", "personal/feeds", "streaming", RequestStatus.Held, 13, null, null, null, "")
        setContent { screen(listOf(held), added, started)() }
        // write one: an app and the request, held until started
        onNodeWithText("New request").performClick()
        onNodeWithText("Save").assertIsNotEnabled()
        onNodeWithContentDescription("App").performClick()
        // the menu's item, not the app's heading on the list behind the form
        onAllNodesWithText("personal/feeds").onLast().performClick()
        onNodeWithText("What should it do?").performTextInput("add an RSS export")
        onNodeWithText("Save").performClick()
        assertEquals(listOf("personal/feeds" to "add an RSS export"), added)
        // start the held one: preset to the app's machine
        onNodeWithText("Start").performClick()
        onNodeWithText("Start: personal/feeds").assertIsDisplayed()
        onAllNodesWithText("Start")[1].performClick()
        val (id, run) = assertNotNull(started.singleOrNull())
        assertEquals("0v4", id)
        assertEquals("~nec", run.host)
        assertEquals("/n/feeds", run.cwd)
        assertEquals("claude-code", run.agent)
    }

    @Test
    fun anEditedFormAsksBeforeDiscarding() = runDesktopComposeUiTest(width = 900, height = 900) {
        setContent { screen(emptyList())() }
        // untouched, Cancel just closes
        onNodeWithText("New request").performClick()
        onNodeWithText("Cancel").performClick()
        onNodeWithText("New feature request").assertDoesNotExist()
        // with text written, Cancel asks; keep editing keeps it
        onNodeWithText("New request").performClick()
        onNodeWithText("What should it do?").performTextInput("add an RSS export")
        onNodeWithText("Cancel").performClick()
        onNodeWithText("Discard changes?").assertIsDisplayed()
        onNodeWithText("Keep editing").performClick()
        onNodeWithText("add an RSS export").assertIsDisplayed()
        onNodeWithText("Cancel").performClick()
        onNodeWithText("Discard").performClick()
        onNodeWithText("New feature request").assertDoesNotExist()
    }
}
