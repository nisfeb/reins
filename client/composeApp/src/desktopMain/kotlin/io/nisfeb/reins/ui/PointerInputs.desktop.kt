package io.nisfeb.reins.ui

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.isShiftPressed

/**
 * Fires [onClick] on a right press. Ported from talon. It listens on the
 * Main pass, so an inner handler that consumed the press wins and this
 * one skips it. Consuming the press also stops a clickable on the same
 * node from reading it as a primary click.
 */
@OptIn(ExperimentalComposeUiApi::class)
actual fun Modifier.onSecondaryClick(onClick: () -> Unit): Modifier =
    this.pointerInput(onClick) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                if (event.changes.any { it.isConsumed }) continue
                if (event.type == PointerEventType.Press &&
                    event.button == PointerButton.Secondary
                ) {
                    event.changes.forEach { it.consume() }
                    onClick()
                }
            }
        }
    }

actual fun Modifier.resizeCursor(horizontal: Boolean): Modifier =
    this.pointerHoverIcon(
        PointerIcon(
            java.awt.Cursor(
                if (horizontal) java.awt.Cursor.E_RESIZE_CURSOR
                else java.awt.Cursor.N_RESIZE_CURSOR
            )
        )
    )

// Initial pass: seen before the clickable below reads the same press
actual fun Modifier.onPressShift(onPress: (shift: Boolean) -> Unit): Modifier =
    this.pointerInput(onPress) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press) onPress(event.keyboardModifiers.isShiftPressed)
            }
        }
    }
