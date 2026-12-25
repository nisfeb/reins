package io.nisfeb.reins.reins

import io.nisfeb.reins.ui.DONE_TOKEN
import io.nisfeb.reins.ui.plainLines

// The unified task board: where each card stands, derived from the task, its
// metadata, and its bound session. Nothing here is stored: columns and filters
// are derived every time, so cards move as sessions and Lattice sheets change.

/** The board's columns, in the order they are shown. */
enum class BoardColumn(val label: String) {
    Parked("Parked"), Queued("Queued"), Working("Working"), NeedsYou("Needs you"), Review("Review"), Done("Done")
}

/** Source facet for filtering the unified global Kanban board. */
enum class SourceFilter(val label: String) {
    All("All"),
    Sheets("Sheets"),
    Manual("Manual"),
}

/** Multi-facet filter state for the unified global Kanban board. */
data class BoardFilter(
    val sheetId: String? = null,
    val project: String? = null,
    val source: SourceFilter = SourceFilter.All,
    val showArchived: Boolean = false,
)

/**
 * The column [task] stands in. [session] is its bound session as the ship
 * lists it (null when it has none, or one this ship does not know);
 * [waiting] is whether that session has a permission request or question
 * open here.
 *
 *  - parked (including draft rows): Parked, whatever its session does
 *  - done or cancelled: Done, whatever its session does
 *  - a live session that asks (waiting, or needs-attention raised), or
 *    that is orphaned or unreachable: Needs you
 *  - a live session starting, or with a turn in flight or of unknown
 *    state: Working
 *  - a live session whose turn is over, or a finished one: Review
 *  - one whose last run failed: Needs you
 *  - no session: Review when it left a result since the last prompt (it
 *    stopped, and nothing has started since), else Queued
 */
fun taskColumn(task: Task, session: SessionSummary?, waiting: Boolean = false): BoardColumn {
    if (task.status == "parked") return BoardColumn.Parked
    if (task.status != "open") return BoardColumn.Done
    if (taskFailed(task, session)) return BoardColumn.NeedsYou
    if (session == null) {
        val r = task.result ?: return BoardColumn.Queued
        return if (task.lastRun == null || r.at >= task.lastRun) BoardColumn.Review else BoardColumn.Queued
    }
    if (!session.isLive()) return BoardColumn.Review
    if (waiting || !session.needsAttention.isNullOrBlank()) return BoardColumn.NeedsYou
    if (session.status !in RUNNING_STATUSES) return BoardColumn.NeedsYou
    // idle only when the ship says so: an unknown turn is still busy
    return if (session.status == "running" && session.turn == TurnState.Idle) BoardColumn.Review else BoardColumn.Working
}

/** Whether an open [task]'s last run failed, and nothing has started since. */
fun taskFailed(task: Task, session: SessionSummary?): Boolean = when {
    task.status != "open" || session?.isLive() == true -> false
    session != null -> session.status == "failed"
    else -> task.result?.let { it.status == "failed" && (task.lastRun == null || it.at >= task.lastRun) } == true
}

/**
 * A task on the board: its [column], the [session] it is bound to (as
 * listed), the session a tap [opens] (the bound one, else its result's),
 * [since] when it has stood in this column (unix seconds; null when not
 * known) and the [line] under it.
 */
data class BoardCard(
    val task: Task,
    val column: BoardColumn,
    val session: SessionSummary?,
    val opens: Sid?,
    val since: Long?,
    val line: String?,
)

/**
 * Since when [task] has stood in [column], as near as the ship's records
 * say: parked since its session last moved (else its last run, else
 * since it was made); queued since queued-at (else since it was made);
 * working since its last prompt (else its session's start); asking or up
 * for review since its session last moved (else since its result); done
 * since its result (else its last run).
 */
fun columnSince(task: Task, column: BoardColumn, session: SessionSummary?): Long? {
    val moved = session?.active?.takeIf { it > 0 }
    return when (column) {
        BoardColumn.Parked -> moved ?: task.lastRun ?: daToUnix(task.created)
        BoardColumn.Queued -> task.meta?.queuedAt ?: daToUnix(task.created)
        BoardColumn.Working -> task.lastRun ?: session?.created?.takeIf { it > 0 }
        BoardColumn.NeedsYou -> moved ?: task.result?.at
        BoardColumn.Review -> moved ?: task.result?.at
        BoardColumn.Done -> task.result?.at ?: task.lastRun
    }
}

/**
 * The line under a card: why its session asks, when it does; else the last
 * line the agent wrote ([preview], what this client has of the session's
 * output); else the last line of the task's result; else any operational note
 * recorded on the card's metadata.
 */
fun cardLine(task: Task, column: BoardColumn, session: SessionSummary?, preview: String?): String? {
    // plain, as the session list's preview: markdown dropped, the done token gone
    val last = { s: String? -> s?.let { plainLines(it.replace(DONE_TOKEN, "")) }?.lastOrNull()?.trim() }
    if (column == BoardColumn.NeedsYou) session?.needsAttention?.ifBlank { null }?.let { return it }
    return last(preview) ?: last(task.result?.text) ?: task.meta?.note?.trim()?.ifBlank { null }
}

/**
 * The set of work a task belongs to, as [sessionGroup] says of a session:
 * its project's first path part, else the directory its own sits in, else
 * "other".
 */
