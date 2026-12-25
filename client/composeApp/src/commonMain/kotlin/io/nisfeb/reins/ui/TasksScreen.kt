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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.BoardCard
import io.nisfeb.reins.reins.BoardColumn
import io.nisfeb.reins.reins.BoardFilter
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MachineState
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
import io.nisfeb.reins.reins.drSeconds
import io.nisfeb.reins.reins.firstColumn
import io.nisfeb.reins.reins.harnessFeatures
import io.nisfeb.reins.reins.hasUnackedSpecEdit
import io.nisfeb.reins.reins.heldMachineNotes
import io.nisfeb.reins.reins.isDraft
import io.nisfeb.reins.reins.isGeneral
import io.nisfeb.reins.reins.isLive
import io.nisfeb.reins.reins.isTaskHiddenOrArchived
import io.nisfeb.reins.reins.latticeSheetUrl
import io.nisfeb.reins.reins.nextRunAt
import io.nisfeb.reins.reins.nextTickAt
import io.nisfeb.reins.reins.placeableMachines
import io.nisfeb.reins.reins.sheetConcurrencyLabel
import io.nisfeb.reins.reins.sheetPagePreview
import io.nisfeb.reins.reins.taskBoard
import io.nisfeb.reins.reins.taskProjects
import io.nisfeb.reins.reins.visibleSheets
import io.nisfeb.reins.ui.theme.Radii
import io.nisfeb.reins.ui.theme.tint
import io.nisfeb.reins.ui.theme.toneFill

/** A sheet in a line: how many of its tasks run and wait. */
fun sheetChipLabel(sheet: WorkstreamSheet): String = buildString {
    append("${sheet.counts.active} running")
    if (sheet.counts.queued > 0) append(", ${sheet.counts.queued} queued")
    if (sheet.status == SheetStatus.Archived) append(", archived")
}

/** The window open over the board. */
private sealed interface BoardWindow {
    /** A new task; [like] is the one it follows. */
    data class NewTask(val like: Task? = null) : BoardWindow
    data class EditTask(val task: Task) : BoardWindow
    data object Sheets : BoardWindow
    data object NewSheet : BoardWindow
    data class EditSheet(val sheet: WorkstreamSheet) : BoardWindow
    data object Host : BoardWindow
}

/** The columns that are always open, those that want you first, and the ones folded at the edge. */
private val OPEN_COLUMNS = listOf(BoardColumn.NeedsYou, BoardColumn.Queued, BoardColumn.Working, BoardColumn.Review)
private val FOLDED_COLUMNS = listOf(BoardColumn.Parked, BoardColumn.Done)

