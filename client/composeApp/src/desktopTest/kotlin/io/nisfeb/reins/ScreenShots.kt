package io.nisfeb.reins

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.AccountRank
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.Cadence
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.FleetGroup
import io.nisfeb.reins.reins.FleetRow
import io.nisfeb.reins.reins.HarnessVersion
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.Request
import io.nisfeb.reins.reins.RequestStatus
import io.nisfeb.reins.reins.Schedule
import io.nisfeb.reins.reins.ScheduleLast
import io.nisfeb.reins.reins.ScheduleTarget
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.reins.TaskHost
import io.nisfeb.reins.reins.TurnState
import io.nisfeb.reins.ui.AboutScreen
import io.nisfeb.reins.ui.AccountsScreen
import io.nisfeb.reins.ui.AgentsScreen
import io.nisfeb.reins.ui.NewProjectScreen
import io.nisfeb.reins.ui.ReportsScreen
import io.nisfeb.reins.ui.TextSizeSettings
import io.nisfeb.reins.ui.TextSizes
import io.nisfeb.reins.urbit.MemoryPrefs
import io.nisfeb.reins.reins.AccountEntry
import io.nisfeb.reins.reins.AccountMachine
import io.nisfeb.reins.reins.AccountState
import io.nisfeb.reins.reins.ErrorReport
import io.nisfeb.reins.reins.ScaffoldHost
import io.nisfeb.reins.reins.UsageWindow
import io.nisfeb.reins.ui.FleetScreen
import io.nisfeb.reins.ui.KeymapSettingsScreen
import io.nisfeb.reins.ui.Keymap
import io.nisfeb.reins.ui.NewSessionScreen
import io.nisfeb.reins.ui.RequestsScreen
import io.nisfeb.reins.ui.SchedulesScreen
import io.nisfeb.reins.ui.SettingsScreen
import io.nisfeb.reins.ui.SettingsSection
import io.nisfeb.reins.ui.TasksScreen
import io.nisfeb.reins.ui.ThemeScreen
import io.nisfeb.reins.ui.DevicesScreen
import io.nisfeb.reins.ui.theme.AccentSettings
import io.nisfeb.reins.ui.theme.ReinsTheme
import io.nisfeb.reins.ui.theme.ThemePreference
import io.nisfeb.reins.ui.theme.ThemeSettings
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/**
 * Headless screenshots of the screens outside the session shell (Settings,
 * Tasks, New session and the rest), for design work. Runs only when
 * REINS_SHOTS names an output directory, as [DesignShots] does.
 */
@OptIn(ExperimentalTestApi::class)
class ScreenShots {
    private val out: File? = System.getenv("REINS_SHOTS")?.takeIf { it.isNotBlank() }?.let(::File)
    private val now = 1_780_000_000L

    private fun shot(name: String, w: Int = 1440, h: Int = 900, content: @Composable () -> Unit) {
        val dir = out ?: return
        dir.mkdirs()
        for (dark in listOf(false, true)) runDesktopComposeUiTest(w, h) {
            setContent {
                ReinsTheme(darkTheme = dark) {
                    Surface(Modifier.size(w.dp, h.dp).testTag("shot")) { content() }
                }
            }
            waitForIdle()
            val img = onNodeWithTag("shot").captureToImage().toAwtImage()
            ImageIO.write(img, "png", File(dir, "$name-${if (dark) "dark" else "light"}.png"))
        }
    }

    private fun sid(k: String) = Sid("~zod", k)

    private val dispatch = Dispatch(
        projects = listOf(
            ProjectChoice("personal/reins", listOf(
                MachineRank("~fus", "/w/reins", "master", false, 0, 0, listOf("mem 50% free")),
                MachineRank("~dux", "/b/reins", "master", true, 2, 0, listOf("mem 20% free")))),
            ProjectChoice("personal/lattice", listOf(MachineRank("~fus", "/w/lattice", "main", false, 0, 1, listOf()))),
            ProjectChoice("gwbtc/grubbery", listOf(MachineRank("~dux", "/w/grubbery", "develop", false, 0, 0, listOf()))),
        ),
        accounts = listOf(AccountRank("work", 10, false, listOf("10% used")), AccountRank("personal", 70, false, listOf("70% used"))),
        hermes = emptyList(),
    )

