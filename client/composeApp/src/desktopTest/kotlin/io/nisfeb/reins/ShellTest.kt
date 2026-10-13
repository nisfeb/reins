package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.AccountRank
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.parseEvent
import io.nisfeb.reins.ui.NewSessionScreen
import io.nisfeb.reins.ui.SessionScreen
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ShellTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val bus = MachineRank("~bus", "/w/p", "master", false, 0, 0, emptyList())
    private val nec = MachineRank("~nec", "/n/p", "master", false, 0, 0, emptyList())
    private val d = Dispatch(listOf(ProjectChoice("personal/p", listOf(bus, nec))),
        listOf(AccountRank("work", 10, false, emptyList())), emptyList())

    @Test
    fun aShellBlockParses() {
        assertEquals(SessionEvent.Output(OutputContent.Shell("ls\n**a**\n")),
            parseEvent(buildJsonObject { put("type", "output"); put("content", """{"shell":"ls\n**a**\n"}""") }))
    }

    @Test
    fun aShellSessionWearsARedBadgeAndShowsOutputVerbatim() = runComposeUiTest {
        val st = SessionUiState(status = "running", log = listOf(
            0L to SessionEvent.Output(OutputContent.Shell("**not bold**")),
        ))
        setContent { SessionScreen("t", st, {}, { _, _ -> }, {}, {}, shell = true) }
        onNodeWithText("SHELL").assertIsDisplayed()
        onNodeWithText("**not bold**").assertIsDisplayed()
    }

    @Test
    fun otherSessionsHaveNoBadge() = runComposeUiTest {
        setContent { SessionScreen("t", SessionUiState(status = "running"), {}, { _, _ -> }, {}, {}) }
        onNodeWithText("SHELL").assertDoesNotExist()
    }

    @Test
    fun newSessionOffersTheShellOnlyOnMachinesThatAdvertiseIt() = runComposeUiTest {
        var started: Pair<String, String>? = null
        var opts = ""
        setContent { NewSessionScreen(d, {}, { host, agent, _, o -> started = host to agent; opts = o }, {}, shellMachines = setOf("~nec")) }
        onNodeWithText("personal/p").performClick()
        onNodeWithText("Shell (runs commands as you)").assertDoesNotExist()   // ~bus is picked first
        onNodeWithText("~nec", substring = true).performClick()
        onNodeWithText("Shell (runs commands as you)").performClick()
        onNodeWithText("Start").performClick()
        assertEquals("~nec" to "shell", started)
        // the harness opens a shell only when asked for one in so many words
        assertEquals("true", (kotlinx.serialization.json.Json.parseToJsonElement(opts) as kotlinx.serialization.json.JsonObject)["shell"].toString())
    }
}

class ShellOfferTest {
    private fun agents(vararg types: String) = types.map { io.nisfeb.reins.reins.AgentDesc(it, it, it, "{}") }

    @Test
    fun theShellIsOfferedOnlyWhereAdvertisedAndWhenOurDeskTrimsItsLog() {
        val inv = mapOf("~nec" to agents("claude-code", "shell"), "~bus" to agents("claude-code"))
        assertEquals(setOf("~nec"), io.nisfeb.reins.ui.shellMachines(inv, 10L))
        assertEquals(emptySet(), io.nisfeb.reins.ui.shellMachines(inv, 9L))
        assertEquals(emptySet(), io.nisfeb.reins.ui.shellMachines(inv, null))
    }
}