/**
 * The board: every task, from you, a request or a Lattice sheet, in the
 * column its state puts it in. A card opens the task's window, which holds
 * all it can do.
 */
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
    /** Send a task's session the "/ship" turn; null offers no Ship it. */
    onShip: ((SessionSummary, String) -> Unit)? = null,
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

    var showArchived by rememberSaveable { mutableStateOf(false) }
    var sheetPick by rememberSaveable { mutableStateOf<String?>(null) }
    var projectPick by rememberSaveable { mutableStateOf<String?>(null) }
    var sourcePickName by rememberSaveable { mutableStateOf(SourceFilter.All.name) }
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

    val tickSecs = drSeconds(taskHost?.tick)
    val nextTick = nextTickAt(taskHost?.nextTick, tickSecs, now)
    var window by remember { mutableStateOf<BoardWindow?>(null) }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var columnPick by rememberSaveable { mutableStateOf<String?>(null) }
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

    specDiffTask?.let { task ->
        fun ack(spawn: Boolean) { onAckSpecEdit?.invoke(task.id, spawn); specDiffTask = null }
        SpecEditedDialog(task, onCreateFollowUp = { ack(true) }, onDismissFlag = { ack(false) }, onClose = { specDiffTask = null })
    }

    fun nextRunOf(t: Task) = nextRunAt(t.lastRun, tickSecs, nextTick)
    val close = { window = null }
    when (val w = window) {
        is BoardWindow.NewTask -> TaskFormWindow(placeable, heldNotes, inventoryByShip, dispatch, lastUsed, editing = null, like = w.like,
            drafts = onAddCard != null, onDismiss = close) { project, title, item, assignee, cwd, ready ->
            if (onAddCard != null) onAddCard(project, title, item, assignee, cwd, "", ready) else onAdd(project, item, assignee, cwd)
            close()
        }
        is BoardWindow.EditTask -> TaskFormWindow(placeable, heldNotes, inventoryByShip, dispatch, lastUsed, editing = w.task,
            drafts = false, onDismiss = close) { project, title, item, assignee, cwd, _ ->
            onEditCard?.invoke(w.task.id, project, title, item, assignee, cwd, w.task.meta?.opts.orEmpty())
            close()
        }
        BoardWindow.NewSheet -> SheetFormWindow(placeable, inventoryByShip, dispatch, lastUsed, editing = null, onDismiss = close) { name, concurrency, defaults ->
            onCreateSheet?.invoke(name, concurrency, defaults)
            createdBanner = name to sheetPagePreview(name)
            close()
        }
        is BoardWindow.EditSheet -> SheetFormWindow(placeable, inventoryByShip, dispatch, lastUsed, editing = w.sheet, onDismiss = close) { name, concurrency, defaults ->
            onUpdateSheet?.invoke(w.sheet.id, name, concurrency, defaults)
            close()
        }
        BoardWindow.Sheets -> SheetsWindow(shownSheets, selectedSheet, onPick = { sheetPick = it; close() }, onClose = close)
        BoardWindow.Host -> TaskHostWindow(taskHost, nextTick?.let { if (it <= now + 30) "now" else relativeTime(now, it) },
            deviceOptions, onSetTaskHost, onSetTick, close)
        null -> {}
    }

    opened?.let { id ->
        val c = board.values.firstNotNullOfOrNull { cards -> cards.firstOrNull { it.task.id == id } }
        // gone from the board while its window was open
        if (c == null) { LaunchedEffect(id) { opened = null }; return@let }
        val t = c.task
        val live = t.status == "open"
        val session = c.session
        fun doing(act: () -> Unit): () -> Unit = { opened = null; act() }
        TaskWindow(
            c, cardSays(c, now, nextRunOf(t)), sheet = t.meta?.sheetName ?: t.meta?.sheetId?.let { sheetsById[it]?.name },
            now = now, nextRun = nextRunOf(t),
            acts = TaskActs(
                openSession = c.opens?.let { sid -> doing { onOpenSession(sid, session?.host ?: t.assignee.device) } },
                openChanges = onOpenChanges?.takeIf {
                    session != null && session.agentId == "claude-code" && session.cwd.isNotBlank() && canShowChanges(inventoryByShip[session.host])
                }?.let { f -> doing { f(session!!.sid, session.host) } },
                markReady = onSetReady?.takeIf { t.isDraft() && t.status == "parked" }?.let { f -> doing { f(t.id, true) } },
                resume = doing { onResume(t.id) }.takeIf { t.status == "parked" && !(t.isDraft() && onSetReady != null) },
                run = doing { onRunNow(t.id) }.takeIf { live },
                markDone = doing { onMarkDone(t.id) }.takeIf { live },
                edit = { opened = null; window = BoardWindow.EditTask(t) }
                    .takeIf { onEditCard != null && t.meta?.started != true && t.status in setOf("open", "parked") },
                park = doing { onPark(t.id) }.takeIf { live },
                cancel = doing { onCancel(t.id) }.takeIf { live || t.status == "parked" },
                reviewSpec = { opened = null; specDiffTask = t }.takeIf { t.hasUnackedSpecEdit() },
                followUp = { opened = null; window = BoardWindow.NewTask(like = t) },
                ship = onShip?.takeIf {
                    c.column == BoardColumn.Review && session?.isLive() == true && !session.isGeneral() && "ship" in harnessFeatures(inventoryByShip[session.host])
                }?.let { f -> { text -> f(session!!, text) } },
                delete = { onDelete(t.id) },
            ),
            onClose = { opened = null },
        )
    }

    Scaffold(
        topBar = {
            ReinsTopBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PageTitle("Board")
                        if (projects.isNotEmpty()) ProjectPick(projects, selectedProject) { projectPick = it }
                    }
                },
                navigationIcon = { BackIcon(onClick = onBack) },
                actions = {
                    BoardMenu(
                        latticeConnected = latticeConnected, hasSheets = allSheets.isNotEmpty(), showArchived = showArchived,
                        // where tasks come from is a question only when some come from a sheet
                        source = sourcePick.takeIf { shownSheets.isNotEmpty() || tasks.values.any { it.meta?.source == TaskSource.Sheet } },
                        onOpen = { window = it }, onShowArchived = { showArchived = !showArchived }, onSource = { sourcePickName = it.name },
                    )
                    if (isDesktopWorkspace) Button({ window = BoardWindow.NewTask() }, Modifier.padding(start = 4.dp, end = 8.dp).height(34.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp)) {
                        Icon(PlusGlyph, null, Modifier.padding(end = 6.dp).size(16.dp))
                        Text("New task")
                    } else BarIcon(PlusGlyph, "New task") { window = BoardWindow.NewTask() }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imeAbove(padding)) {
            tasksError?.let { PageNote("$it. Trying again.", tone = StatusTone.Error) }
            hostProblems(taskHost).takeIf { it.isNotEmpty() }?.let { PageNote(it.joinToString("\n"), tone = StatusTone.Error) }
            createdBanner?.let { (name, page) ->
                val at = allSheets.firstOrNull { it.name == name }?.page?.takeIf { it.isNotBlank() } ?: page
                SheetCreatedBanner(name, at, copiedPage == at, { openLatticePage(at) }, { copyLatticeLink(at); copiedPage = at }, { createdBanner = null })
            }
            selectedSheet?.let { sheet ->
                SheetStrip(
                    sheet, now, copiedPage == sheet.page,
                    onOpenLattice = { openLatticePage(sheet.page) },
                    onCopyLink = { copyLatticeLink(sheet.page); copiedPage = sheet.page },
                    onSyncNow = { onSyncSheet?.invoke(sheet.id) },
                    onEdit = { window = BoardWindow.EditSheet(sheet) },
                    onArchive = { archiveConfirm = sheet },
                    onAll = { sheetPick = null },
                )
            }
            // what the menu hides or adds stays in sight, a press from undone
            if (showArchived || sourcePick != SourceFilter.All) Row(
                Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val x: @Composable () -> Unit = { Icon(CloseGlyph, null, Modifier.size(14.dp)) }
                if (sourcePick != SourceFilter.All) ChoiceChip(true, { sourcePickName = SourceFilter.All.name }, { Text(sourceWords(sourcePick)) }, trailingIcon = x)
                if (showArchived) ChoiceChip(true, { showArchived = false }, { Text("With archived") }, trailingIcon = x)
            }

            val card: @Composable (BoardCard) -> Unit = { c -> TaskCard(c, cardSays(c, now, nextRunOf(c.task))) { opened = c.task.id } }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                when {
                    visibleTasks.isEmpty() && allSheets.isEmpty() -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("No tasks yet", style = MaterialTheme.typography.titleSmall)
                        Text("A task waits in the queue until its machine is free, then an agent does it in a session of its own.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    maxWidth < NARROW_SCREEN -> NarrowBoard(board, columnPick, { columnPick = it }, card)
                    else -> WideBoard(board, maxWidth, card)
                }
            }
        }
    }
}

