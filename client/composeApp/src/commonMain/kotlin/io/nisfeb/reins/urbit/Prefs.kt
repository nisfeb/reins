package io.nisfeb.reins.urbit

/**
 * Small per-device preferences (string key to string value), such as the
 * last permission mode picked for a new session. Desktop keeps them in a
 * properties file beside sessions.json; Android in SharedPreferences.
 */
interface Prefs {
    fun get(key: String): String?
    fun put(key: String, value: String)
}

/** Prefs that live only as long as the process; the default and for tests. */
class MemoryPrefs : Prefs {
    private val map = mutableMapOf<String, String>()
    override fun get(key: String): String? = map[key]
    override fun put(key: String, value: String) { map[key] = value }
}
