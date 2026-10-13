package io.nisfeb.reins.ui

import androidx.compose.runtime.Composable

/**
 * The system back gesture or button. Android: the activity's back
 * dispatcher, so an enabled handler keeps back inside the app. Desktop:
 * there is none, so this does nothing.
 */
@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)

/** The back stack after a back, or null at the home screen: back there leaves the app. */
fun afterBack(stack: List<Screen>): List<Screen>? = if (stack.size > 1) stack.dropLast(1) else null

/** [this] once its opening has been handled: a fresh session is fresh only once. */
fun Screen.settled(): Screen = if (this is Screen.Session && fresh) copy(fresh = false) else this
