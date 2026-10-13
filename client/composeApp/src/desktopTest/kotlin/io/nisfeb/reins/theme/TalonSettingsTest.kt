package io.nisfeb.reins.theme

import io.nisfeb.reins.ui.theme.AccentMode
import io.nisfeb.reins.ui.theme.AccentSettings
import io.nisfeb.reins.ui.theme.CustomTheme
import io.nisfeb.reins.ui.theme.ThemeSettings
import io.nisfeb.reins.urbit.MemoryPrefs
import io.nisfeb.reins.urbit.SettingsLink
import io.nisfeb.reins.urbit.TalonSettingsSync
import io.nisfeb.reins.urbit.TalonUiPrefs
import io.nisfeb.reins.urbit.decodeAccent
import io.nisfeb.reins.urbit.decodeThemes
import io.nisfeb.reins.urbit.encodeAccent
import io.nisfeb.reins.urbit.encodeThemes
import io.nisfeb.reins.urbit.parseSelfColor
import io.nisfeb.reins.urbit.putEntryPoke
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private fun j(s: String): JsonElement = Json.parseToJsonElement(s)

/** A %settings stand-in: canned scries, recorded pokes, a fact stream. */
private class FakeLink(var scries: Map<String, JsonElement> = emptyMap()) : SettingsLink {
    val pokes = mutableListOf<Triple<String, String, JsonElement>>()
    val watched = mutableListOf<String>()
    val facts = MutableSharedFlow<JsonElement>(replay = 16)
    override suspend fun scry(app: String, path: String): JsonElement =
        scries["$app$path"] ?: error("scry $app$path: HTTP 404")
    override suspend fun poke(app: String, mark: String, json: JsonElement) { pokes += Triple(app, mark, json) }
    override suspend fun watch(app: String, path: String): Flow<JsonElement> { watched += "$app$path"; return facts }
}

class TalonSettingsJsonTest {
    private val ocean = CustomTheme("a1", "Ocean", dark = true, primary = "#38BDF8", secondary = "#A78BFA",
        tertiary = "#34D399", background = "#0B1120", surface = "#111827")

    @Test
    fun themesUseTalonsExactShape() {
        val t = ThemeSettings(listOf(ocean), activeId = "a1")
        assertEquals(
            j("""{"themes":[{"id":"a1","name":"Ocean","dark":true,"primary":"#38BDF8","secondary":"#A78BFA",
                "tertiary":"#34D399","background":"#0B1120","surface":"#111827"}],"activeId":"a1"}"""),
            encodeThemes(t),
        )
        // the built-in theme: no activeId, and talon leaves defaults out
        assertEquals(j("{}"), encodeThemes(ThemeSettings()))
        assertEquals(t, decodeThemes(encodeThemes(t)))
        // unknown keys from a newer talon are tolerated
        assertEquals(ThemeSettings(), decodeThemes(j("""{"themes":[],"future":1}""")))
        assertNull(decodeThemes(j("[1]")))
    }

    @Test
    fun accentUsesTalonsExactShape() {
        assertEquals(j("""{"mode":"Profile"}"""), encodeAccent(AccentSettings()))
        val custom = AccentSettings(enabled = true, mode = AccentMode.Custom, customHex = "#38BDF8")
        assertEquals(j("""{"enabled":true,"mode":"Custom","customHex":"#38BDF8"}"""), encodeAccent(custom))
        assertEquals(custom, decodeAccent(encodeAccent(custom)))
        assertEquals(AccentSettings(enabled = false), decodeAccent(j("""{"enabled":false,"mode":"Nonsense"}""")))
        assertNull(decodeAccent(j("\"x\"")))
    }

    @Test
    fun putEntryIsTalonsPoke() {
        val poke = putEntryPoke("accent", encodeAccent(AccentSettings(enabled = true, mode = AccentMode.Brand)))
        val e = poke["put-entry"]!!.jsonObject
        assertEquals("talon", e["desk"]!!.jsonPrimitive.content)
        assertEquals("ui-prefs", e["bucket-key"]!!.jsonPrimitive.content)
        assertEquals("accent", e["entry-key"]!!.jsonPrimitive.content)
        // %settings holds a cord: the value is the JSON stringified, compact
        val v = e["value"] as JsonPrimitive
        assertEquals(true, v.isString)
        assertEquals("""{"enabled":true,"mode":"Brand"}""", v.content)
    }

