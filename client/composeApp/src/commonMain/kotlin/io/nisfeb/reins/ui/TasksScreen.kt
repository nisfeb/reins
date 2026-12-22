package io.nisfeb.reins.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.BoardCard
import io.nisfeb.reins.reins.BoardColumn
import io.nisfeb.reins.reins.BoardFilter
import io.nisfeb.reins.reins.DEFAULT_PERMISSION_MODE
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MODELS
import io.nisfeb.reins.reins.MachineState
import io.nisfeb.reins.reins.PERMISSION_MODES
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SheetDefaults
import io.nisfeb.reins.reins.SheetStatus
import io.nisfeb.reins.reins.SheetsResponse
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.SourceFilter
import io.nisfeb.reins.reins.StatusTone
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.reins.TaskHost
import io.nisfeb.reins.reins.TaskSource
import io.nisfeb.reins.reins.WorkstreamSheet
import io.nisfeb.reins.reins.canShowChanges
import io.nisfeb.reins.reins.displayHeadline
import io.nisfeb.reins.reins.drSeconds
import io.nisfeb.reins.reins.effectiveSpec
import io.nisfeb.reins.reins.firstColumn
import io.nisfeb.reins.reins.hasUnackedSpecEdit
import io.nisfeb.reins.reins.heldMachineNotes
import io.nisfeb.reins.reins.heldText
import io.nisfeb.reins.reins.isDraft
import io.nisfeb.reins.reins.isHidden
import io.nisfeb.reins.reins.isLive
import io.nisfeb.reins.reins.isRemovedFromSheet
import io.nisfeb.reins.reins.isSyncingId
import io.nisfeb.reins.reins.isTaskHiddenOrArchived
import io.nisfeb.reins.reins.latticeSheetUrl
import io.nisfeb.reins.reins.modeLabel
import io.nisfeb.reins.reins.modelLabel
import io.nisfeb.reins.reins.nextRunAt
import io.nisfeb.reins.reins.nextTickAt
import io.nisfeb.reins.reins.placeableMachines
import io.nisfeb.reins.reins.sheetConcurrencyLabel
import io.nisfeb.reins.reins.sheetPagePreview
import io.nisfeb.reins.reins.shortShip
import io.nisfeb.reins.reins.taskBoard
import io.nisfeb.reins.reins.taskProjects
import io.nisfeb.reins.reins.visibleSheets
import io.nisfeb.reins.ui.theme.Radii
import io.nisfeb.reins.ui.theme.tint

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

/** Compact workstream chip label: name with active/queued counts. */
fun sheetChipLabel(sheet: WorkstreamSheet): String = buildString {
    append(sheet.name)
    append(" · ${sheet.counts.active} active")
    if (sheet.counts.queued > 0) append(", ${sheet.counts.queued} queued")
    if (sheet.status == SheetStatus.Archived) append(" (archived)")
}

/** What the board shows beside itself. */
private sealed interface BoardPanel {
    data object None : BoardPanel
    data object NewTask : BoardPanel
    data class EditTask(val task: Task) : BoardPanel
    data object NewSheet : BoardPanel
    data class EditSheet(val sheet: WorkstreamSheet) : BoardPanel
    data object Host : BoardPanel
}

