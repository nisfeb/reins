package io.nisfeb.reins.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.MoveOffer
import io.nisfeb.reins.reins.MovePreflight
import io.nisfeb.reins.reins.MoveProgress
import io.nisfeb.reins.reins.MoveRow
import io.nisfeb.reins.reins.MoveTarget
import io.nisfeb.reins.reins.moveAllTargetLine
import io.nisfeb.reins.reins.moveConfirmLines
import io.nisfeb.reins.reins.moveRowsSummary
import io.nisfeb.reins.reins.moveTargetLine
import io.nisfeb.reins.reins.moveUntrackedHeading
import io.nisfeb.reins.reins.shortShip

/** The machine and account a move goes to, as the two pickers hold them. */
private class MovePick(targets: List<MoveTarget>, account: String?, accountsOf: (String) -> List<String>?, fallback: List<String>) {
    var toHost by mutableStateOf(targets.firstOrNull { it.able }?.host ?: "")
    var toAccount by mutableStateOf(account ?: "")
    val accountsOf: (String) -> List<String> = { h -> accountsOf(h)?.ifEmpty { null } ?: (listOfNotNull(account) + fallback).distinct() }
}

/** Every machine with what will happen there, then the target's own accounts. */
@Composable
private fun MovePickers(
    pick: MovePick, targets: List<MoveTarget>, enabled: Boolean,
    labelOf: (host: String, account: String) -> String,
    /** What will happen on a machine, under its name. */
    line: (MoveTarget) -> String,
) {
    Text("Machine", style = MaterialTheme.typography.titleSmall)
    if (targets.isEmpty()) Text("No other machine is known.", color = MaterialTheme.colorScheme.error)
    targets.forEach { t ->
        val on = enabled && t.able
        Row(Modifier.fillMaxWidth().clickable(enabled = on) { pick.toHost = t.host }, verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = pick.toHost == t.host, onClick = { pick.toHost = t.host }, enabled = on)
            Column {
                Text(shortShip(t.host))
                Text(line(t), style = MaterialTheme.typography.bodySmall,
                    color = if (t.able) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            }
        }
    }
    val accounts = pick.accountsOf(pick.toHost)
    if (pick.toAccount !in accounts && accounts.isNotEmpty()) pick.toAccount = accounts.first()
    if (pick.toHost.isNotEmpty()) {
        Text("Account on ${shortShip(pick.toHost)}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
        accounts.forEach { a ->
            Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { pick.toAccount = a }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = pick.toAccount == a, onClick = { pick.toAccount = a }, enabled = enabled)
                Text(labelOf(pick.toHost, a))
            }
        }
    }
}

/** What the source found, before anything is pushed: each thing the move will do, then the untracked files it will carry. */
@Composable
private fun MoveLook(p: MovePreflight, target: MoveTarget, project: String?, accountLabel: String) {
    moveConfirmLines(p, target, project, accountLabel).forEach {
        Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
    }
    moveUntrackedHeading(p)?.let { heading ->
        Text(heading, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(top = 10.dp))
        Column(Modifier.testTag("moveUntracked")) {
            p.untrackedFirst.forEach {
                Text(it, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
            }
        }
        Text("They have never been committed. Check that none holds a secret.", style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 4.dp))
    }
}

/**
 * Move a session to another machine: pick the machine and the account,
 * read what the source says it will carry, confirm, then watch each step.
 * A failure says why, and offers what can be done instead.
 */
