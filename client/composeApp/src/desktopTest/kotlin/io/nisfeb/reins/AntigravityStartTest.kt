package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.nisfeb.reins.reins.AccountRank
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.ui.NewSessionScreen
import io.nisfeb.reins.ui.antigravityMachines
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Antigravity is offered where a machine's harness has it, and starts with its own model and mode. */
@OptIn(ExperimentalTestApi::class)
class AntigravityStartTest {
    private val dispatch = Dispatch(
        projects = listOf(ProjectChoice("personal/reins", listOf(
            MachineRank("~fus", "/a/reins", "master", false, 0, 0, listOf("mem 50% free")),
            MachineRank("~dux", "/b/reins", "master", false, 0, 0, listOf("mem 20% free"))))),
        accounts = listOf(AccountRank("work", 10, false, listOf("10% used"))),
        hermes = emptyList(),
    )

    @Test
    fun geminiModelsHaveTheirNamesAndASessionMenuOfTheirOwn() {
        assertEquals("Gemini 4 Neon (high)", io.nisfeb.reins.reins.modelLabel("gemini-4-neon-high"))
        val menu = io.nisfeb.reins.reins.GEMINI_SESSION_MODELS.map { it.first }
        assertEquals(io.nisfeb.reins.reins.GEMINI_DEFAULT, menu.first())
        assertTrue("default" !in menu && menu.all { it.startsWith("gemini-") })
    }

    @Test
    fun onlyTheMachinesThatHaveItOfferIt() {
        val inv = mapOf("~fus" to listOf(AgentDesc("antigravity", "antigravity", "Antigravity (Gemini)", "{}")),
            "~dux" to listOf(AgentDesc("claude-code", "claude-code", "Claude Code", "{}")))
        assertEquals(setOf("~fus"), antigravityMachines(inv))
    }

    @Test
    fun itStartsWithTheModelAndModePicked() = runDesktopComposeUiTest(width = 500, height = 1200) {
        var started: Triple<String, String, String>? = null
        setContent {
            NewSessionScreen(dispatch, {}, { host, agent, _, opts, _ -> started = Triple(host, agent, opts) }, {},
                initialMode = "auto", antigravityMachines = setOf("~fus"))
        }
        onNodeWithText("reins").performClick()
        onNodeWithText("Change").performClick()
        pickIn("Agent", "Antigravity (Gemini)")
        // Claude's account and effort are not asked
        assertTrue(onAllNodesWithText("Account").fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithText("Effort").fetchSemanticsNodes().isEmpty())
        pickIn("Permissions", "Plan")
        // the latest Neon unless another is picked
        onNodeWithContentDescription("Model").assertTextEquals("Gemini 4 Neon (high)")
        onNodeWithText("Start").performClick()
        val (host, agent, opts) = started!!
        assertEquals("~fus" to "antigravity", host to agent)
        val o = Json.parseToJsonElement(opts).jsonObject
        assertEquals("gemini-4-neon-high", o["model"]?.jsonPrimitive?.content)
        assertEquals("plan", o["permissionMode"]?.jsonPrimitive?.content)
        assertTrue("account" !in o)
    }

    @Test
    fun anotherModelCanBePicked() = runDesktopComposeUiTest(width = 500, height = 1200) {
        var opts = ""
        setContent { NewSessionScreen(dispatch, {}, { _, _, _, o, _ -> opts = o }, {}, antigravityMachines = setOf("~fus")) }
        onNodeWithText("reins").performClick()
        onNodeWithText("Change").performClick()
        pickIn("Agent", "Antigravity (Gemini)")
        onNodeWithContentDescription("Model").performClick()
        onNodeWithText("Gemini 4 Neon (extra high)").performClick()
        onNodeWithText("Start").performClick()
        assertEquals("gemini-4-neon-xhigh", Json.parseToJsonElement(opts).jsonObject["model"]?.jsonPrimitive?.content)
    }

    @Test
    fun aMachineWithoutItDoesNotOfferIt() = runDesktopComposeUiTest(width = 500, height = 1200) {
        setContent { NewSessionScreen(dispatch, {}, { _, _, _, _, _ -> }, {}, antigravityMachines = setOf("~dux")) }
        onNodeWithText("reins").performClick()
        onNodeWithText("Change").performClick()
        onNodeWithContentDescription("Agent").performClick()
        assertTrue(onAllNodesWithText("Antigravity (Gemini)").fetchSemanticsNodes().isEmpty())
    }
}
