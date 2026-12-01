package io.nisfeb.reins.ui

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.Flow

/** The desktop has no headset button to listen to. */
@Composable
actual fun rememberHeadsetTaps(on: Boolean): Flow<Unit>? = null

/** A desktop screen is the user's to keep awake. */
@Composable
actual fun KeepScreenOn(on: Boolean) {}
