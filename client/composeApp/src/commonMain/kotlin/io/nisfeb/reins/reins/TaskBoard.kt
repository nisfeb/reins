package io.nisfeb.reins.reins

import io.nisfeb.reins.ui.DONE_TOKEN
import io.nisfeb.reins.ui.plainLines

// The task board: where each task stands, told from the task and its bound
// session. Nothing here is stored: a column is derived every time, so a
// task moves on its own as its session does.

/** The board's columns, in the order they are shown. */
enum class BoardColumn(val label: String) {
    Parked("Parked"), Queued("Queued"), Working("Working"), NeedsYou("Needs you"), Review("Review"), Done("Done")
}

/**
 * The column [task] stands in. [session] is its bound session as the ship
 * lists it (null when it has none, or one this ship does not know);
 * [waiting] is whether that session has a permission request or question
 * open here.
 *
 *  - parked: Parked, whatever its session does
 *  - done or cancelled: Done, whatever its session does
 *  - a live session that asks (waiting, or needs-attention raised), or
 *    that is orphaned or unreachable: Needs you
 *  - a live session starting, or with a turn in flight or of unknown
 *    state: Working
 *  - a live session whose turn is over, or a finished one: Review
 *  - no session: Review when it left a result since the last prompt (it
 *    stopped, and nothing has started since), else Queued
 */
fun taskColumn(task: Task, session: SessionSummary?, waiting: Boolean = false): BoardColumn {
    if (task.status == "parked") return BoardColumn.Parked
    if (task.status != "open") return BoardColumn.Done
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
 * since it was made); queued since it was made; working since its last prompt (else its
 * session's start); asking or up for review since its session last moved
 * (else since its result); done since its result (else its last run).
 */
fun columnSince(task: Task, column: BoardColumn, session: SessionSummary?): Long? {
    val moved = session?.active?.takeIf { it > 0 }
    return when (column) {
        // ponytail: the ship keeps no parked-at time; add one if the age misleads
        BoardColumn.Parked -> moved ?: task.lastRun ?: daToUnix(task.created)
        BoardColumn.Queued -> daToUnix(task.created)
        BoardColumn.Working -> task.lastRun ?: session?.created?.takeIf { it > 0 }
        BoardColumn.NeedsYou -> moved
        BoardColumn.Review -> moved ?: task.result?.at
        BoardColumn.Done -> task.result?.at ?: task.lastRun
    }
}

/**
 * The line under a card: why its session asks, when it does; else the last
 * line the agent wrote ([preview], what this client has of the session's
 * output); else the last line of the task's result.
 */
fun cardLine(task: Task, column: BoardColumn, session: SessionSummary?, preview: String?): String? {
    // plain, as the session list's preview: markdown dropped, the done token gone
    val last = { s: String? -> s?.let { plainLines(it.replace(DONE_TOKEN, "")) }?.lastOrNull()?.trim() }
    if (column == BoardColumn.NeedsYou) session?.needsAttention?.ifBlank { null }?.let { return it }
    return last(preview) ?: last(task.result?.text)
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

/**
 * The board for [tasks] of [group] (null: all): every column, each with
 * its cards, the one longest in its column last. Done lists the done ones
 * before the cancelled.
 */
fun taskBoard(
    tasks: Collection<Task>,
    sessions: Map<Sid, SessionSummary>,
    waiting: (Sid) -> Boolean = { false },
    preview: (Sid) -> String? = { null },
    group: String? = null,
): Map<BoardColumn, List<BoardCard>> {
    val cards = tasks.filter { group == null || taskGroup(it) == group }.map { t ->
        val s = t.session?.let { sessions[it] }
        val col = taskColumn(t, s, t.session?.let(waiting) == true)
        BoardCard(t, col, s, t.session ?: t.result?.session, columnSince(t, col, s),
            cardLine(t, col, s, t.session?.let(preview)))
    }
    val order = compareBy<BoardCard> { it.task.status == "cancelled" }
        .thenByDescending { it.since ?: 0L }.thenBy { it.task.item }.thenBy { it.task.id }
    return BoardColumn.entries.associateWith { c -> cards.filter { it.column == c }.sortedWith(order) }
}

/** The column a narrow board opens on: the first with cards, those that want a human first. */
fun firstColumn(board: Map<BoardColumn, List<BoardCard>>): BoardColumn =
    listOf(BoardColumn.NeedsYou, BoardColumn.Review, BoardColumn.Working, BoardColumn.Queued, BoardColumn.Parked, BoardColumn.Done)
        .firstOrNull { !board[it].isNullOrEmpty() } ?: BoardColumn.Queued