/**
 * The unified global Kanban board ("Board"), styled like the session screen's
 * terminal (amber on navy): monospace, dense cards, machines by short names.
 * Consolidates manual tasks, migrated feature requests, and collaborative
 * Lattice workstream sheets into one 6-column board with multi-facet filtering.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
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
    /** Collaborative Lattice workstream sheets and connection status (`/x/sheets`, protocol 23). */
    sheetsResponse: SheetsResponse? = null,
    /** Base URL of our controller ship (for direct Lattice open/copy links). */
    shipBaseUrl: String? = null,
    /** Add a unified card with optional title, opts, and explicit Ready/Draft gate (protocol 23). */
    onAddCard: ((project: String, title: String, item: String, assignee: Assignee, cwd: String, opts: String, ready: Boolean) -> Unit)? = null,
    /** Edit an unstarted board card (protocol 23). */
    onEditCard: ((id: String, project: String, title: String, item: String, assignee: Assignee, cwd: String, opts: String) -> Unit)? = null,
    /** Explicitly mark a card Ready or back to Draft (protocol 23). */
    onSetReady: ((id: String, ready: Boolean) -> Unit)? = null,
    /** Create a new collaborative Lattice workstream sheet (protocol 23). */
    onCreateSheet: ((name: String, concurrency: Int, defaults: SheetDefaults) -> Unit)? = null,
    /** Edit an existing collaborative Lattice workstream sheet (protocol 23). */
    onUpdateSheet: ((id: String, name: String, concurrency: Int, defaults: SheetDefaults) -> Unit)? = null,
    /** Request an immediate sync of a workstream sheet (protocol 23). */
    onSyncSheet: ((id: String) -> Unit)? = null,
    /** Archive a workstream sheet (protocol 23). */
    onArchiveSheet: ((id: String) -> Unit)? = null,
    /** Acknowledge a post-start spec edit, optionally spawning a draft follow-up card (protocol 23). */
    onAckSpecEdit: ((taskId: String, spawn: Boolean) -> Unit)? = null,
) {
    val deviceOptions = listOf(ourPatp) + devices.map { it.ship }
    val placeable = placeableMachines(ourPatp, selfState, devices)
    val heldNotes = heldMachineNotes(ourPatp, selfState, devices)
    var now by remember { mutableStateOf(clock()) }
    LaunchedEffect(liveClock) {
        while (liveClock) { kotlinx.coroutines.delay(30_000); now = clock() }
    }

    val uriHandler = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    fun openLatticePage(page: String) {
        val url = latticeSheetUrl(shipBaseUrl, page)
        if (url != null) runCatching { uriHandler.openUri(url) }
        else runCatching { uriHandler.openUri(LATTICE_PAGE + page) }
    }
    fun copyLatticeLink(page: String): String {
        val link = latticeSheetUrl(shipBaseUrl, page) ?: page
        clipboard.setText(AnnotatedString(link))
        return link
    }

    val allSheets = sheetsResponse?.sheets.orEmpty()
    val latticeConnected = sheetsResponse?.latticeConnected == true
    val sheetsById = remember(allSheets) { allSheets.associateBy { it.id } }
    val archivedSheetIds = remember(allSheets) {
        allSheets.filter { it.status == SheetStatus.Archived }.mapTo(HashSet()) { it.id }
    }

    var showArchived by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var sheetPick by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var projectPick by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var sourcePickName by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(SourceFilter.All.name) }
    val sourcePick = SourceFilter.entries.firstOrNull { it.name == sourcePickName } ?: SourceFilter.All

    val shownSheets = remember(allSheets, showArchived) { visibleSheets(allSheets, showArchived) }
    val selectedSheet = sheetPick?.let { id -> shownSheets.firstOrNull { it.id == id } }
    val projects = remember(tasks, showArchived, archivedSheetIds) {
        taskProjects(tasks.values, showArchived, archivedSheetIds)
    }
    val selectedProject = projectPick?.takeIf { it in projects }

    val filter = BoardFilter(
        sheetId = selectedSheet?.id,
        project = selectedProject,
        source = sourcePick,
        showArchived = showArchived,
    )
    val board = taskBoard(
        tasks = tasks.values,
        sessions = sessions,
        waiting = waiting,
        preview = preview,
        filter = filter,
        archivedSheetIds = archivedSheetIds,
    )
    val visibleTasks = remember(tasks, showArchived, archivedSheetIds) {
        tasks.values.filter { showArchived || !isTaskHiddenOrArchived(it, archivedSheetIds) }
    }
    val openCount = visibleTasks.count { it.status == "open" }

    val tickSecs = drSeconds(taskHost?.tick)
    val nextTick = nextTickAt(taskHost?.nextTick, tickSecs, now)
    var panel by remember { mutableStateOf<BoardPanel>(BoardPanel.None) }
    val togglePanel = { p: BoardPanel -> panel = if (panel == p) BoardPanel.None else p }
    var columnPick by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var overflowOpen by remember { mutableStateOf(false) }
    var archiveConfirm by remember { mutableStateOf<WorkstreamSheet?>(null) }
    var specDiffTask by remember { mutableStateOf<Task?>(null) }
    var createdBanner by remember { mutableStateOf<Pair<String, String>?>(null) }
    var copiedPage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(copiedPage) {
        if (copiedPage != null) {
            kotlinx.coroutines.delay(2_500)
            copiedPage = null
        }
    }

    // Archive confirmation dialog
    archiveConfirm?.let { sheet ->
        AlertDialog(
            onDismissRequest = { archiveConfirm = null },
            title = { Text("Archive ${sheet.name}?") },
            text = {
                Text(
                    "Syncing with Lattice will stop and this sheet's cards will hide from the active board automatically. " +
                        "Any running sessions will continue cleanly, and the Lattice spreadsheet (${sheet.page}) will be kept.",
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            confirmButton = {
                Button(onClick = {
                    onArchiveSheet?.invoke(sheet.id)
                    if (!showArchived && sheetPick == sheet.id) sheetPick = null
                    archiveConfirm = null
                }) { Text("Archive") }
            },
            dismissButton = {
                TextButton(onClick = { archiveConfirm = null }) { Text("Cancel") }
            },
        )
    }

    // Spec-edited comparison dialog
    specDiffTask?.let { task ->
        SpecEditedDialog(
            task = task,
            onCreateFollowUp = {
                onAckSpecEdit?.invoke(task.id, true)
                specDiffTask = null
            },
            onDismissFlag = {
                onAckSpecEdit?.invoke(task.id, false)
                specDiffTask = null
            },
            onClose = { specDiffTask = null },
        )
    }

    Scaffold(
        containerColor = TermBg,
        topBar = {
            ReinsTopBar(
                title = {
                    Column {
                        OneLine("Board", style = MaterialTheme.typography.titleMedium)
                        OneLine("$openCount open · ${visibleTasks.size} total", style = MaterialTheme.typography.labelSmall, color = TermDim)
                    }
                },
                navigationIcon = { BackIcon(onClick = onBack) },
                actions = {
                    TextButton(onClick = { togglePanel(BoardPanel.NewTask) }) { Text("+ New task") }
                    TooltipBox(
                        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
                        tooltip = {
                            PlainTooltip {
                                Text(
                                    if (latticeConnected) "Create a collaborative Lattice workstream sheet"
                                    else "Lattice not connected on controller",
                                )
                            }
                        },
                        state = rememberTooltipState(),
                    ) {
                        TextButton(
                            onClick = { togglePanel(BoardPanel.NewSheet) },
                            enabled = latticeConnected,
                            modifier = Modifier.testTag("new-sheet-button"),
                        ) { Text("+ New sheet") }
                    }
                    IconTooltip("Task host") {
                        TextButton(
                            onClick = { togglePanel(BoardPanel.Host) },
                            modifier = Modifier.semantics { contentDescription = "Task host settings" },
                        ) { Text("⚙") }
                    }
                    Box {
                        IconTooltip("Board options") {
                            TextButton(
                                onClick = { overflowOpen = true },
                                modifier = Modifier.semantics { contentDescription = "Board options" },
                            ) { Text("⋯") }
                        }
                        DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(if (showArchived) "✓ Show archived" else "Show archived") },
                                onClick = {
                                    showArchived = !showArchived
                                    overflowOpen = false
                                },
                                modifier = Modifier.testTag("toggle-show-archived"),
                            )
                        }
                    }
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
                createdBanner?.let { (name, page) ->
                    val resolvedPage = allSheets.firstOrNull { it.name == name }?.page?.takeIf { it.isNotBlank() } ?: page
                    SheetCreatedBanner(
                        name = name,
                        page = resolvedPage,
                        copied = copiedPage == resolvedPage,
                        onOpenLattice = { openLatticePage(resolvedPage) },
                        onCopyLink = { copyLatticeLink(resolvedPage); copiedPage = resolvedPage },
                        onDismiss = { createdBanner = null },
                    )
                }
            }

            // Multi-facet filter bar: Workstreams/Sheets, Projects, Source, plus archived indicator
            BoardFilterBar(
                sheets = shownSheets,
                selectedSheetId = selectedSheet?.id,
                onSelectSheet = { sheetPick = it },
                projects = projects,
                selectedProject = selectedProject,
                onSelectProject = { projectPick = if (selectedProject == it) null else it },
                source = sourcePick,
                onSelectSource = { sourcePickName = it.name },
                showSourceBar = shownSheets.isNotEmpty() || tasks.values.any { it.meta?.source == TaskSource.Sheet },
                showArchived = showArchived,
                onClearArchived = { showArchived = false },
            )

            // Selected workstream context strip
            selectedSheet?.let { sheet ->
                WorkstreamContextStrip(
                    sheet = sheet,
                    now = now,
                    copied = copiedPage == sheet.page,
                    onOpenLattice = { openLatticePage(sheet.page) },
                    onCopyLink = { copyLatticeLink(sheet.page); copiedPage = sheet.page },
                    onSyncNow = { onSyncSheet?.invoke(sheet.id) },
                    onEdit = { panel = BoardPanel.EditSheet(sheet) },
                    onArchive = { archiveConfirm = sheet },
                )
            }

            BoxWithConstraints(Modifier.fillMaxSize()) {
                val narrow = maxWidth < NARROW_SCREEN
                val side: @Composable (Modifier) -> Unit = { m ->
                    Column(m.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp)) {
                        val panelTitle = when (panel) {
                            BoardPanel.NewTask -> "New task"
                            is BoardPanel.EditTask -> "Edit task"
                            BoardPanel.NewSheet -> "New sheet"
                            is BoardPanel.EditSheet -> "Edit sheet"
                            BoardPanel.Host -> "Task host"
                            BoardPanel.None -> ""
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                panelTitle,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            Act("Close", TermDim) { panel = BoardPanel.None }
                        }
                        when (val p = panel) {
                            BoardPanel.NewTask -> AddTaskForm(
                                deviceOptions = placeable,
                                heldNotes = heldNotes,
                                inventoryByShip = inventoryByShip,
                                dispatch = dispatch,
                                lastUsed = lastUsed,
                                editing = null,
                                onSubmit = { proj, title, item, assignee, cwd, ready ->
                                    if (onAddCard != null) onAddCard(proj, title, item, assignee, cwd, "", ready)
                                    else onAdd(proj, item, assignee, cwd)
                                    panel = BoardPanel.None
                                },
                            )
                            is BoardPanel.EditTask -> AddTaskForm(
                                deviceOptions = placeable,
                                heldNotes = heldNotes,
                                inventoryByShip = inventoryByShip,
                                dispatch = dispatch,
                                lastUsed = lastUsed,
                                editing = p.task,
                                onSubmit = { proj, title, item, assignee, cwd, _ ->
                                    onEditCard?.invoke(p.task.id, proj, title, item, assignee, cwd, p.task.meta?.opts.orEmpty())
                                    panel = BoardPanel.None
                                },
                            )
                            BoardPanel.NewSheet -> SheetForm(
                                deviceOptions = placeable,
                                inventoryByShip = inventoryByShip,
                                dispatch = dispatch,
                                lastUsed = lastUsed,
                                editing = null,
                                onSubmit = { name, concurrency, defaults ->
                                    onCreateSheet?.invoke(name, concurrency, defaults)
                                    createdBanner = name to sheetPagePreview(name)
                                    panel = BoardPanel.None
                                },
                            )
                            is BoardPanel.EditSheet -> SheetForm(
                                deviceOptions = placeable,
                                inventoryByShip = inventoryByShip,
                                dispatch = dispatch,
                                lastUsed = lastUsed,
                                editing = p.sheet,
                                onSubmit = { name, concurrency, defaults ->
                                    onUpdateSheet?.invoke(p.sheet.id, name, concurrency, defaults)
                                    panel = BoardPanel.None
                                },
                            )
                            BoardPanel.Host -> TaskHostControl(
                                taskHost = taskHost,
                                deviceOptions = deviceOptions,
                                onSetTaskHost = onSetTaskHost,
                                onSetTick = onSetTick,
                            )
                            BoardPanel.None -> {}
                        }
                    }
                }
                val card: @Composable (BoardCard) -> Unit = { c ->
                    val t = c.task
                    val host = c.session?.host ?: t.assignee.device
                    val nextRun = nextRunAt(t.lastRun, tickSecs, nextTick)
                    val sheetLabel = t.meta?.sheetName
                        ?: t.meta?.sheetId?.let { sheetsById[it]?.name }
                    val canEdit = onEditCard != null && t.meta?.started != true && t.status in setOf("open", "parked")
                    TaskCard(
                        card = c,
                        age = columnAge(c.column, now, c.since),
                        times = taskTimes(now, t.lastRun, nextRun, t.status == "open"),
                        clockTimes = taskClockTimes(t.lastRun, nextRun, t.status == "open"),
                        resultWhen = t.result?.let { relativeTime(now, minOf(it.at, now)) },
                        sheetLabel = sheetLabel,
                        onOpenSession = c.opens?.let { sid -> { onOpenSession(sid, host) } },
                        onOpenChanges = onOpenChanges?.takeIf {
                            c.session != null && c.session.agentId == "claude-code" && c.session.cwd.isNotBlank() &&
                                canShowChanges(inventoryByShip[c.session.host])
                        }?.let { f -> { f(c.session!!.sid, c.session.host) } },
                        onRunNow = { onRunNow(t.id) },
                        onMarkDone = { onMarkDone(t.id) },
                        onCancel = { onCancel(t.id) },
                        onPark = { onPark(t.id) },
                        onResume = { onResume(t.id) },
                        onMarkReady = onSetReady?.let { f -> { f(t.id, true) } },
                        onEdit = if (canEdit) { { panel = BoardPanel.EditTask(t) } } else null,
                        onOpenSpecDiff = if (t.hasUnackedSpecEdit()) { { specDiffTask = t } } else null,
                        onDelete = { onDelete(t.id) },
                    )
                }
                val boardEmpty = visibleTasks.isEmpty() && allSheets.isEmpty()
                when {
                    narrow && panel != BoardPanel.None -> side(Modifier.fillMaxSize())
                    narrow -> NarrowBoard(board, boardEmpty, columnPick, { columnPick = it }, card)
                    else -> Row(Modifier.fillMaxSize()) {
                        if (panel != BoardPanel.None) {
                            side(Modifier.width(380.dp).fillMaxHeight())
                        }
                        if (boardEmpty) {
                            Text(
                                "No tasks yet",
                                color = TermDim,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(16.dp),
                            )
                        } else {
                            BoardColumn.entries.forEach { col ->
                                val cards = board[col].orEmpty()
                                Column(
                                    Modifier.weight(1f).fillMaxHeight()
                                        .padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 8.dp)
                                        .clip(Radii.lg).background(panelColor()),
                                ) {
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
}

/** Multi-facet filter chips: workstream sheets, projects, source, and archived state. */
@Composable
private fun BoardFilterBar(
    sheets: List<WorkstreamSheet>,
    selectedSheetId: String?,
    onSelectSheet: (String?) -> Unit,
    projects: List<String>,
    selectedProject: String?,
    onSelectProject: (String) -> Unit,
    source: SourceFilter,
    onSelectSource: (SourceFilter) -> Unit,
    showSourceBar: Boolean,
    showArchived: Boolean,
    onClearArchived: () -> Unit,
) {
    val hasSheetBar = sheets.isNotEmpty()
    val hasProjectBar = projects.size >= 2 || selectedProject != null
    if (!hasSheetBar && !hasProjectBar && !showSourceBar && !showArchived) return

    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (hasSheetBar) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChoiceChip(
                    selected = selectedSheetId == null,
                    onClick = { onSelectSheet(null) },
                    label = { Text("All") },
                    modifier = Modifier.testTag("filter-sheet-all"),
                )
                sheets.forEach { s ->
                    ChoiceChip(
                        selected = selectedSheetId == s.id,
                        onClick = { onSelectSheet(if (selectedSheetId == s.id) null else s.id) },
                        label = { Text(sheetChipLabel(s)) },
                        modifier = Modifier.testTag("filter-sheet-${s.id}"),
                    )
                }
            }
        }
        if (hasProjectBar || showSourceBar || showArchived) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showSourceBar) {
                    SourceFilter.entries.forEach { src ->
                        ChoiceChip(
                            selected = source == src,
                            onClick = { onSelectSource(src) },
                            label = { Text(src.label) },
                            modifier = Modifier.testTag("filter-source-${src.name}"),
                        )
                    }
                }
                if (hasProjectBar) {
                    if (!hasSheetBar && !showSourceBar) {
                        ChoiceChip(
                            selected = selectedProject == null,
                            onClick = { selectedProject?.let(onSelectProject) },
                            label = { Text("All") },
                            modifier = Modifier.testTag("filter-project-all"),
                        )
                    }
                    projects.forEach { p ->
                        ChoiceChip(
                            selected = selectedProject == p,
                            onClick = { onSelectProject(p) },
                            label = { Text(p) },
                            modifier = Modifier.testTag("filter-project-$p"),
                        )
                    }
                }
                if (showArchived) {
                    ChoiceChip(
                        selected = true,
                        onClick = onClearArchived,
                        label = { Text("Showing archived ×") },
                        modifier = Modifier.testTag("filter-archived-active"),
                    )
                }
            }
        }
    }
}