    @Test
    fun selfColorNormalises() {
        assertEquals("#FF5050", parseSelfColor(j("""{"color":{"type":"tint","value":"0xff.5050"}}""")))
        assertEquals("#0FF505", parseSelfColor(j("""{"color":{"type":"tint","value":"0xf.f505"}}""")))
        assertEquals("#FF5050", parseSelfColor(j("""{"contact":{"color":{"type":"tint","value":"#ff5050"}}}""")))
        assertNull(parseSelfColor(j("""{"nickname":{"type":"text","value":"x"}}""")))
        assertNull(parseSelfColor(null))
    }
}

class TalonSettingsSyncTest {
    private val ocean = CustomTheme("a1", "Ocean", dark = true, primary = "#38BDF8", secondary = "#A78BFA",
        tertiary = "#34D399", background = "#0B1120", surface = "#111827")
    private val themesCord = JsonPrimitive(encodeThemes(ThemeSettings(listOf(ocean), "a1")).toString())

    @Test
    fun bootstrapReadsTalonsBucket() = runTest {
        val link = FakeLink(mapOf(
            "settings/desk/talon" to JsonObject(mapOf("desk" to JsonObject(mapOf(
                "ui-prefs" to JsonObject(mapOf(
                    "themes" to themesCord,
                    "accent" to JsonPrimitive("""{"enabled":true,"mode":"Custom","customHex":"#123456"}"""),
                )),
            )))),
            "contacts/v1/self" to j("""{"color":{"type":"tint","value":"0xff.5050"}}"""),
        ))
        val state = TalonUiPrefs(MemoryPrefs())
        TalonSettingsSync(link, state).bootstrap()
        assertEquals(ocean, state.themes.value.active)
        assertEquals(AccentSettings(true, AccentMode.Custom, "#123456"), state.accent.value)
        assertEquals("#FF5050", state.profileColor.value)
    }

    @Test
    fun anEmptyShipMeansTalonsBuiltIn() = runTest {
        val prefs = MemoryPrefs()
        val state = TalonUiPrefs(prefs)
        state.applyThemes(ThemeSettings(listOf(ocean), "a1"))
        TalonSettingsSync(FakeLink(mapOf("settings/desk/talon" to j("""{"desk":{}}"""))), state).bootstrap()
        assertEquals(ThemeSettings(), state.themes.value)
        assertEquals(AccentSettings(), state.accent.value)
    }

    @Test
    fun anUnreachableShipKeepsWhatWeHad() = runTest {
        val state = TalonUiPrefs(MemoryPrefs())
        state.applyThemes(ThemeSettings(listOf(ocean), "a1"))
        TalonSettingsSync(FakeLink(), state).bootstrap()
        assertEquals(ocean, state.themes.value.active)
    }

    @Test
    fun theLastKnownThemeSurvivesARestart() {
        val prefs = MemoryPrefs()
        TalonUiPrefs(prefs).apply {
            applyThemes(ThemeSettings(listOf(ocean), "a1"))
            applyAccent(AccentSettings(enabled = true))
            applyProfileColor("#FF5050")
        }
        val again = TalonUiPrefs(prefs)
        assertEquals(ocean, again.themes.value.active)
        assertEquals(AccentSettings(enabled = true), again.accent.value)
        assertEquals("#FF5050", again.profileColor.value)
    }

    @Test
    fun liveFactsApply() = runTest {
        val state = TalonUiPrefs(MemoryPrefs())
        val sync = TalonSettingsSync(FakeLink(), state)
        // a put-entry from talon, wrapped the way %settings sends it
        sync.applyFact(JsonObject(mapOf("settings-event" to JsonObject(mapOf("put-entry" to JsonObject(mapOf(
            "desk" to JsonPrimitive("talon"), "bucket-key" to JsonPrimitive("ui-prefs"),
            "entry-key" to JsonPrimitive("themes"), "value" to themesCord,
        )))))))
        assertEquals(ocean, state.themes.value.active)
        // another desk's entry is not ours
        sync.applyFact(j("""{"put-entry":{"desk":"landscape","bucket-key":"ui-prefs","entry-key":"themes","value":"{}"}}"""))
        assertEquals(ocean, state.themes.value.active)
        // the bare shape, a value that is already an object, and accent
        sync.applyFact(j("""{"put-entry":{"desk":"talon","bucket-key":"ui-prefs","entry-key":"accent","value":{"enabled":true,"mode":"Brand"}}}"""))
        assertEquals(AccentSettings(true, AccentMode.Brand), state.accent.value)
        // the entry deleted on the ship: back to the default
        sync.applyFact(j("""{"del-entry":{"desk":"talon","bucket-key":"ui-prefs","entry-key":"themes"}}"""))
        assertEquals(ThemeSettings(), state.themes.value)
        sync.applyFact(j("""{"put-bucket":{"desk":"talon","bucket-key":"ui-prefs","bucket":{"themes":${themesCord}}}}"""))
        assertEquals(ocean, state.themes.value.active)
        assertEquals(AccentSettings(), state.accent.value)
        sync.applyFact(j("""{"del-bucket":{"desk":"talon","bucket-key":"ui-prefs"}}"""))
        assertEquals(ThemeSettings(), state.themes.value)
    }

