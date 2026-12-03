package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.StatusTone
import io.nisfeb.reins.reins.modelLabel
import io.nisfeb.reins.ui.theme.Radii
import io.nisfeb.reins.ui.theme.tint
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.BoardCard
import io.nisfeb.reins.reins.BoardColumn
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MODELS
import io.nisfeb.reins.reins.MachineState
import io.nisfeb.reins.reins.heldMachineNotes
import io.nisfeb.reins.reins.heldText
import io.nisfeb.reins.reins.placeableMachines
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.reins.TaskHost
import io.nisfeb.reins.reins.canShowChanges
import io.nisfeb.reins.reins.drSeconds
import io.nisfeb.reins.reins.firstColumn
import io.nisfeb.reins.reins.isLive
import io.nisfeb.reins.reins.nextRunAt
import io.nisfeb.reins.reins.nextTickAt
import io.nisfeb.reins.reins.shortShip
import io.nisfeb.reins.reins.taskBoard
import io.nisfeb.reins.reins.taskGroups

/** A task's status as a terminal glyph: open ○, parked ‖, done ✓, cancelled ✗. */
fun taskGlyph(status: String): String = when (status) {
    "open" -> "○"
    "parked" -> "‖"
    "done" -> "✓"
    "cancelled" -> "✗"
    else -> "?"
}

/**
 * A task's run times in a line: "last run 12 min ago · next run in 18 min". Never
 * run reads "never run"; an open task without a schedule "not scheduled";
 * a finished one shows only its last run.
 */
fun taskTimes(now: Long, lastRun: Long?, nextRun: Long?, open: Boolean): String {
    // a run a little ahead of this device's clock (the ship's runs fast) just happened
    val last = lastRun?.let { "last run ${relativeTime(now, minOf(it, now))}" } ?: "never run"
    if (!open) return last
    val next = when {
        nextRun == null -> "not scheduled"
        nextRun <= now + 30 -> "due now"
        else -> "next run ${relativeTime(now, nextRun)}"
    }
    return "$last · $next"
}

/**
 * The same run times as clock times, for the long press or hover: "last
 * run 2027-01-15 08:00 · next run …"; null when there is no time to show.
 */
fun taskClockTimes(lastRun: Long?, nextRun: Long?, open: Boolean): String? {
    val parts = listOfNotNull(
        lastRun?.let { "last run ${clockTime(it)}" },
        nextRun?.takeIf { open }?.let { "next run ${clockTime(it)}" },
    )
    return parts.joinToString(" · ").ifEmpty { null }
}

/** How long a card has stood in its column, as its corner says: "review 12m"; just the column when not known. */
fun columnAge(column: BoardColumn, now: Long, since: Long?): String =
    listOf(column.label.lowercase(), since?.let { relativeAge(now, minOf(it, now)) }.orEmpty())
        .filter { it.isNotEmpty() }.joinToString(" ")

/** What the board shows beside itself: nothing, the new-task form, or the task host's settings. */
private enum class BoardPanel { None, NewTask, Host }

