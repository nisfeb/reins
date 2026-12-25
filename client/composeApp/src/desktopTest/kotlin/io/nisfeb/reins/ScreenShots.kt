package io.nisfeb.reins

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import io.nisfeb.reins.reins.AccountEntry
import io.nisfeb.reins.reins.AccountMachine
import io.nisfeb.reins.reins.AccountRank
import io.nisfeb.reins.reins.AccountState
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.Cadence
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.ErrorReport
import io.nisfeb.reins.reins.FleetPlan
import io.nisfeb.reins.reins.HarnessVersion
import io.nisfeb.reins.reins.Health
import io.nisfeb.reins.reins.MachinePlan
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.MachineState
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.Sample
import io.nisfeb.reins.reins.ScaffoldHost
import io.nisfeb.reins.reins.Schedule
import io.nisfeb.reins.reins.ScheduleLast
import io.nisfeb.reins.reins.ScheduleTarget
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.reins.TaskHost
import io.nisfeb.reins.reins.TurnState
import io.nisfeb.reins.reins.UsageWindow
import io.nisfeb.reins.ui.AboutScreen
import io.nisfeb.reins.ui.AccountsScreen
import io.nisfeb.reins.ui.BackupsScreen
import io.nisfeb.reins.ui.DevicesScreen
import io.nisfeb.reins.ui.FleetUi
import io.nisfeb.reins.ui.Keymap
import io.nisfeb.reins.ui.KeymapSettingsScreen
import io.nisfeb.reins.ui.LocalRootPage
import io.nisfeb.reins.ui.MachinesPage
import io.nisfeb.reins.ui.NewProjectScreen
import io.nisfeb.reins.ui.NewSessionScreen
import io.nisfeb.reins.ui.ReportsScreen
import io.nisfeb.reins.ui.SchedulesScreen
import io.nisfeb.reins.ui.SettingsScreen
import io.nisfeb.reins.ui.SettingsSection
import io.nisfeb.reins.ui.TasksScreen
import io.nisfeb.reins.ui.TextSizeSettings
import io.nisfeb.reins.ui.TextSizes
import io.nisfeb.reins.ui.ThemeScreen
import io.nisfeb.reins.ui.UpdateOffer
import io.nisfeb.reins.ui.theme.AccentSettings
import io.nisfeb.reins.ui.theme.ThemePreference
import io.nisfeb.reins.ui.theme.ThemeSettings
import io.nisfeb.reins.urbit.MemoryPrefs
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Headless screenshots of the screens outside the session shell (Settings,
 * Tasks, New session and the rest), for design work. Runs only when
 * REINS_SHOTS names an output directory, as [DesignShots] does.
 */
@OptIn(ExperimentalTestApi::class)
class ScreenShots {
    private val out: File? = System.getenv("REINS_SHOTS")?.takeIf { it.isNotBlank() }?.let(::File)
    private val now = 1_780_000_000L

    private fun shot(name: String, w: Int = 1440, h: Int = 900, content: @Composable () -> Unit) = takeShots(name, w, h, content)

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

    @Composable
    private fun settings(selected: SettingsSection, body: @Composable () -> Unit) =
        SettingsScreen(SettingsSection.entries, selected, {}, {}, {}) { body() }

    @Test
    fun settingsList() {
        assumeTrue(out != null)
        shot("settings-list-phone", 412, 880) {
            SettingsScreen(SettingsSection.entries, null, {}, {}, {}, value = { if (it == SettingsSection.Theme) "Light" else null }) {}
        }
    }

    @Test
    fun settingsTheme() {
        assumeTrue(out != null)
        shot("settings-theme") {
            settings(SettingsSection.Theme) {
                ThemeScreen(ThemePreference.Mode.System, {}, themes = ThemeSettings(), onThemes = {},
                    accent = AccentSettings(), onAccent = {}, multiShip = true, profileAccentPreview = null)
            }
        }
    }

    @Test
    fun settingsKeyboard() {
        assumeTrue(out != null)
        shot("settings-keyboard") {
            settings(SettingsSection.Keyboard) { KeymapSettingsScreen(Keymap.defaults(), {}) }
        }
    }

    @Test
    fun settingsAbout() {
        assumeTrue(out != null)
        shot("settings-about") {
            settings(SettingsSection.About) {
                AboutScreen("desktop", "~zod", 17, HarnessVersion("0.2.75", "3142e75", 17))
            }
        }
    }

    private val devices = listOf(
        Device("~fus", true, "running", harnessVersion = HarnessVersion("0.2.75", "3142e75", 17), protocol = 17),
        Device("~dux", false, "stopped"),
    )

