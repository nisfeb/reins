package io.nisfeb.reins.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

// Corner tokens. Soft, small radii: rounded enough to read as a modern
// desktop app, small enough to stay dense. Every rounded rectangle uses one
// of these or the Radii in theme/Design.kt; CircleShape stays for pips and
// avatars.

/** The standard corner for panels, surfaces and cards. */
val CornerSoft = RoundedCornerShape(8.dp)

/** A tighter corner, for small chips and swatches. */
val CornerSoftSmall = RoundedCornerShape(6.dp)

/** The Material components' corners (buttons, cards, menus, dialogs, text fields). */
val ReinsShapes = Shapes(
    extraSmall = CornerSoftSmall,
    small = CornerSoft,
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(12.dp),
)
