package io.nisfeb.reins.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import io.nisfeb.reins.reins.DiffLine
import io.nisfeb.reins.reins.diffLineKind

/** A unified diff's lines, without the empty one a trailing newline leaves. */
fun diffLines(text: String): List<String> =
    text.lines().let { if (it.lastOrNull()?.isEmpty() == true) it.dropLast(1) else it }

/**
 * One unified-diff line in monospace, coloured from the terminal palette
 * [p] so it reads on light and dark alike: additions and removals in its
 * add and remove colours, hunks dim, file headers semi-bold.
 */
@Composable
internal fun DiffLineText(line: String, p: TerminalPalette, modifier: Modifier = Modifier) {
    val kind = diffLineKind(line)
    Text(
        line.ifEmpty { " " },
        color = when (kind) {
            DiffLine.Added -> p.add
            DiffLine.Removed -> p.remove
            DiffLine.Hunk -> p.dim
            DiffLine.File -> p.bright
            DiffLine.Context -> p.fg
        },
        fontWeight = if (kind == DiffLine.File) FontWeight.SemiBold else FontWeight.Normal,
        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        modifier = modifier,
    )
}