    @Test
    fun machines() {
        assumeTrue(out != null)
        val at = System.currentTimeMillis() / 1000
        fun health(disk: Long) = Health(disk, 120, 18_000, 32_000, 2_400, 500_000, "active", at)
        val old = HarnessVersion("0.2.75", "3142e75", 17)
        val list = listOf(
            Device("~fus", true, "up", health = health(8_000), harnessVersion = old, protocol = 17),
            Device("~dux", false, "down", state = MachineState.Paused),
        )
        fun plan(ship: String, behind: Boolean) = MachinePlan(ship, true, "3142e75", if (behind) "0.2.75" else "0.2.76", 17, 0, true, false,
            if (behind) "Behind release: running 0.2.75, newest 0.2.76" else null)
        val history = (0L until 48).map { Sample(at - (48 - it) * 1800, 20_000 - it * 250, 18_000, 20 + it) }
        for ((name, w, h) in listOf(Triple("machines", 1440, 900), Triple("machines-phone", 360, 880))) shot(name, w, h) {
            CompositionLocalProvider(LocalRootPage provides true) { MachinesPage(false, {}, {}) {
                DevicesScreen("~zod", list, null, {}, {},
                    fleet = FleetUi(FleetPlan(listOf(plan("~zod", false), plan("~fus", true)), ""), emptyList(), false) {},
                    updateOf = { if (it == "~fus") UpdateOffer(0, null) {} else null },
                    sessionsOn = { mapOf("~zod" to 5, "~fus" to 2)[it] ?: 0 }, history = mapOf("~fus" to history),
                    harnessNotesOf = { if (it == "~fus") listOf("Behind release: running 0.2.75, newest 0.2.76") else emptyList() },
                    selfHealth = health(212_000), selfHarness = old.copy(version = "0.2.76"))
            } }
        }
    }

    @Test
    fun schedules() {
        assumeTrue(out != null)
        val t = ScheduleTarget("~fus", "claude-code", "/w/orrery", "{}", "Write the weekly digest")
        shot("schedules") {
            run {
                SchedulesScreen(listOf(
                    Schedule("s1", "Weekly orrery digest", true, t, Cadence.Weekly(1, 9, 0), -240, now + 3600,
                        ScheduleLast(now - 86400, sid("x1"), "started")),
                    Schedule("s2", "Nightly dependency check", false, t, Cadence.Daily(2, 30), -240, now + 7200, null),
                ), dispatch, {}, { _, _ -> }, {}, {}, {}, now)
            }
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
        shot("new-session") { NewSessionScreen(dispatch, {}, { _, _, _, _, _ -> }, {}) }
        shot("new-session-phone", 412, 880) { NewSessionScreen(dispatch, {}, { _, _, _, _, _ -> }, {}) }
    }

    @Test
    fun accounts() {
        assumeTrue(out != null)
        for ((name, w, h) in listOf(Triple("accounts", 1440, 900), Triple("accounts-phone", 412, 880))) shot(name, w, h) {
            MachinesPage(true, {}, {}) {
                AccountsScreen(listOf(
                    AccountEntry("work@example.com", listOf(UsageWindow("five_hour", 42, now + 3600, "allowed"),
                        UsageWindow("seven_day", 81, now + 86400 * 3, "allowed")), AccountState.OK,
                        listOf(AccountMachine("~fus", false, "work"), AccountMachine("~dux", true, "work")), now - 300),
                    AccountEntry("personal", listOf(UsageWindow("five_hour", 94, now + 1800, "allowed-warning")), AccountState.OK, listOf(AccountMachine("~fus", false, "personal"))),
                ), now)
            }
        }
    }

    @Test
    fun settingsText() {
        assumeTrue(out != null)
        shot("settings-text") { settings(SettingsSection.Text) { TextSizeSettings(TextSizes(MemoryPrefs())) } }
    }

    @Composable
    private fun reportsPage() = ReportsScreen(
        listOf(ErrorReport(now * 1000, "0.2.75", "desktop", "send", "poke ~fus", "the ship did not answer", "java.lang.Exception\n  at x")), {}, {}, {})

    @Composable
    private fun backupsPage() = BackupsScreen(io.nisfeb.reins.ui.BackupsView(loading = false, backups = (1..7).map {
        io.nisfeb.reins.ui.BackupEntry("reins-bak-2026010$it-1200-t$it", "2026-01-0$it 12:00", 70L)
    }), {}, {})

    @Composable
    private fun connectionsPage() = io.nisfeb.reins.ui.ConnectionsScreen(emptyList(), listOf("~zod"), emptyList(),
        io.nisfeb.reins.ui.ConnectionActions(put = {}, grant = { _, _, _ -> }, confirm = { _, _ -> }, allow = { _, _ -> }, rename = { _, _ -> },
            check = {}, remove = {}, putSecret = {}, log = { emptyList() }))

    /** The pages whose actions sit on the page itself, in a phone's width too. */
    @Test
    fun settingsPages() {
        assumeTrue(out != null)
        shot("settings-backups") { settings(SettingsSection.Backups) { backupsPage() } }
        shot("settings-connections") { settings(SettingsSection.Connections) { connectionsPage() } }
        listOf<Pair<String, @Composable () -> Unit>>("reports" to { reportsPage() }, "backups" to { backupsPage() }, "connections" to { connectionsPage() })
            .forEach { (n, page) -> shot("phone-settings-$n", 412, 500) { Scaffold { pad -> Box(Modifier.padding(pad)) { page() } } } }
    }

    @Test
    fun reports() {
        assumeTrue(out != null)
        shot("reports") {
            settings(SettingsSection.Reports) { reportsPage() }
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
