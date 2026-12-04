package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.size
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.StatusTone
import io.nisfeb.reins.ui.theme.LocalDesign
import io.nisfeb.reins.ui.theme.Motion
import io.nisfeb.reins.ui.theme.Radii
import io.nisfeb.reins.ui.theme.toneColor
import kotlinx.coroutines.delay

/**
 * A passing notice in the corner: a [title], a muted [detail], an optional
 * [action] (a label and what it does), coloured by [tone]. It leaves by itself
 * after [ttlMs], or stays until dismissed when [ttlMs] is null.
 */
data class Toast(
    val id: String,
    val tone: StatusTone,
    val title: String,
    val detail: String? = null,
    val action: Pair<String, () -> Unit>? = null,
    val ttlMs: Long? = TOAST_MS,
)

/** How long a toast stays when nobody touches it. */
const val TOAST_MS = 6_000L

/**
 * The sessions to announce: those that started needing you since [before]
 * ([now] minus [before]), leaving out the one you are looking at. Null
 * [before] is the first look, which announces nothing.
 */
fun newlyAsking(before: Set<Sid>?, now: Set<Sid>, looking: Sid?): List<Sid> =
    if (before == null) emptyList() else (now - before).filter { it != looking }

/**
 * The stack of [toasts] in the bottom-right corner, newest at the bottom.
 * Each slides in, and leaves after its time through [onDismiss].
 */
@Composable
fun ToastHost(toasts: List<Toast>, onDismiss: (String) -> Unit, modifier: Modifier = Modifier) {
    val motion = LocalDesign.current.motion
    Column(
        modifier.padding(16.dp).widthIn(max = 380.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.End,
    ) {
        toasts.forEach { t ->
            key(t.id) {
                t.ttlMs?.let { ms -> LaunchedEffect(t.id) { delay(ms); onDismiss(t.id) } }
                val shown = remember { MutableTransitionState(motion == Motion.Off).apply { targetState = true } }
                AnimatedVisibility(
                    shown,
                    enter = slideInHorizontally(motion.spec()) { it / 3 } + fadeIn(motion.spec()),
                    exit = fadeOut(motion.spec()),
                ) { ToastCard(t, onDismiss = { onDismiss(t.id) }) }
            }
        }
    }
}

@Composable
private fun ToastCard(t: Toast, onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val accent = toneColor(t.tone)
    val clipboard = LocalClipboardManager.current
    Surface(
        color = colors.surfaceContainerHighest, shape = Radii.md, shadowElevation = 10.dp,
        modifier = Modifier.border(1.dp, colors.outlineVariant, Radii.md).semantics { contentDescription = "Notice: ${t.title}" },
    ) {
        Row(Modifier.height(IntrinsicSize.Min).clip(Radii.md), verticalAlignment = Alignment.CenterVertically) {
            // the tone's edge down the left side
            Box(Modifier.width(3.dp).fillMaxHeight().background(accent))
            Column(Modifier.weight(1f, fill = false).padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp)) {
                // an error can be selected and copied: it is the one someone pastes into a bug
                if (t.tone == StatusTone.Error) SelectionContainer {
                    Text(t.title, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                } else Text(t.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, color = colors.onSurface)
                t.detail?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            t.action?.let { (label, run) ->
                TextButton(onClick = { onDismiss(); run() }) { Text(label, color = accent) }
            }
            if (t.tone == StatusTone.Error) TextButton(onClick = { clipboard.setText(AnnotatedString(t.title)) }) { Text("Copy") }
            IconTooltip("Dismiss") {
                TextButton(onClick = onDismiss, modifier = Modifier.semantics { contentDescription = "Dismiss" }) {
                    androidx.compose.material3.Icon(CloseGlyph, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.onSurfaceVariant)
                }
            }
        }
    }
}