/** Which project's tasks show. */
@Composable
private fun ProjectPick(projects: List<String>, chosen: String?, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }, Modifier.testTag("filter-project"), contentPadding = PaddingValues(horizontal = 8.dp)) {
            OneLine(chosen?.substringAfterLast('/') ?: "All projects", Modifier.weight(1f, fill = false), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(ChevronDownGlyph, null, Modifier.padding(start = 2.dp).size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(open, { open = false }) {
            PickRow("All projects", chosen == null, Modifier.testTag("filter-project-all")) { open = false; onPick(null) }
            projects.forEach { p -> PickRow(p, p == chosen, Modifier.testTag("filter-project-$p")) { open = false; onPick(p) } }
        }
    }
}

/** A menu row that is one of a set, ticked when it is the one. */
@Composable
private fun PickRow(label: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) = DropdownMenuItem(
    text = { OneLine(label) }, onClick = onClick, modifier = modifier.semantics { selected = on },
    trailingIcon = if (on) ({ Icon(CheckGlyph, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary) }) else null,
)

private fun sourceWords(s: SourceFilter) = when (s) {
    SourceFilter.All -> "From anywhere"
    SourceFilter.Sheets -> "From sheets"
    SourceFilter.Manual -> "Made here"
}

@Composable
private fun BoardMenu(
    latticeConnected: Boolean,
    hasSheets: Boolean,
    showArchived: Boolean,
    source: SourceFilter?,
    onOpen: (BoardWindow) -> Unit,
    onShowArchived: () -> Unit,
    onSource: (SourceFilter) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    fun pick(act: () -> Unit) { open = false; act() }
    Box {
        BarIcon(MoreHorizGlyph, "Board options") { open = true }
        DropdownMenu(open, { open = false }) {
            MenuRow("How tasks run…") { pick { onOpen(BoardWindow.Host) } }
            DropdownMenuItem(
                text = { Column { Text("New sheet…"); if (!latticeConnected) Text("Needs Lattice on your ship", style = MaterialTheme.typography.bodySmall) } },
                onClick = { pick { onOpen(BoardWindow.NewSheet) } }, enabled = latticeConnected, modifier = Modifier.testTag("new-sheet-button"),
            )
            if (hasSheets) MenuRow("Sheets…") { pick { onOpen(BoardWindow.Sheets) } }
            PickRow("Show archived", showArchived, Modifier.testTag("toggle-show-archived")) { pick(onShowArchived) }
            if (source != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SourceFilter.entries.forEach { s -> PickRow(sourceWords(s), s == source, Modifier.testTag("filter-source-${s.name}")) { pick { onSource(s) } } }
            }
        }
    }
}

/** The sheets tasks come from. Picking one shows only its tasks, and what can be done with it. */
@Composable
private fun SheetsWindow(sheets: List<WorkstreamSheet>, chosen: WorkstreamSheet?, onPick: (String?) -> Unit, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text("Sheets", style = MaterialTheme.typography.titleMedium) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Pick one to see only its tasks, and to edit, sync or archive it.", Modifier.padding(bottom = 10.dp))
            Panel(padding = false) {
                PanelRow("All tasks", Modifier.testTag("filter-sheet-all"), selected = chosen == null, onClick = { onPick(null) })
                sheets.forEach { s ->
                    PanelDivider()
                    PanelRow(s.name, Modifier.testTag("filter-sheet-${s.id}"), subtitle = sheetChipLabel(s), selected = s.id == chosen?.id, onClick = { onPick(s.id) })
                }
            }
        }
    },
    confirmButton = { TextButton(onClose) { Text("Close") } },
)

