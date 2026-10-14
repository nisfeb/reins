package io.nisfeb.reins.ui

import androidx.compose.ui.Modifier

actual fun Modifier.onSecondaryClick(onClick: () -> Unit): Modifier = this

actual fun Modifier.resizeCursor(horizontal: Boolean): Modifier = this