/**
 * The cluster task board, styled like the session screen's terminal (in the
 * brand's amber on navy): monospace, dense cards, machines by their short
 * names. Stateless like the other screens: it takes the task map plus the
 * device/inventory data the add-form pickers need, and a bag of callbacks
 * bound to the store actions.
 *
 * Each task is a card in the column [taskBoard] derives for it from its
 * bound session: Parked, Queued, Working, Needs you, Review, Done. Wide, the
 * columns sit side by side; narrow, one shows at a time, picked from a row
 * of chips. A card's actions follow its column, the rest under its "⋯".
 * "+ New task" opens the add form, which composes an [Assignee] from the
 * device/agent/model pickers and calls [onAdd]; the gear opens the
 * task-host control, which designates the host and dispatch tick.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(
    tasks: Map<String, Task>,
    devices: List<Device>,
    inventoryByShip: Map<String, List<AgentDesc>>,
    taskHost: TaskHost?,
    tasksError: String?,
    ourPatp: String,
    onAdd: (project: String, item: String, assignee: Assignee, cwd: String) -> Unit,
    onMarkDone: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDelete: (String) -> Unit,
    /** Set a task aside, and open a parked one again. */
    onPark: (String) -> Unit = {},
    onResume: (String) -> Unit = {},
    onSetTaskHost: (String?) -> Unit,
    onSetTick: (String?) -> Unit,
    /** Opens the feature requests; null hides the action. */
    onOpenRequests: (() -> Unit)? = null,
    onBack: () -> Unit,
    /** Projects and their checkouts per machine, for the project picker and the working directory. */
    dispatch: Dispatch? = null,
    /** When each project was last started here, unix seconds, for recency order. */
    lastUsed: Map<String, Long> = emptyMap(),
    /** The sessions this ship knows, for each task's column and its session actions. */
    sessions: Map<Sid, SessionSummary> = emptyMap(),
    /** Open a task's bound session on its host. */
    onOpenSession: (Sid, String) -> Unit = { _, _ -> },
    /** Run an open task now. */
    onRunNow: (String) -> Unit = {},
    /** Move the run times on every half minute (the app); off by default so tests stay idle. */
    liveClock: Boolean = false,
    /** Now, in unix seconds; a test fixes it. */
    clock: () -> Long = { System.currentTimeMillis() / 1000 },
    /** Whether a session waits on the user here (a pending permission or question). */
    waiting: (Sid) -> Boolean = { false },
    /** The last lines a session wrote, where this client has them. */
    preview: (Sid) -> String? = { null },
    /** Open a session's Changes panel (sid, host); null offers none. */
    onOpenChanges: ((Sid, String) -> Unit)? = null,
    /** This ship's own machine state (it can be paused); a device's is on its row. */
    selfState: MachineState = MachineState.Active,
) {
    val deviceOptions = listOf(ourPatp) + devices.map { it.ship }
    // a new task goes only to an active machine; the rest are named with why
    val placeable = placeableMachines(ourPatp, selfState, devices)
    val heldNotes = heldMachineNotes(ourPatp, selfState, devices)
    // the clock the run times count from, moving on its own
    var now by remember { mutableStateOf(clock()) }
    LaunchedEffect(liveClock) {
        while (liveClock) { kotlinx.coroutines.delay(30_000); now = clock() }
    }
    val tickSecs = drSeconds(taskHost?.tick)
    val nextTick = nextTickAt(taskHost?.nextTick, tickSecs, now)
    val open = tasks.values.count { it.status == "open" }
    var panel by remember { mutableStateOf(BoardPanel.None) }
    val toggle = { p: BoardPanel -> panel = if (panel == p) BoardPanel.None else p }
    // the group of projects shown; null is all (as the session list's chips)
    var groupPick by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val groups = taskGroups(tasks.values)
    val group = groupPick?.takeIf { it in groups }
    val board = taskBoard(tasks.values, sessions, waiting, preview, group)
    // narrow: the column shown, kept while the form takes the board's place
    var columnPick by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }

    Scaffold(
        containerColor = TermBg,
        topBar = {
            ReinsTopBar(
                title = {
                    Column {
                        OneLine("Tasks", style = MaterialTheme.typography.titleMedium)
                        OneLine("$open open · ${tasks.size} total", style = MaterialTheme.typography.labelSmall, color = TermDim)
                    }
                },
                navigationIcon = { BackIcon(onClick = onBack) },
                actions = {
                    TextButton(onClick = { toggle(BoardPanel.NewTask) }) { Text("+ New task") }
                    // the host and its tick: set once, so kept off the board
                    IconTooltip("Task host") {
                        TextButton(
                            onClick = { toggle(BoardPanel.Host) },
                            modifier = Modifier.semantics { contentDescription = "Task host settings" },
                        ) { Text("⚙") }
                    }
                    // feature requests: written now, started later, queued per app
                    onOpenRequests?.let { TextButton(onClick = it) { Text("Requests") } }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imeAbove(padding).background(TermBg)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                if (tasksError != null) {
                    Text(
                        "! $tasksError — reconnecting…",
                        style = MaterialTheme.typography.bodySmall,
                        color = TermRemove,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    )
                }
                Box(Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp)) {
                    TaskHostLine(taskHost, nextTick?.let { if (it <= now + 30) "now" else relativeAge(it, now) })
                }
            }
            if (groups.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceChip(selected = group == null, onClick = { groupPick = null }, label = { Text("All") })
                    groups.forEach { g ->
                        ChoiceChip(selected = group == g, onClick = { groupPick = if (group == g) null else g },
                            label = { Text(g) })
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val narrow = maxWidth < NARROW_SCREEN
                val side: @Composable (Modifier) -> Unit = { m ->
                    Column(m.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (panel == BoardPanel.NewTask) "New task" else "Task host",
                                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Act("Close", TermDim) { panel = BoardPanel.None }
                        }
                        if (panel == BoardPanel.NewTask) AddTaskForm(
                            deviceOptions = placeable,
                            heldNotes = heldNotes,
                            inventoryByShip = inventoryByShip,
                            dispatch = dispatch,
                            lastUsed = lastUsed,
                            // added: back to the board, where its card now stands
                            onAdd = { p, i, a, c -> onAdd(p, i, a, c); panel = BoardPanel.None },
                        ) else TaskHostControl(
                            taskHost = taskHost,
                            deviceOptions = deviceOptions,
                            onSetTaskHost = onSetTaskHost,
                            onSetTick = onSetTick,
                        )
                    }
                }
                val card: @Composable (BoardCard) -> Unit = { c ->
                    val t = c.task
                    val host = c.session?.host ?: t.assignee.device
                    val nextRun = nextRunAt(t.lastRun, tickSecs, nextTick)
                    TaskCard(
                        card = c,
                        age = columnAge(c.column, now, c.since),
                        times = taskTimes(now, t.lastRun, nextRun, t.status == "open"),
                        clockTimes = taskClockTimes(t.lastRun, nextRun, t.status == "open"),
                        resultWhen = t.result?.let { relativeTime(now, minOf(it.at, now)) },
                        onOpenSession = c.opens?.let { sid -> { onOpenSession(sid, host) } },
                        // the session's commits and diffs, where its machine's harness can show them
                        onOpenChanges = onOpenChanges?.takeIf {
                            c.session != null && c.session.agentId == "claude-code" && c.session.cwd.isNotBlank() &&
                                canShowChanges(inventoryByShip[c.session.host])
                        }?.let { f -> { f(c.session!!.sid, c.session.host) } },
                        onRunNow = { onRunNow(t.id) },
                        onMarkDone = { onMarkDone(t.id) },
                        onCancel = { onCancel(t.id) },
                        onPark = { onPark(t.id) },
                        onResume = { onResume(t.id) },
                        onDelete = { onDelete(t.id) },
                    )
                }
                when {
                    // a phone has no room for both: the panel takes the board's place
                    narrow && panel != BoardPanel.None -> side(Modifier.fillMaxSize())
                    narrow -> NarrowBoard(board, tasks.isEmpty(), columnPick, { columnPick = it }, card)
                    else -> Row(Modifier.fillMaxSize()) {
                        if (panel != BoardPanel.None) {
                            side(Modifier.width(360.dp).fillMaxHeight())
                        }
                        if (tasks.isEmpty()) Text("No tasks yet", color = TermDim, style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(16.dp))
                        else BoardColumn.entries.forEach { col ->
                            val cards = board[col].orEmpty()
                            // each column a rounded lane, one tonal step up from the page
                            Column(Modifier.weight(1f).fillMaxHeight().padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 8.dp)
                                .clip(Radii.lg).background(panelColor())) {
                                ColumnHeader(col, cards.size)
                                Box(Modifier.padding(horizontal = 6.dp)) { BoardList(col, cards, card) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A column's name in small caps and how many cards it holds, as a sidebar group's heading. */
@Composable
private fun ColumnHeader(col: BoardColumn, count: Int) {
    SectionHeader(col.label, count,
        Modifier.semantics(mergeDescendants = true) { contentDescription = "${col.label}: $count" },
        tone = columnTone(col).takeIf { col == BoardColumn.NeedsYou && count > 0 })
}

/** The status mark a column's cards carry: needs you asks, working spins, the rest are quiet. */
private fun columnTone(col: BoardColumn): StatusTone = when (col) {
    BoardColumn.NeedsYou -> StatusTone.Attention
    BoardColumn.Working -> StatusTone.Working
    BoardColumn.Done -> StatusTone.Done
    else -> StatusTone.Quiet
}

/** One column's cards, scrolling on their own. */
@Composable
private fun BoardList(col: BoardColumn, cards: List<BoardCard>, card: @Composable (BoardCard) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("board-${col.name}"),
        contentPadding = PaddingValues(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (cards.isEmpty()) item { Text("Nothing here", color = TermDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) }
        // cancelled ones sit last in Done, under their own muted heading
        val (cancelled, rest) = cards.partition { it.task.status == "cancelled" }
        items(rest, key = { it.task.id }) { card(it) }
        if (cancelled.isNotEmpty()) {
            item(key = "cancelled") {
                Text("cancelled · ${cancelled.size}", color = TermDim, style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(start = 4.dp, top = 6.dp))
            }
            items(cancelled, key = { it.task.id }) { card(it) }
        }
    }
}

/** The board on a phone: a chip per column with its count, and the picked one's cards. */
@Composable
private fun NarrowBoard(board: Map<BoardColumn, List<BoardCard>>, empty: Boolean, pick: String?, onPick: (String) -> Unit,
                        card: @Composable (BoardCard) -> Unit) {
    // the column shown: the pick, else the first that wants a look
    val col = BoardColumn.entries.firstOrNull { it.name == pick } ?: firstColumn(board)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BoardColumn.entries.forEach { c ->
                ChoiceChip(selected = c == col, onClick = { onPick(c.name) },
                    label = { Text("${c.label} ${board[c].orEmpty().size}") })
            }
        }
        if (empty) Text("No tasks yet", color = TermDim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
        else Box(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp)) { BoardList(col, board[col].orEmpty(), card) }
    }
}

/** A small text action in the terminal style. */
@Composable
private fun Act(label: String, color: androidx.compose.ui.graphics.Color = TermAccent, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
        modifier = Modifier.heightIn(min = 28.dp),
    ) { Text(label, color = color, style = MaterialTheme.typography.labelMedium) }
}

/**
 * A task's card: its project and how long it has stood in its column, the
 * item, who runs it, its run times, what its agent last said (or how its
 * session ended), and the actions its column offers.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TaskCard(
    card: BoardCard,
    age: String,
    times: String,
    /** The run times as clock times: shown on a long press, or on hover on desktop; null shows none. */
    clockTimes: String?,
    /** When its result came, as "12 min ago"; null without one. */
    resultWhen: String?,
    /** Opens its session (the bound one, else its result's); null when it has neither. */
    onOpenSession: (() -> Unit)?,
    onOpenChanges: (() -> Unit)?,
    onRunNow: () -> Unit,
    onMarkDone: () -> Unit,
    onCancel: () -> Unit,
    onPark: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit,
) {
    val task = card.task
    val a = task.assignee
    val live = task.status == "open"
    val asks = card.column == BoardColumn.NeedsYou
    val colors = MaterialTheme.colorScheme
    // a card that needs you is washed and edged in the accent, as its session's sidebar row is
    Column(
        modifier = Modifier.fillMaxWidth().clip(Radii.md)
            .background(if (asks) tint(colors.primary, 0.10f) else cardColor())
            .then(if (asks) Modifier.border(1.dp, colors.primary.copy(alpha = 0.5f), Radii.md) else Modifier)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AgentCapsule(a.agent)
            OneLine(task.project.ifBlank { "(no project)" }, color = if (live) colors.onSurface else TermDim,
                fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f)
                    .semantics { contentDescription = "${taskGlyph(task.status)} ${task.project}" })
            StatusDot(if (task.status == "cancelled") StatusTone.Done else columnTone(card.column))
        }
        Text(
            task.item,
            color = if (live) TermBright else TermDim,
            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
            maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            OneLine("${shortShip(a.device)} · ${modelLabel(a.model)}", style = MaterialTheme.typography.labelSmall, color = TermDim,
                modifier = Modifier.weight(1f))
            Text(age, color = if (asks) TermAccent else TermDim, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
        // the clock times on a long press (touch) or hover (desktop), when there are any
        if (clockTimes == null) {
            OneLine(times, style = MaterialTheme.typography.labelSmall, color = TermDim)
        } else androidx.compose.material3.TooltipBox(
            positionProvider = androidx.compose.material3.TooltipDefaults.rememberPlainTooltipPositionProvider(),
            tooltip = { PlainTooltip { Text(clockTimes) } },
            state = androidx.compose.material3.rememberTooltipState(),
        ) {
            OneLine(times, style = MaterialTheme.typography.labelSmall, color = TermDim)
        }
        // how its session last ended, once none is live to say more
        task.result?.takeIf { card.session?.isLive() != true }?.let { r ->
            OneLine("${if (r.status == "done") "✓" else "✗"} ${r.status} · ${resultWhen.orEmpty()}",
                style = MaterialTheme.typography.labelSmall, color = if (r.status == "done") TermAdd else TermRemove)
        }
        // its machine is paused or draining: the host will not start it there
        heldText(task.held)?.takeIf { live }?.let {
            OneLine(it, style = MaterialTheme.typography.labelSmall, color = TermWarn, modifier = Modifier.testTag("held:${task.id}"))
        }
        card.line?.let {
            Text(it, color = if (asks) TermAccent else TermFg, style = MaterialTheme.typography.bodySmall,
                maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp))
        }
        FlowRow(verticalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
            val openIt: @Composable () -> Unit = { onOpenSession?.let { Act("Open session", onClick = it) } }
            when (card.column) {
                BoardColumn.Parked -> { Act("Resume", onClick = onResume); Act("Delete", TermDim, onDelete) }
                BoardColumn.Queued -> { Act("Run now", onClick = onRunNow); Act("Delete", TermDim, onDelete) }
                BoardColumn.Working -> openIt()
                // the one thing to do here: go and answer it
                BoardColumn.NeedsYou -> onOpenSession?.let {
                    androidx.compose.material3.Button(onClick = it, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.padding(top = 4.dp).heightIn(min = 30.dp)) { Text("Open session", style = MaterialTheme.typography.labelMedium) }
                }
                BoardColumn.Review -> {
                    openIt()
                    onOpenChanges?.let { Act("Open changes", onClick = it) }
                    Act("Mark done", onClick = onMarkDone)
                    Act("Run again", onClick = onRunNow)
                }
                BoardColumn.Done -> Act("Delete", TermDim, onDelete)
            }
            Spacer(Modifier.weight(1f))
            // whatever else the task allows that its column does not put up front
            TaskActions(
                listOfNotNull(
                    ("Run now" to onRunNow).takeIf { live && card.column !in setOf(BoardColumn.Queued, BoardColumn.Review) },
                    ("Mark done" to onMarkDone).takeIf { live && card.column != BoardColumn.Review },
                    ("Park" to onPark).takeIf { live },
                    ("Cancel" to onCancel).takeIf { live || task.status == "parked" },
                    onOpenSession?.takeIf { card.column in setOf(BoardColumn.Parked, BoardColumn.Queued, BoardColumn.Done) }?.let { "Open session" to it },
                    ("Delete" to onDelete).takeIf { card.column !in setOf(BoardColumn.Parked, BoardColumn.Queued, BoardColumn.Done) },
                ),
            )
        }
    }
}

/** A card's "⋯": the actions its column leaves out. Nothing when there are none. */
@Composable
private fun TaskActions(actions: List<Pair<String, () -> Unit>>) {
    if (actions.isEmpty()) return
    var menu by remember { mutableStateOf(false) }
    Box {
        IconTooltip("Task actions") {
            TextButton(
                onClick = { menu = true },
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 28.dp).semantics { contentDescription = "Task actions" },
            ) { Text("⋯", color = TermDim) }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            actions.forEach { (label, act) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; act() })
            }
        }
    }
}