fun taskGroup(t: Task): String =
    t.project.substringBefore('/', "").ifBlank {
        t.cwd.trimEnd('/').substringBeforeLast('/', "").substringAfterLast('/').ifBlank { "other" }
    }

/** The groups among [all], most tasks first; empty unless there are two or more. */
fun taskGroups(all: Collection<Task>): List<String> =
    all.groupingBy(::taskGroup).eachCount().entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .map { it.key }.takeIf { it.size >= 2 }.orEmpty()

/** Whether [task] is hidden from the active board (explicitly hidden or from an archived sheet). */
fun isTaskHiddenOrArchived(task: Task, archivedSheetIds: Set<String> = emptySet()): Boolean {
    val meta = task.meta ?: return false
    if (meta.hidden) return true
    val sid = meta.sheetId
    return sid != null && sid in archivedSheetIds
}

/** Whether [task] matches [source]. Migrated legacy requests count under Manual. */
fun matchesSource(task: Task, source: SourceFilter): Boolean = when (source) {
    SourceFilter.All -> true
    SourceFilter.Sheets -> task.meta?.source == TaskSource.Sheet
    SourceFilter.Manual -> task.meta == null || task.meta.source == TaskSource.Manual || task.meta.source == TaskSource.Request
}

/** Whether [task] passes all facets of [filter] (plus optional legacy [group]). */
fun matchesBoardFilter(
    task: Task,
    filter: BoardFilter,
    archivedSheetIds: Set<String> = emptySet(),
    group: String? = null,
): Boolean {
    if (!filter.showArchived && isTaskHiddenOrArchived(task, archivedSheetIds)) return false
    if (filter.sheetId != null && task.meta?.sheetId != filter.sheetId) return false
    if (filter.project != null && task.project != filter.project) return false
    if (!matchesSource(task, filter.source)) return false
    if (group != null && taskGroup(task) != group) return false
    return true
}

/** Distinct projects present among visible [tasks], most tasks first. */
fun taskProjects(
    tasks: Collection<Task>,
    showArchived: Boolean = false,
    archivedSheetIds: Set<String> = emptySet(),
): List<String> =
    tasks.asSequence()
        .filter { showArchived || !isTaskHiddenOrArchived(it, archivedSheetIds) }
        .map { it.project.trim() }
        .filter { it.isNotEmpty() }
        .groupingBy { it }
        .eachCount()
        .entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .map { it.key }

/**
 * The board for [tasks] filtered by [filter] (and optional legacy [group]):
 * every column, each with its cards. Queued cards sort by explicit priority
 * and sheet row order before recency; Done lists done before cancelled.
 */
fun taskBoard(
    tasks: Collection<Task>,
    sessions: Map<Sid, SessionSummary>,
    waiting: (Sid) -> Boolean = { false },
    preview: (Sid) -> String? = { null },
    group: String? = null,
    filter: BoardFilter = BoardFilter(),
    archivedSheetIds: Set<String> = emptySet(),
): Map<BoardColumn, List<BoardCard>> {
    val cards = tasks
        .filter { matchesBoardFilter(it, filter, archivedSheetIds, group) }
        .map { t ->
            val s = t.session?.let { sessions[it] }
            val col = taskColumn(t, s, t.session?.let(waiting) == true)
            BoardCard(
                t, col, s, t.session ?: t.result?.session, columnSince(t, col, s),
                cardLine(t, col, s, t.session?.let(preview)),
            )
        }
    val defaultOrder = compareBy<BoardCard> { it.task.status == "cancelled" }
        .thenByDescending { it.since ?: 0L }
        .thenBy { it.task.item }
        .thenBy { it.task.id }
    val queuedOrder = compareBy<BoardCard> { it.task.meta?.priority ?: 100L }
        .thenBy { it.task.meta?.rowOrder ?: Long.MAX_VALUE }
        .thenByDescending { it.since ?: 0L }
        .thenBy { it.task.item }
        .thenBy { it.task.id }
    return BoardColumn.entries.associateWith { c ->
        val order = if (c == BoardColumn.Queued) queuedOrder else defaultOrder
        cards.filter { it.column == c }.sortedWith(order)
    }
}

/** The column a narrow board opens on: the first with cards, those that want a human first. */
fun firstColumn(board: Map<BoardColumn, List<BoardCard>>): BoardColumn =
    listOf(BoardColumn.NeedsYou, BoardColumn.Review, BoardColumn.Working, BoardColumn.Queued, BoardColumn.Parked, BoardColumn.Done)
        .firstOrNull { !board[it].isNullOrEmpty() } ?: BoardColumn.Queued

/** Visible sheets for the filter bar: active/creating/error sheets, plus archived when [showArchived] is true. */
fun visibleSheets(sheets: List<WorkstreamSheet>, showArchived: Boolean): List<WorkstreamSheet> =
    sheets.filter { showArchived || it.status != SheetStatus.Archived }

/** Compact concurrency summary for a workstream sheet strip (e.g. "1/1 active" or "2/3 active · worktrees on"). */
fun sheetConcurrencyLabel(sheet: WorkstreamSheet): String = buildString {
    append("${sheet.counts.active}/${sheet.concurrency} active")
    if (sheet.concurrency > 1) append(" · worktrees on")
}