/** The sheet whose tasks show: how it stands, and what can be done with it. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SheetStrip(
    sheet: WorkstreamSheet,
    now: Long,
    copied: Boolean,
    onOpenLattice: () -> Unit,
    onCopyLink: () -> Unit,
    onSyncNow: () -> Unit,
    onEdit: () -> Unit,
    onArchive: () -> Unit,
    onAll: () -> Unit,
) {
    val archived = sheet.status == SheetStatus.Archived
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Panel(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).testTag("workstream-strip"), tone = StatusTone.Error.takeIf { sheet.status == SheetStatus.Error }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OneLine(sheet.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleSmall)
            when (sheet.status) {
                SheetStatus.Creating -> TonePill("Creating", StatusTone.Working)
                SheetStatus.Error -> TonePill("Sync error", StatusTone.Error)
                SheetStatus.Archived -> TonePill("Archived", StatusTone.Quiet)
                else -> {}
            }
            Spacer(Modifier.weight(1f))
            SmallIcon(CloseGlyph, "Show all tasks", onAll)
        }
        Text(
            listOf(sheet.page, sheetConcurrencyLabel(sheet), sheet.lastSync?.let { "synced ${relativeTime(now, minOf(it, now))}" } ?: "not synced yet")
                .filter { it.isNotBlank() }.joinToString(", "),
            Modifier.testTag("workstream-concurrency"), style = MaterialTheme.typography.bodySmall, color = quiet,
        )
        if (sheet.lastError.isNotBlank()) Text(sheet.lastError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        FlowRow(Modifier.padding(top = 2.dp)) {
            StripAct("Open & share in Lattice", onOpenLattice)
            StripAct(if (copied) "Copied link" else "Copy link", onCopyLink)
            if (!archived) {
                StripAct("Sync now", onSyncNow)
                StripAct("Edit", onEdit)
                StripAct("Archive", onArchive)
            }
        }
    }
}

/** Shown once a new sheet is made: where it is, to open or share. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SheetCreatedBanner(name: String, page: String, copied: Boolean, onOpenLattice: () -> Unit, onCopyLink: () -> Unit, onDismiss: () -> Unit) =
    Panel(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).testTag("sheet-created-banner")) {
        Text("$name is ready at $page", style = MaterialTheme.typography.bodyMedium)
        FlowRow {
            StripAct("Open & share in Lattice", onOpenLattice)
            StripAct(if (copied) "Copied link" else "Copy link", onCopyLink)
            StripAct("Dismiss", onDismiss)
        }
    }

@Composable
private fun StripAct(label: String, onClick: () -> Unit) =
    TextButton(onClick, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(label) }

/** The board on a wide screen: four columns, and two folded at the edge until they are opened. */
@Composable
private fun WideBoard(board: Map<BoardColumn, List<BoardCard>>, width: Dp, card: @Composable (BoardCard) -> Unit) {
    var unfolded by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val shown = OPEN_COLUMNS + FOLDED_COLUMNS.filter { it.name in unfolded }
    val folded = FOLDED_COLUMNS.filter { it.name !in unfolded }
    val gap = 12.dp
    // an even share of the width, down to one a card still reads in; then the board scrolls sideways
    val each = ((width - 32.dp - (FOLDED + gap) * folded.size - gap * (shown.size - 1)) / shown.size).coerceAtLeast(206.dp)
    Row(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(gap)) {
        // in the board's own order: Parked and Done at the end, folded or not
        (OPEN_COLUMNS + FOLDED_COLUMNS).forEach { col ->
            val cards = board[col].orEmpty()
            if (col in folded) FoldedColumn(col, cards.size) { unfolded = unfolded + col.name }
            else Column(Modifier.width(each).fillMaxHeight()) {
                ColumnHeader(col, cards.size, onFold = if (col in FOLDED_COLUMNS) ({ unfolded = unfolded - col.name }) else null)
                BoardList(col, cards, card)
            }
        }
    }
}

