package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.AccountRank
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.HermesSpend
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.MachineState
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.ProjectDefaults
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.StartInfo
import io.nisfeb.reins.reins.displayTitle
import io.nisfeb.reins.reins.fleetRows
import io.nisfeb.reins.reins.generalMachines
import io.nisfeb.reins.reins.groupSessions
import io.nisfeb.reins.reins.handoffRefusal
import io.nisfeb.reins.reins.handoffTargets
import io.nisfeb.reins.reins.isGeneral
import io.nisfeb.reins.reins.isGeneralOpts
import io.nisfeb.reins.reins.parseDispatch
import io.nisfeb.reins.reins.sessionGroup
import io.nisfeb.reins.reins.sessionProject
import io.nisfeb.reins.reins.startOpts
import io.nisfeb.reins.reins.toStartInfo
import io.nisfeb.reins.ui.ANTIGRAVITY
import io.nisfeb.reins.ui.NewSessionScreen
import io.nisfeb.reins.ui.preselectGeneral
import io.nisfeb.reins.ui.sessionDetails
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class GeneralSessionTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val fus = MachineRank("~fus", "/tmp", "", false, 0, 0, listOf("mem 80% free", "load 10% per core"))
    private val dux = MachineRank("~dux", "/tmp", "", false, 0, 0, listOf("mem 50% free", "load 20% per core"))

    private val dispatch = Dispatch(
        projects = listOf(
            ProjectChoice("personal/reins", listOf(
                MachineRank("~fus", "/a/reins", "master", true, 1, 0, listOf("dirty", "1 unpushed", "mem 80% free")),
            )),
        ),
        accounts = listOf(
            AccountRank("work", 10, false, listOf("10% used")),
            AccountRank("personal", 40, false, listOf("40% used")),
        ),
        hermes = listOf(HermesSpend("~fus", 50, 500, 450)),
        machines = listOf(fus, dux),
    )

    @Test
    fun parseDispatchReadsTopLevelMachinesAndGeneralDefaults() {
        val raw = """{
            "projects": [],
            "accounts": [],
            "hermes": [],
            "machines": [
                {"ship":"~fus","path":"/tmp","branch":"","dirty":false,"ahead":0,"behind":0,"reasons":["mem 80% free"]}
            ],
            "defaults": {
                "":{"host":"~fus","agent":"claude-code","account":"work","model":"claude-opus-5","mode":"auto","at":5}
            }
        }"""
        val d = parseDispatch(Json.parseToJsonElement(raw))
        assertEquals(1, d.machines.size)
        assertEquals("~fus", d.machines[0].ship)
        assertEquals("/tmp", d.machines[0].path)
        assertEquals(ProjectDefaults("~fus", "claude-code", "work", "claude-opus-5", "auto"), d.defaults[""])
    }

    @Test
    fun generalMachinesFallsBackToProjectAndHermesHostsForOlderDesks() {
        val oldDesk = Dispatch(
            projects = listOf(
                ProjectChoice("personal/reins", listOf(
                    MachineRank("~fus", "/a/reins", "master", true, 2, 1, listOf("dirty", "2 unpushed", "1 behind", "mem 70% free")),
                )),
            ),
            accounts = emptyList(),
            hermes = listOf(HermesSpend("~dux", 0, 500, 500)),
        )
        val ms = generalMachines(oldDesk)
        assertEquals(listOf("~fus", "~dux"), ms.map { it.ship })
        assertEquals("/tmp", ms[0].path)
        assertEquals(listOf("mem 70% free"), ms[0].reasons)
        assertFalse(ms[0].dirty)
    }

    @Test
    fun startOptsEncodesGeneralWithoutProject() {
        val opts = startOpts("work", null, "claude-sonnet-5", null, "auto", general = true)
        val o = Json.parseToJsonElement(opts) as JsonObject
        assertEquals("true", o["general"].toString())
        assertFalse("project" in o)
        assertTrue(isGeneralOpts(opts))
        assertFalse(isGeneralOpts(startOpts("work", "personal/reins", null, null)))
        assertFalse(isGeneralOpts(""))
    }

    @Test
    fun startGeneralSessionFromNewSessionScreenWithoutProjects() = runComposeUiTest {
        var started: List<String>? = null
        var projectUsed = false
        val emptyProjects = dispatch.copy(projects = emptyList())
        setContent {
            NewSessionScreen(
                dispatch = emptyProjects,
                onRefresh = {},
                onStart = { host, agent, cwd, opts -> started = listOf(host, agent, cwd, opts) },
                onBack = {},
                onProjectUsed = { projectUsed = true },
            )
        }
        onNodeWithText("General (no project)").assertIsDisplayed().performClick()
        onNodeWithText("Start").performClick()
        val (host, agent, cwd, opts) = started!!
        assertEquals("~fus", host)
        assertEquals("claude-code", agent)
        assertEquals("/tmp", cwd)
        assertTrue(isGeneralOpts(opts))
        assertFalse("project" in (Json.parseToJsonElement(opts) as JsonObject))
        assertFalse(projectUsed)
    }

    @Test
    fun generalOptionFiltersWithSearchAndRespectsDefaults() = runComposeUiTest {
        var started: List<String>? = null
        val withDefaults = dispatch.copy(
            defaults = mapOf("" to ProjectDefaults("~dux", "claude-code", "personal", "claude-opus-5", "plan")),
        )
        val pre = preselectGeneral(withDefaults.machines, withDefaults, "auto")
        assertEquals("~dux", pre.machine?.ship)
        assertEquals("personal", pre.account)
        assertEquals("claude-opus-5", pre.model)
        assertEquals("plan", pre.mode)

        setContent {
            NewSessionScreen(
                dispatch = withDefaults,
                onRefresh = {},
                onStart = { host, agent, cwd, opts -> started = listOf(host, agent, cwd, opts) },
                onBack = {},
                antigravityMachines = setOf("~dux"),
            )
        }
        // typing a project name hides the general option
        onNodeWithText("Search projects").performTextInput("reins")
        onNodeWithText("General (no project)").assertDoesNotExist()
        onNodeWithText("personal/reins").assertIsDisplayed()
    }

    @Test
    fun generalSessionSupportsAntigravityAgent() = runComposeUiTest {
        var started: List<String>? = null
        setContent {
            NewSessionScreen(
                dispatch = dispatch,
                onRefresh = {},
                onStart = { host, agent, cwd, opts -> started = listOf(host, agent, cwd, opts) },
                onBack = {},
                antigravityMachines = setOf("~fus"),
            )
        }
        onNodeWithText("General (no project)").performClick()
        onNodeWithText("Antigravity (Gemini)").performClick()
        onNodeWithText("Start").performClick()
        val (host, agent, cwd, opts) = started!!
        assertEquals("~fus", host)
        assertEquals(ANTIGRAVITY, agent)
        assertEquals("/tmp", cwd)
        assertTrue(isGeneralOpts(opts))
    }

    @Test
    fun generalSessionDisplayGroupingDetailsAndHandoff() {
        val genOpts = startOpts("work", null, "claude-sonnet-5", null, "auto", general = true)
        val untitled = SessionSummary(
            sid = Sid("~zod", "0vg1"), host = "~fus", agentId = "claude-code", cwd = "/tmp",
            status = "running", events = 2, title = "", project = "", account = "work",
            mode = "auto", opts = genOpts, active = 100,
        )
        val titled = untitled.copy(title = "quantum computing")
        assertTrue(untitled.isGeneral())
        assertTrue(untitled.toStartInfo().general)
        assertEquals("General · claude-code @ ~fus", untitled.displayTitle())
        assertEquals("quantum computing", titled.displayTitle())
        assertEquals("general", sessionGroup(untitled))
        assertEquals("General", sessionProject("", null, "/tmp", "fallback", general = true))
        assertEquals("General · ~fus · work · Auto", sessionDetails(untitled))
        // search by "general" finds it
        assertEquals(listOf("0vg1"), groupSessions(listOf(untitled), "general").first.map { it.sid.key })
        // fleet grid labels it as general
        assertEquals("general", fleetRows(listOf(untitled)).single().rows.single().project)
        // details sheet shows Project: None (general)
        val rows = sessionDetails(untitled.sid, untitled, StartInfo("~fus", "/tmp", "work", null, general = true), null, emptyList(), "~zod", 200)
        assertEquals("None (general)", rows.firstOrNull { it.label == "Project" }?.value)
        // handoff targets any online machine for a general session
        assertEquals(listOf("~fus" to "/tmp", "~dux" to "/tmp"), handoffTargets(null, dispatch, general = true))
        assertNull(handoffRefusal(null, dispatch, "~fus", "work", "~dux", "work", general = true))
        // but not a machine that is paused or draining
        val held: (String) -> MachineState = { if (it == "~dux") MachineState.Draining else MachineState.Active }
        assertEquals(listOf("~fus" to "/tmp"), handoffTargets(null, dispatch, general = true, stateOf = held))
        assertEquals("~dux is not available", handoffRefusal(null, dispatch, "~fus", "work", "~dux", "work", general = true, stateOf = held))
    }
}
