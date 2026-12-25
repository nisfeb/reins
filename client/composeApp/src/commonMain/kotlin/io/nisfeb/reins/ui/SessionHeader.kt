package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.StatusTone
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.ui.theme.LocalDesign
import io.nisfeb.reins.ui.theme.Radii
import io.nisfeb.reins.ui.theme.RowDensity

/** What a desktop pane lends the header of the session inside it: there is one header, and the session draws it. */
class PaneBar(
    /** The handle that drags the pane onto another or onto a tab. */
    val grip: @Composable () -> Unit,
    val onFocus: () -> Unit,
    /** Open another session beside this one, or below it. */
    val onSplit: (SplitDir) -> Unit,
    val onClose: () -> Unit,
    /** Its tab holds other panes too. */
    val split: Boolean,
    /** It is shown alone, over the others of its tab. */
    val filled: Boolean,
    val onFill: () -> Unit,
)

/** The pane a session is shown in; null on a phone. */
val LocalPaneBar = staticCompositionLocalOf<PaneBar?> { null }

/**
 * A session's one header: how it stands, its [title], and where it runs
 * ([place]). A press on the words opens its details.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SessionHeader(
    title: String,
    place: String,
    tone: StatusTone,
    /** [tone] in a word, for a screen reader. */
    status: String,
    onBack: (() -> Unit)?,
    onDetails: (() -> Unit)?,
    marks: @Composable RowScope.() -> Unit = {},
    actions: @Composable RowScope.() -> Unit,
) {
    val pane = LocalPaneBar.current
    val colors = MaterialTheme.colorScheme
    val height = if (LocalDesign.current.density == RowDensity.Compact) 46.dp else 54.dp
    Column(Modifier.fillMaxWidth().background(colors.background)) {
        Row(
            Modifier.fillMaxWidth()
                .then(if (onBack != null) Modifier.windowInsetsPadding(TopAppBarDefaults.windowInsets) else Modifier)
                .then(if (pane != null) Modifier.clickable(onClick = pane.onFocus) else Modifier)
                .height(height).padding(start = if (onBack == null) 12.dp else 4.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            pane?.grip?.invoke()
            onBack?.let { BackIcon(it) }
            Column(
                Modifier.weight(1f).then(
                    if (onDetails == null) Modifier
                    else Modifier.clickable { pane?.onFocus?.invoke(); onDetails() }
                        .semantics { contentDescription = "Session details"; stateDescription = status },
                ).padding(horizontal = 4.dp, vertical = 3.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (tone != StatusTone.Quiet && tone != StatusTone.Done) StatusDot(tone)
                    OneLine(title, Modifier.weight(1f, fill = false), FontWeight.SemiBold, MaterialTheme.typography.titleSmall, colors.onSurface)
                    marks()
                }
                if (place.isNotBlank()) OneLine(place, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            actions()
            if (pane != null && pane.split) SmallIcon(CloseGlyph, "Close pane", pane.onClose)
        }
        HorizontalDivider(color = colors.outlineVariant)
    }
}

/** A header's icon button, sized for a pointer or a finger. */
@Composable
internal fun SmallIcon(glyph: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit, selected: Boolean = false) =
    GlyphButton(glyph, label, enabled = true,
        tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, onClick = onClick)

/** Opens the session's changes; says how many lines it changed when that is known. */
@Composable
internal fun ChangesButton(count: DiffCount, onClick: () -> Unit) {
    val add = TermAdd
    val remove = TermRemove
    OutlinedButton(onClick, Modifier.heightIn(min = if (isDesktopWorkspace) 30.dp else 36.dp).semantics {
        contentDescription = if (count.isEmpty) "Changes" else "Changes: ${count.added} added, ${count.removed} removed"
    }, contentPadding = PaddingValues(horizontal = 10.dp)) {
        if (count.isEmpty) Text("Changes", style = MaterialTheme.typography.labelMedium)
        else Text(buildAnnotatedString {
            withStyle(SpanStyle(color = add)) { append("+${count.added}") }
            append(" ")
            withStyle(SpanStyle(color = remove)) { append("-${count.removed}") }
        }, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium)
    }
}

/** A short word by the title: SHELL, or where the goal stands. */
@Composable
internal fun HeaderMark(text: String, color: androidx.compose.ui.graphics.Color, onColor: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) =
    Text(text, modifier.background(color, Radii.sm).padding(horizontal = 6.dp, vertical = 1.dp),
        color = onColor, style = MaterialTheme.typography.labelSmall, maxLines = 1)

/** A dropdown row led by an icon. */
@Composable
internal fun MenuRow(text: String, glyph: androidx.compose.ui.graphics.vector.ImageVector? = null, error: Boolean = false, onClick: () -> Unit) {
    val color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    androidx.compose.material3.DropdownMenuItem(
        text = { Text(text, color = color) }, onClick = onClick,
        leadingIcon = glyph?.let { { Icon(it, null, Modifier.size(18.dp), tint = if (error) color else MaterialTheme.colorScheme.onSurfaceVariant) } },
    )
}
