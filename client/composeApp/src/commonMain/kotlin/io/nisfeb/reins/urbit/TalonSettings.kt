package io.nisfeb.reins.urbit

import io.nisfeb.reins.ui.theme.AccentMode
import io.nisfeb.reins.ui.theme.AccentSettings
import io.nisfeb.reins.ui.theme.CustomTheme
import io.nisfeb.reins.ui.theme.ThemeSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// Talon keeps its synced UI settings in the ship's %settings agent. Reins
// reads and writes the same entries, so a theme picked in either app shows
// in both. Shapes mirror talon's SettingsSyncImpl exactly.

internal const val TALON_DESK = "talon"
internal const val UI_PREFS_BUCKET = "ui-prefs"
internal const val ENTRY_THEMES = "themes"
internal const val ENTRY_ACCENT = "accent"

/** Talon's `themes` entry: [ThemeSettings] as talon serializes it. */
fun encodeThemes(t: ThemeSettings): JsonElement = Json.parseToJsonElement(t.toJson())

fun decodeThemes(v: JsonElement?): ThemeSettings? =
    (v as? JsonObject)?.let { ThemeSettings.fromJson(it.toString()) }

/**
 * [t] written over [raw], the entry as the ship last held it, so keys
 * this version of talon's shape does not know (on the entry or on any
 * theme, matched by id) survive an edit. With no [raw], talon's own
 * encoding.
 */
internal fun mergeThemes(t: ThemeSettings, raw: JsonObject?): JsonElement {
    if (raw == null) return encodeThemes(t)
    val rawById = (raw["themes"] as? JsonArray).orEmpty()
        .mapNotNull { it as? JsonObject }.associateBy { it["id"].asStr() }
    val themes = t.themes.map { th ->
        val plain = Json.encodeToJsonElement(CustomTheme.serializer(), th) as JsonObject
        rawById[th.id]?.let { JsonObject(it + plain) } ?: plain
    }
    val out = LinkedHashMap<String, JsonElement>(raw)
    if (themes.isEmpty()) out.remove("themes") else out["themes"] = JsonArray(themes)
    if (t.activeId == null) out.remove("activeId") else out["activeId"] = JsonPrimitive(t.activeId)
    return JsonObject(out)
}

/** [a] written over [raw], keeping keys talon's accent shape does not know. */
internal fun mergeAccent(a: AccentSettings, raw: JsonObject?): JsonElement {
    if (raw == null) return encodeAccent(a)
    val out = LinkedHashMap<String, JsonElement>(raw)
    if (a.enabled == null) out.remove("enabled") else out["enabled"] = JsonPrimitive(a.enabled)
    out["mode"] = JsonPrimitive(a.mode.name)
    if (a.customHex == null) out.remove("customHex") else out["customHex"] = JsonPrimitive(a.customHex)
    return JsonObject(out)
}

/** Talon's `accent` entry: `{enabled?, mode, customHex?}`. */
fun encodeAccent(a: AccentSettings): JsonElement = buildJsonObject {
    a.enabled?.let { put("enabled", it) }
    put("mode", a.mode.name)
    a.customHex?.let { put("customHex", it) }
}

fun decodeAccent(v: JsonElement?): AccentSettings? {
    val obj = v as? JsonObject ?: return null
    return AccentSettings(
        enabled = obj["enabled"].asBool(),
        mode = obj["mode"].asStr()?.let { m -> AccentMode.entries.firstOrNull { it.name == m } }
            ?: AccentMode.Profile,
        customHex = obj["customHex"].asStr(),
    )
}

/**
 * The `settings-event` poke that writes one ui-prefs entry. %settings holds
 * a cord, so the value goes up JSON-stringified, as Tlon and talon send it.
 */
fun putEntryPoke(entry: String, value: JsonElement): JsonObject = buildJsonObject {
    put("put-entry", buildJsonObject {
        put("desk", TALON_DESK)
        put("bucket-key", UI_PREFS_BUCKET)
        put("entry-key", entry)
        put("value", JsonPrimitive(Json.encodeToString(JsonElement.serializer(), value)))
    })
}

/** An entry's value: the cord parsed back to JSON, or the element as it came. */
private fun unwrap(v: JsonElement?): JsonElement? {
    if (v is JsonPrimitive && v.isString) {
        return runCatching { Json.parseToJsonElement(v.content) }.getOrNull() ?: v
    }
    return v
}

/**
 * Our %contacts profile color as `#RRGGBB`, from a `/v1/self` scry: a
 * `{type, value}` field holding `#ff5050` or an @ux such as `0xff.5050`.
 */
