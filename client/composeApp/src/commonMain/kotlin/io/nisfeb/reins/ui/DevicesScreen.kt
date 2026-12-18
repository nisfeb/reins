package io.nisfeb.reins.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.Health
import io.nisfeb.reins.reins.OWNER_ONLY_REASON
import io.nisfeb.reins.reins.Ownership
import io.nisfeb.reins.reins.canAddOwner
import io.nisfeb.reins.reins.ownersLine
import io.nisfeb.reins.reins.removableOwners
import io.nisfeb.reins.reins.weOwn
import io.nisfeb.reins.reins.HealthAlert
import io.nisfeb.reins.reins.HarnessVersion
import io.nisfeb.reins.reins.HealthLevel
import io.nisfeb.reins.reins.HealthStatus
import io.nisfeb.reins.reins.WatchdogCheck
import io.nisfeb.reins.reins.WatchdogHost
import io.nisfeb.reins.reins.healthLine
import io.nisfeb.reins.reins.watchdogHealthStatus
import io.nisfeb.reins.reins.Sample
import io.nisfeb.reins.reins.sparkFractions
import io.nisfeb.reins.reins.sparkSeries
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import io.nisfeb.reins.reins.healthStatus
import io.nisfeb.reins.reins.MachineAction
import io.nisfeb.reins.reins.MachineState
import io.nisfeb.reins.reins.drainConfirmText
import io.nisfeb.reins.reins.machineActions
import io.nisfeb.reins.reins.pauseConfirmText
import io.nisfeb.reins.reins.SessionSummary
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import kotlinx.coroutines.delay

