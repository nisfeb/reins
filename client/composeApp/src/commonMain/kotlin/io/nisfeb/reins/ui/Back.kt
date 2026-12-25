package io.nisfeb.reins.ui

import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Under this width a screen is phone-width: its top bar's text actions become icons. */
val NARROW_SCREEN = 600.dp

/**
 * The system back gesture or button. Android: the activity's back
 * dispatcher, so an enabled handler keeps back inside the app. Desktop:
 * there is none, so this does nothing.
 */
@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)

/** A screen's back control as an arrow icon, for every overlay's top bar; none on a root page. */
@Composable
fun BackIcon(onClick: () -> Unit) {
    if (LocalRootPage.current) return
    IconTooltip("Back") {
        IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = "Back" }) {
            Text("←", style = MaterialTheme.typography.titleLarge)
        }
    }
}

/** An icon-only top bar action, tinted onSurface, named for screen readers and hover-tooltipped. */
@Composable
fun BarIcon(glyph: ImageVector, label: String, onClick: () -> Unit) {
    IconTooltip(label) {
        IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = label }) {
            Icon(glyph, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/**
 * A top bar action: its label as a text button, or on a phone-width screen
 * ([narrow]) its glyph alone, so the actions never crowd out the title.
 */
@Composable
fun BarAction(glyph: ImageVector, label: String, narrow: Boolean, onClick: () -> Unit) {
    if (narrow) BarIcon(glyph, label, onClick) else TextButton(onClick = onClick) { Text(label) }
}

/** The back stack after a back, or null at the home screen: back there leaves the app. */
fun afterBack(stack: List<Screen>): List<Screen>? = if (stack.size > 1) stack.dropLast(1) else null

/** [this] once its opening has been handled: a fresh session is fresh only once. */
fun Screen.settled(): Screen = if (this is Screen.Session && fresh) copy(fresh = false) else this