private val FOLDED = 42.dp

/** A column's mark, name and how many cards it holds. One that folds has a chevron, and a press folds it. */
@Composable
private fun ColumnHeader(col: BoardColumn, count: Int, onFold: (() -> Unit)?) = Row(
    Modifier.fillMaxWidth().clip(Radii.sm)
        .then(if (onFold != null) Modifier.clickable(role = Role.Button, onClickLabel = "Fold", onClick = onFold) else Modifier)
        .heightIn(min = 38.dp).padding(horizontal = 8.dp)
        .semantics(mergeDescendants = true) { contentDescription = "${col.label}: $count" },
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
) {
    if (onFold != null) Icon(ChevronDownGlyph, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    // a new result's dot, as a session's row draws it
    else if (col == BoardColumn.Review) Box(Modifier.size(8.dp).background(toneFill(StatusTone.Working), CircleShape))
    else StatusDot(columnTone(col))
    val style = MaterialTheme.typography.labelLarge
    Text(col.label, style = style, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text("$count", style = style, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A column put away: its name on its side, and a press shows it. */
@Composable
private fun FoldedColumn(col: BoardColumn, count: Int, onOpen: () -> Unit) = Box(
    Modifier.padding(top = 8.dp).width(FOLDED).height(130.dp).clip(Radii.lg).background(cardColor())
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, Radii.lg).clickable(onClick = onOpen)
        .clearAndSetSemantics { contentDescription = "Show ${col.label}: $count"; role = Role.Button; onClick { onOpen(); true } },
    contentAlignment = Alignment.TopCenter,
) {
    Text(
        "${col.label}, $count", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 12.dp).layout { text, _ ->
            // laid out along its own line, then given the box it fills once turned
            val p = text.measure(Constraints())
            layout(p.height, p.width) { p.place((p.height - p.width) / 2, (p.width - p.height) / 2) }
        }.rotate(90f),
    )
}

/** The mark a column's heading carries: needs you asks, working spins. */
private fun columnTone(col: BoardColumn): StatusTone = when (col) {
    BoardColumn.NeedsYou -> StatusTone.Attention
    BoardColumn.Working -> StatusTone.Working
    else -> StatusTone.Quiet
}

/** One column's cards, scrolling on their own. */
@Composable
private fun BoardList(col: BoardColumn, cards: List<BoardCard>, card: @Composable (BoardCard) -> Unit) = LazyColumn(
    modifier = Modifier.fillMaxSize().testTag("board-${col.name}"),
    contentPadding = PaddingValues(bottom = 16.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    if (cards.isEmpty()) item {
        Text("Nothing here.", Modifier.padding(horizontal = 8.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall)
    }
    items(cards, key = { it.task.id }) { card(it) }
}

/** The board on a phone: a chip per column with its count, and the picked one's cards. */
@Composable
private fun NarrowBoard(board: Map<BoardColumn, List<BoardCard>>, pick: String?, onPick: (String) -> Unit, card: @Composable (BoardCard) -> Unit) {
    val col = BoardColumn.entries.firstOrNull { it.name == pick } ?: firstColumn(board)
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            (OPEN_COLUMNS + FOLDED_COLUMNS).forEach { c ->
                ChoiceChip(selected = c == col, onClick = { onPick(c.name) }, label = { Text("${c.label} ${board[c].orEmpty().size}") })
            }
        }
        Box(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 6.dp)) { BoardList(col, board[col].orEmpty(), card) }
    }
}
