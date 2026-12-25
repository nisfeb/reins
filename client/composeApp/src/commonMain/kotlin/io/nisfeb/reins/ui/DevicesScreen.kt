package io.nisfeb.reins.ui

import androidx.compose.foundation.background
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
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.ui.platform.testTag
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import io.nisfeb.reins.reins.StatusTone
import io.nisfeb.reins.reins.DISK_AMBER_MB
import io.nisfeb.reins.reins.DISK_RED_MB
import io.nisfeb.reins.reins.FleetPlan
import io.nisfeb.reins.reins.StepState
import io.nisfeb.reins.reins.UpdateMode
import io.nisfeb.reins.reins.fleetSummary
import io.nisfeb.reins.reins.gb
import io.nisfeb.reins.reins.shortShip
import io.nisfeb.reins.ui.theme.toneColor
import io.nisfeb.reins.ui.theme.toneFill
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import kotlinx.coroutines.delay

/** One machine's harness update: how many turns it would interrupt, why Force is off (null when it is not), and the start. */
class UpdateOffer(val working: Int, val forceBlocked: String?, val start: (UpdateMode) -> Unit)

/** The run that updates every machine in turn, each once its sessions are quiet. */
class FleetUi(val plan: FleetPlan, val steps: List<Pair<String, StepState>>, val running: Boolean, val onStart: () -> Unit)

/**
 * The machines page's body: what there is to update, then a card per machine
 * (our own first). Polls [onRefresh] every 10s while shown.
 */