fun parseSelfColor(body: JsonElement?): String? {
    val obj = body as? JsonObject ?: return null
    val fields = (obj["contact"] as? JsonObject) ?: obj
    val raw = (fields["color"] as? JsonObject)?.get("value").asStr() ?: return null
    val hex = raw.trim().removePrefix("#").removePrefix("0x").replace(".", "").lowercase()
    if (hex.isEmpty() || !hex.all { it in '0'..'9' || it in 'a'..'f' }) return null
    return "#" + hex.padStart(6, '0').takeLast(6).uppercase()
}

/** What the sync needs of the ship: scry, poke, and a subscription's facts. */
interface SettingsLink {
    suspend fun scry(app: String, path: String): JsonElement
    suspend fun poke(app: String, mark: String, json: JsonElement)
    /** Subscribes, then returns the subscription's facts; throws when it drops. */
    suspend fun watch(app: String, path: String): Flow<JsonElement>
}

/**
 * Talon's synced theme settings as reins last saw them, plus our profile
 * color. Each is kept in [prefs] too, so the theme is right from the first
 * frame of the next launch, before the ship answers.
 */
class TalonUiPrefs(private val prefs: Prefs) {
    private val _themes = MutableStateFlow(ThemeSettings.fromJson(prefs.get(KEY_THEMES)) ?: ThemeSettings())
    val themes: StateFlow<ThemeSettings> = _themes.asStateFlow()

    private val _accent = MutableStateFlow(
        prefs.get(KEY_ACCENT)?.let { runCatching { decodeAccent(Json.parseToJsonElement(it)) }.getOrNull() }
            ?: AccentSettings(),
    )
    val accent: StateFlow<AccentSettings> = _accent.asStateFlow()

    private val _profileColor = MutableStateFlow(prefs.get(KEY_PROFILE)?.takeIf { it.isNotBlank() })
    val profileColor: StateFlow<String?> = _profileColor.asStateFlow()

    fun applyThemes(t: ThemeSettings) {
        if (_themes.value == t) return
        _themes.value = t
        prefs.put(KEY_THEMES, t.toJson())
    }

    fun applyAccent(a: AccentSettings) {
        if (_accent.value == a) return
        _accent.value = a
        prefs.put(KEY_ACCENT, encodeAccent(a).toString())
    }

    fun applyProfileColor(hex: String?) {
        if (_profileColor.value == hex) return
        _profileColor.value = hex
        prefs.put(KEY_PROFILE, hex.orEmpty())
    }

    private companion object {
        const val KEY_THEMES = "talon.themes"
        const val KEY_ACCENT = "talon.accent"
        const val KEY_PROFILE = "talon.profileColor"
    }
}

/**
 * Keeps [state] in step with talon's `ui-prefs` bucket on the ship, the way
 * talon does: scry `%settings /desk/talon`, subscribe to the same path for
 * changes, and write edits back as `put-entry` pokes.
 */
class TalonSettingsSync(private val link: SettingsLink, private val state: TalonUiPrefs) {

    // Whether this connection has read each entry: parsed it, or found the
    // ship has none. Each write sends the whole entry, so a write from a
    // guess (a cache, a default, an entry we could not read) could wipe the
    // user's talon themes; until then edits are refused.
    private val _themesKnown = MutableStateFlow(false)
    val themesKnown: StateFlow<Boolean> = _themesKnown.asStateFlow()
    private val _accentKnown = MutableStateFlow(false)
    val accentKnown: StateFlow<Boolean> = _accentKnown.asStateFlow()

    // Each entry as the ship holds it, so a write keeps keys we do not know.
    @Volatile private var themesRaw: JsonObject? = null
    @Volatile private var accentRaw: JsonObject? = null

    /** The connection dropped: what it read may be out of date. */
    fun disconnected() {
        _themesKnown.value = false
        _accentKnown.value = false
        themesRaw = null
        accentRaw = null
    }

    /**
     * Read the ship's word. An entry the ship lacks means talon's built-in
     * default; a ship we could not reach is not a ship with no settings, so
     * a failed scry leaves what we had.
     */
    suspend fun bootstrap() {
        val body = runCatching { link.scry("settings", "/desk/$TALON_DESK") }.getOrNull()
        // { "desk": { <bucket>: { <entry>: <value> } } }, or the inner map.
        // Only a reply of that shape can say our bucket is absent; anything
        // else (an error body, a stray value) tells us nothing.
        deskMap(body)?.let { desk ->
            val bucket = desk[UI_PREFS_BUCKET]
            if (bucket == null) applyBucket(null) else (bucket as? JsonObject)?.let { applyBucket(it) }
        }
        runCatching { link.scry("contacts", "/v1/self") }.getOrNull()
            ?.let { state.applyProfileColor(parseSelfColor(it)) }
    }