/**
 * Home: a Sessions tab (every session the ship knows) and a Devices tab.
 * Lists the cluster's devices (from the controller's `/x/devices`), plus a row
 * for our own local machine drawn from [localAgents]. Polls [onRefresh] every
 * 10s while shown and offers an "add device" affordance.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun DevicesScreen(
    ourPatp: String,
    devices: List<Device>,
    localAgents: List<AgentDesc>?,
    onRefresh: () -> Unit,
    /** Leaves the Devices overlay back to the workspace; only wired on desktop. */
    onBack: () -> Unit,
    onAddDevice: (String) -> Unit,
    onSelectDevice: (String) -> Unit,
    onOpenTasks: () -> Unit,
    onNewSession: () -> Unit,
    /** Logs out from the phone's overflow menu; no item when null (the desktop Settings nav owns logout). */
    onLogout: (() -> Unit)? = null,
    /**
     * Rendered inside the desktop Settings nav as the Machines section: drop the
     * Scaffold + top bar and show only the machines panel. The nav owns the hub
     * actions, so their callbacks are left null here.
     */
    embedded: Boolean = false,
    /** A note across the top, e.g. a shared image waiting for a session. */
    banner: String? = null,
    /** The ship's session list (`/x/sessions`), shown on the Sessions tab. */
    sessions: List<SessionSummary> = emptyList(),
    onOpenSession: (SessionSummary) -> Unit = {},
    /** A finished session cleared (after its undo window), all finished cleared, a finished one restarted. */
    onClearSession: (SessionSummary) -> Unit = {},
    onClearFinished: () -> Unit = {},
    onRestartSession: (SessionSummary) -> Unit = {},
    onEndSession: ((SessionSummary) -> Unit)? = null,
    onEndIdle: ((List<SessionSummary>) -> Unit)? = null,
    /** Whether an idle session has a result you have not seen. */
    unread: (SessionSummary) -> Boolean = { false },
    /** Whether a session is starred/bookmarked, and callback to toggle it. */
    starred: (SessionSummary) -> Boolean = { it.starred },
    onToggleStar: ((SessionSummary) -> Unit)? = null,
    /** Whether a session waits on the user (a pending permission), for hands-free's briefing. */
    waitingSession: (SessionSummary) -> Boolean = { false },
    /** Opens the notification settings; no button when null. */
    onOpenAlerts: (() -> Unit)? = null,
    /** Refreshes the session list; only the Refresh button, not the 10 s poll. */
    onRefreshSessions: () -> Unit = {},
    /** This ship's own machine health, for the "this machine" row. */
    selfHealth: Health? = null,
    /** Each machine's health history (about a day) by ship, for its sparklines. */
    history: Map<String, List<Sample>> = emptyMap(),
    /** This ship's harness version, for the "this machine" row. */
    selfHarness: HarnessVersion? = null,
    /** "client 0.2.0 · ship protocol 9", shown under the tabs. */
    versionLine: String? = null,
    /** Version mismatches; a non-empty list shows the "update needed" banner. */
    versionWarnings: List<String> = emptyList(),
    /** Opens the theme settings; no button when null. */
    onOpenTheme: (() -> Unit)? = null,
    /** Opens the fleet mission-control grid; no menu item when null. */
    onOpenFleet: (() -> Unit)? = null,
    /** Opens the local error reports; no menu item when null. */
    onOpenReports: (() -> Unit)? = null,
    /** Opens the About screen (app info, release version); no menu item when null. */
    onOpenAbout: (() -> Unit)? = null,
    /** A newer client release, offered quietly at the top of Settings; null when none. */
    appUpdate: io.nisfeb.reins.reins.AppRelease? = null,
    /** Opens Update all (the fleet's harnesses); no menu item when null. */
    onOpenFleetUpdate: (() -> Unit)? = null,
    /** Opens the ship's desk backups; no menu item when null (the local harness does not offer them). */
    onOpenBackups: (() -> Unit)? = null,
    /**
     * Opens the full Settings screen (machines, accounts, fleet, theme, ...). When
     * set, the phone's gear goes straight there instead of its own overflow menu,
     * and a newer release shows as a card at the top instead.
     */
    onOpenSettings: (() -> Unit)? = null,
    /** Shown beside the logo: the connection pip. */
    statusPip: @Composable () -> Unit = {},
    /** A machine's Claude spend against its daily cost cap ("$1.23 of $5.00 today"); null without one. */
    capsOf: (String) -> String? = { null },
    /** A machine's P2 threshold crossings (disk/RAM/Claude usage), for its loud marker; empty when none. */
    alertsOf: (String) -> List<HealthAlert> = { emptyList() },
    /** A machine's harness notes (a restart pending, a release it is behind); empty when none. */
    harnessNotesOf: (String) -> List<String> = { emptyList() },
    /** Opens Free up space for a machine; null where its harness does not offer it (no button). */
    freeSpaceOf: (String) -> (() -> Unit)? = { null },
    /** Moves every Claude session running on a machine to another; null where that cannot be offered. */
    moveAllOf: (String) -> (() -> Unit)? = { null },
    /** This ship's own machine state (it can be paused); a device's is on its row. */
    selfState: MachineState = MachineState.Active,
    /** Pauses, resumes or drains a machine, or opens its drain checklist; null offers none of it. */
    onMachineAction: ((String, MachineAction) -> Unit)? = null,
    /** Opens the Schedules screen: the routines and their recent runs. */
    onOpenSchedules: () -> Unit = {},
    /** Who owns each machine, and the pokes that change it or copy between ships (protocol 21); null offers none. */
    owners: OwnersUi? = null,
    /** Fleet watchdog status per ship (protocol 22); empty on older desks. */
    watchdog: Map<String, WatchdogHost> = emptyMap(),
    /** Mute a host or check for [minutes] (null = until unmuted). */
    onMuteWatchdog: ((ship: String, check: String?, minutes: Int?) -> Unit)? = null,
    /** Unmute a host or check. */
    onUnmuteWatchdog: ((ship: String, check: String?) -> Unit)? = null,
    /** Whether to show the phone Sessions|Machines tabs (desktop defaults to machines only). */
    showSessionsTab: Boolean = !isDesktopWorkspace,
) {
    var newShip by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf(0) }

    // Refresh on entry and poll every 10s while this screen is composed.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            onRefresh()
            delay(10_000)
        }
    }

    // Inside the desktop Settings nav: no top bar, just the machines panel.
    if (embedded) {
        Column(modifier = Modifier.fillMaxSize()) {
            banner?.let {
                ReinsCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Text(it, modifier = Modifier.padding(12.dp))
                }
            }
            if (versionWarnings.isNotEmpty()) {
                ReinsCard(
                    colors = androidx.compose.material3.CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Update needed", fontWeight = FontWeight.SemiBold)
                        versionWarnings.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
            MachinesPanel(
                ourPatp = ourPatp, devices = devices, localAgents = localAgents,
                newShip = newShip, onNewShip = { newShip = it }, onAddDevice = { onAddDevice(it); newShip = "" },
                onSelectDevice = onSelectDevice, selfHealth = selfHealth, history = history,
                selfHarness = selfHarness, versionLine = versionLine, capsOf = capsOf, alertsOf = alertsOf, harnessNotesOf = harnessNotesOf,
                freeSpaceOf = freeSpaceOf, moveAllOf = moveAllOf, selfState = selfState, onMachineAction = onMachineAction, owners = owners,
                watchdog = watchdog, onMuteWatchdog = onMuteWatchdog, onUnmuteWatchdog = onUnmuteWatchdog,
            )
        }
        return
    }

    // held out here: the overflow menu closes as its item is tapped
    val confirmLogout = rememberConfirmedLogout { onLogout?.invoke() }
    Scaffold(
        topBar = {
            if (isDesktopWorkspace) {
                // On the desktop workspace this screen is an overlay reached from the
                // rail gear: a plain back header, with only the desktop-unique actions
                // (Alerts/Backups/Reports and the update link) left in the overflow.
                ReinsTopBar(
                    title = { Text("Machines") },
                    navigationIcon = { BackIcon(onBack) },
                    modifier = Modifier.testTag("homeTopBar"),
                    actions = {
                        var menuOpen by remember { mutableStateOf(false) }
                        Box {
                            BarIcon(SettingsGlyph, "Settings") { menuOpen = true }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                appUpdate?.let { rel ->
                                    val uri = androidx.compose.ui.platform.LocalUriHandler.current
                                    DropdownMenuItem(
                                        text = { Text("Update available: ${rel.tag}", color = MaterialTheme.colorScheme.primary) },
                                        onClick = { menuOpen = false; runCatching { uri.openUri(rel.url) } },
                                    )
                                    HorizontalDivider()
                                }
                                onOpenAlerts?.let { open ->
                                    DropdownMenuItem(text = { Text("Alerts") }, onClick = { menuOpen = false; open() })
                                }
                                onOpenBackups?.let { open ->
                                    DropdownMenuItem(text = { Text("Backups") }, onClick = { menuOpen = false; open() })
                                }
                                onOpenReports?.let { open ->
                                    DropdownMenuItem(text = { Text("Reports") }, onClick = { menuOpen = false; open() })
                                }
                                onOpenAbout?.let { open ->
                                    DropdownMenuItem(text = { Text("About") }, onClick = { menuOpen = false; open() })
                                }
                            }
                        }
                    },
                )
                return@Scaffold
            }
            ReinsTopBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ReinsLogo(); statusPip()
                    }
                },
                modifier = Modifier.testTag("homeTopBar"),
                actions = {
                    BarIcon(PlusGlyph, "New session", onNewSession)
                    BarIcon(ChecklistGlyph, "Tasks", onOpenTasks)
                    BarIcon(ScheduleGlyph, "Schedules", onOpenSchedules)
                    BarIcon(RefreshGlyph, "Refresh") { onRefresh(); onRefreshSessions() }
                    if (onOpenSettings != null) {
                        BarIcon(SettingsGlyph, "Settings", onOpenSettings)
                        return@ReinsTopBar
                    }
                    var menuOpen by remember { mutableStateOf(false) }
                    Box {
                        BarIcon(SettingsGlyph, "Settings") { menuOpen = true }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            appUpdate?.let { rel ->
                                val uri = androidx.compose.ui.platform.LocalUriHandler.current
                                DropdownMenuItem(
                                    text = { Text("Update available: ${rel.tag}", color = MaterialTheme.colorScheme.primary) },
                                    onClick = { menuOpen = false; runCatching { uri.openUri(rel.url) } },
                                )
                                HorizontalDivider()
                            }
                            onOpenTheme?.let { open ->
                                DropdownMenuItem(text = { Text("Theme") }, onClick = { menuOpen = false; open() })
                            }
                            onOpenFleet?.let { open ->
                                DropdownMenuItem(text = { Text("Fleet") }, onClick = { menuOpen = false; open() })
                            }
                            onOpenAlerts?.let { open ->
                                DropdownMenuItem(text = { Text("Alerts") }, onClick = { menuOpen = false; open() })
                            }
                            onOpenFleetUpdate?.let { open ->
                                DropdownMenuItem(text = { Text("Update all") }, onClick = { menuOpen = false; open() })
                            }
                            onOpenBackups?.let { open ->
                                DropdownMenuItem(text = { Text("Backups") }, onClick = { menuOpen = false; open() })
                            }
                            onOpenReports?.let { open ->
                                DropdownMenuItem(text = { Text("Reports") }, onClick = { menuOpen = false; open() })
                            }
                            onOpenAbout?.let { open ->
                                DropdownMenuItem(text = { Text("About") }, onClick = { menuOpen = false; open() })
                            }
                            if (onLogout != null) {
                                DropdownMenuItem(text = { Text("Log out") }, onClick = { menuOpen = false; confirmLogout() })
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).imeAbove(padding)) {
            banner?.let {
                ReinsCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Text(it, modifier = Modifier.padding(12.dp))
                }
            }
            if (versionWarnings.isNotEmpty()) {
                ReinsCard(
                    colors = androidx.compose.material3.CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Update needed", fontWeight = FontWeight.SemiBold)
                        versionWarnings.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
            // the gear opens Settings, which has no overflow for the update link
            if (onOpenSettings != null) appUpdate?.let { rel ->
                val uri = androidx.compose.ui.platform.LocalUriHandler.current
                ReinsCard(
                    onClick = { runCatching { uri.openUri(rel.url) } },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Text("Update available: ${rel.tag}", color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(12.dp))
                }
            }
            // The desktop workspace shows the session list in its side pane, so this
            // screen is purely the machines panel; the phone keeps its Sessions|Devices tabs.
            if (!showSessionsTab) {
                MachinesPanel(
                    ourPatp = ourPatp, devices = devices, localAgents = localAgents,
                    newShip = newShip, onNewShip = { newShip = it }, onAddDevice = { onAddDevice(it); newShip = "" },
                    onSelectDevice = onSelectDevice, selfHealth = selfHealth, history = history,
                    selfHarness = selfHarness, versionLine = versionLine, capsOf = capsOf, alertsOf = alertsOf, harnessNotesOf = harnessNotesOf,
                    freeSpaceOf = freeSpaceOf, moveAllOf = moveAllOf, selfState = selfState, onMachineAction = onMachineAction, owners = owners,
                )
                return@Column
            }
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Sessions (${sessions.size})") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Machines (${devices.size})") })
            }
            if (tab == 0) {
                HandsFreeSessionPicker()
                // Computed directly (no remember) so reactive Compose state reads
                // inside waitingSession are tracked on every recomposition.
                val waitingSids = sessions.filter(waitingSession).map { it.sid }.toSet()
                SessionsList(
                    sessions, onOpenSession, onClearSession, onClearFinished, onRestartSession,
                    onEndSession = onEndSession, onEndIdle = onEndIdle,
                    waiting = { it in waitingSids },
                    unread = unread, starred = starred, onToggleStar = onToggleStar,
                )
                return@Column
            }
            MachinesPanel(
                ourPatp = ourPatp, devices = devices, localAgents = localAgents,
                newShip = newShip, onNewShip = { newShip = it }, onAddDevice = { onAddDevice(it); newShip = "" },
                onSelectDevice = onSelectDevice, selfHealth = selfHealth, history = history,
                selfHarness = selfHarness, versionLine = versionLine, capsOf = capsOf, alertsOf = alertsOf, harnessNotesOf = harnessNotesOf,
                freeSpaceOf = freeSpaceOf, moveAllOf = moveAllOf, selfState = selfState, onMachineAction = onMachineAction, owners = owners,
                watchdog = watchdog, onMuteWatchdog = onMuteWatchdog, onUnmuteWatchdog = onUnmuteWatchdog,
            )
        }
    }
}

