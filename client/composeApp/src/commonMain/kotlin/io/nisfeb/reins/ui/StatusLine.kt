package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.StatusTone
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.taskKind
import io.nisfeb.reins.ui.theme.toneColor

/**
 * The one line under the talk that tells the user something: an error, a
 * blocked account, a hint. Only the most serious shows at a time.
 */
@Composable
internal fun NoticeLine(
    text: String,
    /** Error and Attention colour the words. */
    tone: StatusTone = StatusTone.Quiet,
    modifier: Modifier = Modifier,
    /** An error's words are worth keeping. */
    copy: Boolean = false,
    onDismiss: (() -> Unit)? = null,
    dismissLabel: String = "Dismiss notice",
    actions: @Composable RowScope.() -> Unit = {},
) {
    val clipboard = LocalClipboardManager.current
    Column(modifier.fillMaxWidth().testTag("notice")) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (tone != StatusTone.Quiet) StatusDot(tone, Modifier.padding(end = 10.dp))
            SelectionContainer(Modifier.weight(1f)) {
                Text(text, Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall, maxLines = 6, overflow = TextOverflow.Ellipsis,
                    color = if (tone == StatusTone.Error) toneColor(tone) else MaterialTheme.colorScheme.onSurface)
            }
            actions()
            if (copy) TextButton(onClick = { clipboard.setText(AnnotatedString(text)) }) { Text("Copy") }
            onDismiss?.let { SmallIcon(CloseGlyph, dismissLabel, it) }
        }
    }
}

/**
 * What the session is doing, in words: "Running gradlew, 2m 14s", with how
 * long it has been silent once that is over 15 s. [label] is what the
 * newest tool call does, when known.
 */
fun activityLine(label: String?, elapsedMs: Long, sinceOutputMs: Long): String =
    (label?.ifBlank { null } ?: "working").replaceFirstChar { it.uppercase() } + ", ${fmtDuration(elapsedMs.coerceAtLeast(0))}" +
        if (sinceOutputMs > QUIET_MS) ", no output for ${fmtDuration(sinceOutputMs)}" else ""

/** "2 agents, 1 queued": what else is going on beside the turn; blank when nothing is. */
fun alsoLine(agents: Int, queued: Int): String = listOfNotNull(
    if (agents > 0) "$agents agent${if (agents == 1) "" else "s"}" else null,
    if (queued > 0) "$queued queued" else null,
).joinToString(", ")

/**
 * One line for all that is going on: the turn, its agents and the queued
 * messages, with Stop. A press unfolds the agents and the queue ([rows]).
 */
@Composable
internal fun StatusLine(
    /** The turn's words, read on each tick; null when none is in flight. */
    doing: (() -> String)?,
    agents: List<OutputContent.Subagent>,
    starts: Map<String, Long>,
    tick: State<Long>,
    queued: Int,
    open: Boolean,
    onToggle: () -> Unit,
    onStop: (() -> Unit)?,
    /** Stop one agent by id; null shows no control. */
    onStopTask: ((String) -> Unit)?,
    rows: @Composable () -> Unit,
) {
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val also = alsoLine(agents.size, queued)
    Column(Modifier.fillMaxWidth().testTag("status-line")) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(start = 16.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).then(if (also.isEmpty()) Modifier else Modifier.clickable(onClick = onToggle, onClickLabel = if (open) "Fold" else "Unfold"))
                    .heightIn(min = 40.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                StatusDot(if (doing != null || agents.isNotEmpty()) StatusTone.Working else StatusTone.Quiet)
                Text(buildAnnotatedString {
                    doing?.let { append(it()) }
                    if (also.isNotEmpty()) withStyle(SpanStyle(color = dim)) { append(if (doing != null) ", $also" else also) }
                }, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (also.isNotEmpty()) Icon(if (open) ChevronDownGlyph else ChevronRightGlyph, null, Modifier.size(16.dp), tint = dim)
            }
            if (onStop != null) OutlinedButton(onStop, Modifier.heightIn(min = if (isDesktopWorkspace) 28.dp else 36.dp)
                .semantics { contentDescription = "Stop" }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                Icon(StopGlyph, null, Modifier.size(14.dp))
                Text("Stop", Modifier.padding(start = 5.dp), style = MaterialTheme.typography.labelMedium)
            }
        }
        if (open && also.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(start = 38.dp, end = 10.dp, bottom = 6.dp)) {
            agents.forEach { a ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val words = listOfNotNull("${taskKind(a.type).replaceFirstChar { it.uppercase() }}: ${a.description}", a.activity.ifBlank { null },
                        fmtDuration((tick.value - (starts[a.id] ?: tick.value)).coerceAtLeast(0)))
                    Text(words.joinToString(", "), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = dim,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    // this one alone: the turn and the others go on
                    if (onStopTask != null) SmallIcon(CloseGlyph, "Stop ${a.description}", { onStopTask(a.id) })
                }
            }
            rows()
        }
    }
}
