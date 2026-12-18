package io.nisfeb.reins.reins

/**
 * One row of the fleet mission-control grid (F1), derived from a
 * [SessionSummary] the store already holds. PURE, Compose-free so it can be
 * unit-tested without a live channel. [activity] is the P1 activity label when
 * the client has that session's log loaded (null otherwise); [working] mirrors
 * [SessionSummary.isWorking].
 */
data class FleetRow(
    val sid: Sid,
    val host: String,
    val title: String,
    val project: String,
    val account: String,
    val model: String,
    val events: Long,
    val status: String,
    val working: Boolean,
    val active: Long,
    /** Compact cumulative-spend label (F1), e.g. "$0.42"; "" when nothing spent or unknown. */
    val spend: String = "",
    /** Compact git-state label (F2, read-only), e.g. "main +2 ~3"; "" when unknown or a non-git cwd. */
    val git: String = "",
    /** The P1 activity label when the session's log is loaded; null otherwise. */
    val activity: String? = null,
    /** The session's needs-attention reason (F3); null when none is warranted. Drives a loud marker. */
    val needsAttention: String? = null,
    /** Whether bulk "End idle" should end this row (running, idle, unstarred, not waiting/system). */
    val endableIdle: Boolean = false,
    /** Whether this endable idle row has an unread reply, for the bulk-end confirmation dialog. */
    val unread: Boolean = false,
)

/** A machine's rows for the grid: its ship and that host's sessions, in display order. */
data class FleetGroup(val host: String, val rows: List<FleetRow>)

/** The model a session started with, from its stored opts; "" when none (the SDK default). */
fun SessionSummary.sessionModel(): String = toStartInfo().model.orEmpty()

/**
 * The fleet grid's groups: every session the controller knows, grouped by
 * [SessionSummary.host]. Within a group, working sessions come first, then the
 * rest; ties break by most-recent [SessionSummary.active]. Groups are ordered
 * by their host's most-recent activity, so the busiest machine leads.
 *
 * [activity] supplies the P1 label for a session whose log is loaded (the store
 * passes [ReinsStore.activityOf]); a row without one just shows working/idle.
 */
fun fleetRows(
    summaries: List<SessionSummary>,
    waiting: (Sid) -> Boolean = { false },
    starred: (SessionSummary) -> Boolean = { it.starred },
    unread: (SessionSummary) -> Boolean = { false },
    activity: (Sid) -> String? = { null },
): List<FleetGroup> {
    // working first, then newest active; a stable sort keeps input order on a full tie
    val order = compareByDescending<SessionSummary> { it.isWorking() }.thenByDescending { it.active }
    return summaries
        .groupBy { it.host }
        .map { (host, rows) ->
            FleetGroup(
                host = host,
                rows = rows.sortedWith(order).map { s ->
                    val endable = isEndableIdle(s, waiting(s.sid), starred(s))
                    FleetRow(
                        sid = s.sid,
                        host = s.host,
                        // the project has its own column here
                        title = s.sessionSummaryTitle(),
                        project = s.project.ifBlank { if (s.isGeneral()) "general" else "" },
                        account = s.account,
                        model = s.sessionModel(),
                        events = s.events,
                        status = sessionStatusLabel(s),
                        working = s.isWorking(),
                        active = s.active,
                        spend = s.spend.label(),
                        git = s.git?.label() ?: "",
                        activity = activity(s.sid),
                        needsAttention = s.needsAttention,
                        endableIdle = endable,
                        unread = endable && unread(s),
                    )
                },
            )
        }
        // the machine with the newest activity (any session) leads the grid
        .sortedByDescending { g -> g.rows.maxOfOrNull { it.active } ?: 0L }
}