    private val sections = listOf(
        SettingsSection.Machines, SettingsSection.Accounts, SettingsSection.Schedules, SettingsSection.Fleet,
        SettingsSection.Theme, SettingsSection.Text, SettingsSection.Keyboard, SettingsSection.Voice, SettingsSection.About,
    )

    @Composable
    private fun settings(selected: SettingsSection, body: @Composable () -> Unit) =
        SettingsScreen(sections, selected, {}, {}, {}, {}) { body() }

    @Test
    fun settingsTheme() {
        assumeTrue(out != null)
        shot("settings-theme") {
            settings(SettingsSection.Theme) {
                ThemeScreen(ThemePreference.Mode.System, {}, themes = ThemeSettings(), onThemes = {},
                    accent = AccentSettings(), onAccent = {}, multiShip = true, profileAccentPreview = null,
                    onBack = {}, embedded = true)
            }
        }
    }

    @Test
    fun settingsKeyboard() {
        assumeTrue(out != null)
        shot("settings-keyboard") {
            settings(SettingsSection.Keyboard) { KeymapSettingsScreen(Keymap.defaults(), {}, {}, embedded = true) }
        }
    }

    @Test
    fun settingsAbout() {
        assumeTrue(out != null)
        shot("settings-about") {
            settings(SettingsSection.About) {
                AboutScreen("desktop", "~zod", 17, HarnessVersion("0.2.75", "3142e75", 17), {}, embedded = true)
            }
        }
    }

    private val devices = listOf(
        Device("~fus", true, "running", harnessVersion = HarnessVersion("0.2.75", "3142e75", 17), protocol = 17),
        Device("~dux", false, "stopped"),
    )

    @Test
    fun settingsMachines() {
        assumeTrue(out != null)
        shot("settings-machines") {
            settings(SettingsSection.Machines) {
                DevicesScreen("~zod", devices, listOf(AgentDesc("claude-code", "cli", "Claude Code", "{}")),
                    {}, {}, {}, {}, {}, {}, embedded = true)
            }
        }
    }

    @Test
    fun settingsSchedules() {
        assumeTrue(out != null)
        val t = ScheduleTarget("~fus", "claude-code", "/w/orrery", "{}", "Write the weekly digest")
        shot("settings-schedules") {
            settings(SettingsSection.Schedules) {
                SchedulesScreen(listOf(
                    Schedule("s1", "Weekly orrery digest", true, t, Cadence.Weekly(1, 9, 0), -240, now + 3600,
                        ScheduleLast(now - 86400, sid("x1"), "started")),
                    Schedule("s2", "Nightly dependency check", false, t, Cadence.Daily(2, 30), -240, now + 7200, null),
                ), dispatch, {}, { _, _ -> }, {}, {}, {}, now, embedded = true)
            }
        }
    }

    @Test
    fun fleet() {
        assumeTrue(out != null)
        fun row(k: String, host: String, title: String, working: Boolean, attn: String? = null) =
            FleetRow(sid(k), host, title, "personal/reins", "work", "opus", 120, "running", working, 0, needsAttention = attn)
        shot("fleet") {
            FleetScreen(listOf(
                FleetGroup("~fus", listOf(row("a", "~fus", "Pause media while reins listens", false, "permission: Bash"),
                    row("b", "~fus", "Weekly orrery digest", true))),
                FleetGroup("~dux", listOf(row("c", "~dux", "Split grub files", false))),
            ), { _, _ -> }, { _, _ -> }, {})
        }
    }

    private fun task(n: String, item: String, status: String, project: String = "personal/reins", bound: Boolean = false) =
        Task("0v$n", project, item, Assignee("~fus", "claude-code", "opus"), "/w/reins", status,
            "~2026.11.29", "~zod", null, sid("t$n").takeIf { bound }, lastRun = now - 1200)

