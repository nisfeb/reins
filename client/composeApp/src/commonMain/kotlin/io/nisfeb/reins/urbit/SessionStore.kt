package io.nisfeb.reins.urbit

import kotlinx.serialization.Serializable

/** A saved session for one ship. */
@Serializable
data class SavedSession(
    val shipUrl: String,
    val ship: String,       // "~patp"
    val cookieName: String, // e.g. "urbauth-~patp"
    val cookieValue: String,
    val cookieDomain: String,
)

/**
 * Platform-agnostic interface for persisting Urbit login state.
 *
 * The Android implementation (backed by SharedPreferences) lives in
 * androidMain; the desktop implementation (backed by a JSON file under
 * the user config dir) lives in desktopMain. Both are constructed
 * directly at their platform entry points.
 *
 * This interface lives in commonMain so that UrbitSession (also
 * commonMain) can reference it without pulling in platform APIs.
 */
interface SessionStore {
    /** Every saved ship, ordered by patp. */
    fun all(): List<SavedSession>

    /** The currently-active ship's session, or null if none. */
    fun active(): SavedSession?

    /** The active ship's @p, or null if no session is selected. */
    fun activeShip(): String?

    /**
     * Persist or update a ship's session. When [makeActive] is true
     * (the default), the saved entry also becomes the active ship.
     */
    fun save(entry: SavedSession, makeActive: Boolean = true)

    /** Switch the active pointer. Silently no-ops if [ship] isn't stored. */
    fun setActive(ship: String)

    /**
     * Remove a ship's session. If [ship] was the active ship and at
     * least one other ship is saved, the first remaining ship becomes
     * active. If no ships remain, [activeShip] is cleared.
     */
    fun remove(ship: String)

    /** Wipe all saved sessions. */
    fun clearAll()
}