@Composable
fun MoveDialog(
    project: String?, account: String?,
    targets: List<MoveTarget>,
    progress: MoveProgress?,
    /** Start the look at the session: nothing is pushed until [onConfirm]. */
    onGo: (toHost: String, toAccount: String) -> Unit,
    /** The user's answer to the look. */
    onConfirm: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    /** A machine's own Claude accounts (from its inventory), null when not known. */
    accountsOf: (String) -> List<String>? = { null },
    /** Every account known anywhere, for a machine that does not say. */
    knownAccounts: List<String> = emptyList(),
    labelOf: (host: String, account: String) -> String = { _, a -> a.ifBlank { "default" } },
    /** The transcript-only handoff, for a machine or project a move cannot reach. */
    onHandoff: (() -> Unit)? = null,
    /** Over the transcript cap: carry on in a fresh session there instead. */
    onFresh: ((toHost: String, toAccount: String) -> Unit)? = null,
) {
    val pick = remember { MovePick(targets, account, accountsOf, knownAccounts) }
    val look = progress as? MoveProgress.Confirm
    val running = progress is MoveProgress.Step
    val failed = progress as? MoveProgress.Failed
    val target = targets.firstOrNull { it.host == pick.toHost }
    AlertDialog(
        onDismissRequest = { if (!running && look == null) onDismiss() },
        title = { Text(if (look != null) "Move it to ${shortShip(pick.toHost)}?" else "Move this session") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (look != null && target != null) {
                    MoveLook(look.preflight, target, project, labelOf(pick.toHost, pick.toAccount))
                } else {
                    MovePickers(pick, targets, enabled = !running, labelOf = labelOf) { moveTargetLine(it, project) }
                    when {
                        progress is MoveProgress.Step -> Text(progress.text, modifier = Modifier.padding(top = 8.dp))
                        failed != null -> Text("Not moved: ${failed.text}", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                        else -> Text("The session's commits, uncommitted changes and conversation go with it. The first step only looks: you confirm before anything is pushed.",
                            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                    }
                }
            }
        },
        confirmButton = {
            if (look != null) TextButton(onClick = { onConfirm(true) }) { Text("Move it") }
            else TextButton(enabled = !running && target?.able == true && pick.toAccount.isNotEmpty(),
                onClick = { onGo(pick.toHost, pick.toAccount) }) { Text(if (failed != null) "Try again" else "Move") }
        },
        dismissButton = {
            Row {
                if (look != null) TextButton(onClick = { onConfirm(false) }) { Text("Cancel") }
                else {
                    if (failed?.offer == MoveOffer.Fresh && onFresh != null && target != null) {
                        TextButton(onClick = { onFresh(pick.toHost, pick.toAccount) }) { Text("Continue in a fresh session there") }
                    }
                    if (onHandoff != null && !running) TextButton(onClick = onHandoff) { Text("Hand off transcript only…") }
                    TextButton(enabled = !running, onClick = onDismiss) { Text("Close") }
                }
            }
        },
    )
}

/**
 * Move every Claude session running on a machine to another, one after
 * the other: each has its line and its outcome. A session with untracked
 * files to carry stops for the same look a single move shows.
 */
@Composable
fun MoveAllDialog(
    host: String,
    /** The sessions that would move, by title. */
    titles: List<String>,
    targets: List<MoveTarget>,
    rows: List<MoveRow>,
    /** The machines as a session of [project] would find them: which hold it already. */
    targetsFor: (project: String?) -> List<MoveTarget> = { targets },
    onGo: (toHost: String, toAccount: String) -> Unit,
    onConfirm: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    accountsOf: (String) -> List<String>? = { null },
    knownAccounts: List<String> = emptyList(),
    labelOf: (host: String, account: String) -> String = { _, a -> a.ifBlank { "default" } },
) {
    val pick = remember { MovePick(targets, null, accountsOf, knownAccounts) }
    val asked = rows.firstOrNull { it.state is MoveProgress.Confirm }
    val running = rows.any { it.state == null || it.state is MoveProgress.Step || it.state is MoveProgress.Confirm }
    val target = targets.firstOrNull { it.host == pick.toHost }
    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        title = { Text("Move ${titles.size} session${if (titles.size == 1) "" else "s"} from ${shortShip(host)}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (rows.isEmpty()) {
                    if (titles.isEmpty()) Text("No Claude session is running there.")
                    titles.forEach { Text("· $it", style = MaterialTheme.typography.bodySmall) }
                    MovePickers(pick, targets, enabled = true, labelOf = labelOf) { moveAllTargetLine(it) }
                    Text("They move one at a time. Each ends on ${shortShip(host)} only after it is up on the other machine; one that cannot move stays as it is.",
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                } else {
                    Text(moveRowsSummary(rows), style = MaterialTheme.typography.titleSmall)
                    rows.forEach { row ->
                        Text(row.request.title.ifBlank { row.request.project ?: row.request.cwd }, modifier = Modifier.padding(top = 8.dp))
                        when (val st = row.state) {
                            null -> Text("waiting", style = MaterialTheme.typography.bodySmall)
                            is MoveProgress.Step -> Text(st.text, style = MaterialTheme.typography.bodySmall)
                            is MoveProgress.Done -> Text("moved: ${st.note}", style = MaterialTheme.typography.bodySmall)
                            is MoveProgress.Failed -> Text("not moved: ${st.text}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            is MoveProgress.Confirm -> (targetsFor(row.request.project).firstOrNull { it.host == pick.toHost } ?: target)
                                ?.let { MoveLook(st.preflight, it, row.request.project, labelOf(pick.toHost, pick.toAccount)) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            when {
                asked != null -> TextButton(onClick = { onConfirm(true) }) { Text("Move it") }
                rows.isEmpty() -> TextButton(enabled = titles.isNotEmpty() && target?.able == true && pick.toAccount.isNotEmpty(),
                    onClick = { onGo(pick.toHost, pick.toAccount) }) { Text("Move ${titles.size}") }
                else -> {}
            }
        },
        dismissButton = {
            Row {
                if (asked != null) TextButton(onClick = { onConfirm(false) }) { Text("Skip it") }
                TextButton(enabled = !running, onClick = onDismiss) { Text("Close") }
            }
        },
    )
}
