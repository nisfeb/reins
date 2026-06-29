package io.nisfeb.reins.net

import io.nisfeb.reins.urbit.SavedSession
import io.nisfeb.reins.urbit.SessionStore
import io.nisfeb.reins.urbit.UrbitSession
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer

/** In-memory SessionStore for tests. */
class FakeSessionStore : SessionStore {
    val entries = mutableListOf<SavedSession>()
    private var activeShip: String? = null
    override fun all() = entries.toList()
    override fun active() = entries.firstOrNull { it.ship == activeShip }
    override fun activeShip() = activeShip
    override fun save(entry: SavedSession, makeActive: Boolean) {
        entries.removeAll { it.ship == entry.ship }; entries.add(entry); if (makeActive) activeShip = entry.ship
    }
    override fun setActive(ship: String) { activeShip = ship }
    override fun remove(ship: String) { entries.removeAll { it.ship == ship }; if (activeShip == ship) activeShip = null }
    override fun clearAll() { entries.clear(); activeShip = null }
}

/** A UrbitSession already authenticated against [server] (~zod), via tryRestore. */
fun loggedInSession(server: MockWebServer): UrbitSession {
    val store = FakeSessionStore()
    val base = server.url("/").toString().trimEnd('/')
    store.save(SavedSession(base, "~zod", "urbauth-~zod", "abc123", server.hostName))
    return UrbitSession(OkHttpClient(), store).also { it.tryRestore() }
}
