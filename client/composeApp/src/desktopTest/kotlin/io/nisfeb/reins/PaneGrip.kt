package io.nisfeb.reins

import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import io.nisfeb.reins.ui.CloseGlyph
import io.nisfeb.reins.ui.LocalPaneBar
import io.nisfeb.reins.ui.SmallIcon

/** What a real session's header draws of the pane it is in: the drag handle, and Close pane. */
@Composable
internal fun PaneGrip() {
    val pane = LocalPaneBar.current ?: return
    Row { pane.grip(); SmallIcon(CloseGlyph, "Close pane", pane.onClose) }
}
