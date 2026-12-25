package io.nisfeb.reins

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.TurnState
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.AccountEntry
import io.nisfeb.reins.reins.AccountState
import io.nisfeb.reins.reins.UsageWindow
import io.nisfeb.reins.reins.rowStatus
import io.nisfeb.reins.ui.AskActions
import io.nisfeb.reins.ui.AskReply
import io.nisfeb.reins.ui.RowAsk
import io.nisfeb.reins.ui.SessionsOverview
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.SessionsList
import io.nisfeb.reins.ui.DesktopShell
import io.nisfeb.reins.ui.NavBadges
import io.nisfeb.reins.ui.NavDest
import io.nisfeb.reins.ui.Pip
import io.nisfeb.reins.ui.PipLevel
import io.nisfeb.reins.ui.BottomBar
import io.nisfeb.reins.ui.SessionsPage
import io.nisfeb.reins.ui.SIDE_PANE_WIDTH_DEFAULT
import io.nisfeb.reins.ui.Keymap
import io.nisfeb.reins.ui.QuickPicker
import io.nisfeb.reins.ui.Toast
import io.nisfeb.reins.ui.ToastHost
import io.nisfeb.reins.reins.StatusTone
import androidx.compose.ui.Alignment
import io.nisfeb.reins.ui.commandPicks
import io.nisfeb.reins.ui.sessionPicks
import io.nisfeb.reins.ui.SplitDir
import io.nisfeb.reins.ui.WorkspaceState
import io.nisfeb.reins.ui.theme.ReinsTheme
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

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
            projectOf = { byKey[it]?.project },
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
        1L to SessionEvent.Output(OutputContent.Text("Pause other audio while reins listens, and resume it after.")),
        2L to SessionEvent.Output(OutputContent.Tool("t1", "Read", """{"file_path":"client/composeApp/src/androidMain/kotlin/io/nisfeb/reins/Audio.kt"}""")),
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
                projectOf = { byKey[it]?.project },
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
}
