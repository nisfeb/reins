package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.Modifier

/**
 * Inside a Scaffold's content: keep it above the soft keyboard. The
 * Scaffold [padding] already covers the system bars, so it is consumed
 * first and only the keyboard's extra height is added (no double padding).
 * A no-op on desktop.
 */
fun Modifier.imeAbove(padding: PaddingValues): Modifier = consumeWindowInsets(padding).imePadding()