/** Compact workstream strip shown when a sheet chip is selected. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun WorkstreamContextStrip(
    sheet: WorkstreamSheet,
    now: Long,
    copied: Boolean,
    onOpenLattice: () -> Unit,
    onCopyLink: () -> Unit,
    onSyncNow: () -> Unit,
    onEdit: () -> Unit,
    onArchive: () -> Unit,
) {
    val archived = sheet.status == SheetStatus.Archived
    val syncLabel = sheet.lastSync?.let { "Synced ${relativeTime(now, minOf(it, now))}" } ?: "Not synced yet"
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(Radii.md)
            .background(panelColor())
            .border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), Radii.md)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag("workstream-strip"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                sheet.name,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = TermBright,
            )
            if (sheet.page.isNotBlank()) {
                Text(sheet.page, style = MaterialTheme.typography.labelSmall, color = TermDim)
            }
            Text(
                sheetConcurrencyLabel(sheet),
                style = MaterialTheme.typography.labelSmall,
                color = if (sheet.concurrency > 1) TermAccent else TermFg,
                modifier = Modifier.testTag("workstream-concurrency"),
            )
            Text(syncLabel, style = MaterialTheme.typography.labelSmall, color = TermDim)
            if (sheet.status == SheetStatus.Creating) {
                TonePill("Creating", StatusTone.Working)
            } else if (sheet.status == SheetStatus.Error) {
                TonePill("Sync error", StatusTone.Error)
            } else if (archived) {
                TonePill("Archived", StatusTone.Quiet)
            }
        }
        if (sheet.lastError.isNotBlank()) {
            Text(sheet.lastError, style = MaterialTheme.typography.bodySmall, color = TermRemove)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Act("Open & share in Lattice", TermAccent, onOpenLattice)
            Act(if (copied) "Copied link" else "Copy link", TermDim, onCopyLink)
            if (!archived) {
                Act("Sync now", TermFg, onSyncNow)
                Act("Edit", TermFg, onEdit)
                Act("Archive", TermRemove, onArchive)
            }
        }
    }
}

/** Inline banner displayed after creating a new workstream sheet with direct open/share action. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SheetCreatedBanner(
    name: String,
    page: String,
    copied: Boolean,
    onOpenLattice: () -> Unit,
    onCopyLink: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            .clip(Radii.md)
            .background(tint(colors.primary, 0.12f))
            .border(1.dp, colors.primary.copy(alpha = 0.45f), Radii.md)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag("sheet-created-banner"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            "Sheet ready: $name ($page)",
            style = MaterialTheme.typography.bodySmall,
            color = TermBright,
        )
        Act("Open & share in Lattice", TermAccent, onOpenLattice)
        Act(if (copied) "Copied link" else "Copy link", TermFg, onCopyLink)
        Act("Dismiss", TermDim, onDismiss)
    }
}

/** Side-by-side comparison dialog for post-start sheet spec edits. */
@Composable
private fun SpecEditedDialog(
    task: Task,
    onCreateFollowUp: () -> Unit,
    onDismissFlag: () -> Unit,
    onClose: () -> Unit,
) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.92f).heightIn(max = 680.dp),
            shape = Radii.lg,
            color = panelColor(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Spec edited in sheet",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = TermBright,
                        )
                        OneLine(
                            listOfNotNull(task.meta?.shortId?.takeIf { it.isNotBlank() }, task.displayHeadline())
                                .joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = TermDim,
                        )
                    }
                    Act("Close", TermDim, onClose)
                }
                Text(
                    "Execution spec is frozen once work begins. Review the updated sheet spec and either spawn a draft follow-up task or dismiss this notice.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TermDim,
                )
                BoxWithConstraints(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                    val wide = maxWidth >= 600.dp
                    val frozenBox: @Composable (Modifier) -> Unit = { m ->
                        SpecPane(
                            heading = "Original execution spec (frozen)",
                            body = task.effectiveSpec(),
                            modifier = m,
                        )
                    }
                    val updatedBox: @Composable (Modifier) -> Unit = { m ->
                        SpecPane(
                            heading = "Updated sheet spec",
                            body = task.meta?.sheetSpec.orEmpty().ifBlank { "(empty)" },
                            highlight = true,
                            modifier = m,
                        )
                    }
                    if (wide) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 380.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            frozenBox(Modifier.weight(1f).fillMaxHeight())
                            updatedBox(Modifier.weight(1f).fillMaxHeight())
                        }
                    } else {
                        Column(
                            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            frozenBox(Modifier.fillMaxWidth())
                            updatedBox(Modifier.fillMaxWidth())
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismissFlag) { Text("Dismiss") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = onCreateFollowUp) { Text("Create follow-up task") }
                }
            }
        }
    }
}