/**
 * The machines body: a version line, an add-device row and a card per machine
 * (our own first, then the cluster's). Shared by the desktop panel and the
 * phone's Devices tab, so it draws neither the top bar nor the tabs.
 */
@Composable
private fun MachinesPanel(
    ourPatp: String,
    devices: List<Device>,
    localAgents: List<AgentDesc>?,
    newShip: String,
    onNewShip: (String) -> Unit,
    onAddDevice: (String) -> Unit,
    onSelectDevice: (String) -> Unit,
    selfHealth: Health?,
    history: Map<String, List<Sample>>,
    selfHarness: HarnessVersion?,
    versionLine: String?,
    capsOf: (String) -> String?,
    alertsOf: (String) -> List<HealthAlert>,
    harnessNotesOf: (String) -> List<String> = { emptyList() },
    freeSpaceOf: (String) -> (() -> Unit)? = { null },
    /** Moves every Claude session running on a machine to another; null where that cannot be offered. */
    moveAllOf: (String) -> (() -> Unit)? = { null },
    selfState: MachineState = MachineState.Active,
    onMachineAction: ((String, MachineAction) -> Unit)? = null,
    owners: OwnersUi? = null,
    watchdog: Map<String, WatchdogHost> = emptyMap(),
    onMuteWatchdog: ((ship: String, check: String?, minutes: Int?) -> Unit)? = null,
    onUnmuteWatchdog: ((ship: String, check: String?) -> Unit)? = null,
) {
    // Pause and Start draining ask first; Resume and the checklist go straight through
    var asking by remember { mutableStateOf<Pair<String, MachineAction>?>(null) }
    val act: ((String, MachineAction) -> Unit)? = onMachineAction?.let { go ->
        { ship, a -> if (a == MachineAction.Pause || a == MachineAction.Drain) asking = ship to a else go(ship, a) }
    }
    asking?.let { (ship, a) ->
        ConfirmDialog(
            if (a == MachineAction.Pause) pauseConfirmText(ship) else drainConfirmText(ship),
            a.label, "confirm:${a.tag}", onDismiss = { asking = null },
        ) { asking = null; onMachineAction?.invoke(ship, a) }
    }
    versionLine?.let {
        Text(
            it, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }
    // Add-device affordance, in a sharp-cornered container.
    Surface(
        shape = CornerSoft,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                newShip, onNewShip,
                label = { Text("~ship") }, singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { onAddDevice(newShip.trim()) },
                enabled = newShip.trim().startsWith("~"),
            ) { Text("Add") }
        }
    }
    // a machine that has no ship yet: the script that sets one up, and a watch for it
    var addingMachine by remember { mutableStateOf(false) }
    TextButton(
        onClick = { addingMachine = true },
        modifier = Modifier.padding(horizontal = 8.dp).testTag("addMachine"),
    ) { Text("Add machine") }
    if (addingMachine) AddMachineDialog(devices) { addingMachine = false }
    // projects, schedules and connections move ship to ship: the receiver arms it, then the sender approves
    var copying by remember { mutableStateOf<Boolean?>(null) }
    if (owners != null) {
        TextButton(onClick = { copying = false }, modifier = Modifier.padding(horizontal = 8.dp).testTag("copyFrom")) { Text("Copy from ship…") }
        TextButton(onClick = { copying = true }, modifier = Modifier.padding(horizontal = 8.dp).testTag("copyTo")) { Text("Copy to ship…") }
    }
    copying?.let { sending ->
        ShipDialog(
            title = if (sending) "Copy to a ship" else "Copy from a ship",
            help = if (sending) {
                "Sends this ship's projects, schedules and connection records to a ship that is waiting for them. " +
                    "It must have chosen Copy from ship for this ship in the last hour. Passwords and keys never travel. " +
                    "Schedules arrive turned off."
            } else {
                "Lets one ship copy its projects, schedules and connection records here, once, for an hour. " +
                    "Then, on that ship, choose Copy to ship and name this one. Passwords and keys never travel. " +
                    "Schedules arrive turned off, and nothing you already have is replaced."
            },
            confirm = if (sending) "Send" else "Wait for it",
            tag = if (sending) "copyToDialog" else "copyFromDialog",
            onConfirm = { ship -> copying = null; if (sending) owners?.onCopyTo?.invoke(ship) else owners?.onAcceptCopy?.invoke(ship) },
            onDismiss = { copying = null },
        )
    }
    PanelDivider()

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        // Our own local machine.
        item {
            LocalDeviceRow(
                ourPatp = ourPatp,
                agents = localAgents,
                health = selfHealth,
                history = history[ourPatp].orEmpty(),
                version = selfHarness,
                caps = capsOf(ourPatp),
                alerts = alertsOf(ourPatp),
                notes = harnessNotesOf(ourPatp),
                onFreeSpace = freeSpaceOf(ourPatp), onMoveAll = moveAllOf(ourPatp),
                state = selfState, onAction = act?.let { f -> { a -> f(ourPatp, a) } },
                ownership = owners?.selfOwners, canChangeOwners = true,
                onSetOwner = owners?.let { u -> { ship, on -> u.onSetOwner(null, ship, on) } },
                onClick = { onSelectDevice(ourPatp) },
            )
        }
        items(devices, key = { it.ship }) { d ->
            DeviceRow(d, history[d.ship].orEmpty(), caps = capsOf(d.ship), alerts = alertsOf(d.ship),
                notes = harnessNotesOf(d.ship), onFreeSpace = freeSpaceOf(d.ship), onMoveAll = moveAllOf(d.ship),
                onAction = act?.let { f -> { a -> f(d.ship, a) } },
                ownership = d.owners, canChangeOwners = weOwn(ourPatp, d.ship, d.owners),
                onSetOwner = owners?.let { u -> { ship, on -> u.onSetOwner(d.ship, ship, on) } },
                watchdog = watchdog[d.ship],
                onMuteWatchdog = onMuteWatchdog?.let { f -> { chk, mins -> f(d.ship, chk, mins) } },
                onUnmuteWatchdog = onUnmuteWatchdog?.let { f -> { chk -> f(d.ship, chk) } },
                onClick = { onSelectDevice(d.ship) })
        }
        // none in the cluster yet: say so, and how to add one, rather than a blank list
        if (devices.isEmpty()) item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp)) {
                Text("No other machines yet", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Add machine sets up a new one with one command. A ship that already runs the %reins desk and " +
                        "its harness, and allows this ship, can be added by its name above.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun LocalDeviceRow(
    ourPatp: String, agents: List<AgentDesc>?, health: Health?, history: List<Sample>, version: HarnessVersion?, caps: String?,
    alerts: List<HealthAlert> = emptyList(), notes: List<String> = emptyList(), onFreeSpace: (() -> Unit)? = null, onMoveAll: (() -> Unit)? = null,
    state: MachineState = MachineState.Active, onAction: ((MachineAction) -> Unit)? = null,
    ownership: Ownership? = null, canChangeOwners: Boolean = true, onSetOwner: ((String, Boolean) -> Unit)? = null,
    onClick: () -> Unit,
) {
    val harness = if (agents != null) "up" else "unknown"
    MachineCard(
        ship = ourPatp, detail = "this machine", harness = harness, health = health, version = version,
        history = history,
        status = healthStatus(true, harness, health, System.currentTimeMillis() / 1000),
        onClick = onClick, caps = caps, alerts = alerts, notes = notes, onFreeSpace = onFreeSpace, onMoveAll = onMoveAll,
        state = state, actions = machineActions(state, self = true), onAction = onAction,
        ownership = ownership, canChangeOwners = canChangeOwners, onSetOwner = onSetOwner,
    )
}

@Composable
private fun DeviceRow(
    device: Device, history: List<Sample>, caps: String? = null, alerts: List<HealthAlert> = emptyList(),
    notes: List<String> = emptyList(), onFreeSpace: (() -> Unit)? = null, onMoveAll: (() -> Unit)? = null,
    onAction: ((MachineAction) -> Unit)? = null,
    ownership: Ownership? = null, canChangeOwners: Boolean = true, onSetOwner: ((String, Boolean) -> Unit)? = null,
    watchdog: WatchdogHost? = null,
    onMuteWatchdog: ((check: String?, minutes: Int?) -> Unit)? = null,
    onUnmuteWatchdog: ((check: String?) -> Unit)? = null,
    onClick: () -> Unit,
) {
    val label = watchdog?.name?.takeIf { it.isNotBlank() && it != device.ship }
    MachineCard(
        ship = device.ship, detail = label, harness = device.harness, health = device.health,
        version = device.harnessVersion, history = history,
        status = watchdogHealthStatus(device.online, device.harness, device.health, watchdog, System.currentTimeMillis() / 1000),
        onClick = onClick, caps = caps, alerts = alerts, notes = notes,
        onFreeSpace = if (device.isWatcher) null else onFreeSpace,
        onMoveAll = if (device.isWatcher) null else onMoveAll,
        state = device.state, actions = machineActions(device.state), onAction = onAction,
        ownership = ownership, canChangeOwners = canChangeOwners, onSetOwner = onSetOwner,
        isWatcher = device.isWatcher || watchdog?.isWatcher == true,
        watchdog = watchdog, onMuteWatchdog = onMuteWatchdog, onUnmuteWatchdog = onUnmuteWatchdog,
    )
}

/**
 * A machine: its health dot, name, state (when not active) and harness
 * badge, then its health line and any reasons, and what can be done to it.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun MachineCard(
    ship: String, detail: String?, harness: String, health: Health?, status: HealthStatus, onClick: () -> Unit,
    version: HarnessVersion? = null,
    caps: String? = null,
    history: List<Sample> = emptyList(),
    alerts: List<HealthAlert> = emptyList(),
    notes: List<String> = emptyList(),
    onFreeSpace: (() -> Unit)? = null,
    onMoveAll: (() -> Unit)? = null,
    state: MachineState = MachineState.Active,
    /** What its state offers (pause, resume, drain, the checklist); shown only with [onAction]. */
    actions: List<MachineAction> = emptyList(),
    onAction: ((MachineAction) -> Unit)? = null,
    /** Who owns it (protocol 21); nothing is shown from an older desk. */
    ownership: Ownership? = null,
    /** Whether this ship owns the machine: only an owner adds or removes owners. */
    canChangeOwners: Boolean = true,
    onSetOwner: ((String, Boolean) -> Unit)? = null,
    isWatcher: Boolean = false,
    watchdog: WatchdogHost? = null,
    onMuteWatchdog: ((check: String?, minutes: Int?) -> Unit)? = null,
    onUnmuteWatchdog: ((check: String?) -> Unit)? = null,
) {
    ReinsCard(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HealthDot(status.level)
                Spacer(Modifier.width(12.dp))
                ShipLabel(ship, Modifier.weight(1f), detail = detail)
                if (isWatcher) RoleBadge(ship)
                StateBadge(ship, state)
                HarnessBadge(if (isWatcher && harness == "up") "watcher" else harness)
            }
            // P2: a loud error-colour marker naming each crossed threshold.
            if (alerts.isNotEmpty()) {
                Text(
                    "ALERT: " + alerts.joinToString(" · ") { it.label },
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 24.dp, top = 6.dp)
                        .semantics { contentDescription = "health alert" },
                )
            }
            health?.let {
                Text(
                    healthLine(it),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                    modifier = Modifier.padding(start = 24.dp, top = 6.dp),
                )
            }
            HistorySparks(history)
            watchdog?.let {
                WatchdogBlock(ship, it, onMuteWatchdog, onUnmuteWatchdog)
            }
            ownership?.let { OwnersBlock(ship, it, canChangeOwners, onSetOwner) }
            // the machine's Claude spend against its daily cost cap
            caps?.let {
                Text(it, style = MaterialTheme.typography.labelSmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                    modifier = Modifier.padding(start = 24.dp, top = 2.dp))
            }
            version?.let {
                Text(
                    "harness ${it.version} ${it.sha} · protocol ${it.protocol}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 24.dp, top = 2.dp),
                )
            }
            // a restart pending or a release behind, with the way to the machine's Update
            if (notes.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 24.dp, top = 2.dp).semantics { contentDescription = "harness notes" },
                ) {
                    Column(Modifier.weight(1f)) {
                        notes.forEach {
                            Text(it, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.error)
                        }
                    }
                    TextButton(onClick = onClick) { Text("Update") }
                }
            }
            if (status.level == HealthLevel.Red || status.level == HealthLevel.Amber) {
                Text(
                    status.reasons.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = healthColor(status.level),
                    modifier = Modifier.padding(start = 24.dp, top = 2.dp),
                )
            }
            androidx.compose.foundation.layout.FlowRow(Modifier.padding(start = 12.dp)) {
                // only where the machine's harness lists the reclaim agent
                onFreeSpace?.let {
                    TextButton(onClick = it, modifier = Modifier.testTag("freeSpace:$ship")) { Text("Free up space") }
                }
                // pause, resume, drain: what its state allows
                onAction?.let { go ->
                    actions.forEach { a ->
                        TextButton(onClick = { go(a) }, modifier = Modifier.testTag("${a.tag}:$ship")) { Text(a.label) }
                    }
                }
                // only where this machine and another can move a session, and one runs here
                onMoveAll?.let {
                    TextButton(onClick = it, modifier = Modifier.testTag("moveAll:$ship")) { Text("Move all sessions to…") }
                }
            }
        }
    }
}

