package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.AccountRank
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.HermesSpend
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.ProjectDefaults
import io.nisfeb.reins.reins.parseDispatch
import io.nisfeb.reins.ui.NewSessionScreen
import io.nisfeb.reins.ui.Preselection
import io.nisfeb.reins.ui.preselect
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ProjectDefaultsTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val bus = MachineRank("~bus", "/w/p", "master", false, 0, 0, emptyList())
    private val nec = MachineRank("~nec", "/n/p", "master", false, 0, 0, emptyList())
    private val pc = ProjectChoice("personal/p", listOf(bus, nec))
    private fun dispatch(defaults: Map<String, ProjectDefaults>, limited: Boolean = false) = Dispatch(
        projects = listOf(pc),
        accounts = listOf(AccountRank("work", 10, false, emptyList()), AccountRank("home", 20, limited, emptyList())),
        hermes = listOf(HermesSpend("~nec", 10, 500, 490)),
        defaults = defaults,
    )

    @Test
    fun defaultsParse() {
        val d = parseDispatch(Json.parseToJsonElement("""{"projects":[],"accounts":[],"hermes":[],
            "defaults":{"personal/p":{"host":"~nec","agent":"claude-code","account":"home","model":"opus","mode":"auto","at":5}}}"""))
        assertEquals(mapOf("personal/p" to ProjectDefaults("~nec", "claude-code", "home", "opus", "auto")), d.defaults)
        assertEquals(emptyMap(), parseDispatch(Json.parseToJsonElement("""{"projects":[],"accounts":[],"hermes":[]}""")).defaults)
    }

    @Test
    fun theLastStartIsPreselected() {
        val d = dispatch(mapOf("personal/p" to ProjectDefaults("~nec", "claude-code", "home", "opus", "auto")))
        assertEquals(Preselection(nec, "home", "opus", "auto", hermes = false), preselect(pc, d, fallbackMode = "default"))
    }

    @Test
    fun anAntigravityModelIsNeverOfferedToClaude() {
        val d = dispatch(mapOf("personal/p" to ProjectDefaults("~nec", "antigravity", "home", "gemini-4-neon-high", "auto")))
        val pick = preselect(pc, d, fallbackMode = "default")
        assertEquals("default", pick.model)
        assertEquals("gemini-4-neon-high", pick.geminiModel)
    }

    @Test
    fun onlyAClaudeStartOrAnOlderShipsKeepsTheClaudeModel() {
        val older = dispatch(mapOf("personal/p" to ProjectDefaults("~nec", "", "home", "opus", "auto")))
        assertEquals("opus", preselect(pc, older, fallbackMode = "default").model)
        val hermes = dispatch(mapOf("personal/p" to ProjectDefaults("~nec", "hermes", "home", "some-model", "auto")))
        assertEquals("default", preselect(pc, hermes, fallbackMode = "default").model)
        // a Gemini model reins doesn't know is not preselected either
        val unknown = dispatch(mapOf("personal/p" to ProjectDefaults("~nec", "antigravity", "home", "gemini-9", "auto")))
        assertEquals(null, preselect(pc, unknown, fallbackMode = "default").geminiModel)
    }

    @Test
    fun aGoneMachineOrLimitedAccountFallsBackToTheSuggestion() {
        val gone = dispatch(mapOf("personal/p" to ProjectDefaults("~tyr", "claude-code", "nope", "", "")))
        assertEquals(Preselection(bus, "work", "default", "plan", hermes = false), preselect(pc, gone, fallbackMode = "plan"))
        val limited = dispatch(mapOf("personal/p" to ProjectDefaults("~nec", "claude-code", "home", "sonnet", "plan")), limited = true)
        assertEquals(Preselection(nec, "work", "sonnet", "plan", hermes = false), preselect(pc, limited, fallbackMode = "default"))
        assertEquals(Preselection(bus, "work", "default", "default", hermes = false), preselect(pc, dispatch(emptyMap()), fallbackMode = "default"))
    }

    @Test
    fun aHermesProjectPreselectsHermesWhereItIsOffered() {
        val d = dispatch(mapOf("personal/p" to ProjectDefaults("~nec", "hermes", "", "", "")))
        assertEquals(true, preselect(pc, d, "default").hermes)
        val notThere = dispatch(mapOf("personal/p" to ProjectDefaults("~bus", "hermes", "", "", "")))
        assertEquals(false, preselect(pc, notThere, "default").hermes)
    }

    @Test
    fun pickingTheProjectStartsWithItsDefaultsInOneTap() = runComposeUiTest {
        var started: Pair<String, String>? = null
        val d = dispatch(mapOf("personal/p" to ProjectDefaults("~nec", "claude-code", "home", "opus", "auto")))
        setContent { NewSessionScreen(d, {}, { host, _, _, opts -> started = host to opts }, {}) }
        onNodeWithText("personal/p").performClick()
        onNodeWithText("Start").performClick()
        val (host, opts) = started!!
        assertEquals("~nec", host)
        val o = Json.parseToJsonElement(opts) as JsonObject
        assertEquals("\"home\"", o["account"].toString())
        assertEquals("\"opus\"", o["model"].toString())
        assertEquals("\"auto\"", o["permissionMode"].toString())
    }
}
