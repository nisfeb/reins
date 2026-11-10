package io.nisfeb.reins

import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.DRAIN_AGENT
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.DeviceInfo
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.DrainBranch
import io.nisfeb.reins.reins.DrainDirty
import io.nisfeb.reins.reins.DrainJob
import io.nisfeb.reins.reins.DrainScan
import io.nisfeb.reins.reins.DrainSession
import io.nisfeb.reins.reins.DrainView
import io.nisfeb.reins.reins.DrainWarning
import io.nisfeb.reins.reins.HeldMachine
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.MachineAction
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.MachineState
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.PSEUDO_AGENTS
import io.nisfeb.reins.reins.PokeRefused
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.reins.TaskDraft
import io.nisfeb.reins.reins.TaskUpdate
import io.nisfeb.reins.reins.WARN_CHECKPOINTS
import io.nisfeb.reins.reins.WARN_DIRTY
import io.nisfeb.reins.reins.WARN_JOBS
import io.nisfeb.reins.reins.WARN_OTHERS
import io.nisfeb.reins.reins.WARN_SKIPPED
import io.nisfeb.reins.reins.WARN_UNPUSHED
import io.nisfeb.reins.reins.WARN_UNSCANNED
import io.nisfeb.reins.reins.adminForgetDevice
import io.nisfeb.reins.reins.adminSetDeviceState
import io.nisfeb.reins.reins.canDrainScan
import io.nisfeb.reins.reins.canForceRetire
import io.nisfeb.reins.reins.canRetire
import io.nisfeb.reins.reins.drainLoading
import io.nisfeb.reins.reins.drainScanBlocker
import io.nisfeb.reins.reins.drainView
import io.nisfeb.reins.reins.drainWarnings
import io.nisfeb.reins.reins.heldMachineLine
import io.nisfeb.reins.reins.heldMachineNotes
import io.nisfeb.reins.reins.heldMachines
import io.nisfeb.reins.reins.heldText
import io.nisfeb.reins.reins.idempotentPoke
import io.nisfeb.reins.reins.liveSessionsOn
import io.nisfeb.reins.reins.machineActions
import io.nisfeb.reins.reins.machineState
import io.nisfeb.reins.reins.machineStateOf
import io.nisfeb.reins.reins.mayPlaceWork
import io.nisfeb.reins.reins.offeredMachines
import io.nisfeb.reins.reins.openTasksOn
import io.nisfeb.reins.reins.parseDeviceInfo
import io.nisfeb.reins.reins.parseDispatch
import io.nisfeb.reins.reins.parseDrainScan
import io.nisfeb.reins.reins.parseTasks
import io.nisfeb.reins.reins.placeableMachines
import io.nisfeb.reins.reins.reassignTargets
import io.nisfeb.reins.reins.reassignedTask
import io.nisfeb.reins.reins.retireRefusal
import io.nisfeb.reins.ui.preselect
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FleetTest {
    private fun json(s: String) = Json.parseToJsonElement(s)
    private fun raw(s: String) = SessionEvent.Output(OutputContent.Raw(s))
    private fun sum(key: String, host: String, status: String) = SessionSummary(Sid("~zod", key), host, "claude-code", "/p/$key", status, 0)
    private fun task(id: String, device: String, status: String = "open", project: String = "personal/reins", cwd: String = "/old/reins") =
        Task(id, project, "item $id", Assignee(device, "claude-code", "opus"), cwd, status, "~2026.1.1", "~zod", null, null)
    private fun rank(ship: String, path: String) = MachineRank(ship, path, "master", false, 0, 0, listOf("clean"))

    private val nec = Device("~nec", true, "up", state = MachineState.Paused)
    private val bus = Device("~bus", true, "up")
    private val wes = Device("~wes", false, "down", state = MachineState.Draining)
    private val devices = listOf(nec, bus, wes)

    private val scanJson = """{"drain":{"sessions":[{"key":"0v1.aaaaa.bbbbb","controller":"~zod","cwd":"/p/a","working":true},""" +
        """{"key":"0v2.ccccc.ddddd","controller":"~mar","cwd":"/p/b","working":false}],""" +
        """"unpushed":[{"repo":"/p/reins","branch":"fix","ahead":3},{"repo":"/p/hunt","branch":"wip","ahead":0}],"unpushedMore":2,""" +
        """"dirty":[{"path":"/p/reins-x","why":"1 uncommitted, 2 untracked"}],"dirtyMore":0,""" +
        """"jobs":[{"host":"gpu1","id":"job-7"}],"checkpoints":2,"skipped":1}}"""
    private val scan = DrainScan(
        sessions = listOf(DrainSession("0v1.aaaaa.bbbbb", "~zod", "/p/a", true), DrainSession("0v2.ccccc.ddddd", "~mar", "/p/b", false)),
        unpushed = listOf(DrainBranch("/p/reins", "fix", 3), DrainBranch("/p/hunt", "wip", 0)), unpushedMore = 2,
        dirty = listOf(DrainDirty("/p/reins-x", "1 uncommitted, 2 untracked")), dirtyMore = 0,
        jobs = listOf(DrainJob("gpu1", "job-7")), checkpoints = 2, skipped = 1,
    )

    @Test
    fun aStateParsesAndAnUnknownOneIsActive() {
        assertEquals(MachineState.Active, machineState("active"))
        assertEquals(MachineState.Paused, machineState("paused"))
        assertEquals(MachineState.Draining, machineState("draining"))
        // an older ship sends none
        assertEquals(MachineState.Active, machineState(null))
        assertEquals(MachineState.Active, machineState("retired"))
        assertEquals(listOf("active", "paused", "draining"), MachineState.entries.map { it.label })
    }

    @Test
    fun eachStateOffersItsActions() {
        assertEquals(listOf(MachineAction.Pause, MachineAction.Drain), machineActions(MachineState.Active))
        assertEquals(listOf(MachineAction.Resume, MachineAction.Drain), machineActions(MachineState.Paused))
        assertEquals(listOf(MachineAction.Resume, MachineAction.Checklist), machineActions(MachineState.Draining))
        // this machine is only ever paused and resumed
        assertEquals(listOf(MachineAction.Pause), machineActions(MachineState.Active, self = true))
        assertEquals(listOf(MachineAction.Resume), machineActions(MachineState.Paused, self = true))
        assertEquals(listOf(MachineAction.Resume), machineActions(MachineState.Draining, self = true))
        assertEquals(listOf("Pause", "Resume", "Start draining", "Drain checklist"), MachineAction.entries.map { it.label })
        assertEquals(listOf("pause", "resume", "drain", "checklist"), MachineAction.entries.map { it.tag })
    }

    @Test
    fun devicesParseWithTheirStates() {
        val info = parseDeviceInfo(json(
            """{"devices":[{"ship":"~nec","online":true,"harness":"up","state":"paused"},""" +
                """{"ship":"~bus","online":true,"harness":"up","state":"active"},""" +
                """{"ship":"~wes","online":false,"harness":"down","state":"draining"},""" +
                """{"ship":"~old","online":true,"harness":"up"},{"ship":"~odd","online":true,"harness":"up","state":"zzz"}],""" +
                """"self":{"state":"paused"}}""",
        ))
        assertEquals(
            listOf(MachineState.Paused, MachineState.Active, MachineState.Draining, MachineState.Active, MachineState.Active),
            info.devices.map { it.state },
        )
        assertEquals(MachineState.Paused, info.selfState)
        assertTrue(info.hasStates)
        // an older ship: no states at all
        val old = parseDeviceInfo(json("""{"devices":[{"ship":"~nec","online":true,"harness":"up"}],"self":{}}"""))
        assertEquals(MachineState.Active, old.devices.single().state)
        assertEquals(MachineState.Active, old.selfState)
        // so pause, drain and retire are not offered: its desk would refuse them
        assertFalse(old.hasStates)
        assertEquals(MachineState.Active, parseDeviceInfo(json("""{"devices":[]}""")).selfState)
        assertEquals(MachineState.Active, DeviceInfo(emptyList()).selfState)
    }

    @Test
    fun dispatchParsesItsHeldMachines() {
        val m = """"path":"/p/reins","branch":"master","dirty":false,"ahead":0,"behind":0,"reasons":["clean"]"""
        val d = parseDispatch(json(
            """{"projects":[{"name":"personal/reins","machines":[{"ship":"~bus",$m}],""" +
                """"held":[{"ship":"~nec",$m,"state":"paused"},{"ship":"~wes",$m,"state":"draining"},{"ship":"~odd",$m},{"path":"/x","state":"paused"}]},""" +
                """{"name":"old","machines":[{"ship":"~bus",$m}]}],"accounts":[],"hermes":[]}""",
        ))
        val p = d.projects[0]
        assertEquals(listOf("~bus"), p.machines.map { it.ship })
        // an entry with no state, or no ship, is not one
        assertEquals(listOf(HeldMachine(rank("~nec", "/p/reins"), MachineState.Paused), HeldMachine(rank("~wes", "/p/reins"), MachineState.Draining)), p.held)
        assertEquals(listOf("~nec: paused", "~wes: draining"), p.held.map { heldMachineLine(it) })
        // an older ship sends no held
        assertEquals(emptyList(), d.projects[1].held)
    }

    @Test
    fun tasksParseTheirHeldMark() {
        fun t(extra: String) = """{"id":"0v1","project":"p","item":"i","assignee":{"device":"~nec","agent":"claude-code","model":""},""" +
            """"cwd":"/p","status":"open","created":"~2026.1.1","creator":"~zod","lastPrompted":null,"session":null$extra}"""
        val ts = parseTasks(json("[${t(""","held":"paused"""")},${t(""","held":"draining"""")},${t(""","held":null""")},${t("")},${t(""","held":"active"""")}]"))
        assertEquals(listOf(MachineState.Paused, MachineState.Draining, null, null, null), ts.map { it.held })
        assertEquals("held: machine paused", heldText(MachineState.Paused))
        assertEquals("held: machine draining", heldText(MachineState.Draining))
        assertNull(heldText(null))
        assertNull(heldText(MachineState.Active))
    }

    @Test
    fun theTwoPokes() {
        assertEquals(json("""{"action":"set-device-state","ship":"~nec","state":"paused"}"""), adminSetDeviceState("~nec", MachineState.Paused))
        assertEquals(json("""{"action":"set-device-state","ship":"~nec","state":"draining"}"""), adminSetDeviceState("~nec", MachineState.Draining))
        assertEquals(json("""{"action":"set-device-state","ship":"~nec","state":"active"}"""), adminSetDeviceState("~nec", MachineState.Active))
        assertEquals(json("""{"action":"forget-device","ship":"~nec","force":false}"""), adminForgetDevice("~nec", false))
        assertEquals(json("""{"action":"forget-device","ship":"~nec","force":true}"""), adminForgetDevice("~nec", true))
        // a state set twice is set once; a retire is never resent
        assertTrue(idempotentPoke("reins", "reins-admin", adminSetDeviceState("~nec", MachineState.Paused)))
        assertFalse(idempotentPoke("reins", "reins-admin", adminForgetDevice("~nec", false)))
        assertFalse(idempotentPoke("reins", "reins-admin", adminForgetDevice("~nec", true)))
    }

    @Test
    fun newWorkGoesOnlyToActiveMachines() {
        assertEquals(MachineState.Paused, machineStateOf("~nec", "~zod", MachineState.Active, devices))
        assertEquals(MachineState.Draining, machineStateOf("~zod", "~zod", MachineState.Draining, devices))
        // a ship we do not list: the ship decides
        assertEquals(MachineState.Active, machineStateOf("~who", "~zod", MachineState.Active, devices))
        assertTrue(mayPlaceWork("~bus", "~zod", MachineState.Active, devices))
        assertFalse(mayPlaceWork("~nec", "~zod", MachineState.Active, devices))
        assertFalse(mayPlaceWork("~wes", "~zod", MachineState.Active, devices))
        assertTrue(mayPlaceWork("~zod", "~zod", MachineState.Active, devices))
        assertFalse(mayPlaceWork("~zod", "~zod", MachineState.Paused, devices))
        assertEquals(listOf("~zod", "~bus"), placeableMachines("~zod", MachineState.Active, devices))
        assertEquals(listOf("~bus"), placeableMachines("~zod", MachineState.Paused, devices))
        assertEquals(listOf("~nec: paused", "~wes: draining"), heldMachineNotes("~zod", MachineState.Active, devices))
        assertEquals(listOf("~zod: paused", "~nec: paused", "~wes: draining"), heldMachineNotes("~zod", MachineState.Paused, devices))
        assertEquals(emptyList(), heldMachineNotes("~zod", MachineState.Active, listOf(bus)))
    }

    @Test
    fun newSessionOffersOnlyWhatIsNotHeld() {
        val pc = ProjectChoice("personal/reins", listOf(rank("~nec", "/n/reins"), rank("~bus", "/b/reins")), 0,
            held = listOf(HeldMachine(rank("~wes", "/w/reins"), MachineState.Draining)))
        val stateOf = { ship: String -> machineStateOf(ship, "~zod", MachineState.Active, devices) }
        // dispatch read before ~nec was paused still ranks it: the devices' states rule it out
        assertEquals(listOf("~bus"), offeredMachines(pc, stateOf).map { it.ship })
        assertEquals(listOf("~wes: draining", "~nec: paused"), heldMachines(pc, stateOf).map { heldMachineLine(it) })
        assertEquals(listOf("~nec", "~bus"), offeredMachines(pc).map { it.ship })
        // a machine in both lists is held
        val both = pc.copy(held = listOf(HeldMachine(rank("~bus", "/b/reins"), MachineState.Paused)))
        assertEquals(listOf("~nec"), offeredMachines(both).map { it.ship })
        // the last start's machine is held: the first one offered instead
        val dispatch = Dispatch(listOf(pc), emptyList(), emptyList(),
            defaults = mapOf("personal/reins" to io.nisfeb.reins.reins.ProjectDefaults("~nec", "claude-code", "", "", "")))
        assertEquals("~nec", preselect(pc, dispatch, "default").machine?.ship)
        assertEquals("~bus", preselect(pc, dispatch, "default", stateOf).machine?.ship)
        assertNull(preselect(pc.copy(machines = listOf(rank("~nec", "/n/reins"))), dispatch, "default", stateOf).machine)
    }

    @Test
    fun aHarnessOffersTheScanOnlyWhenItListsTheAgent() {
        assertEquals("drain-scan", DRAIN_AGENT)
        assertFalse(canDrainScan(null))
        assertFalse(canDrainScan(listOf(AgentDesc("reclaim", "reclaim", "Free up space", "{}"))))
        val agents = listOf(AgentDesc("drain-scan", "drain-scan", "Drain check", "{}"))
        assertTrue(canDrainScan(agents))
        // no turns: never counted as a working session
        assertTrue("drain-scan" in PSEUDO_AGENTS)
        assertNull(drainScanBlocker(bus, agents))
        assertEquals("its harness is too old to check what is left (update it first)", drainScanBlocker(bus, emptyList()))
        // offline wins: a scan there would only sit unanswered
        assertEquals("it is offline", drainScanBlocker(wes, agents))
    }

    @Test
    fun aScanParses() {
        assertEquals(scan, parseDrainScan(scanJson))
        // nothing left, and fields an older harness leaves out
        assertEquals(DrainScan(), parseDrainScan("""{"drain":{}}"""))
        assertEquals(
            DrainScan(unpushed = listOf(DrainBranch("/p/a", "", 0)), jobs = listOf(DrainJob("", "j1"))),
            parseDrainScan("""{"drain":{"unpushed":[{"repo":"/p/a"},{"branch":"x"},7],"jobs":[{"id":"j1"},{"host":"h"}],"checkpoints":-3}}"""),
        )
        assertNull(parseDrainScan("""{"reclaim":{"items":[]}}"""))
        assertNull(parseDrainScan("""{"text":"hello"}"""))
        assertNull(parseDrainScan("not json"))
    }

    @Test
    fun aSessionBecomesAView() {
        assertTrue(drainView(null).loading)
        assertTrue(drainView(SessionUiState()).loading)
        val working = drainView(SessionUiState(status = "running", log = listOf(0L to SessionEvent.Status("running", "checking what is left"))))
        assertTrue(working.loading)
        assertEquals("checking what is left", working.progress)
        val done = drainView(SessionUiState(status = "done", log = listOf(0L to raw(scanJson), 1L to SessionEvent.Status("done", ""))))
        assertEquals(DrainView(false, scan = scan), done)
        val old = drainView(SessionUiState(status = "failed", error = "unknown agent drain-scan"))
        assertEquals("The harness there is too old to check what is left. Update it first.", old.error)
        val nacked = drainView(SessionUiState(status = "unreachable", log = listOf(0L to SessionEvent.Status("unreachable", "command rejected by host"))))
        assertEquals("That machine refused: this ship may not start sessions there.", nacked.error)
        val failed = drainView(SessionUiState(status = "failed", log = listOf(0L to SessionEvent.Status("failed", "drain check failed: git not found"))))
        assertEquals("drain check failed: git not found", failed.error)
        assertFalse(failed.loading)
        assertEquals("drain check failed", drainView(SessionUiState(status = "killed")).error)
        // done with nothing sent
        assertEquals("the machine sent nothing back", drainView(SessionUiState(status = "done")).error)
    }

    @Test
    fun liveSessionsAndOpenTasksAreTheShipsOwnRule() {
        val all = listOf(
            sum("0v1", "~nec", "running"), sum("0v2", "~nec", "starting"), sum("0v3", "~nec", "orphaned"),
            sum("0v4", "~nec", "unreachable"), sum("0v5", "~nec", "done"), sum("0v6", "~nec", "failed"),
            sum("0v7", "~nec", "killed"), sum("0v8", "~bus", "running"),
        )
        assertEquals(listOf("0v1", "0v2", "0v3", "0v4"), liveSessionsOn("~nec", all).map { it.sid.key })
        // what a live feed said since: one ended, one a finished row came back to life, "lost" is no status
        val live = mapOf(Sid("~zod", "0v1") to "done", Sid("~zod", "0v5") to "running", Sid("~zod", "0v2") to "lost", Sid("~zod", "0v3") to "")
        assertEquals(listOf("0v2", "0v3", "0v4", "0v5"), liveSessionsOn("~nec", all, live).map { it.sid.key })
        assertEquals(emptyList(), liveSessionsOn("~wes", all))

        val tasks = listOf(task("b", "~nec"), task("a", "~nec"), task("c", "~nec", "done"), task("d", "~nec", "cancelled"), task("e", "~bus"))
        assertEquals(listOf("a", "b"), openTasksOn("~nec", tasks).map { it.id })
        assertEquals(emptyList(), openTasksOn("~wes", tasks))
    }

    @Test
    fun whatIsLeftIsOneWarningPerKind() {
        val live = listOf(sum("0v1.aaaaa.bbbbb", "~nec", "running"))
        val ws = drainWarnings(DrainView(false, scan = scan), null, live)
        assertEquals(listOf(WARN_UNPUSHED, WARN_DIRTY, WARN_JOBS, WARN_CHECKPOINTS, WARN_SKIPPED, WARN_OTHERS), ws.map { it.id })
        assertEquals(
            DrainWarning(WARN_UNPUSHED, "4 branches have commits that are not pushed",
                listOf("/p/reins fix: 3 ahead", "/p/hunt wip: not pushed", "and 2 more")),
            ws[0],
        )
        assertEquals(DrainWarning(WARN_DIRTY, "1 checkout has uncommitted or unmerged work", listOf("/p/reins-x: 1 uncommitted, 2 untracked")), ws[1])
        assertEquals("1 remote job is still running", ws[2].title)
        assertEquals(listOf("job-7 on gpu1"), ws[2].details)
        assertEquals("2 sessions have file checkpoints", ws[3].title)
        assertEquals("1 place could not be checked", ws[4].title)
        // what the scan did not look at is listed with the unchecked, not as uncommitted work
        val unseen = scan.copy(skipped = 1, dirty = scan.dirty + DrainDirty("/p/big", "not scanned: it could not be read (EACCES)"))
        val us = drainWarnings(DrainView(false, scan = unseen), null, live)
        assertEquals(ws[1], us.first { it.id == WARN_DIRTY })
        assertEquals("/p/big: it could not be read (EACCES)", us.first { it.id == WARN_SKIPPED }.details.first())
        // the one we list is in the checklist's own section; another controller's is a warning
        assertEquals("1 session runs there that this ship does not list", ws[5].title)
        assertEquals(listOf("/p/b (~mar)"), ws[5].details)
        // with none of ours listed, both are
        assertEquals(listOf("/p/a (~zod)", "/p/b (~mar)"), drainWarnings(DrainView(false, scan = scan)).last().details)

        // a clean machine: nothing to tick
        assertEquals(emptyList(), drainWarnings(DrainView(false, scan = DrainScan())))
        // only what the cap left out still warns
        assertEquals(listOf("and 5 more"), drainWarnings(DrainView(false, scan = DrainScan(dirtyMore = 5))).single().details)
        // still loading: none yet
        assertEquals(emptyList(), drainWarnings(DrainView(true)))
        assertEquals(emptyList(), drainWarnings(null))
    }

    @Test
    fun aMachineThatCouldNotBeScannedIsOneWarning() {
        val failed = drainWarnings(DrainView(false, error = "drain check failed: boom"))
        assertEquals(listOf(WARN_UNSCANNED), failed.map { it.id })
        assertEquals("The machine could not be scanned: drain check failed: boom", failed.single().title)
        // no scan was started at all
        val old = drainWarnings(null, "its harness is too old to check what is left (update it first)")
        assertEquals("The machine could not be scanned: its harness is too old to check what is left (update it first)", old.single().title)
        assertEquals("The machine could not be scanned: it is offline", drainWarnings(null, "it is offline").single().title)
        // one asked for anyway (Scan again) speaks for itself
        assertEquals(listOf(WARN_UNPUSHED), drainWarnings(DrainView(false, scan = DrainScan(unpushedMore = 1)), "it is offline").map { it.id })
        assertEquals(emptyList(), drainWarnings(DrainView(true), "it is offline"))

        assertTrue(drainLoading(null))
        assertTrue(drainLoading(DrainView(true)))
        assertFalse(drainLoading(DrainView(false, scan = DrainScan())))
        assertFalse(drainLoading(null, "it is offline"))
        assertTrue(drainLoading(DrainView(true), "it is offline"))
    }

    @Test
    fun retireOpensOnlyWhenEverythingIsClearedOrAccepted() {
        val ws = drainWarnings(DrainView(false, scan = scan))
        val every = ws.map { it.id }.toSet()
        val s = listOf(sum("0v1", "~nec", "unreachable"))
        val t = listOf(task("a", "~nec"))
        assertTrue(canRetire(false, emptyList(), emptyList(), ws, every))
        assertTrue(canRetire(false, emptyList(), emptyList(), emptyList(), emptySet()))
        // the scan is still out
        assertFalse(canRetire(true, emptyList(), emptyList(), emptyList(), emptySet()))
        assertFalse(canRetire(false, s, emptyList(), ws, every))
        assertFalse(canRetire(false, emptyList(), t, ws, every))
        // one warning not ticked
        assertFalse(canRetire(false, emptyList(), emptyList(), ws, every - WARN_JOBS))
        assertFalse(canRetire(false, emptyList(), emptyList(), ws, emptySet()))
        // a tick for a warning no longer there counts for nothing
        assertTrue(canRetire(false, emptyList(), emptyList(), ws.take(1), setOf(WARN_UNPUSHED, "gone")))
        // unscanned: its one warning ticked
        val un = drainWarnings(null, "it is offline")
        assertFalse(canRetire(false, emptyList(), emptyList(), un, emptySet()))
        assertTrue(canRetire(false, emptyList(), emptyList(), un, setOf(WARN_UNSCANNED)))

        // force only for a machine that is offline
        assertTrue(canForceRetire(wes))
        assertFalse(canForceRetire(nec))
    }

    @Test
    fun aTaskIsReassignedToAnActiveMachineOtherThanItsOwn() {
        assertEquals(listOf("~zod", "~bus"), reassignTargets(task("a", "~nec"), "~zod", MachineState.Active, devices))
        assertEquals(listOf("~zod"), reassignTargets(task("a", "~bus"), "~zod", MachineState.Active, devices))
        assertEquals(listOf("~bus"), reassignTargets(task("a", "~zod"), "~zod", MachineState.Active, devices))
        // our own machine paused: not a target
        assertEquals(listOf("~bus"), reassignTargets(task("a", "~nec"), "~zod", MachineState.Paused, devices))
        assertEquals(emptyList(), reassignTargets(task("a", "~bus"), "~zod", MachineState.Paused, devices))

        val dispatch = Dispatch(listOf(ProjectChoice("personal/reins", listOf(rank("~bus", "/b/reins")))), emptyList(), emptyList())
        val t = task("a", "~nec")
        // its checkout on the new machine; the same project, item, agent and model
        assertEquals(TaskDraft("personal/reins", "item a", Assignee("~bus", "claude-code", "opus"), "/b/reins"), reassignedTask(t, "~bus", dispatch))
        // dispatch does not know it there: the directory it had
        assertEquals("/old/reins", reassignedTask(t, "~zod", dispatch).cwd)
        assertEquals("/old/reins", reassignedTask(t, "~bus", null).cwd)
    }

    @Test
    fun aRefusedRetireSaysWhy() {
        assertEquals("Retire ~nec refused: it still has live sessions. End or move them first.",
            retireRefusal("~nec", "reins: the machine still has live sessions\n/app/reins/hoon:<[2.140 5].[2.140 60]>"))
        assertEquals("Retire ~nec refused: it still has open tasks. Reassign or finish them first.",
            retireRefusal("~nec", "reins: the machine still has open tasks"))
        assertEquals("Retire ~nec refused: not a device", retireRefusal("~nec", "reins: not a device"))
        assertNull(retireRefusal("~nec", null))
    }

    // -- the store ----------------------------------------------------------

    private class Fleet : SessionFeed {
        val calls = mutableListOf<String>()
        var refuse: Exception? = null
        var refuseAdd: Exception? = null
        var state = MachineState.Active
        var gone = false
        var taskList = listOf<Task>()
        override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = kotlinx.coroutines.flow.flow { kotlinx.coroutines.awaitCancellation() }
        override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> = emptyList()
        override suspend fun do_(host: String, command: JsonObject) {}
        override suspend fun admin(action: String, ship: String) {}
        override suspend fun devices(): List<Device> = if (gone) emptyList() else listOf(Device("~nec", true, "up", state = state))
        override suspend fun deviceInfo(): DeviceInfo { calls += "devices"; return DeviceInfo(devices()) }
        override suspend fun dispatch(): Dispatch {
            calls += "dispatch"
            return Dispatch(listOf(ProjectChoice("personal/reins", listOf(MachineRank("~bus", "/b/reins", "master", false, 0, 0, emptyList())))), emptyList(), emptyList())
        }
        override suspend fun tasks(): List<Task> { calls += "tasks"; return taskList }
        override suspend fun sessions(): List<SessionSummary> { calls += "sessions"; return emptyList() }
        override suspend fun setDeviceState(ship: String, state: MachineState) {
            refuse?.let { throw it }
            calls += "state $ship ${state.wire}"; this.state = state
        }
        override suspend fun forgetDevice(ship: String, force: Boolean) {
            calls += "forget $ship $force"
            refuse?.let { throw it }
            gone = true
        }
        override suspend fun addTask(project: String, item: String, assignee: Assignee, cwd: String) {
            refuseAdd?.let { throw it }
            calls += "add $project|$item|${assignee.device}|${assignee.agent}|${assignee.model}|$cwd"
        }
        override suspend fun deleteTask(id: String) { calls += "delete $id" }
    }

    @Test
    fun settingAStateReadsTheFleetAgain() = runTest {
        val feed = Fleet()
        val store = ReinsStore(feed, StandardTestDispatcher(testScheduler), "~zod")
        feed.taskList = listOf(task("a", "~nec").copy(held = MachineState.Paused))
        store.setDeviceState("~nec", MachineState.Paused)
        advanceUntilIdle()
        assertEquals(listOf("state ~nec paused", "devices", "dispatch", "tasks"), feed.calls)
        assertEquals(MachineState.Paused, store.devices.value.single().state)
        assertEquals(MachineState.Paused, store.tasks.value["a"]?.held)
        assertEquals(listOf("~bus"), store.dispatch.value?.projects?.single()?.machines?.map { it.ship })
        assertNull(store.problem.value)

        // a refusal is shown, as any refused poke
        feed.calls.clear()
        feed.refuse = PokeRefused("reins: not a device")
        store.setDeviceState("~who", MachineState.Draining)
        advanceUntilIdle()
        assertEquals("drain ~who rejected by the host", store.problem.value)
        assertEquals(emptyList(), feed.calls)
        store.dispose()
    }

    @Test
    fun retiringForgetsTheDeviceAndARefusalSaysWhy() = runTest {
        val feed = Fleet()
        val store = ReinsStore(feed, StandardTestDispatcher(testScheduler), "~zod")
        store.refreshDevices()
        advanceUntilIdle()
        assertEquals(listOf("~nec"), store.devices.value.map { it.ship })

        feed.calls.clear()
        feed.refuse = PokeRefused("reins: the machine still has live sessions")
        store.forgetDevice("~nec", force = false)
        advanceUntilIdle()
        assertEquals("Retire ~nec refused: it still has live sessions. End or move them first.", store.problem.value)
        assertEquals("forget ~nec false", feed.calls.first())
        assertEquals(listOf("~nec"), store.devices.value.map { it.ship })

        feed.calls.clear()
        feed.refuse = null
        store.clearProblem()
        store.forgetDevice("~nec", force = true)
        advanceUntilIdle()
        assertEquals("forget ~nec true", feed.calls.first())
        assertTrue(feed.calls.containsAll(listOf("devices", "dispatch", "tasks", "sessions")), feed.calls.toString())
        assertEquals(emptyList(), store.devices.value)
        assertNull(store.problem.value)
        store.dispose()
    }

    @Test
    fun reassignAddsTheTaskAgainThenDeletesTheOld() = runTest {
        val feed = Fleet()
        val store = ReinsStore(feed, StandardTestDispatcher(testScheduler), "~zod")
        store.refreshDispatch()
        advanceUntilIdle()
        feed.calls.clear()
        val t = task("a", "~nec")
        store.reassignTask(t, "~bus")
        advanceUntilIdle()
        assertEquals(listOf("add personal/reins|item a|~bus|claude-code|opus|/b/reins", "delete a"), feed.calls)

        // the add refused: the old task is never deleted
        feed.calls.clear()
        feed.refuseAdd = PokeRefused("crash")
        store.reassignTask(t, "~bus")
        advanceUntilIdle()
        assertEquals(emptyList(), feed.calls)
        assertEquals("task reassign rejected by the host", store.problem.value)
        store.dispose()
    }

    @Test
    fun aSnapshotKeepsTheHeldMarkWhileTheTaskStillWaits() = runTest {
        val updates = MutableSharedFlow<TaskUpdate>(extraBufferCapacity = 8)
        val feed = object : SessionFeed {
            override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = kotlinx.coroutines.flow.flow { kotlinx.coroutines.awaitCancellation() }
            override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> = emptyList()
            override suspend fun do_(host: String, command: JsonObject) {}
            override suspend fun admin(action: String, ship: String) {}
            override suspend fun devices(): List<Device> = emptyList()
            override suspend fun openTasks(): Flow<TaskUpdate> = updates
            override suspend fun tasks(): List<Task> = listOf(task("a", "~nec").copy(held = MachineState.Paused))
        }
        val store = ReinsStore(feed, StandardTestDispatcher(testScheduler), "~zod")
        store.connectTasks()
        testScheduler.runCurrent()
        assertEquals(MachineState.Paused, store.tasks.value["a"]?.held)
        // a snapshot carries no held mark: still open with no session, it stands
        updates.emit(TaskUpdate.Snapshot(task("a", "~nec").copy(item = "renamed")))
        testScheduler.runCurrent()
        assertEquals("renamed", store.tasks.value["a"]?.item)
        assertEquals(MachineState.Paused, store.tasks.value["a"]?.held)
        // it got a session: no longer held
        updates.emit(TaskUpdate.Snapshot(task("a", "~nec").copy(session = Sid("~zod", "0v9"))))
        testScheduler.runCurrent()
        assertNull(store.tasks.value["a"]?.held)
        store.dispose()
    }
}