/** A machine's last day of disk, memory and Claude usage as small sparklines; nothing without history. */
@Composable
private fun HistorySparks(history: List<Sample>) {
    val series = sparkSeries(history)
    if (series.isEmpty()) return
    Row(
        modifier = Modifier.padding(start = 24.dp, top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        series.forEach { (label, values) ->
            Text(
                label, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Sparkline(values, Modifier.width(56.dp).height(14.dp).semantics { contentDescription = "$label sparkline" })
        }
    }
}

/** A line through [values], lowest at the bottom, highest at the top. */
@Composable
private fun Sparkline(values: List<Long>, modifier: Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val fr = sparkFractions(values)
    Canvas(modifier) {
        if (fr.size < 2) return@Canvas
        val dx = size.width / (fr.size - 1)
        val path = Path()
        fr.forEachIndexed { i, f ->
            val p = Offset(i * dx, size.height * (1 - f))
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        drawPath(path, color, style = Stroke(width = 1.5.dp.toPx()))
    }
}


/** Health as theme roles: talon's emerald, amber and red, or a muted outline. */
@Composable
private fun healthColor(level: HealthLevel): Color = when (level) {
    HealthLevel.Green -> MaterialTheme.colorScheme.tertiary
    HealthLevel.Amber -> MaterialTheme.colorScheme.primary
    HealthLevel.Red -> MaterialTheme.colorScheme.error
    HealthLevel.Unknown -> MaterialTheme.colorScheme.outline
}

@Composable
private fun HealthDot(level: HealthLevel) {
    Box(
        modifier = Modifier.size(12.dp).clip(CircleShape).background(healthColor(level))
            .semantics { contentDescription = "health ${level.name.lowercase()}" },
    )
}

/** "paused" or "draining" beside the harness badge; nothing for an active machine. */
@Composable
private fun StateBadge(ship: String, state: MachineState) {
    if (state == MachineState.Active) return
    Box(
        modifier = Modifier.padding(end = 6.dp).clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.tertiaryContainer)
            .padding(horizontal = 8.dp, vertical = 4.dp).testTag("state:$ship"),
    ) {
        Text(state.label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun RoleBadge(ship: String) {
    Box(
        modifier = Modifier.padding(end = 6.dp).clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 8.dp, vertical = 4.dp).testTag("role:$ship"),
    ) {
        Text("watcher-only", style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun HarnessBadge(harness: String) {
    val (bg, label) = when (harness) {
        "up" -> MaterialTheme.colorScheme.primaryContainer to "harness up"
        "watcher" -> MaterialTheme.colorScheme.primaryContainer to "probe up"
        "down" -> MaterialTheme.colorScheme.errorContainer to "harness down"
        else -> MaterialTheme.colorScheme.surfaceVariant to "harness ?"
    }
    Box(
        modifier = Modifier.clip(MaterialTheme.shapes.small).background(bg)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun WatchdogBlock(
    ship: String,
    w: WatchdogHost,
    onMute: ((check: String?, minutes: Int?) -> Unit)?,
    onUnmute: ((check: String?) -> Unit)?,
) {
    val now = System.currentTimeMillis() / 1000
    Column(Modifier.padding(start = 24.dp, top = 6.dp).testTag("watchdog:$ship")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val beatText = when {
                w.hostDown -> "HOST DOWN"
                w.lastBeat != null -> "heartbeat ${(now - w.lastBeat).coerceAtLeast(0)}s ago"
                else -> "no heartbeat yet"
            }
            Text(
                beatText + if (w.hostMuted) " · muted" else "",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = if (w.hostDown) FontWeight.Bold else FontWeight.Normal),
                color = if (w.hostDown) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (onMute != null && onUnmute != null) {
                if (w.hostMuted) {
                    TextButton(onClick = { onUnmute(null) }, modifier = Modifier.testTag("wdUnmute:$ship")) { Text("Unmute") }
                } else {
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        TextButton(onClick = { menu = true }, modifier = Modifier.testTag("wdMute:$ship")) { Text("Mute…") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Mute 30m") }, onClick = { menu = false; onMute(null, 30) })
                            DropdownMenuItem(text = { Text("Mute 2h") }, onClick = { menu = false; onMute(null, 120) })
                            DropdownMenuItem(text = { Text("Mute until unmuted") }, onClick = { menu = false; onMute(null, null) })
                        }
                    }
                }
            }
        }
        w.checks.forEach { c ->
            WatchdogCheckRow(ship, c, onMute, onUnmute)
        }
    }
}

@Composable
private fun WatchdogCheckRow(
    ship: String,
    c: WatchdogCheck,
    onMute: ((check: String?, minutes: Int?) -> Unit)?,
    onUnmute: ((check: String?) -> Unit)?,
) {
    val level = when (c.status) {
        "ok" -> HealthLevel.Green
        "warn" -> HealthLevel.Amber
        "fail" -> HealthLevel.Red
        else -> HealthLevel.Unknown
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("wdCheck:$ship:${c.id}"),
    ) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(healthColor(level)))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            val lat = c.latencyMs?.let { " · ${it}ms" }.orEmpty()
            val muteSuffix = if (c.muted) " · muted" else ""
            Text(
                "${c.name}: ${c.detail.ifBlank { c.status }}$lat$muteSuffix",
                style = MaterialTheme.typography.labelSmall,
                color = if (c.status == "ok") MaterialTheme.colorScheme.onSurface else healthColor(level),
            )
        }
        if (onMute != null && onUnmute != null) {
            if (c.muted) {
                TextButton(onClick = { onUnmute(c.id) }, modifier = Modifier.testTag("wdUnmute:$ship:${c.id}")) { Text("Unmute") }
            } else {
                var menu by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { menu = true }, modifier = Modifier.testTag("wdMute:$ship:${c.id}")) { Text("Mute") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("30m") }, onClick = { menu = false; onMute(c.id, 30) })
                        DropdownMenuItem(text = { Text("2h") }, onClick = { menu = false; onMute(c.id, 120) })
                        DropdownMenuItem(text = { Text("Until unmuted") }, onClick = { menu = false; onMute(c.id, null) })
                    }
                }
            }
        }
    }
}

