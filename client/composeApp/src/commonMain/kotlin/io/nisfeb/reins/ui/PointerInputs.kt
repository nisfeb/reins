package io.nisfeb.reins.ui

import androidx.compose.ui.Modifier

/**
 * Maps a right-click on desktop to [onClick]. A no-op on Android, where
 * touch has no secondary click. It is expect/actual, not a runtime
 * branch, so the desktop pointer input never takes the pointer slot on
 * Android, where it would break drag and scroll on the same node.
 * Ported from talon's ui/PointerInputs.kt.
 */
expect fun Modifier.onSecondaryClick(onClick: () -> Unit): Modifier

/**
 * Sets a resize cursor while the pointer is over this node: an east-west
 * arrow when [horizontal] (a side-by-side divider drags left/right), else a
 * north-south arrow (a stacked divider drags up/down). Desktop only; a no-op
 * on Android, which has no pointer cursor.
 */
expect fun Modifier.resizeCursor(horizontal: Boolean): Modifier

/**
 * Reports, on each primary press, whether Shift was held ([onPress]), without
 * consuming anything, so a clickable on the same node still fires and can read
 * it (Shift+click to open in a new tab). Desktop only; a no-op on Android.
 */
expect fun Modifier.onPressShift(onPress: (shift: Boolean) -> Unit): Modifier
