package io.nisfeb.reins.ui

import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

/**
 * The system back gesture or button. Android: the activity's back
 * dispatcher, so an enabled handler keeps back inside the app. Desktop:
 * there is none, so this does nothing.
 */
@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)

/** A screen's back control as an arrow icon, for every overlay's top bar. */
@Composable
fun BackIcon(onClick: () -> Unit) {
    IconTooltip("Back") {
        IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = "Back" }) {
            Text("←", style = MaterialTheme.typography.titleLarge)
        }
    }
}

/** The back stack after a back, or null at the home screen: back there leaves the app. */
fun afterBack(stack: List<Screen>): List<Screen>? = if (stack.size > 1) stack.dropLast(1) else null

/** [this] once its opening has been handled: a fresh session is fresh only once. */
fun Screen.settled(): Screen = if (this is Screen.Session && fresh) copy(fresh = false) else this
