package io.nisfeb.reins.reins

import io.nisfeb.reins.ui.Leaf
import io.nisfeb.reins.ui.PaneNode
import io.nisfeb.reins.ui.Split
import io.nisfeb.reins.ui.WorkspaceState
import java.time.Instant

/** A machine as diagnostics list it: its harness's version and its notes (a restart pending). */
data class DiagMachine(
    val ship: String, val self: Boolean, val online: Boolean, val harness: String,
    val version: HarnessVersion?, val notes: List<String> = emptyList(),
)

/** What "Copy diagnostics" copies; see [diagnosticsText]. */
data class DiagnosticsInfo(
    val now: Long,
    val version: String,
    val platform: String,
    val ship: String,
    val shipProtocol: Long?,
    val machines: List<DiagMachine>,
    val workspace: WorkspaceState?,
    val errors: List<ErrorReport>,
    val actions: List<Action>,
)

/** Diagnostics hold at most this many recent errors. */
const val DIAG_ERRORS_MAX = 20

private fun iso(ms: Long): String = Instant.ofEpochMilli(ms).toString()

private fun PaneNode.layout(): String = when (this) {
    is Leaf -> actionSid(sid)
    is Split -> "${if (dir == io.nisfeb.reins.ui.SplitDir.Vertical) "v" else "h"}(${first.layout()} | ${second.layout()})"
}

/**
 * The text a bug report wants, for the clipboard: this app and platform,
 * the connected ship and protocols, each machine's harness, the
 * workspace's layout (sids only; a tab's name only as "named"), the recent
 * errors (already scrubbed, first lines only) and the action log, oldest
 * first. Never message text, tokens or cookies.
 */
fun diagnosticsText(d: DiagnosticsInfo): String = buildString {
    appendLine("reins diagnostics, ${iso(d.now)}")
    appendLine("app: ${d.version} (protocol $CLIENT_PROTOCOL) on ${d.platform}")
    appendLine("ship: ${d.ship} (desk protocol ${d.shipProtocol ?: "?"})")
    appendLine()
    appendLine("machines:")
    if (d.machines.isEmpty()) appendLine("  none")
    d.machines.forEach { m ->
        append("  ").append(m.ship)
        if (m.self) append(" (this ship)")
        append(": ").append(if (m.online) "online" else "offline").append(", harness ").append(m.harness)
        m.version?.let { append(", ").append(it.version).append(' ').append(it.sha).append(" protocol ").append(it.protocol) }
        m.notes.forEach { append(", ").append(it) }
        appendLine()
    }
    appendLine()
    val ws = d.workspace
    if (ws == null || ws.tabs.isEmpty()) appendLine("workspace: none")
    else {
        appendLine("workspace (${ws.tabs.size} tab${if (ws.tabs.size == 1) "" else "s"}):")
        ws.tabs.forEachIndexed { i, t ->
            append("  tab ").append(i + 1)
            if (i == ws.activeTab) append(" (active)")
            if (t.name != null) append(" named")
            append(": ").append(t.root?.layout() ?: "empty")
            t.focus?.let { append(", focus ").append(actionSid(it)) }
            appendLine()
        }
    }
    appendLine()
    val errors = d.errors.sortedByDescending { it.at }.take(DIAG_ERRORS_MAX)
    appendLine("recent errors (${errors.size} of ${d.errors.size}):")
    if (errors.isEmpty()) appendLine("  none")
    errors.forEach { r ->
        append("  ").append(iso(r.at)).append(' ').append(r.kind).append(' ').append(r.version).append(": ")
        append(scrubSecrets(r.message.lineSequence().firstOrNull().orEmpty()).take(200))
        if (r.action.isNotBlank()) append(" (while: ").append(scrubSecrets(r.action).take(120)).append(")")
        appendLine()
    }
    appendLine()
    appendLine("actions (${d.actions.size}):")
    d.actions.forEach { a ->
        append("  ").append(iso(a.at)).append(' ').append(a.kind)
        if (a.detail.isNotEmpty()) append(' ').append(a.detail)
        appendLine()
    }
}
