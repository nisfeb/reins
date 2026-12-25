package io.nisfeb.reins

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.AccountEntry
import io.nisfeb.reins.reins.AccountRank
import io.nisfeb.reins.reins.AccountState
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.Cadence
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.QueuedMsg
import io.nisfeb.reins.reins.RunOutcome
import io.nisfeb.reins.reins.ScaffoldHost
import io.nisfeb.reins.reins.Schedule
import io.nisfeb.reins.reins.ScheduleRun
import io.nisfeb.reins.reins.ScheduleTarget
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.StatusTone
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.reins.TaskHost
import io.nisfeb.reins.reins.TaskMeta
import io.nisfeb.reins.reins.TaskResult
import io.nisfeb.reins.reins.TurnState
import io.nisfeb.reins.reins.UsageWindow
import io.nisfeb.reins.reins.localOffsetMinutes
import io.nisfeb.reins.reins.rowStatus
import io.nisfeb.reins.ui.AskActions
import io.nisfeb.reins.ui.AskReply
import io.nisfeb.reins.ui.BottomBar
import io.nisfeb.reins.ui.DesktopShell
import io.nisfeb.reins.ui.DetailRow
import io.nisfeb.reins.ui.Keymap
import io.nisfeb.reins.ui.LocalRootPage
import io.nisfeb.reins.ui.NavBadges
import io.nisfeb.reins.ui.NavDest
import io.nisfeb.reins.ui.NewProjectScreen
import io.nisfeb.reins.ui.NewSessionScreen
import io.nisfeb.reins.ui.Pip
import io.nisfeb.reins.ui.PipLevel
import io.nisfeb.reins.ui.QuickPicker
import io.nisfeb.reins.ui.RowAsk
import io.nisfeb.reins.ui.SIDE_PANE_WIDTH_DEFAULT
import io.nisfeb.reins.ui.SchedulesScreen
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.SessionsList
import io.nisfeb.reins.ui.SessionsOverview
import io.nisfeb.reins.ui.SessionsPage
import io.nisfeb.reins.ui.SplitDir
import io.nisfeb.reins.ui.TasksScreen
import io.nisfeb.reins.ui.Toast
import io.nisfeb.reins.ui.ToastHost
import io.nisfeb.reins.ui.WorkspaceState
import io.nisfeb.reins.ui.commandPicks
import io.nisfeb.reins.ui.sessionPicks
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Headless screenshots of the shell for design work, not assertions. Runs only
 * when REINS_SHOTS names an output directory:
 *
 *   REINS_SHOTS=/tmp/shots ./gradlew :composeApp:desktopTest --tests '*DesignShots*'
 *
 * Each shot is drawn in light and dark from the fixture sessions below.
 */
@OptIn(ExperimentalTestApi::class)
class DesignShots {
    private val out: File? = System.getenv("REINS_SHOTS")?.takeIf { it.isNotBlank() }?.let(::File)

    private fun sid(k: String) = Sid("~zod", k)

    private val sessions = listOf(
        SessionSummary(sid("a1"), "~fus", "claude-code", "/w/reins", "running", 120, title = "Pause media while reins listens",
            project = "personal/reins", account = "work", turn = TurnState.Idle, needsAttention = "permission: Bash git push origin master"),
        SessionSummary(sid("a2"), "~dux", "claude-code", "/w/lattice", "running", 340, title = "Cross-ship comments land faster",
            project = "personal/lattice", account = "work", turn = TurnState.Working),
        SessionSummary(sid("a3"), "~fus", "hermes", "/w/orrery", "running", 80, title = "Weekly orrery digest",
            project = "personal/orrery", account = "", turn = TurnState.Working),
        SessionSummary(sid("a4"), "~zod", "claude-code", "/tmp", "running", 12, title = "quantum computing",
            project = "", account = "personal", turn = TurnState.Idle, active = System.currentTimeMillis() / 1000 - 400),
        SessionSummary(sid("a5"), "~dux", "claude-code", "/w/grubbery", "running", 610, title = "Split grub files",
            project = "gwbtc/grubbery", account = "work", turn = TurnState.Idle, needsAttention = "asked a question"),
        SessionSummary(sid("a6"), "~fus", "shell", "/w/reins", "running", 4, title = "shell",
            project = "personal/reins", account = "", turn = TurnState.Unknown),
        SessionSummary(sid("a7"), "~zod", "claude-code", "/w/talon", "done", 900, title = "Talon login screen polish",
            project = "personal/talon", account = "work", turn = TurnState.Idle),
        SessionSummary(sid("a8"), "~dux", "claude-code", "/w/calendar", "failed", 45, title = "Calendar v21 tests",
            project = "personal/calendar", account = "work"),
    )
    private val byKey = sessions.associateBy { it.sid }

