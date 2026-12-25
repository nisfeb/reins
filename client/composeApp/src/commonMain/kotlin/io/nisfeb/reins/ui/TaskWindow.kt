package io.nisfeb.reins.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.nisfeb.reins.reins.BoardCard
import io.nisfeb.reins.reins.BoardColumn
import io.nisfeb.reins.reins.MachineState
import io.nisfeb.reins.reins.StatusTone
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.reins.TaskSource
import io.nisfeb.reins.reins.displayHeadline
import io.nisfeb.reins.reins.effectiveSpec
import io.nisfeb.reins.reins.hasUnackedSpecEdit
import io.nisfeb.reins.reins.isDraft
import io.nisfeb.reins.reins.isHidden
import io.nisfeb.reins.reins.isLive
import io.nisfeb.reins.reins.isRemovedFromSheet
import io.nisfeb.reins.reins.isSyncingId
import io.nisfeb.reins.reins.modelLabel
import io.nisfeb.reins.reins.shortShip
import io.nisfeb.reins.reins.taskFailed
import io.nisfeb.reins.ui.theme.Radii
import io.nisfeb.reins.ui.theme.toneColor

/** What a card's one line says, and the tone it says it in (null: quiet). */
data class CardSays(val text: String, val tone: StatusTone? = null)

/** "reins on nec", with the agent when it is not Claude Code, as a session's row says it. */
fun taskPlace(t: Task): String {
    val project = t.project.substringAfterLast('/')
    val place = if (project.isBlank()) shortShip(t.assignee.device) else "$project on ${shortShip(t.assignee.device)}"
    return if (t.assignee.agent.startsWith("claude")) place else "$place, ${t.assignee.agent}"
}

/**
 * The one line under a card's title: what it asks and since when, why it
 * failed or waits, when it starts, how long it has run, or what it left to
 * look at. [nextRun] is when the task host next runs it (unix seconds).
 */
fun cardSays(card: BoardCard, now: Long, nextRun: Long?): CardSays {
    val t = card.task
    // a time a little ahead of this device's clock just happened
    val ago = card.since?.let { relativeTime(now, minOf(it, now)) }
    fun since(what: String) = if (ago == null) what else "$what $ago"
    return when (card.column) {
        BoardColumn.NeedsYou -> when {
            taskFailed(t, card.session) -> CardSays("Failed: ${card.line ?: "no reason given"}", StatusTone.Error)
            card.session?.status == "unreachable" -> CardSays("Its machine does not answer", StatusTone.Error)
            card.session?.status == "orphaned" -> CardSays("Its session was lost", StatusTone.Error)
            else -> CardSays(since("Asked you"))
        }
        BoardColumn.Queued -> CardSays(when {
            t.held != null && t.held != MachineState.Active -> "Waits: ${shortShip(t.assignee.device)} is ${t.held.label}"
            nextRun == null -> "Waits for Run now: nothing starts tasks"
            nextRun <= now + 30 -> "Next to start"
            else -> "Starts ${relativeTime(now, nextRun)}"
        })
        BoardColumn.Working -> CardSays(when {
            ago == null -> "Running"
            ago == "just now" -> "Just started"
            ago.endsWith(" ago") -> "Running for ${ago.removeSuffix(" ago")}"
            else -> "Running since $ago"
        })
        BoardColumn.Review -> CardSays(card.line ?: since("Finished"), StatusTone.Working)   // the green of a new result
        BoardColumn.Parked -> CardSays(when {
            !t.isDraft() -> since("Parked")
            t.meta?.source == TaskSource.Sheet -> "Draft, waits for Ready in its sheet"
            else -> "Draft"
        })
        BoardColumn.Done -> CardSays(since(if (t.status == "cancelled") "Cancelled" else "Finished"))
    }
}

