package io.nisfeb.reins.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

// Corner tokens. The app wants near-square corners everywhere so it reads
// as a terminal, not a chat app. Every rounded rectangle uses one of these;
// CircleShape stays for pips and avatars.

/** The standard sharpened corner for panels, surfaces and cards. */
val CornerSharp = RoundedCornerShape(2.dp)

/** A touch sharper, for small chips and swatches. */
val CornerSharpSmall = RoundedCornerShape(1.dp)

/** Sharp corners for Material components (cards, dialogs, text fields). */
val TerminalShapes = Shapes(
    extraSmall = CornerSharpSmall,
    small = CornerSharp,
    medium = CornerSharp,
    large = CornerSharp,
    extraLarge = CornerSharp,
)