    private val workspace = WorkspaceState()
        .open(sid("a1"))
        .open(sid("a2"), SplitDir.Vertical)

    private fun shot(name: String, w: Int = 1440, h: Int = 900, content: @Composable () -> Unit) = takeShots(name, w, h, content)

    @Composable
    private fun fakePane(s: Sid) {
        val ss = byKey[s]
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
            Text(ss?.title ?: s.key, style = MaterialTheme.typography.titleMedium)
            Text("transcript of ${ss?.project}", style = MaterialTheme.typography.bodyMedium)
        }
    }

    @Composable
    private fun shellContent(dest: NavDest = NavDest.Sessions, asks: (SessionSummary) -> RowAsk? = { null }, main: (@Composable () -> Unit)? = null) {
        DesktopShell(
            workspace = workspace, onWorkspace = {},
            paneOpen = true, onTogglePane = {},
            sidePaneWidth = SIDE_PANE_WIDTH_DEFAULT, onSidePaneWidth = {},
            listSessions = sessions,
            onOpenSession = {}, onClearSession = {}, onClearFinished = {}, onRestartSession = {},
            titleOf = { byKey[it]?.title ?: it.key },
            waiting = waiting,
            working = { byKey[it]?.turn == TurnState.Working },
            preview = { "Reading harness/src/move-work.ts" },
            activity = activity,
            problem = null, onClearProblem = {},
            search = { emptyList() }, onOpenResult = {},
            onOpenOverlay = {}, onLogout = {},
            badges = NavBadges(needsYou = 2, review = 1, update = true), ship = "~zod",
            connection = { Pip(PipLevel.Green, "connected to ~zod") },
            ask = asks, dest = dest, main = main,
            pane = { fakePane(it) },
        )
    }

    private val waiting = { s: Sid -> s == sid("a1") }
    private val activity = { s: Sid -> if (byKey[s]?.turn == TurnState.Working) "Running tests" else null }

    @Test
    fun shell() {
        assumeTrue(out != null)
        shot("shell") { shellContent() }
    }

    @Test
    fun picker() {
        assumeTrue(out != null)
        shot("picker") {
            Box(Modifier.fillMaxSize()) {
                shellContent()
                QuickPicker("Go to anything",
                    sessionPicks(sessions, waiting, activity, { null }, workspace.openSids()) { _, _ -> } +
                        commandPicks(Keymap.defaults(), {}, {}), onDismiss = {})
            }
        }
    }

    private val asks = { s: SessionSummary -> when (s.sid) {
        sid("a1") -> RowAsk("Run a command", code = "git push origin feat/transient-focus", reqId = "r1", allow = true)
        sid("a5") -> RowAsk("Asks you", "The digest can go out at 7 or at 9. Which one?", replies = listOf(AskReply("At 7"), AskReply("At 9")), canReply = true)
        sid("a4") -> RowAsk("", canShip = true)
        else -> null
    } }
    private val accounts = listOf(
        AccountEntry("main", listOf(UsageWindow("five-hour", 82, 0, "allowed"), UsageWindow("seven-day", 41, 0, "allowed")), AccountState.OK, emptyList()),
        AccountEntry("work", listOf(UsageWindow("five-hour", 12, 0, "allowed"), UsageWindow("seven-day", 93, 0, "allowed")), AccountState.OK, emptyList()),
    )

    @Test
    fun sessionsPage() {
        assumeTrue(out != null)
        shot("sessions-page") {
            shellContent(asks = asks) {
                SessionsOverview(sessions, { rowStatus(it, waiting(it.sid), activity(it.sid), unread = it.sid == sid("a4")) }, asks, AskActions(),
                    {}, accounts, {}, {})
            }
        }
    }

    @Test
    fun toasts() {
        assumeTrue(out != null)
        shot("toasts") {
            Box(Modifier.fillMaxSize()) {
                shellContent()
                ToastHost(listOf(
                    Toast("p", StatusTone.Error, "send refused: the ship did not answer"),
                    Toast("a", StatusTone.Attention, "orrery · Weekly orrery digest", "permission: Bash rm -rf build", "Open" to {}),
                ), onDismiss = {}, modifier = Modifier.align(Alignment.BottomEnd))
            }
        }
    }

    private val log = listOf(
        0L to SessionEvent.Output(OutputContent.User("Pause other audio while reins listens. Keep the volume as it was.")),
        1L to SessionEvent.Output(OutputContent.Text("I will read the audio code and its tests first.")),
        2L to SessionEvent.Output(OutputContent.Tool("t1", "Read", """{"file_path":"client/composeApp/src/androidMain/kotlin/io/nisfeb/reins/Audio.kt"}""")),
        2L to SessionEvent.Output(OutputContent.Tool("t0", "Grep", """{"pattern":"AudioFocus"}""")),
        3L to SessionEvent.Output(OutputContent.Text("It asks for the focus for good. A **transient** request gives it back.")),
        3L to SessionEvent.Output(OutputContent.Tool("t2", "Edit", """{"file_path":"Audio.kt"}""",
            diff = "@@ -10,3 +10,5 @@\n-val focus = AudioFocusRequest.Builder(GAIN)\n+val focus = AudioFocusRequest.Builder(GAIN_TRANSIENT)\n+    .setWillPauseWhenDucked(false)\n")),
        4L to SessionEvent.Output(OutputContent.Text("The focus request now asks for a transient gain, so music pauses and comes back. Tests pass. Ready to push?")),
    )

    @Test
    fun session() {
        assumeTrue(out != null)
        shot("session") {
            DesktopShell(
                workspace = workspace, onWorkspace = {},
                paneOpen = true, onTogglePane = {},
                sidePaneWidth = SIDE_PANE_WIDTH_DEFAULT, onSidePaneWidth = {},
                listSessions = sessions,
                onOpenSession = {}, onClearSession = {}, onClearFinished = {}, onRestartSession = {},
                titleOf = { byKey[it]?.title ?: it.key },
                waiting = waiting,
                working = { byKey[it]?.turn == TurnState.Working },
                preview = { "Reading harness/src/move-work.ts" },
                activity = activity,
                problem = null, onClearProblem = {},
                search = { emptyList() }, onOpenResult = {},
                onOpenOverlay = {}, onLogout = {},
                pane = { s ->
                    SessionScreen(byKey[s]?.project ?: "", SessionUiState(log = log, status = "running",
                        pendingPermission = if (s == sid("a1")) SessionEvent.PermissionRequest("r1", "Bash", """{"command":"git push origin master"}""") else null),
                        {}, { _, _ -> }, {}, {}, showBack = false)
                },
            )
        }
    }

    /** One session working away: the header, a notice, the status line open, and the details beside it. */
    @Composable
    private fun busy(back: Boolean) {
        val busyLog = log + listOf(
            5L to SessionEvent.Output(OutputContent.User("Yes, and look for other places like it.")),
            6L to SessionEvent.Output(OutputContent.Subagent("s1", "Explore", "look for other focus requests", "running", "", durationMs = 62_000)),
            7L to SessionEvent.Output(OutputContent.Tool("t9", "Bash", """{"command":"./gradlew test"}""")),
        )
        SessionScreen("Pause media while reins listens", SessionUiState(log = busyLog, status = "running", mode = "default", model = "claude-opus-5-5"),
            {}, { _, _ -> }, {}, {}, showBack = back, subtitle = if (back) "reins on ~fus" else "reins on ~fus, main account", onSetMode = {}, onOpenChanges = {},
            queued = listOf(QueuedMsg("q1", "Then update the changelog", 0, 1)), onStop = {}, onStopTask = {}, longSession = true, onRollover = {},
            onRename = {}, onHandoff = {}, onToggleStar = {}, summary = byKey[sid("a2")], onRewind = {},
            details = listOf(DetailRow("Project", "reins"), DetailRow("Machine", "~fus"), DetailRow("Working directory", "/home/user/reins"), DetailRow("Account", "main"),
                DetailRow("Git branch", "feat/transient-focus"), DetailRow("Usage", "12.4k tok · $0.31")))
    }

    @Test
    fun busySession() {
        assumeTrue(out != null)
        takeShots("session-busy", 1100, 800, { onNodeWithText("1 agent, 1 queued", substring = true).performClick(); onNodeWithContentDescription("Session details").performClick() }) { busy(false) }
        takeShots("phone-session-busy", 412, 880, { onNodeWithText("1 agent, 1 queued", substring = true).performClick() }) { busy(true) }
        takeShots("phone-session-details", 412, 880, { onNodeWithContentDescription("Session details").performClick() }) { busy(true) }
    }

    /** The phone list, answering from its rows. */
    @Test
    fun phoneList() {
        assumeTrue(out != null)
        shot("phone-list", 412, 880) {
            Column {
                Box(Modifier.weight(1f)) { SessionsPage({}) { header -> SessionsList(sessions, {}, header = header, ask = asks, waiting = waiting, unread = { it.sid == sid("a4") }) } }
                BottomBar(NavDest.Sessions, {}, NavBadges(needsYou = 2, update = true))
            }
        }
    }

    @Test
    fun phoneSession() {
        assumeTrue(out != null)
        shot("phone-session", 412, 880) {
            SessionScreen("personal/reins", SessionUiState(log = log, status = "running",
                pendingPermission = SessionEvent.PermissionRequest("r1", "Bash", """{"command":"git push origin master"}""")),
                {}, { _, _ -> }, {}, {}, showBack = true)
        }
    }

    private fun task(n: Int, title: String, place: String, status: String = "open", bound: Boolean = false, ran: Long? = null, result: TaskResult? = null, meta: TaskMeta? = null) =
        Task("0v$n", place.substringBefore(" on "), title, Assignee("~" + place.substringAfter(" on "), "claude-code", "opus"), "/home/user/x", status,
            "~2026.12.24", "~zod", null, sid("t$n").takeIf { bound }, result = result, lastRun = ran, meta = meta)

    @Composable
    private fun Board() = androidx.compose.runtime.CompositionLocalProvider(io.nisfeb.reins.ui.LocalRootPage provides true) {
        val now = 1_790_000_000L
        fun run(n: Int, cwd: String, turn: TurnState, ago: Long, asks: String? = null) = SessionSummary(sid("t$n"), "~nec", "claude-code", "/home/user/$cwd", "running", 10,
            turn = turn, active = now - ago, needsAttention = asks)
        TasksScreen(
            tasks = listOf(
                task(1, "Fix the push that lost the token", "personal/reins on nec", bound = true, ran = now - 900),
                task(2, "Try the new relay with two ships", "personal/trunk on bus", ran = now - 7_300, result = TaskResult("failed", "no such file: relay.toml", now - 7_200, null)),
                task(3, "Write the release notes", "personal/reins on nec"),
                task(4, "Tidy the calendar tests", "personal/calendar on bus"),
                task(5, "Show the reminder in the owner's own time zone", "personal/calendar on nec", bound = true, ran = now - 540),
                task(6, "Check links on the site", "nisfeb/site on bus", bound = true, ran = now - 30),
                task(7, "Make the search ignore accents", "personal/lattice on nec", bound = true, ran = now - 3_600),
                task(8, "Weekly digest page", "personal/orrery on bus", bound = true, ran = now - 9_000,
                    meta = TaskMeta(started = true, specEdited = true, frozenSpec = "a", sheetSpec = "b")),
                task(9, "Try the other font", "personal/reins on nec", "parked"),
                task(10, "Old chore", "personal/reins on nec", "done"), task(11, "Dropped", "personal/reins on nec", "cancelled"),
            ).associateBy { it.id },
            devices = emptyList(), inventoryByShip = mapOf("~nec" to listOf(AgentDesc("changes", "changes", "Changes", "{}"))),
            taskHost = TaskHost("~zod", "~m30"), tasksError = null, ourPatp = "~zod",
            onAdd = { _, _, _, _ -> }, onMarkDone = {}, onCancel = {}, onDelete = {}, onSetTaskHost = {}, onSetTick = {}, onBack = {},
            sessions = listOf(run(1, "reins", TurnState.Idle, 240, "May I push?"), run(5, "calendar", TurnState.Working, 5), run(6, "site", TurnState.Working, 5),
                run(7, "lattice", TurnState.Idle, 1_200), run(8, "orrery", TurnState.Idle, 5_000)).associateBy { it.sid },
            clock = { now }, preview = { when (it) { sid("t7") -> "Tests pass. +120 -14, ready to look at"; sid("t8") -> "The page is up. Have a look."; else -> null } },
            onAddCard = { _, _, _, _, _, _, _ -> }, onOpenChanges = { _, _ -> }, onOpenSession = { _, _ -> },
        )
    }

    @Composable
    private fun Schedules() = CompositionLocalProvider(LocalRootPage provides true) {
        val now = 1_792_000_000L
        val day = 86_400L
        fun run(at: Long, o: RunOutcome, text: String = "") = ScheduleRun(at, sid("r$at"), o, text)
        fun at(host: String, prompt: String) = ScheduleTarget(host, "claude-code", "/w/p", """{"project":"inkwell"}""", prompt)
        val tz = localOffsetMinutes()
        SchedulesScreen(listOf(
            Schedule("s1", "Morning digest", true, at("~zod", "Summarise what changed since yesterday in one paragraph."), Cadence.Daily(7, 0), tz, now + day, null,
                quiet = true, runs = listOf(run(now - 3600, RunOutcome.Quiet, "[SILENT]"), run(now - day, RunOutcome.Reported, "Two pull requests merged."), run(now - 2 * day, RunOutcome.Failed, "no network"))),
            Schedule("s2", "Dependency check", true, at("~nec", "Check"), Cadence.Weekly(1, 9, 0), tz, now + 4 * day, null,
                runs = listOf(run(now - 3 * day, RunOutcome.Failed, "no network")), streak = 1),
            Schedule("s3", "Broken links", false, at("~zod", "Check"), Cadence.Hook, tz, 0, null, runs = listOf(run(now - 21 * day, RunOutcome.Reported)), hook = "0vab"),
        ), Dispatch(emptyList(), emptyList(), emptyList()), {}, { _, _ -> }, {}, {}, {}, now, onOpenRun = { _, _ -> }, hookBase = "https://s.example")
    }

    /** The New session form over the page it opened from. */
    @Test
    fun newSession() {
        assumeTrue(out != null)
        fun rank(ship: String, vararg why: String) = MachineRank(ship, "/w/reins", "master", false, 0, 0, why.toList())
        val d = Dispatch(
            listOf("personal/reins" to 600L, "personal/lattice" to 7_200L, "work/atlas" to 90_000L, "work/inkwell" to 0L)
                .map { (n, ago) -> ProjectChoice(n, listOf(rank("~zod", "clean"), rank("~nec", "busy")), if (ago == 0L) 0L else System.currentTimeMillis() / 1000 - ago) },
            listOf(AccountRank("main", 40, false, listOf("40% used")), AccountRank("work", 70, false, listOf("70% used"))), emptyList(),
        )
        val form: @Composable () -> Unit = { NewSessionScreen(d, {}, { _, _, _, _, _ -> }, {}, onNewProject = {}, shellMachines = setOf("~zod")) }
        val shell: @Composable () -> Unit = { shellContent(NavDest.Board) { Board() }; form() }
        val phone: @Composable () -> Unit = {
            Column {
                Box(Modifier.weight(1f)) { Board() }
                BottomBar(NavDest.Board, {}, NavBadges(needsYou = 2, update = true))
            }
            form()
        }
        val change: androidx.compose.ui.test.ComposeUiTest.() -> Unit = { onNodeWithText("Change").performClick() }
        val other: androidx.compose.ui.test.ComposeUiTest.() -> Unit = { onNodeWithText("Other…").performClick() }
        shot("new-session-form") { shell() }
        takeShots("new-session-change", 1440, 900, change) { shell() }
        takeShots("new-session-other", 1440, 900, other) { shell() }
        shot("phone-new-session", 412, 880) { phone() }
        takeShots("phone-new-session-change", 412, 880, change) { phone() }
        takeShots("phone-new-session-other", 412, 880, other) { phone() }
        val project: @Composable () -> Unit = {
            NewProjectScreen(d.copy(scaffold = listOf(ScaffoldHost("~zod", 8000), ScaffoldHost("~nec", 2000))), {}, { _, _, _, _, _ -> }, {})
        }
        shot("new-project-form") { shellContent(NavDest.Board) { Board() }; project() }
        shot("phone-new-project", 412, 880) { Board(); project() }
    }

    @Test
    fun schedules() {
        assumeTrue(out != null)
        takeShots("schedules-page", 1440, 900, { onNodeWithText("Morning digest").performClick() }) { shellContent(NavDest.Schedules) { Schedules() } }
        takeShots("schedules-menu", 1440, 900, { onNodeWithContentDescription("Options for Broken links").performClick() }) { shellContent(NavDest.Schedules) { Schedules() } }
        takeShots("phone-schedules", 412, 880, { onNodeWithText("Morning digest").performClick() }) {
            Column {
                Box(Modifier.weight(1f)) { Schedules() }
                BottomBar(NavDest.Schedules, {}, NavBadges(needsYou = 2, update = true))
            }
        }
    }

    @Test
    fun board() {
        assumeTrue(out != null)
        fun shell(): @Composable () -> Unit = { shellContent(NavDest.Board) { Board() } }
        shot("board") { shell()() }
        takeShots("board-window", 1440, 900, { onNodeWithTag("task:0v7").performClick() }) { shell()() }
        takeShots("board-new", 1440, 900, { onNodeWithText("New task").performClick() }) { shell()() }
        shot("phone-board", 412, 880) {
            Column {
                Box(Modifier.weight(1f)) { Board() }
                BottomBar(NavDest.Board, {}, NavBadges(needsYou = 2, update = true))
            }
        }
        takeShots("phone-board-window", 412, 880, { onNodeWithTag("task:0v1").performClick() }) { Board() }
    }
}