    @Test
    fun editsWriteBackToTalonsEntries() = runTest {
        val link = FakeLink(mapOf("settings/desk/talon" to j("""{"desk":{}}""")))
        val state = TalonUiPrefs(MemoryPrefs())
        val sync = TalonSettingsSync(link, state)
        sync.bootstrap()
        val t = ThemeSettings(listOf(ocean), "a1")
        sync.setThemes(t)
        sync.setAccent(AccentSettings(enabled = true, mode = AccentMode.Custom, customHex = "#38BDF8"))
        assertEquals(t, state.themes.value)
        assertEquals(2, link.pokes.size)
        val (app, mark, json) = link.pokes[0]
        assertEquals("settings", app)
        assertEquals("settings-event", mark)
        assertEquals(putEntryPoke("themes", encodeThemes(t)), json)
        assertEquals(putEntryPoke("accent", j("""{"enabled":true,"mode":"Custom","customHex":"#38BDF8"}""")), link.pokes[1].third)
    }

    @Test
    fun runWatchesTalonsDesk() = runTest {
        val link = FakeLink(mapOf("settings/desk/talon" to j("""{"desk":{}}""")))
        val state = TalonUiPrefs(MemoryPrefs())
        val job = launch { TalonSettingsSync(link, state).run() }
        link.facts.emit(j("""{"put-entry":{"desk":"talon","bucket-key":"ui-prefs","entry-key":"accent","value":"{\"enabled\":true,\"mode\":\"Brand\"}"}}"""))
        repeat(5) { yield() }
        assertEquals(listOf("settings/desk/talon"), link.watched)
        assertEquals(AccentSettings(true, AccentMode.Brand), state.accent.value)
        job.cancel()
    }

    private fun deskWith(themes: JsonElement?, accent: JsonElement? = null) = FakeLink(mapOf(
        "settings/desk/talon" to JsonObject(mapOf("desk" to JsonObject(mapOf(
            "ui-prefs" to JsonObject(buildMap {
                themes?.let { put("themes", it) }
                accent?.let { put("accent", it) }
            }),
        )))),
    ))

    @Test
    fun anEditBeforeTheShipAnswersIsRefused() = runTest {
        val link = FakeLink()
        val state = TalonUiPrefs(MemoryPrefs())
        val sync = TalonSettingsSync(link, state)
        assertEquals(false, sync.themesKnown.value)
        assertEquals(false, sync.setThemes(ThemeSettings(listOf(ocean), "a1")))
        assertEquals(false, sync.setAccent(AccentSettings(enabled = true)))
        assertEquals(emptyList(), link.pokes)
        assertEquals(ThemeSettings(), state.themes.value)
        // an unreachable ship tells us nothing either
        sync.bootstrap()
        assertEquals(false, sync.setThemes(ThemeSettings(listOf(ocean), "a1")))
        assertEquals(emptyList(), link.pokes)
    }

    @Test
    fun anEntryThatWillNotParseBlocksEdits() = runTest {
        val link = deskWith(JsonPrimitive("not json"), JsonPrimitive("[1,2]"))
        val sync = TalonSettingsSync(link, TalonUiPrefs(MemoryPrefs()))
        sync.bootstrap()
        assertEquals(false, sync.themesKnown.value)
        assertEquals(false, sync.accentKnown.value)
        assertEquals(false, sync.setThemes(ThemeSettings(listOf(ocean), "a1")))
        assertEquals(false, sync.setAccent(AccentSettings(enabled = true)))
        assertEquals(emptyList(), link.pokes)
    }

