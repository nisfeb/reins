package io.nisfeb.reins.urbit

import io.nisfeb.reins.ui.theme.AccentMode
import io.nisfeb.reins.ui.theme.AccentSettings
import io.nisfeb.reins.ui.theme.ThemeSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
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

    /**
     * Read the ship's word. An entry the ship lacks means talon's built-in
     * default; a ship we could not reach is not a ship with no settings, so
     * a failed scry leaves what we had.
     */
    suspend fun bootstrap() {
        val body = runCatching { link.scry("settings", "/desk/$TALON_DESK") }.getOrNull()
        if (body != null) {
            // { "desk": { <bucket>: { <entry>: <value> } } }, or the inner map
            val desk = (body as? JsonObject)?.let { (it["desk"] as? JsonObject) ?: it }
            applyBucket(desk?.get(UI_PREFS_BUCKET) as? JsonObject)
        }
        runCatching { link.scry("contacts", "/v1/self") }.getOrNull()
            ?.let { state.applyProfileColor(parseSelfColor(it)) }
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

    /** A null [value] means the entry is gone: back to talon's default. */
    private fun applyEntry(entry: String, value: JsonElement?) {
        when (entry) {
            ENTRY_THEMES -> state.applyThemes(if (value == null) ThemeSettings() else decodeThemes(value) ?: return)
            ENTRY_ACCENT -> state.applyAccent(if (value == null) AccentSettings() else decodeAccent(value) ?: return)
        }
    }

    suspend fun setThemes(t: ThemeSettings) {
        state.applyThemes(t)
        link.poke("settings", "settings-event", putEntryPoke(ENTRY_THEMES, encodeThemes(t)))
    }

    suspend fun setAccent(a: AccentSettings) {
        state.applyAccent(a)
        link.poke("settings", "settings-event", putEntryPoke(ENTRY_ACCENT, encodeAccent(a)))
    }

    /**
     * Subscribe, then read, then follow the facts; on a drop, start over
     * after [retryMs]. Subscribing first means no change falls between the
     * read and the watch. Runs until cancelled.
     */
    suspend fun run(retryMs: Long = 5_000) {
        while (true) {
            try {
                val facts = link.watch("settings", "/desk/$TALON_DESK")
                bootstrap()
                facts.collect { applyFact(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // dropped or refused; retry below
            }
            delay(retryMs)
        }
    }
}
