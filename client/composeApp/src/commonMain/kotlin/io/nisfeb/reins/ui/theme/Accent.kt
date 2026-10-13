package io.nisfeb.reins.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * How the active ship's accent gets resolved to a single color (talon's
 * ui/UiSettings.kt).
 *
 * - [Brand] — always use the brand primary. The off state.
 * - [Profile] — use the active ship's `%contacts` color.
 * - [Custom] — use [AccentSettings.customHex] verbatim.
 */
enum class AccentMode { Brand, Profile, Custom }

/**
 * Stored shape; [enabled] starts null so we can distinguish "user
 * never touched this setting" from "user explicitly chose off". The
 * latter must survive a single-ship → multi-ship transition without
 * silently flipping back on.
 */
data class AccentSettings(
    val enabled: Boolean? = null,
    val mode: AccentMode = AccentMode.Profile,
    val customHex: String? = null,
) {
    companion object {
        /**
         * Effective on/off: stored value when set, otherwise true
         * for multi-ship users and false for single-ship.
         */
        fun isEnabled(stored: AccentSettings, multiShip: Boolean): Boolean =
            stored.enabled ?: multiShip
    }
}

/**
 * The accent that overrides `colorScheme.primary`, or null to keep the
 * palette's own, resolved exactly as talon's App does: off (stored, or
 * unset on a single-ship login) or Brand keeps the palette; Profile takes
 * the ship's %contacts color; Custom the user's hex.
 */
fun accentOverride(settings: AccentSettings, multiShip: Boolean, profileColor: Color?): Color? =
    if (!AccentSettings.isEnabled(settings, multiShip)) null
    else when (settings.mode) {
        AccentMode.Brand -> null
        AccentMode.Custom -> settings.customHex?.let(::parseHexColor)
        AccentMode.Profile -> profileColor
    }