    @Test
    fun aGoodReadOrAConfirmedAbsenceAllowsEdits() = runTest {
        val link = deskWith(themesCord)
        val sync = TalonSettingsSync(link, TalonUiPrefs(MemoryPrefs()))
        sync.bootstrap()
        assertEquals(true, sync.themesKnown.value)
        // the ship has no accent entry: talon's default, known
        assertEquals(true, sync.accentKnown.value)
        assertEquals(true, sync.setThemes(ThemeSettings(listOf(ocean))))
        assertEquals(true, sync.setAccent(AccentSettings(enabled = true)))
        assertEquals(2, link.pokes.size)
    }

    @Test
    fun aNewConnectionForgetsWhatItKnew() = runTest {
        val link = deskWith(themesCord)
        val sync = TalonSettingsSync(link, TalonUiPrefs(MemoryPrefs()))
        sync.bootstrap()
        sync.disconnected()
        assertEquals(false, sync.themesKnown.value)
        assertEquals(false, sync.setThemes(ThemeSettings()))
    }

    @Test
    fun unknownFieldsSurviveAnEdit() = runTest {
        val raw = j("""{"themes":[{"id":"a1","name":"Ocean","dark":true,"primary":"#38BDF8","secondary":"#A78BFA",
            "tertiary":"#34D399","background":"#0B1120","surface":"#111827","gradient":"x"}],"activeId":"a1","future":1}""")
        val link = deskWith(JsonPrimitive(raw.toString()), JsonPrimitive("""{"mode":"Brand","shade":2}"""))
        val state = TalonUiPrefs(MemoryPrefs())
        val sync = TalonSettingsSync(link, state)
        sync.bootstrap()
        assertEquals(ocean, state.themes.value.active)
        val paper = CustomTheme.blank(dark = false, id = "p1").copy(name = "Paper")
        sync.setThemes(ThemeSettings(listOf(ocean.copy(name = "Deep"), paper), activeId = null))
        sync.setAccent(AccentSettings(enabled = true, mode = AccentMode.Brand))
        val themes = j((link.pokes[0].third.jsonObject["put-entry"]!!.jsonObject["value"] as JsonPrimitive).content).jsonObject
        assertEquals(JsonPrimitive(1), themes["future"])
        assertNull(themes["activeId"])
        val list = themes["themes"] as kotlinx.serialization.json.JsonArray
        val deep = list[0].jsonObject
        assertEquals("Deep", deep["name"]!!.jsonPrimitive.content)
        assertEquals("x", deep["gradient"]!!.jsonPrimitive.content)
        assertEquals(encodeThemes(ThemeSettings(listOf(paper))).jsonObject["themes"]!!.let { (it as kotlinx.serialization.json.JsonArray)[0] }, list[1])
        val accent = j((link.pokes[1].third.jsonObject["put-entry"]!!.jsonObject["value"] as JsonPrimitive).content)
        assertEquals(j("""{"mode":"Brand","shade":2,"enabled":true}"""), accent)
    }

    @Test
    fun withNothingExtraTheWriteIsTalonsOwn() = runTest {
        val link = deskWith(null)
        val sync = TalonSettingsSync(link, TalonUiPrefs(MemoryPrefs()))
        sync.bootstrap()
        val t = ThemeSettings(listOf(ocean), "a1")
        sync.setThemes(t)
        assertEquals(putEntryPoke("themes", encodeThemes(t)), link.pokes[0].third)
    }

    @Test
    fun aReplyNotShapedLikeADeskMapIsNotAnAbsence() = runTest {
        for (body in listOf("""[1,2]""", "\"oops\"", """{"desk":"nope"}""", """{"desk":{"ui-prefs":"x"}}""",
            """{"error":"not found"}""", """{"desk":{"ui-prefs":[1]}}""")) {
            val link = FakeLink(mapOf("settings/desk/talon" to j(body)))
            val sync = TalonSettingsSync(link, TalonUiPrefs(MemoryPrefs()))
            sync.bootstrap()
            assertEquals(false, sync.themesKnown.value, body)
            assertEquals(false, sync.accentKnown.value, body)
        }
        // a real desk map without our bucket is a confirmed absence
        for (body in listOf("""{"desk":{}}""", """{"desk":{"other":{"k":"v"}}}""", """{}""")) {
            val sync = TalonSettingsSync(FakeLink(mapOf("settings/desk/talon" to j(body))), TalonUiPrefs(MemoryPrefs()))
            sync.bootstrap()
            assertEquals(true, sync.themesKnown.value, body)
        }
    }
}
