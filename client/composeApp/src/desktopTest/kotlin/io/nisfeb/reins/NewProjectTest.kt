package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.AccountRank
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.ScaffoldHost
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.cleanupOpts
import io.nisfeb.reins.reins.newProjectOpts
import io.nisfeb.reins.reins.parseDispatch
import io.nisfeb.reins.reins.parseEvent
import io.nisfeb.reins.ui.NewProjectScreen
import io.nisfeb.reins.ui.NewSessionScreen
import io.nisfeb.reins.ui.ScaffoldActions
import io.nisfeb.reins.ui.cleanupEligible
import io.nisfeb.reins.ui.pickScaffoldHost
import io.nisfeb.reins.ui.projectNameError
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

/** The New project flow (v0.1.6 brief part B), client side. */
@OptIn(ExperimentalTestApi::class)
class NewProjectTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val dispatch = Dispatch(
        projects = listOf(ProjectChoice("personal/reins", listOf(
            MachineRank("~fus", "/home/x/software/personal/reins", "master", false, 0, 0, emptyList())))),
        accounts = listOf(AccountRank("work", 0, false, emptyList())),
        hermes = emptyList(),
        scaffold = listOf(ScaffoldHost("~fus", 2_000), ScaffoldHost("~dux", 9_000), ScaffoldHost("~nec", null)),
    )

    @Test
    fun namesAreValidatedLive() {
        val existing = listOf("personal/reins", "groundwire/lattice")
        assertNull(projectNameError("demo-1", existing))
        assertEquals("a name is needed", projectNameError("", existing))
        for (bad in listOf("Demo", "1demo", "de_mo", "de mo", "-x")) {
            assertEquals("lowercase letters, digits and -, starting with a letter", projectNameError(bad, existing), bad)
        }
        assertEquals("reins already exists", projectNameError("reins", existing))
    }

    @Test
    fun theMachineWithTheMostFreeMemoryIsPreselected() {
        assertEquals("~dux", pickScaffoldHost(dispatch.scaffold))
        assertNull(pickScaffoldHost(emptyList()))
    }

    @Test
    fun optsAndDispatchWire() {
        assertEquals("""{"name":"demo","github":false}""", newProjectOpts("demo", false))
        assertEquals("""{"name":"demo","cleanup":true}""", cleanupOpts("demo"))
        val d = parseDispatch(Json.parseToJsonElement(
            """{"projects":[],"accounts":[],"hermes":[],"scaffold":[{"ship":"~fus","memFreeMb":512},{"ship":"~dux","memFreeMb":null},{"bad":1}]}"""))
        assertEquals(listOf(ScaffoldHost("~fus", 512), ScaffoldHost("~dux", null)), d.scaffold)
        assertEquals(emptyList(), parseDispatch(Json.parseToJsonElement("""{"projects":[]}""")).scaffold)
    }

    @Test
    fun newSessionOffersNewProject() = runComposeUiTest {
        var opened = false
        setContent { NewSessionScreen(dispatch, {}, { _, _, _, _, _ -> }, {}, onNewProject = { opened = true }) }
        onNodeWithText("Other…").performClick()
        onNodeWithText("New project").performClick()
        assertEquals(true, opened)
    }

    @Test
    fun startNeedsAValidNameAndSendsMachineAndGithub() = runComposeUiTest {
        var started: List<Any?>? = null
        setContent { NewProjectScreen(dispatch, {}, { s, n, g, p, r -> started = listOf(s, n, g, p, r) }, {}) }
        onNodeWithText("Start").assertIsNotEnabled()
        val name = onNode(hasSetTextAction())
        name.performTextInput("Bad")
        onNodeWithText("lowercase letters, digits and -, starting with a letter").assertExists()
        onNodeWithText("Start").assertIsNotEnabled()
        name.performTextClearance()
        name.performTextInput("reins")
        onNodeWithText("reins already exists").assertExists()
        name.performTextClearance()
        name.performTextInput("demo-2")
        onNodeWithText("Start").assertIsEnabled()
        onNodeWithContentDescription("Push to GitHub").assertIsOff()
        onNodeWithContentDescription("Blank (no hoon)").assertIsOff()
        onNodeWithText("~dux", substring = true).assertExists()
        onNodeWithContentDescription("Machine ~dux").assertIsSelected()
        onNodeWithText("Start").performClick()
        assertEquals(listOf("~dux", "demo-2", false, false, null), started)
    }

    @Test
    fun blankRevealsTheRootPickerAndSendsPlainWithTheChosenRoot() = runComposeUiTest {
        var started: List<Any?>? = null
        setContent {
            NewProjectScreen(dispatch, {}, { s, n, g, p, r -> started = listOf(s, n, g, p, r) }, {},
                rootsOf = { ship -> if (ship == "~dux") listOf("/home/x/software/personal", "/home/x/software/work") else emptyList() })
        }
        val name = onNode(hasSetTextAction())
        name.performTextInput("demo-5")
        // the root picker is hidden until Blank is on
        onNodeWithText("Root", ignoreCase = true).assertDoesNotExist()
        onNodeWithContentDescription("Blank (no hoon)").performClick()
        waitForIdle()
        onNodeWithText("Root", ignoreCase = true).assertExists()
        // the first root defaults selected; choose the second
        onNodeWithContentDescription("Root /home/x/software/personal").assertIsSelected()
        onNodeWithContentDescription("Root /home/x/software/work").performClick()
        onNodeWithText("Start").assertIsEnabled()
        onNodeWithText("Start").performClick()
        assertEquals(listOf("~dux", "demo-5", false, true, "/home/x/software/work"), started)
    }

    @Test
    fun plainOptsCarryTheRootAndRootsParseFromMeta() {
        assertEquals("""{"name":"demo","github":false,"plain":true,"root":"/r"}""",
            newProjectOpts("demo", false, plain = true, root = "/r"))
        val agents = listOf(io.nisfeb.reins.reins.AgentDesc("new-project", "new-project", "New project",
            """{"kind":"scaffold","projectRoots":["/a","/b"]}"""))
        assertEquals(listOf("/a", "/b"), io.nisfeb.reins.reins.newProjectRoots(agents))
        assertEquals(emptyList(), io.nisfeb.reins.reins.newProjectRoots(null))
    }

    @Test
    fun noMachineOffersItSaysSo() = runComposeUiTest {
        setContent { NewProjectScreen(dispatch.copy(scaffold = emptyList()), {}, { _, _, _, _, _ -> }, {}) }
        onNodeWithText("No machine with its harness up offers new-project", substring = true).assertExists()
    }

    @Test
    fun doneOffersAClaudeSessionAndFailedOffersCleanup() = runComposeUiTest {
        var status by androidx.compose.runtime.mutableStateOf("running")
        var claude = 0
        var cleanup = 0
        setContent { ScaffoldActions(status, cleanupEligible = true, { claude++ }, { cleanup++ }) }
        onNodeWithText("Start a Claude session here").assertDoesNotExist()
        onNodeWithText("Clean up").assertDoesNotExist()
        status = "done"
        waitForIdle()
        onNodeWithText("Start a Claude session here").performClick()
        assertEquals(1, claude)
        status = "failed"
        waitForIdle()
        onNodeWithText("Start a Claude session here").assertDoesNotExist()
        onNodeWithText("Clean up").performClick()
        assertEquals(1, cleanup)
    }

    private fun out(content: String) =
        parseEvent(buildJsonObject { put("type", "output"); put("content", content) })

    @Test
    fun onlyTheHarnessMarkerMakesARunCleanupEligible() {
        val marker = out("""{"newProject":{"cleanupEligible":true,"name":"demo-4"}}""")
        val refused = SessionEvent.Status("failed", "refused: /x/personal/demo-4 already exists")
        assertEquals(true, cleanupEligible(listOf(0L to out("""{"text":"[1/9]"}"""), 1L to marker), "demo-4"))
        assertEquals(false, cleanupEligible(listOf(0L to marker), "other"))
        assertEquals(false, cleanupEligible(listOf(0L to refused), "demo-4"))
        // a quoted marker in agent text is not the harness's block
        assertEquals(false, cleanupEligible(listOf(0L to SessionEvent.Output(OutputContent.Text(
            """{"newProject":{"cleanupEligible":true,"name":"demo-4"}}"""))), "demo-4"))
    }

    @Test
    fun aRefusedRunOffersNoCleanup() = runComposeUiTest {
        var cleanup = 0
        setContent { ScaffoldActions("failed", cleanupEligible = false, {}, { cleanup++ }) }
        onNodeWithText("Clean up").assertDoesNotExist()
        onNodeWithText("Start a Claude session here").assertDoesNotExist()
        assertEquals(0, cleanup)
    }

    @Test
    fun newSessionCanOpenPreselectedOnTheNewProject() = runComposeUiTest {
        var started: List<String>? = null
        val d = dispatch.copy(projects = dispatch.projects + ProjectChoice("personal/demo-3", listOf(
            MachineRank("~fus", "/f/demo-3", "master", false, 0, 0, emptyList()),
            MachineRank("~dux", "/d/demo-3", "master", false, 0, 0, emptyList()))))
        setContent {
            NewSessionScreen(d, {}, { h, a, c, _, _ -> started = listOf(h, a, c) }, {},
                preselectProject = "demo-3", preselectShip = "~dux")
        }
        waitForIdle()
        onNodeWithText("Start").performClick()
        assertEquals(listOf("~dux", "claude-code", "/d/demo-3"), started)
    }
}