    /** [body] as a desk's bucket map, or null when it is not one. */
    private fun deskMap(body: JsonElement?): JsonObject? {
        val o = body as? JsonObject ?: return null
        val desk = if ("desk" in o) o["desk"] as? JsonObject ?: return null else o
        return desk.takeIf { d -> d.values.all { it is JsonObject } }
    }

    /** Apply one %settings fact (talon's applySettingsEvent, for ui-prefs). */
    fun applyFact(fact: JsonElement) {
        val wrapper = fact as? JsonObject ?: return
        val payload = (wrapper["settings-event"] as? JsonObject) ?: wrapper
        fun ours(e: JsonObject) =
            e["desk"].asStr() == TALON_DESK && e["bucket-key"].asStr() == UI_PREFS_BUCKET
        (payload["put-entry"] as? JsonObject)?.takeIf(::ours)?.let { e ->
            applyEntry(e["entry-key"].asStr() ?: return, unwrap(e["value"]))
            return
        }
        (payload["del-entry"] as? JsonObject)?.takeIf(::ours)?.let { e ->
            applyEntry(e["entry-key"].asStr() ?: return, null)
            return
        }
        (payload["put-bucket"] as? JsonObject)?.takeIf(::ours)?.let { e ->
            applyBucket(e["bucket"] as? JsonObject)
            return
        }
        (payload["del-bucket"] as? JsonObject)?.takeIf(::ours)?.let { applyBucket(null) }
    }

    private fun applyBucket(entries: JsonObject?) {
        applyEntry(ENTRY_THEMES, unwrap(entries?.get(ENTRY_THEMES)))
        applyEntry(ENTRY_ACCENT, unwrap(entries?.get(ENTRY_ACCENT)))
    }

    /**
     * A null [value] means the entry is gone: back to talon's default, and
     * known. One that will not parse leaves the state alone and unknown.
     */
    private fun applyEntry(entry: String, value: JsonElement?) {
        when (entry) {
            ENTRY_THEMES -> {
                val t = if (value == null) ThemeSettings() else decodeThemes(value)
                if (t == null) { _themesKnown.value = false; return }
                themesRaw = value as? JsonObject
                state.applyThemes(t)
                _themesKnown.value = true
            }
            ENTRY_ACCENT -> {
                val a = if (value == null) AccentSettings() else decodeAccent(value)
                if (a == null) { _accentKnown.value = false; return }
                accentRaw = value as? JsonObject
                state.applyAccent(a)
                _accentKnown.value = true
            }
        }
    }

    /** Write talon's themes entry; false, and nothing sent, until it is known. */
    suspend fun setThemes(t: ThemeSettings): Boolean {
        if (!_themesKnown.value) return false
        val merged = mergeThemes(t, themesRaw)
        themesRaw = merged as? JsonObject
        state.applyThemes(t)
        link.poke("settings", "settings-event", putEntryPoke(ENTRY_THEMES, merged))
        return true
    }

    /** Write talon's accent entry; false, and nothing sent, until it is known. */
    suspend fun setAccent(a: AccentSettings): Boolean {
        if (!_accentKnown.value) return false
        val merged = mergeAccent(a, accentRaw)
        accentRaw = merged as? JsonObject
        state.applyAccent(a)
        link.poke("settings", "settings-event", putEntryPoke(ENTRY_ACCENT, merged))
        return true
    }

    /**
     * Subscribe, then read, then follow the facts; on a drop, start over
     * after [retryMs]. Subscribing first means no change falls between the
     * read and the watch. Runs until cancelled.
     */
    suspend fun run(retryMs: Long = 5_000, wake: Flow<Unit> = kotlinx.coroutines.flow.emptyFlow()) {
        while (true) {
            disconnected()
            try {
                val facts = link.watch("settings", "/desk/$TALON_DESK")
                bootstrap()
                facts.collect { applyFact(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // dropped or refused; retry below
            }
            disconnected()
            // a fresh channel (see ReinsApi.reconnected) cuts the wait short
            kotlinx.coroutines.withTimeoutOrNull(retryMs) { wake.first() }
        }
    }
}