@Composable
private fun SpecPane(
    heading: String,
    body: String,
    highlight: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .clip(Radii.md)
            .background(cardColor())
            .border(
                1.dp,
                if (highlight) colors.primary.copy(alpha = 0.55f) else colors.outlineVariant.copy(alpha = 0.5f),
                Radii.md,
            )
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            heading,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (highlight) TermAccent else TermDim,
        )
        Box(Modifier.verticalScroll(rememberScrollState())) {
            Text(body, style = MaterialTheme.typography.bodySmall, color = TermFg)
        }
    }
}

/** A column's name in small caps and how many cards it holds, as a sidebar group's heading. */
@Composable
private fun ColumnHeader(col: BoardColumn, count: Int) {
    SectionHeader(
        col.label,
        count,
        Modifier.semantics(mergeDescendants = true) { contentDescription = "${col.label}: $count" },
        tone = columnTone(col).takeIf { col == BoardColumn.NeedsYou && count > 0 },
    )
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
        if (cards.isEmpty()) {
            item {
                Text(
                    "Nothing here",
                    color = TermDim,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        // cancelled ones sit last in Done, under their own muted heading
        val (cancelled, rest) = cards.partition { it.task.status == "cancelled" }
        items(rest, key = { it.task.id }) { card(it) }
        if (cancelled.isNotEmpty()) {
            item(key = "cancelled") {
                Text(
                    "cancelled · ${cancelled.size}",
                    color = TermDim,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(start = 4.dp, top = 6.dp),
                )
            }
            items(cancelled, key = { it.task.id }) { card(it) }
        }
    }
}

/** The board on a phone: a chip per column with its count, and the picked one's cards. */
@Composable
private fun NarrowBoard(
    board: Map<BoardColumn, List<BoardCard>>,
    empty: Boolean,
    pick: String?,
    onPick: (String) -> Unit,
    card: @Composable (BoardCard) -> Unit,
) {
    val col = BoardColumn.entries.firstOrNull { it.name == pick } ?: firstColumn(board)
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BoardColumn.entries.forEach { c ->
                ChoiceChip(
                    selected = c == col,
                    onClick = { onPick(c.name) },
                    label = { Text("${c.label} ${board[c].orEmpty().size}") },
                )
            }
        }
        if (empty) {
            Text("No tasks yet", color = TermDim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
        } else {
            Box(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp)) { BoardList(col, board[col].orEmpty(), card) }
        }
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
 * A unified board card: project, headline/spec, badges (sheet tag, Draft,
 * Spec edited, Removed from sheet), assignee, run times, last output/note,
 * and contextual column actions.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TaskCard(
    card: BoardCard,
    age: String,
    times: String,
    clockTimes: String?,
    resultWhen: String?,
    sheetLabel: String?,
    onOpenSession: (() -> Unit)?,
    onOpenChanges: (() -> Unit)?,
    onRunNow: () -> Unit,
    onMarkDone: () -> Unit,
    onCancel: () -> Unit,
    onPark: () -> Unit,
    onResume: () -> Unit,
    onMarkReady: (() -> Unit)?,
    onEdit: (() -> Unit)?,
    onOpenSpecDiff: (() -> Unit)?,
    onDelete: () -> Unit,
) {
    val task = card.task
    val a = task.assignee
    val live = task.status == "open"
    val asks = card.column == BoardColumn.NeedsYou
    val draft = task.isDraft()
    val specEdited = task.hasUnackedSpecEdit()
    val removedFromSheet = task.isRemovedFromSheet()
    val syncingId = task.isSyncingId()
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth().clip(Radii.md)
            .background(if (asks) tint(colors.primary, 0.10f) else cardColor())
            .then(if (asks) Modifier.border(1.dp, colors.primary.copy(alpha = 0.5f), Radii.md) else Modifier)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AgentCapsule(a.agent)
            OneLine(
                task.project.ifBlank { "(no project)" },
                color = if (live) colors.onSurface else TermDim,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f)
                    .semantics { contentDescription = "${taskGlyph(task.status)} ${task.project}" },
            )
            task.meta?.shortId?.takeIf { it.isNotBlank() }?.let { sid ->
                Text(sid, style = MaterialTheme.typography.labelSmall, color = TermDim, maxLines = 1)
            }
            StatusDot(if (task.status == "cancelled") StatusTone.Done else columnTone(card.column))
        }

        // Card badges: sheet workstream, Draft, Syncing ID, Spec edited (clickable), Removed from sheet, Hidden
        val hasBadges = !sheetLabel.isNullOrBlank() || draft || syncingId || specEdited || removedFromSheet || task.isHidden()
        if (hasBadges) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(vertical = 1.dp),
            ) {
                sheetLabel?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        it,
                        maxLines = 1,
                        color = TermDim,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .background(colors.surfaceVariant.copy(alpha = 0.6f), Radii.pill)
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
                if (draft && card.column == BoardColumn.Parked) {
                    TonePill("Draft", StatusTone.Quiet, modifier = Modifier.testTag("draft-pill:${task.id}"))
                }
                if (syncingId) {
                    TonePill("Syncing ID…", StatusTone.Quiet, modifier = Modifier.testTag("syncing-id:${task.id}"))
                }
                if (specEdited) {
                    Text(
                        "Spec edited",
                        maxLines = 1,
                        color = TermWarn,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(Radii.pill)
                            .background(tint(TermWarn, 0.16f), Radii.pill)
                            .border(1.dp, TermWarn.copy(alpha = 0.55f), Radii.pill)
                            .clickable(enabled = onOpenSpecDiff != null) { onOpenSpecDiff?.invoke() }
                            .padding(horizontal = 7.dp, vertical = 1.dp)
                            .testTag("spec-edited:${task.id}"),
                    )
                }
                if (removedFromSheet) {
                    Text(
                        "Removed from sheet",
                        maxLines = 1,
                        color = TermDim,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .background(colors.outlineVariant.copy(alpha = 0.35f), Radii.pill)
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                            .testTag("removed-from-sheet:${task.id}"),
                    )
                }
                if (task.isHidden()) {
                    TonePill("Archived", StatusTone.Quiet)
                }
            }
        }

        val headline = task.displayHeadline()
        Text(
            headline,
            color = if (live) TermBright else TermDim,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (!task.meta?.title.isNullOrBlank() && task.effectiveSpec().isNotBlank() && task.effectiveSpec() != headline) {
            Text(
                task.effectiveSpec(),
                color = TermDim,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (draft && card.column == BoardColumn.Parked) {
            val hint = if (task.meta?.source == TaskSource.Sheet) "Waiting for Ready in sheet" else "Saved as draft"
            OneLine(hint, style = MaterialTheme.typography.labelSmall, color = TermDim)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OneLine(
                "${shortShip(a.device)} · ${modelLabel(a.model)}",
                style = MaterialTheme.typography.labelSmall,
                color = TermDim,
                modifier = Modifier.weight(1f),
            )
            Text(age, color = if (asks) TermAccent else TermDim, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
        if (clockTimes == null) {
            OneLine(times, style = MaterialTheme.typography.labelSmall, color = TermDim)
        } else TooltipBox(
            positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
            tooltip = { PlainTooltip { Text(clockTimes) } },
            state = rememberTooltipState(),
        ) {
            OneLine(times, style = MaterialTheme.typography.labelSmall, color = TermDim)
        }
        task.result?.takeIf { card.session?.isLive() != true }?.let { r ->
            OneLine(
                "${if (r.status == "done") "✓" else "✗"} ${r.status} · ${resultWhen.orEmpty()}",
                style = MaterialTheme.typography.labelSmall,
                color = if (r.status == "done") TermAdd else TermRemove,
            )
        }
        heldText(task.held)?.takeIf { live }?.let {
            OneLine(it, style = MaterialTheme.typography.labelSmall, color = TermWarn, modifier = Modifier.testTag("held:${task.id}"))
        }
        card.line?.let {
            Text(
                it,
                color = if (asks) TermAccent else TermFg,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        FlowRow(verticalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
            val openIt: @Composable () -> Unit = { onOpenSession?.let { Act("Open session", onClick = it) } }
            when (card.column) {
                BoardColumn.Parked -> {
                    if (draft && onMarkReady != null) {
                        Act("Mark Ready", onClick = onMarkReady)
                    } else {
                        Act("Resume", onClick = onResume)
                    }
                    onEdit?.let { Act("Edit", TermFg, it) }
                    Act("Delete", TermDim, onDelete)
                }
                BoardColumn.Queued -> {
                    Act("Run now", onClick = onRunNow)
                    Act("Delete", TermDim, onDelete)
                }
                BoardColumn.Working -> openIt()
                BoardColumn.NeedsYou -> onOpenSession?.let {
                    Button(
                        onClick = it,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.padding(top = 4.dp).heightIn(min = 30.dp),
                    ) { Text("Open session", style = MaterialTheme.typography.labelMedium) }
                }
                BoardColumn.Review -> {
                    openIt()
                    onOpenChanges?.let { Act("Open changes", onClick = it) }
                    Act("Mark done", onClick = onMarkDone)
                    Act("Run again", onClick = onRunNow)
                }
                BoardColumn.Done -> {
                    if (removedFromSheet) {
                        openIt()
                        onOpenChanges?.let { Act("Open changes", onClick = it) }
                    }
                    Act("Delete", TermDim, onDelete)
                }
            }
            Spacer(Modifier.weight(1f))
            TaskActions(
                listOfNotNull(
                    ("Edit" to onEdit).takeIf { onEdit != null && card.column != BoardColumn.Parked }?.let { it.first to it.second!! },
                    ("Review spec edit" to onOpenSpecDiff).takeIf { onOpenSpecDiff != null }?.let { it.first to it.second!! },
                    ("Run now" to onRunNow).takeIf { live && card.column !in setOf(BoardColumn.Queued, BoardColumn.Review) },
                    ("Mark done" to onMarkDone).takeIf { live && card.column != BoardColumn.Review },
                    ("Park" to onPark).takeIf { live },
                    ("Cancel" to onCancel).takeIf { live || task.status == "parked" },
                    onOpenSession?.takeIf { card.column in setOf(BoardColumn.Parked, BoardColumn.Queued) || (card.column == BoardColumn.Done && !removedFromSheet) }?.let { "Open session" to it },
                    onOpenChanges?.takeIf { card.column == BoardColumn.Done && !removedFromSheet }?.let { "Open changes" to it },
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
    (taskHost?.problems.orEmpty() + taskHost?.unmoved.orEmpty().map { "not moved: $it" }).forEach {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
}

/** Unified card creation / edit form with optional title, spec, target, and Ready vs Draft toggle. */
@Composable
private fun AddTaskForm(
    deviceOptions: List<String>,
    heldNotes: List<String> = emptyList(),
    inventoryByShip: Map<String, List<AgentDesc>>,
    dispatch: Dispatch?,
    lastUsed: Map<String, Long>,
    editing: Task?,
    onSubmit: (project: String, title: String, item: String, assignee: Assignee, cwd: String, ready: Boolean) -> Unit,
) {
    var title by remember(editing?.id) { mutableStateOf(editing?.meta?.title.orEmpty()) }
    var project by remember(editing?.id) { mutableStateOf(editing?.project.orEmpty()) }
    var item by remember(editing?.id) { mutableStateOf(editing?.item.orEmpty()) }
    var device by remember(editing?.id) {
        mutableStateOf(editing?.assignee?.device?.takeIf { it in deviceOptions } ?: deviceOptions.firstOrNull().orEmpty())
    }
    LaunchedEffect(deviceOptions) { if (device !in deviceOptions) device = deviceOptions.firstOrNull() ?: "" }
    var agent by remember(editing?.id) { mutableStateOf(editing?.assignee?.agent.orEmpty()) }
    var model by remember(editing?.id) { mutableStateOf(editing?.assignee?.model?.ifBlank { "default" } ?: "default") }
    var override by remember(editing?.id) { mutableStateOf(editing?.cwd?.takeIf { it != "/tmp" }.orEmpty()) }
    var advanced by remember(editing?.id) { mutableStateOf(false) }
    var startInQueued by remember(editing?.id) { mutableStateOf(true) }

    val agentOptions = inventoryByShip[device]?.map { it.id } ?: emptyList()
    LaunchedEffect(device, agentOptions) { if (agent !in agentOptions) agent = suggestAgent(agentOptions) }
    val known = projectCheckedOut(project, device, dispatch)

    Column(modifier = Modifier.fillMaxWidth()) {
        Field(title, { title = it }, "title (optional)", Modifier.fillMaxWidth())
        SearchPicker(
            "project", project, { q -> projectOptions(dispatch, lastUsed, q) }, { project = it },
            Modifier.fillMaxWidth(),
            onPick = { p ->
                project = p
                suggestDevice(p, dispatch, deviceOptions)?.let { device = it }
            },
        )
        OutlinedTextField(
            value = item,
            onValueChange = { item = it },
            label = { Text("item") },
            minLines = 2,
            maxLines = 6,
            textStyle = MaterialTheme.typography.bodySmall,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        )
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
            Text(
                "not offered: ${heldNotes.joinToString(", ")}",
                color = TermDim,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.testTag("heldMachines"),
            )
        }
        SearchPicker("model", model, ::modelOptions, { model = it }, Modifier.fillMaxWidth(), maxShown = MODELS.size)
        if (!known) {
            TextButton(onClick = { advanced = !advanced }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                Text(if (advanced) "Advanced ▾" else "Advanced ▸", color = TermDim, style = MaterialTheme.typography.labelMedium)
            }
            if (advanced) Field(override, { override = it }, "working directory (default /tmp)", Modifier.fillMaxWidth())
        }
        if (editing == null) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            ) {
                ChoiceChip(
                    selected = startInQueued,
                    onClick = { startInQueued = true },
                    label = { Text("Start in Queued") },
                    modifier = Modifier.testTag("new-task-ready-queued"),
                )
                ChoiceChip(
                    selected = !startInQueued,
                    onClick = { startInQueued = false },
                    label = { Text("Save as Draft in Parked") },
                    modifier = Modifier.testTag("new-task-ready-draft"),
                )
            }
        }
        OutlinedButton(
            onClick = {
                onSubmit(
                    project.trim(),
                    title.trim(),
                    item.trim(),
                    Assignee(device.trim(), agent.trim(), modelWire(model)),
                    taskCwd(project.trim(), device, dispatch, override),
                    startInQueued,
                )
                title = ""; project = ""; item = ""; model = "default"; override = ""; advanced = false; startInQueued = true
            },
            enabled = item.isNotBlank() && device.isNotBlank() && agent.isNotBlank(),
            modifier = Modifier.padding(top = 6.dp),
        ) { Text(if (editing == null) "Add task" else "Save changes") }
    }
}

/** Form for creating or editing a collaborative Lattice workstream sheet. */
@Composable
private fun SheetForm(
    deviceOptions: List<String>,
    inventoryByShip: Map<String, List<AgentDesc>>,
    dispatch: Dispatch?,
    lastUsed: Map<String, Long>,
    editing: WorkstreamSheet?,
    onSubmit: (name: String, concurrency: Int, defaults: SheetDefaults) -> Unit,
) {
    var name by remember(editing?.id) { mutableStateOf(editing?.name.orEmpty()) }
    var defaultProject by remember(editing?.id) { mutableStateOf(editing?.defaults?.project.orEmpty()) }
    var hostChoice by remember(editing?.id) { mutableStateOf(editing?.defaults?.host ?: "Auto-dispatch") }
    var agent by remember(editing?.id) { mutableStateOf(editing?.defaults?.agent?.ifBlank { "claude-code" } ?: "claude-code") }
    var model by remember(editing?.id) { mutableStateOf(editing?.defaults?.model?.ifBlank { "default" } ?: "default") }
    var mode by remember(editing?.id) { mutableStateOf(editing?.defaults?.mode?.ifBlank { DEFAULT_PERMISSION_MODE } ?: DEFAULT_PERMISSION_MODE) }
    var accountChoice by remember(editing?.id) { mutableStateOf(editing?.defaults?.account ?: "Auto") }
    var concurrency by remember(editing?.id) { mutableStateOf((editing?.concurrency ?: 1).coerceAtLeast(1)) }

    val machineChoices = listOf("Auto-dispatch") + deviceOptions
    val pinnedHost = hostChoice.takeUnless { it == "Auto-dispatch" }
    val discoveredAgents = remember(pinnedHost, inventoryByShip) {
        val raw = if (pinnedHost != null) inventoryByShip[pinnedHost].orEmpty().map { it.id }
        else inventoryByShip.values.flatten().map { it.id }.distinct()
        val coding = raw.filter { it in setOf("claude-code", "antigravity", "hermes", "echo") }
        (coding.ifEmpty { listOf("claude-code", "antigravity", "hermes") }).distinct()
    }
    val accountChoices = remember(dispatch) {
        listOf("Auto") + dispatch?.accounts.orEmpty().map { it.account }.distinct()
    }

    Column(
        modifier = Modifier.fillMaxWidth().testTag("sheet-form"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Field(name, { name = it }, "Sheet name", Modifier.fillMaxWidth())
        val previewPage = editing?.page?.takeIf { it.isNotBlank() } ?: sheetPagePreview(name)
        Text(
            "Lattice page: $previewPage",
            style = MaterialTheme.typography.labelSmall,
            color = TermAccent,
            modifier = Modifier.padding(start = 4.dp).testTag("sheet-slug-preview"),
        )
        SearchPicker(
            label = "Default project (optional)",
            value = defaultProject,
            options = { q -> projectOptions(dispatch, lastUsed, q) },
            onValue = { defaultProject = it },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "Leave blank for multi-project workstreams",
            style = MaterialTheme.typography.labelSmall,
            color = TermDim,
            modifier = Modifier.padding(start = 4.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Picker(
                label = "machine",
                selected = hostChoice,
                options = machineChoices,
                modifier = Modifier.weight(1f),
                onSelected = { hostChoice = it },
            )
            Picker(
                label = "agent",
                selected = agent,
                options = discoveredAgents,
                modifier = Modifier.weight(1f),
                onSelected = { agent = it },
            )
        }
        SearchPicker(
            label = "model",
            value = model,
            options = ::modelOptions,
            onValue = { model = it },
            modifier = Modifier.fillMaxWidth(),
            maxShown = MODELS.size,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Picker(
                label = "permission mode",
                selected = mode,
                options = PERMISSION_MODES.map { it.first },
                labelOf = ::modeLabel,
                modifier = Modifier.weight(1f),
                onSelected = { mode = it },
            )
            Picker(
                label = "account",
                selected = accountChoice,
                options = accountChoices,
                modifier = Modifier.weight(1f),
                onSelected = { accountChoice = it },
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        ) {
            Text("Concurrency", style = MaterialTheme.typography.labelMedium, color = TermFg, modifier = Modifier.weight(1f))
            OutlinedButton(
                onClick = { if (concurrency > 1) concurrency-- },
                enabled = concurrency > 1,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 32.dp).testTag("concurrency-dec"),
            ) { Text("-") }
            Text(
                "$concurrency",
                style = MaterialTheme.typography.titleSmall,
                color = TermBright,
                modifier = Modifier.testTag("concurrency-value"),
            )
            OutlinedButton(
                onClick = { concurrency++ },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 32.dp).testTag("concurrency-inc"),
            ) { Text("+") }
        }
        if (concurrency > 1) {
            Text(
                "Parallel tasks automatically run in isolated git worktrees",
                style = MaterialTheme.typography.labelSmall,
                color = TermAccent,
                modifier = Modifier.testTag("worktree-note"),
            )
        }
        Button(
            onClick = {
                val defaults = SheetDefaults(
                    project = defaultProject.trim().ifBlank { null },
                    host = pinnedHost,
                    agent = agent.trim().ifBlank { "claude-code" },
                    model = modelWire(model),
                    mode = mode.trim().ifBlank { DEFAULT_PERMISSION_MODE },
                    account = accountChoice.takeUnless { it == "Auto" },
                )
                onSubmit(name.trim(), concurrency.coerceAtLeast(1), defaults)
            },
            enabled = name.isNotBlank(),
            modifier = Modifier.padding(top = 8.dp),
        ) { Text(if (editing == null) "Create sheet" else "Save sheet") }
    }
}

/** A dense single-line text field. */
@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier) {
    OutlinedTextField(
        value,
        onChange,
        label = { Text(label) },
        singleLine = true,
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
    var draft by remember { mutableStateOf<String?>(null) }
    val tick = draft ?: (taskHost?.tick ?: "")
    val host = taskHost?.host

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
                    draft = null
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
    labelOf: (String) -> String = ::shortShip,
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
            OneLine(labelOf(selected).ifBlank { "—" }, modifier = Modifier.weight(1f))
            Text("▾")
        }
        Box {
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { opt ->
                    DropdownMenuItem(
                        text = { OneLine(labelOf(opt)) },
                        onClick = { expanded = false; onSelected(opt) },
                    )
                }
            }
        }
    }
}