/** A task on the board: what it is, where it runs, and one line on how it stands. Opens its window. */
@Composable
internal fun TaskCard(card: BoardCard, says: CardSays, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val quiet = colors.onSurfaceVariant
    Column(
        Modifier.fillMaxWidth().testTag("task:${card.task.id}").clip(Radii.lg).background(cardColor())
            .clickable(role = Role.Button, onClickLabel = "Open the task", onClick = onOpen)
            .border(1.dp, colors.outlineVariant, Radii.lg).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(card.task.displayHeadline(), color = colors.onSurface, style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        OneLine(taskPlace(card.task), style = MaterialTheme.typography.bodySmall, color = quiet)
        Text(says.text, style = MaterialTheme.typography.bodySmall, color = says.tone?.let { toneColor(it) } ?: quiet,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        // someone changed what it was asked after it began: nothing else on the card tells that
        if (card.task.hasUnackedSpecEdit()) TonePill("Spec edited", StatusTone.Attention,
            Modifier.padding(top = 4.dp).testTag("spec-edited:${card.task.id}"))
    }
}

/** What a task's window can do. A null one is not offered. */
internal class TaskActs(
    val openSession: (() -> Unit)? = null,
    val openChanges: (() -> Unit)? = null,
    val markReady: (() -> Unit)? = null,
    val resume: (() -> Unit)? = null,
    val run: (() -> Unit)? = null,
    val markDone: (() -> Unit)? = null,
    val edit: (() -> Unit)? = null,
    val park: (() -> Unit)? = null,
    val cancel: (() -> Unit)? = null,
    val reviewSpec: (() -> Unit)? = null,
    val followUp: (() -> Unit)? = null,
    /** Gets the "/ship" turn to send to the task's session. */
    val ship: ((String) -> Unit)? = null,
    val delete: () -> Unit = {},
)

/** Everything about one task, and what can be done with it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskWindow(card: BoardCard, says: CardSays, sheet: String?, now: Long, nextRun: Long?, acts: TaskActs, onClose: () -> Unit) {
    val t = card.task
    val colors = MaterialTheme.colorScheme
    var deleting by remember { mutableStateOf(false) }
    var shipping by remember { mutableStateOf(false) }
    if (shipping && acts.ship != null) return ShipDialog(onShip = { acts.ship.invoke(it); onClose() }, onDismiss = { shipping = false })
    if (deleting) return AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete this task?") },
        text = { Text("\u201c${t.displayHeadline()}\u201d leaves the board for good. Its session, if it has one, stays.") },
        confirmButton = { Button({ acts.delete(); onClose() }) { Text("Delete") } },
        dismissButton = { TextButton({ deleting = false }) { Text("Cancel") } },
    )
    // what it left in full, once its session is over: its last line then goes unsaid
    val ended = t.result?.takeIf { card.session?.isLive() != true }?.let { taskResultText(it.text) }?.takeIf { it.isNotBlank() && it !in says.text }
    fun at(time: Long) = "${relativeTime(now, time)}, ${clockTime(time)}"
    AlertDialog(
        onDismissRequest = onClose,
        modifier = Modifier.testTag("task-window"),
        title = { Text(t.displayHeadline(), style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                TaskFact("State", if (t.status == "cancelled") "Cancelled" else card.column.label)
                TaskFact("Where", listOf(t.project, shortShip(t.assignee.device)).filter { it.isNotBlank() }.joinToString(" on "))
                TaskFact("Agent", listOf(t.assignee.agent, modelLabel(t.assignee.model)).filter { it.isNotBlank() }.joinToString(", "))
                TaskFact("Now", says.text, says.tone?.let { toneColor(it) })
                card.line?.takeIf { ended == null && it !in says.text }?.let { TaskFact(if (card.column == BoardColumn.NeedsYou) "Asks" else "Last said", it) }
                TaskFact("Last ran", t.lastRun?.let { at(minOf(it, now)) } ?: "Never")
                if (t.status == "open") nextRun?.let { TaskFact("Next run", if (it <= now + 30) "Now" else at(it)) }
                sheet?.takeIf { it.isNotBlank() }?.let {
                    TaskFact("Sheet", listOfNotNull(it, t.meta?.shortId?.takeIf(String::isNotBlank),
                        "syncing its ID".takeIf { t.isSyncingId() }, "removed from the sheet".takeIf { t.isRemovedFromSheet() }).joinToString(", "))
                }
                if (t.isHidden()) TaskFact("Archived", "Yes")
                t.effectiveSpec().takeIf { it.isNotBlank() && it != t.displayHeadline() }?.let {
                    FieldHeader("What it was asked"); Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                }
                if (ended != null) {
                    FieldHeader("How it ended, ${relativeTime(now, minOf(t.result!!.at, now))}")
                    Text(ended, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                }
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    val offered = listOf(
                        "Open session" to acts.openSession, "Mark Ready" to acts.markReady, "Resume" to acts.resume,
                        "Open changes" to acts.openChanges, "Review spec edit" to acts.reviewSpec,
                        (if (card.column == BoardColumn.Review || t.lastRun != null) "Run again" else "Run now") to acts.run,
                        "Mark done" to acts.markDone, "Edit" to acts.edit, "Park" to acts.park, "Follow-up task" to acts.followUp,
                        "Cancel task" to acts.cancel,
                    ).mapNotNull { (label, act) -> act?.let { label to it } }
                    // the likeliest one is outlined, the rest are words
                    offered.forEachIndexed { i, (label, act) ->
                        if (i == 0) OutlinedButton(act, contentPadding = PaddingValues(horizontal = 12.dp)) { Text(label) }
                        else TextButton(act, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(label) }
                    }
                }
            }
        },
        confirmButton = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton({ deleting = true }) { Text("Delete", color = colors.error) }
                Spacer(Modifier.weight(1f))
                TextButton(onClose) { Text("Close") }
                if (acts.ship != null) Button({ shipping = true }) { Text("Ship it") }
            }
        },
    )
}

@Composable
private fun TaskFact(label: String, value: String, color: Color? = null) =
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, Modifier.width(76.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = color ?: MaterialTheme.colorScheme.onSurface)
    }

/** Side-by-side comparison dialog for post-start sheet spec edits. */
@Composable
internal fun SpecEditedDialog(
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
            color = MaterialTheme.colorScheme.surface,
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
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        OneLine(
                            listOfNotNull(task.meta?.shortId?.takeIf { it.isNotBlank() }, task.displayHeadline())
                                .joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    SmallIcon(CloseGlyph, "Close", onClose)
                }
                Text(
                    "Execution spec is frozen once work begins. Review the updated sheet spec and either spawn a draft follow-up task or dismiss this notice.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                if (highlight) colors.primaryFixed.copy(alpha = 0.55f) else colors.outlineVariant.copy(alpha = 0.5f),
                Radii.md,
            )
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            heading,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(Modifier.verticalScroll(rememberScrollState())) {
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}