@Composable
fun DevicesScreen(
    ourPatp: String,
    devices: List<Device>,
    localAgents: List<AgentDesc>?,
    onRefresh: () -> Unit,
    /** Opens a machine's harness settings. */
    onHarnessSettings: (String) -> Unit,
    /** A note across the top, e.g. a shared image waiting for a session. */
    banner: String? = null,
    /** This ship's own machine health, for the "this machine" row. */
    selfHealth: Health? = null,
    /** Each machine's health history (about a day) by ship, for its sparklines. */
    history: Map<String, List<Sample>> = emptyMap(),
    /** This ship's harness version, for the "this machine" row. */
    selfHarness: HarnessVersion? = null,
    /** "client 0.2.0 · ship protocol 9", shown under the cards. */
    versionLine: String? = null,
    /** Version mismatches; a non-empty list is said on the update card. */
    versionWarnings: List<String> = emptyList(),
    /** A newer client release, offered on the update card; null when none. */
    appUpdate: io.nisfeb.reins.reins.AppRelease? = null,
    /** Updating every machine; null offers none. */
    fleet: FleetUi? = null,
    /** Updating one machine's harness; null where it cannot update itself. */
    updateOf: (String) -> UpdateOffer? = { null },
    /** How many sessions run on a machine. */
    sessionsOn: (String) -> Int = { 0 },
    /** A machine's Claude spend against its daily cost cap ("$1.23 of $5.00 today"); null without one. */
    capsOf: (String) -> String? = { null },
    /** A machine's P2 threshold crossings (disk/RAM/Claude usage), for its loud marker; empty when none. */
    alertsOf: (String) -> List<HealthAlert> = { emptyList() },
    /** A machine's harness notes (a restart pending, a release it is behind); empty when none. */
    harnessNotesOf: (String) -> List<String> = { emptyList() },
    /** Opens Free up space for a machine; null where its harness does not offer it. */
    freeSpaceOf: (String) -> (() -> Unit)? = { null },
    /** Moves every Claude session running on a machine to another; null where that cannot be offered. */
    moveAllOf: (String) -> (() -> Unit)? = { null },
    /** This ship's own machine state (it can be paused); a device's is on its row. */
    selfState: MachineState = MachineState.Active,
    /** Pauses, resumes or drains a machine, or opens its drain checklist; null offers none of it. */
    onMachineAction: ((String, MachineAction) -> Unit)? = null,
    /** Who owns each machine, and the pokes that change it or copy between ships (protocol 21); null offers none. */
    owners: OwnersUi? = null,
    /** Fleet watchdog status per ship (protocol 22); empty on older desks. */
    watchdog: Map<String, WatchdogHost> = emptyMap(),
    /** Mute a host or check for [minutes] (null = until unmuted). */
    onMuteWatchdog: ((ship: String, check: String?, minutes: Int?) -> Unit)? = null,
    /** Unmute a host or check. */
    onUnmuteWatchdog: ((ship: String, check: String?) -> Unit)? = null,
) {
    // Refresh on entry and poll every 10s while this screen is composed.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            onRefresh()
            delay(10_000)
        }
    }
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
    // projects, schedules and connections move ship to ship: the receiver arms it, then the sender approves
    var copying by remember { mutableStateOf<Boolean?>(null) }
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
    val now = System.currentTimeMillis() / 1000
    val steps = fleet?.steps.orEmpty().toMap()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(if (isDesktopWorkspace) 20.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        banner?.let { item(key = "banner") { PageNote(it, modifier = Modifier.widthIn(max = PAGE_WIDTH)) } }
        if (showsUpdateCard(fleet, appUpdate, versionWarnings)) item(key = "update") { UpdateCard(fleet, appUpdate, versionWarnings) }
        item(key = ourPatp) {
            val harness = if (localAgents != null) "up" else "unknown"
            MachineCard(
                ship = ourPatp, detail = "this machine", harness = harness, health = selfHealth, version = selfHarness,
                history = history[ourPatp].orEmpty(), status = healthStatus(true, harness, selfHealth, now),
                sessions = sessionsOn(ourPatp), step = null, update = updateOf(ourPatp),
                caps = capsOf(ourPatp), alerts = alertsOf(ourPatp), notes = harnessNotesOf(ourPatp),
                onHarnessSettings = { onHarnessSettings(ourPatp) },
                onFreeSpace = freeSpaceOf(ourPatp), onMoveAll = moveAllOf(ourPatp),
                state = selfState, actions = machineActions(selfState, self = true), onAction = act?.let { f -> { a -> f(ourPatp, a) } },
                ownership = owners?.selfOwners, canChangeOwners = true,
                onSetOwner = owners?.let { u -> { ship, on -> u.onSetOwner(null, ship, on) } },
                onCopy = if (owners != null) { { copying = it } } else null,
            )
        }
        items(devices.filter { it.ship != ourPatp }, key = { it.ship }) { d ->
            val w = watchdog[d.ship]
            MachineCard(
                ship = d.ship, detail = w?.name?.takeIf { it.isNotBlank() && it != d.ship }, harness = d.harness, health = d.health,
                version = d.harnessVersion, history = history[d.ship].orEmpty(),
                status = watchdogHealthStatus(d.online, d.harness, d.health, w, now),
                sessions = sessionsOn(d.ship), step = steps[d.ship], update = updateOf(d.ship),
                caps = capsOf(d.ship), alerts = alertsOf(d.ship), notes = harnessNotesOf(d.ship),
                onHarnessSettings = { onHarnessSettings(d.ship) },
                onFreeSpace = if (d.isWatcher) null else freeSpaceOf(d.ship),
                onMoveAll = if (d.isWatcher) null else moveAllOf(d.ship),
                state = d.state, actions = machineActions(d.state), onAction = act?.let { f -> { a -> f(d.ship, a) } },
                ownership = d.owners, canChangeOwners = weOwn(ourPatp, d.ship, d.owners),
                onSetOwner = owners?.let { u -> { ship, on -> u.onSetOwner(d.ship, ship, on) } },
                isWatcher = d.isWatcher || w?.isWatcher == true,
                watchdog = w,
                onMuteWatchdog = onMuteWatchdog?.let { f -> { chk, mins -> f(d.ship, chk, mins) } },
                onUnmuteWatchdog = onUnmuteWatchdog?.let { f -> { chk -> f(d.ship, chk) } },
            )
        }
        // none in the cluster yet: say so, and how to add one, rather than a blank list
        if (devices.isEmpty()) item(key = "none") {
            Column(Modifier.widthIn(max = PAGE_WIDTH).padding(vertical = 14.dp)) {
                Text("No other machines yet", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Add machine sets up a new one with one command, or adds a ship that already runs reins.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        versionLine?.let {
            item(key = "versions") { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

private fun showsUpdateCard(fleet: FleetUi?, app: io.nisfeb.reins.reins.AppRelease?, warnings: List<String>): Boolean =
    app != null || warnings.isNotEmpty() || fleet != null && (fleet.steps.isNotEmpty() || fleet.plan.machines.any { it.behind != null })

/** "1 of 2 machines still runs 0.2.113." from the machines that are behind; null when none is. */
fun behindLine(plan: FleetPlan): String? {
    val behind = plan.machines.filter { it.behind != null }
    if (behind.isEmpty()) return null
    val versions = behind.mapNotNull { it.version }.distinct()
    val runs = if (behind.size == 1) "runs" else "run"
    return "${behind.size} of ${plan.machines.size} ${if (plan.machines.size == 1) "machine" else "machines"} still $runs " +
        (versions.singleOrNull() ?: "older versions") + "."
}

/** Everything there is to update, in one card: this app, the machines behind, and how a run is going. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun UpdateCard(fleet: FleetUi?, app: io.nisfeb.reins.reins.AppRelease?, warnings: List<String>) {
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    val behind = fleet?.let { behindLine(it.plan) }
    val steps = fleet?.steps.orEmpty()
    val finished = steps.isNotEmpty() && fleet?.running == false
    Panel(Modifier.widthIn(max = PAGE_WIDTH).testTag("updateCard"), tone = if (warnings.isNotEmpty()) StatusTone.Attention else null) {
        androidx.compose.foundation.layout.FlowRow(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).widthIn(min = 200.dp)) {
                val newest = app?.tag?.removePrefix("v") ?: io.nisfeb.reins.reins.CLIENT_VERSION
                Text(
                    when {
                        fleet?.running == true -> "Updating the machines"
                        app != null || behind != null -> "reins $newest is ready"
                        warnings.isNotEmpty() -> "Update needed"
                        else -> "Update finished"
                    },
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                )
                val lines = listOfNotNull(
                    app?.let { "This app runs ${io.nisfeb.reins.reins.CLIENT_VERSION}." },
                    behind.takeIf { steps.isEmpty() },
                    fleetSummary(steps).takeIf { finished },
                    "Each one restarts once its sessions are quiet.".takeIf { fleet?.running == true },
                ) + warnings
                lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            app?.let { OutlinedButton({ runCatching { uri.openUri(it.url) } }) { Text("Get the app") } }
            if (fleet != null && !fleet.running && (behind != null || finished)) {
                Button(fleet.onStart) { Text(if (finished) "Update again" else "Update when quiet") }
            }
        }
    }
}

/** Where a machine's step of an update run stands, in words, and whether it went wrong. [behind]: it still lacks the release. */
fun stepLine(step: StepState, behind: Boolean): Pair<String, Boolean> = when (step) {
    StepState.Waiting -> "Waiting its turn to update" to false
    is StepState.Updating -> "Updating…" to false
    is StepState.Restarting -> "Restarting" + (step.target?.let { " onto $it" } ?: "") + "…" to false
    StepState.Done -> "Updated" to false
    StepState.UpToDate ->
        if (!behind) "Already up to date" to false
        else "Nothing newer on its git origin, which is behind the release: push the release there, then update again" to true
    is StepState.Pending -> "Updates when its sessions are quiet: ${step.why.removePrefix("update ready; ").removePrefix("update merged; ")}" to false
    is StepState.Failed -> "Update failed: ${step.why}" to true
    is StepState.Skipped -> "Not updated: ${step.why}" to false
}

/** What a machine's card says under its name: what is wrong with it, else that all is well. */
private fun machineLine(harness: String, status: HealthStatus, alerts: List<HealthAlert>, notes: List<String>, isWatcher: Boolean): String {
    val wrong = (alerts.map { it.label } + status.reasons.takeIf { status.level != HealthLevel.Unknown }.orEmpty() + notes).distinct()
    return when {
        // the disk line under it has the number
        wrong.isNotEmpty() -> wrong.map { if (it.startsWith("disk ")) "Disk is nearly full" else it }.distinct()
            .joinToString(". ") { it.replaceFirstChar(Char::uppercase) }
        status.level == HealthLevel.Unknown && harness != "up" -> "Its harness has not reported yet"
        isWatcher -> "Watching"
        status.level == HealthLevel.Unknown -> "Running, no health report yet"
        else -> "Up to date"
    }
}

private fun toneOf(level: HealthLevel): StatusTone = when (level) {
    HealthLevel.Green -> StatusTone.Working
    HealthLevel.Amber -> StatusTone.Attention
    HealthLevel.Red -> StatusTone.Error
    HealthLevel.Unknown -> StatusTone.Quiet
}

/** Health in a dot. A healthy machine's stays still, unlike a session at work. */
@Composable
private fun HealthDot(level: HealthLevel, modifier: Modifier = Modifier) =
    if (level == HealthLevel.Green) Box(modifier.size(8.dp).background(toneFill(StatusTone.Working), androidx.compose.foundation.shape.CircleShape))
    else StatusDot(toneOf(level), modifier)

/**
 * A machine: its health dot, name, load and version, one sentence on how it
 * is and its free disk. Details unfolds the rest, and the ⋯ menu holds what
 * can be done to it.
 */
@Composable
private fun MachineCard(
    ship: String, detail: String?, harness: String, health: Health?, status: HealthStatus,
    sessions: Int,
    /** Its place in an update run; null outside one. */
    step: StepState?,
    update: UpdateOffer?,
    version: HarnessVersion?,
    caps: String?,
    history: List<Sample>,
    alerts: List<HealthAlert>,
    notes: List<String>,
    onHarnessSettings: () -> Unit,
    onFreeSpace: (() -> Unit)?,
    onMoveAll: (() -> Unit)?,
    state: MachineState,
    /** What its state offers (pause, resume, drain, the checklist); shown only with [onAction]. */
    actions: List<MachineAction>,
    onAction: ((MachineAction) -> Unit)?,
    /** Who owns it (protocol 21); nothing is shown from an older desk. */
    ownership: Ownership?,
    /** Whether this ship owns the machine: only an owner adds or removes owners. */
    canChangeOwners: Boolean,
    onSetOwner: ((String, Boolean) -> Unit)?,
    /** Copy records to (true) or from another ship; only our own machine offers it. */
    onCopy: ((sending: Boolean) -> Unit)? = null,
    isWatcher: Boolean = false,
    watchdog: WatchdogHost? = null,
    onMuteWatchdog: ((check: String?, minutes: Int?) -> Unit)? = null,
    onUnmuteWatchdog: ((check: String?) -> Unit)? = null,
) {
    var open by androidx.compose.runtime.saveable.rememberSaveable(ship) { mutableStateOf(false) }
    var confirmUpdate by remember { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodySmall
    val behind = notes.any { it.startsWith("Behind release") }
    val said = step?.let { stepLine(it, behind) }
    val tone = when {
        said?.second == true || alerts.isNotEmpty() -> StatusTone.Error
        notes.isNotEmpty() && status.level != HealthLevel.Red -> StatusTone.Attention
        else -> toneOf(status.level)
    }
    Panel(Modifier.widthIn(max = PAGE_WIDTH).testTag("machine:$ship"), tone = tone) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HealthDot(status.level, Modifier.semantics { contentDescription = "health ${status.level.name.lowercase()}" })
            OneLine(shortShip(ship), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            OneLine(
                listOfNotNull(detail, if (sessions == 1) "1 session" else if (sessions > 0) "$sessions sessions" else null, version?.let { "reins ${it.version}" })
                    .joinToString(", "),
                Modifier.weight(1f), style = small, color = muted,
            )
            if (isWatcher) TonePill("watcher-only", StatusTone.Quiet, Modifier.testTag("role:$ship"))
            if (state != MachineState.Active) TonePill(state.label, StatusTone.Attention, Modifier.testTag("state:$ship"))
            // behind, or its new code waits for a restart: the update is one press away
            if (update != null && notes.isNotEmpty() && step == null) OutlinedButton({ confirmUpdate = true }, Modifier.testTag("update:$ship"),
                contentPadding = PaddingValues(horizontal = 12.dp)) {
                Icon(UpgradeGlyph, null, Modifier.padding(end = 6.dp).size(15.dp))
                Text("Update")
            }
            MachineMenu(ship, update?.let { { confirmUpdate = true } }, onHarnessSettings.takeUnless { isWatcher }, onFreeSpace, onMoveAll,
                actions.takeIf { onAction != null }.orEmpty(), onAction ?: {}, onCopy)
        }
        Column(Modifier.padding(start = 16.dp)) {
            Text(
                said?.first ?: machineLine(harness, status, alerts, notes, isWatcher), style = small,
                color = if (tone == StatusTone.Error) toneColor(tone) else muted,
                modifier = Modifier.semantics { if (alerts.isNotEmpty()) contentDescription = "health alert: " + alerts.joinToString { it.label } },
            )
            health?.let { DiskLine(it, history) }
            TextButton({ open = !open }, Modifier.offset(x = (-12).dp).testTag("details:$ship")) { Text(if (open) "Hide details" else "Details") }
            if (open) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (shortShip(ship) != ship) Text(ship, style = small, color = muted)
                health?.let {
                    Text(healthLine(it), style = MaterialTheme.typography.labelSmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace))
                }
                HistorySparks(history)
                version?.let { Text("harness ${it.version} ${it.sha} · protocol ${it.protocol}", style = small, color = muted) }
                // the machine's Claude spend against its daily cost cap
                caps?.let { Text(it, style = small) }
                watchdog?.let { WatchdogBlock(ship, it, onMuteWatchdog, onUnmuteWatchdog) }
                ownership?.let { OwnersBlock(ship, it, canChangeOwners, onSetOwner) }
            }
        }
    }
    if (confirmUpdate && update != null) UpdateHarnessDialog(ship, update) { confirmUpdate = false }
}

/**
 * The free disk, with its last day. The wire has no disk size, so this is
 * space left, never a share of the whole.
 */
@Composable
private fun DiskLine(h: Health, history: List<Sample>) {
    val tone = when {
        h.diskFreeMb < DISK_RED_MB -> StatusTone.Error
        h.diskFreeMb < DISK_AMBER_MB -> StatusTone.Attention
        else -> StatusTone.Working
    }
    Row(Modifier.padding(top = 8.dp).widthIn(max = 420.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Disk", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val disk = history.map { it.diskFreeMb }
        if (disk.size >= 2) Sparkline(disk, Modifier.weight(1f).height(16.dp).semantics { contentDescription = "disk today" }, toneFill(tone))
        Text("${gb(h.diskFreeMb)} free", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
            color = if (tone == StatusTone.Working) MaterialTheme.colorScheme.onSurface else toneColor(tone))
    }
}

/** What can be done to a machine. */
@Composable
private fun MachineMenu(
    ship: String, onUpdate: (() -> Unit)?, onSettings: (() -> Unit)?, onFreeSpace: (() -> Unit)?, onMoveAll: (() -> Unit)?,
    actions: List<MachineAction>, onAction: (MachineAction) -> Unit, onCopy: ((Boolean) -> Unit)?,
) {
    var open by remember { mutableStateOf(false) }
    if (listOf(onUpdate, onSettings, onFreeSpace, onMoveAll, onCopy).all { it == null } && actions.isEmpty()) return
    Box {
        BarIcon(MoreHorizGlyph, "More for ${shortShip(ship)}") { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            @Composable
            fun entry(label: String, tag: String, go: () -> Unit) =
                DropdownMenuItem(text = { Text(label) }, onClick = { open = false; go() }, modifier = Modifier.testTag(tag))
            onSettings?.let { entry("Harness settings", "harnessSettings:$ship", it) }
            onUpdate?.let { entry("Update harness", "updateHarness:$ship", it) }
            onFreeSpace?.let { entry("Free up space", "freeSpace:$ship", it) }
            onMoveAll?.let { entry("Move all sessions to…", "moveAll:$ship", it) }
            onCopy?.let { copy ->
                entry("Copy from ship…", "copyFrom") { copy(false) }
                entry("Copy to ship…", "copyTo") { copy(true) }
            }
            actions.forEach { a -> entry(a.label, "${a.tag}:$ship") { onAction(a) } }
        }
    }
}

/** Asks before updating a machine's harness: now, or with sessions at work once they are quiet, or by force. */
@Composable
fun UpdateHarnessDialog(ship: String, offer: UpdateOffer, onDismiss: () -> Unit) {
    val name = shortShip(ship)
    val working = offer.working
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Update harness on $name?") },
        text = {
            Text(
                if (working > 0) {
                    "$working session${if (working == 1) " is" else "s are"} working on $name. " +
                        "When idle gets the update ready and restarts its harness once none works " +
                        "(it gives up after 2 hours). Messages to idle sessions are held until then, " +
                        "for 30 minutes at most. Force restarts it now and ends them."
                } else {
                    "Pulls origin master (fast-forward only) and restarts the harness on $name."
                } + (if (working > 0 && offer.forceBlocked != null) "\n\nForce: ${offer.forceBlocked}" else ""),
            )
        },
        confirmButton = {
            TextButton(onClick = { onDismiss(); offer.start(if (working > 0) UpdateMode.WhenIdle else UpdateMode.Plain) }, modifier = Modifier.testTag("confirmUpdate")) {
                Text(if (working > 0) "When idle" else "Update")
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                if (working > 0) TextButton(onClick = { onDismiss(); offer.start(UpdateMode.Force) },
                    enabled = offer.forceBlocked == null, modifier = Modifier.testTag("forceUpdate")) { Text("Force") }
            }
        },
    )
}

/** A machine's last day of disk, memory and Claude usage as small sparklines; nothing without history. */
@Composable
private fun HistorySparks(history: List<Sample>) {
    val series = sparkSeries(history)
    if (series.isEmpty()) return
    Row(
        modifier = Modifier,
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
private fun Sparkline(values: List<Long>, modifier: Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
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


@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun WatchdogBlock(
    ship: String,
    w: WatchdogHost,
    onMute: ((check: String?, minutes: Int?) -> Unit)?,
    onUnmute: ((check: String?) -> Unit)?,
) {
    val now = System.currentTimeMillis() / 1000
    Column(Modifier.testTag("watchdog:$ship")) {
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
        HealthDot(level)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            val lat = c.latencyMs?.let { " · ${it}ms" }.orEmpty()
            val muteSuffix = if (c.muted) " · muted" else ""
            Text(
                "${c.name}: ${c.detail.ifBlank { c.status }}$lat$muteSuffix",
                style = MaterialTheme.typography.labelSmall,
                color = if (c.status == "ok") MaterialTheme.colorScheme.onSurface else toneColor(toneOf(level)),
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
    Column(Modifier.testTag("owners:$ship")) {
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
    AlertDialog(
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