/** The task host in a line, and what the ship says went wrong with it: always on the board. */
@Composable
private fun TaskHostLine(taskHost: TaskHost?, nextTickIn: String?) {
    val host = taskHost?.host
    val armed = !taskHost?.tick.isNullOrBlank()
    Text(
        "host ${host?.let { shortShip(it) } ?: "none"} · ${if (armed) "armed" else "disarmed"}" +
            (taskHost?.tick?.takeIf { it.isNotBlank() }?.let { " · tick $it" } ?: "") +
            (nextTickIn?.takeIf { armed }?.let { if (it == "now") " · next tick now" else " · next tick in $it" } ?: ""),
        color = if (armed) TermAccent else TermDim,
        style = MaterialTheme.typography.bodySmall,
    )
    // what the ship says went wrong designating the host or moving tasks
    (taskHost?.problems.orEmpty() + taskHost?.unmoved.orEmpty().map { "not moved: $it" }).forEach {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun AddTaskForm(
    deviceOptions: List<String>,
    /** The machines not offered, each with why ("~nec: paused"). */
    heldNotes: List<String> = emptyList(),
    inventoryByShip: Map<String, List<AgentDesc>>,
    dispatch: Dispatch?,
    lastUsed: Map<String, Long>,
    onAdd: (project: String, item: String, assignee: Assignee, cwd: String) -> Unit,
) {
    var project by remember { mutableStateOf("") }
    var item by remember { mutableStateOf("") }
    var device by remember { mutableStateOf(deviceOptions.firstOrNull() ?: "") }
    // the machine picked was paused meanwhile: the first one still offered
    LaunchedEffect(deviceOptions) { if (device !in deviceOptions) device = deviceOptions.firstOrNull() ?: "" }
    var agent by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("default") }
    var override by remember { mutableStateOf("") }
    var advanced by remember { mutableStateOf(false) }

    val agentOptions = inventoryByShip[device]?.map { it.id } ?: emptyList()
    // Claude Code once the machine's agents are known, unless one was picked
    LaunchedEffect(device, agentOptions) { if (agent !in agentOptions) agent = suggestAgent(agentOptions) }
    val known = projectCheckedOut(project, device, dispatch)

    Column(modifier = Modifier.fillMaxWidth()) {
        SearchPicker(
            "project", project, { q -> projectOptions(dispatch, lastUsed, q) }, { project = it },
            Modifier.fillMaxWidth(),
            onPick = { p ->
                project = p
                suggestDevice(p, dispatch, deviceOptions)?.let { device = it }
            },
        )
        Field(item, { item = it }, "item", Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Picker(
                label = "machine",
                selected = device,
                options = deviceOptions,
                modifier = Modifier.weight(1f),
                onSelected = { device = it },
            )
            Picker(
                label = "agent",
                selected = agent,
                options = agentOptions,
                modifier = Modifier.weight(1f),
                onSelected = { agent = it },
            )
        }
        if (heldNotes.isNotEmpty()) {
            Text("not offered: ${heldNotes.joinToString(", ")}", color = TermDim, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.testTag("heldMachines"))
        }
        SearchPicker("model", model, ::modelOptions, { model = it }, Modifier.fillMaxWidth(), maxShown = MODELS.size)
        // the working directory comes from the project's checkout; a project
        // dispatch does not know on this machine may set one here
        if (!known) {
            TextButton(onClick = { advanced = !advanced }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                Text(if (advanced) "Advanced ▾" else "Advanced ▸", color = TermDim, style = MaterialTheme.typography.labelMedium)
            }
            if (advanced) Field(override, { override = it }, "working directory (default /tmp)", Modifier.fillMaxWidth())
        }
        OutlinedButton(
            onClick = {
                onAdd(project.trim(), item.trim(), Assignee(device.trim(), agent.trim(), modelWire(model)),
                    taskCwd(project.trim(), device, dispatch, override))
                project = ""; item = ""; model = "default"; override = ""; advanced = false
            },
            enabled = project.isNotBlank() && item.isNotBlank() && device.isNotBlank() && agent.isNotBlank(),
            modifier = Modifier.padding(top = 6.dp),
        ) { Text("Add task") }
    }
}

/** A dense single-line text field. */
@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true,
        textStyle = MaterialTheme.typography.bodySmall,
        modifier = modifier.padding(top = 4.dp),
    )
}