/** What the Machines screen needs to show and change owners, and to copy between ships (protocol 21). */
class OwnersUi(
    /** This ship's own owners and members. */
    val selfOwners: Ownership?,
    /** Add or remove [ship] as an owner of [host], or of this ship's own machine when host is null. */
    val onSetOwner: (host: String?, ship: String, owner: Boolean) -> Unit,
    /** Wait for a copy from [ship]. */
    val onAcceptCopy: (String) -> Unit,
    /** Send a copy to [ship]. */
    val onCopyTo: (String) -> Unit,
)

/**
 * A machine's owners and members. An owner of the machine sees a way to
 * remove each owner but the machine's own ship, and to add one. A member
 * sees the same lines with those disabled, and why.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun OwnersBlock(ship: String, o: Ownership, canChange: Boolean, onSetOwner: ((String, Boolean) -> Unit)?) {
    var adding by remember { mutableStateOf(false) }
    Column(Modifier.padding(start = 24.dp, top = 4.dp).testTag("owners:$ship")) {
        ownersLine("Owners", o.owners)?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, modifier = Modifier.testTag("ownersLine:$ship"))
        }
        ownersLine("Members", o.members)?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("membersLine:$ship"))
        }
        if (onSetOwner != null) {
            androidx.compose.foundation.layout.FlowRow {
                removableOwners(ship, o).forEach { who ->
                    TextButton(onClick = { onSetOwner(who, false) }, enabled = canChange,
                        modifier = Modifier.testTag("disown:$ship:$who")) { Text("Remove owner $who") }
                }
                TextButton(onClick = { adding = true }, enabled = canChange, modifier = Modifier.testTag("addOwner:$ship")) { Text("Add owner…") }
            }
            if (!canChange) Text(OWNER_ONLY_REASON, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("ownerOnly:$ship"))
        }
    }
    if (adding) ShipDialog(
        title = "Add an owner of $ship",
        help = "An owner can log in accounts, add connections, change harness settings, force updates and change owners. " +
            "The ship is also allowed to run sessions there.",
        confirm = "Add", tag = "addOwnerDialog",
        valid = { canAddOwner(it, o) },
        onConfirm = { who -> adding = false; onSetOwner?.invoke(who, true) },
        onDismiss = { adding = false },
    )
}

/** A dialog that asks for one ship name. */
@Composable
private fun ShipDialog(
    title: String, help: String, confirm: String, tag: String,
    valid: (String) -> Boolean = { it.trim().startsWith("~") && it.trim().length > 1 },
    onConfirm: (String) -> Unit, onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(help, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(text, { text = it }, label = { Text("~ship") }, singleLine = true,
                    modifier = Modifier.padding(top = 8.dp).testTag("$tag:field"))
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text.trim()) }, enabled = valid(text), modifier = Modifier.testTag("$tag:confirm")) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