    @Test
    fun tasks() {
        assumeTrue(out != null)
        val tasks = listOf(
            task("1", "Add a dark splash screen", "open"),
            task("2", "Review the fleet drain flow", "open", bound = true),
            task("3", "Cross-ship comments land faster", "open", "personal/lattice", bound = true),
            task("4", "Calendar v21 tests", "parked", "personal/calendar"),
            task("5", "Rename the harness config keys", "done"),
        ).associateBy { it.id }
        val sessions = mapOf(
            sid("t2") to SessionSummary(sid("t2"), "~fus", "claude-code", "/w/reins", "running", 10, turn = TurnState.Working),
            sid("t3") to SessionSummary(sid("t3"), "~fus", "claude-code", "/w/lattice", "running", 10, turn = TurnState.Idle,
                needsAttention = "permission: Bash git push"),
        )
        shot("tasks") {
            TasksScreen(tasks, devices, mapOf("~zod" to listOf(AgentDesc("claude-code", "cli", "Claude Code", "{}"))),
                TaskHost("~zod", "~m30"), null, "~zod", { _, _, _, _ -> }, {}, {}, {},
                onSetTaskHost = {}, onSetTick = {}, onBack = {}, dispatch = dispatch, sessions = sessions,
                clock = { now }, waiting = { it == sid("t3") })
        }
        shot("tasks-phone", 412, 880) {
            TasksScreen(tasks, devices, emptyMap(), TaskHost("~zod", "~m30"), null, "~zod", { _, _, _, _ -> }, {}, {}, {},
                onSetTaskHost = {}, onSetTick = {}, onBack = {}, dispatch = dispatch, sessions = sessions,
                clock = { now }, waiting = { it == sid("t3") })
        }
    }

    @Test
    fun newSession() {
        assumeTrue(out != null)
        shot("new-session") { NewSessionScreen(dispatch, {}, { _, _, _, _ -> }, {}) }
        shot("new-session-phone", 412, 880) { NewSessionScreen(dispatch, {}, { _, _, _, _ -> }, {}) }
    }

    @Test
    fun requests() {
        assumeTrue(out != null)
        shot("requests") {
            RequestsScreen(listOf(
                Request("r1", "personal/reins", "Swipe a session row to archive it", RequestStatus.Held, now - 3600, null, null, null, ""),
                Request("r2", "personal/lattice", "Show comment counts on wiki pages", RequestStatus.Queued, now - 7200, now - 600, null, null, ""),
            ), dispatch, { _, _ -> }, { _, _, _ -> }, { _, _ -> }, {}, { _, _ -> }, {}, {}, {}, {})
        }
    }

    @Test
    fun settingsAccounts() {
        assumeTrue(out != null)
        shot("settings-accounts") {
            settings(SettingsSection.Accounts) {
                AccountsScreen(listOf(
                    AccountEntry("work@example.com", listOf(UsageWindow("five_hour", 42, now + 3600, "allowed"),
                        UsageWindow("seven_day", 81, now + 86400 * 3, "allowed")), AccountState.OK,
                        listOf(AccountMachine("~fus", false, "work"), AccountMachine("~dux", true, "work")), now - 300),
                    AccountEntry("personal", emptyList(), AccountState.OK, listOf(AccountMachine("~fus", false, "personal"))),
                ), now, embedded = true, onBack = {})
            }
        }
    }

    @Test
    fun settingsText() {
        assumeTrue(out != null)
        shot("settings-text") { settings(SettingsSection.Text) { TextSizeSettings(TextSizes(MemoryPrefs())) } }
    }

    @Test
    fun agents() {
        assumeTrue(out != null)
        shot("agents") {
            AgentsScreen("~fus", listOf(AgentDesc("claude-code", "cli", "Claude Code", "{}"), AgentDesc("shell", "cli", "Shell", "{}")),
                {}, { _, _ -> }, {}, onUpdateHarness = {}, onOpenSettings = {}, notes = listOf("A restart is pending."))
        }
    }

    @Test
    fun reports() {
        assumeTrue(out != null)
        shot("reports") {
            ReportsScreen(listOf(ErrorReport(now * 1000, "0.2.75", "desktop", "send", "poke ~fus", "the ship did not answer", "java.lang.Exception\n  at x")),
                {}, {}, {})
        }
    }

    @Test
    fun newProject() {
        assumeTrue(out != null)
        shot("new-project") {
            NewProjectScreen(dispatch.copy(scaffold = listOf(ScaffoldHost("~fus", 8000), ScaffoldHost("~dux", 2000))), {}, { _, _, _, _, _ -> }, {})
        }
    }
}