@Composable
private fun TaskHostControl(
    taskHost: TaskHost?,
    deviceOptions: List<String>,
    onSetTaskHost: (String?) -> Unit,
    onSetTick: (String?) -> Unit,
) {
    // The field shows the ship's tick until the user starts typing; the draft
    // then wins until submitted. This both tracks late-arriving/re-seeded ship
    // state (a keyless remember stayed blank on first load forever) and never
    // wipes in-progress typing when a feed update lands mid-edit (a
    // remember(taskHost?.tick) key reset the field on every seed).
    var draft by remember { mutableStateOf<String?>(null) }
    val tick = draft ?: (taskHost?.tick ?: "")
    val host = taskHost?.host
    val armed = !taskHost?.tick.isNullOrBlank()

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Picker(
                label = "host",
                selected = host ?: "none",
                options = listOf("none") + deviceOptions,
                modifier = Modifier.weight(1f),
                onSelected = { onSetTaskHost(if (it == "none") null else it) },
            )
            Field(tick, { draft = it }, "tick (@dr, e.g. ~m30)", Modifier.weight(1f))
            OutlinedButton(
                onClick = {
                    onSetTick(tick.trim().ifBlank { null })
                    draft = null // submitted: fall back to tracking the ship value
                },
                modifier = Modifier.padding(top = 10.dp),
            ) { Text("Set tick") }
        }
    }
}

/** A minimal labelled dropdown picker over [options]; mirrors the form idiom. */
@Composable
private fun Picker(
    label: String,
    selected: String,
    options: List<String>,
    modifier: Modifier = Modifier,
    onSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column(modifier = modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TermDim)
        OutlinedButton(
            onClick = { expanded = true },
            enabled = options.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            OneLine(shortShip(selected).ifBlank { "—" }, modifier = Modifier.weight(1f))
            Text("▾")
        }
        Box {
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { opt ->
                    DropdownMenuItem(
                        text = { OneLine(shortShip(opt)) },
                        onClick = { expanded = false; onSelected(opt) },
                    )
                }
            }
        }
    }
}
