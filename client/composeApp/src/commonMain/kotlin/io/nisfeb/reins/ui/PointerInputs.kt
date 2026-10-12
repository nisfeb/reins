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
