package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.AccountRank
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.parseEvent
import io.nisfeb.reins.reins.toStartInfo
import io.nisfeb.reins.ui.NewSessionScreen
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.Slash
import io.nisfeb.reins.ui.SlashAction
import io.nisfeb.reins.ui.parseSlash
import io.nisfeb.reins.ui.slashCommands
import io.nisfeb.reins.ui.slashMenu
import io.nisfeb.reins.ui.slashItems
import io.nisfeb.reins.ui.sessionCommands
import io.nisfeb.reins.reins.SessionCommand
import androidx.compose.ui.test.assertTextEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class SlashTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val all = slashItems(Slash.entries.toList(), emptyList())
    private fun cmds(text: String, items: List<io.nisfeb.reins.ui.SlashItem> = all) = slashMenu(text, items).map { it.command }

    @Test
    fun menuFiltersByPrefixWhileTheFirstWordIsTyped() {
        assertEquals(listOf("/model", "/mode", "/clear", "/compact"), cmds("/"))
        assertEquals(listOf("/model", "/mode"), cmds("/mo"))
        assertEquals(listOf("/clear", "/compact"), cmds("/c"))
        assertEquals(emptyList(), cmds("hello"))
        assertEquals(emptyList(), cmds("/model x"))
        assertEquals(emptyList(), cmds(""))
        assertEquals(listOf("/clear", "/compact"), cmds("  /c"))   // leading space, as the harness trims
    }

    private val session = listOf(
        SessionCommand("compact", ""), SessionCommand("loop", "Run a prompt on a recurring interval"),
        SessionCommand("schedule", ""), SessionCommand("lattice:recall", "What lattice memory holds"),
    )

    @Test
    fun ourCommandsComeFirstThenTheSessionsFilteredFuzzily() {
        val items = slashItems(Slash.entries.toList(), session)
        // ours first; the session's own /compact is not listed twice
        assertEquals(listOf("/model", "/mode", "/clear", "/compact", "/loop", "/schedule", "/lattice:recall"), cmds("/", items))
        assertEquals(listOf("/lattice:recall"), cmds("/lat", items))
        assertEquals(listOf("/lattice:recall"), cmds("/recall", items))   // a word inside the name
        assertEquals(listOf("/loop"), cmds("/lo", items))
        assertEquals("Run a prompt on a recurring interval", slashMenu("/loop", items).single().help)
        // a session without the block: ours only
        assertEquals(cmds("/"), cmds("/", slashItems(Slash.entries.toList(), emptyList())))
    }

    @Test
    fun theCommandsBlockParsesAndTheLatestWins() {
        fun out(c: String) = parseEvent(buildJsonObject { put("type", "output"); put("content", c) })
        assertEquals(SessionEvent.Output(OutputContent.Commands(listOf(SessionCommand("loop", ""), SessionCommand("lattice:recall", "")))),
            out("""{"commands":["loop","lattice:recall"]}"""))
        assertEquals(SessionEvent.Output(OutputContent.Commands(listOf(SessionCommand("loop", "Run it")))),
            out("""{"commands":[{"name":"loop","description":"Run it"}]}"""))
        val log = listOf(
            0L to out("""{"commands":["loop","schedule"]}"""),
            1L to out("""{"commands":[{"name":"loop","description":"Run it"}]}"""),
            2L to out("""{"commands":["loop","schedule","lattice:recall"]}"""),
        )
        // the newest list, keeping any description the session gave
        assertEquals(listOf(SessionCommand("loop", "Run it"), SessionCommand("schedule", ""), SessionCommand("lattice:recall", "")),
            sessionCommands(log))
        assertEquals(emptyList(), sessionCommands(emptyList()))
    }

    @Test
    fun aSessionCommandIsPutInTheComposerAndTheBlockIsNotShown() = runComposeUiTest {
        val log = claudeState.log + (1L to SessionEvent.Output(OutputContent.Commands(session)))
        val sent = mutableListOf<String>()
        setContent { SessionScreen("t", claudeState.copy(log = log), { sent.add(it) }, { _, _ -> }, {}, {}) }
        onNodeWithText("commands", substring = true).assertDoesNotExist()
        onNode(hasSetTextAction()).performTextInput("/lat")
        onNodeWithText("/lattice:recall", substring = true).performClick()
        onNode(hasSetTextAction()).assertTextEquals("/lattice:recall ")
        assertEquals(emptyList(), sent)
    }

    @Test
    fun commandsOfferedFollowWhatTheSessionCanDo() {
        assertEquals(listOf(Slash.Model, Slash.Mode, Slash.Clear, Slash.Compact), slashCommands(claude = true, canClear = true))
        assertEquals(listOf(Slash.Clear), slashCommands(claude = false, canClear = true))
        assertEquals(emptyList(), slashCommands(claude = false, canClear = false))
    }

    @Test
    fun submittedSlashLinesParse() {
        assertEquals(SlashAction.SetMode("plan"), parseSlash("/mode plan"))
        assertEquals(SlashAction.PickMode, parseSlash("/mode"))
        assertEquals(SlashAction.PickMode, parseSlash("/mode nonsense"))
        assertEquals(SlashAction.PickModel, parseSlash("/model"))
        assertEquals(SlashAction.Clear, parseSlash(" /clear "))
        assertNull(parseSlash("/model sonnet"))   // goes as a turn; the harness switches
        assertNull(parseSlash("/compact"))        // goes to Claude as its own command
        assertNull(parseSlash("hello /clear"))
    }

    @Test
    fun modelOutputParsesAndLabels() {
        val ev = parseEvent(buildJsonObject { put("type", "output"); put("content", """{"model":"sonnet"}""") })
        assertEquals(SessionEvent.Output(OutputContent.Model("sonnet")), ev)
    }

    @Test
    fun storedOptionsCarryTheModel() {
        val row = SessionSummary(Sid("~zod", "0v1"), "~tyr", "claude-code", "/w", "done", 0,
            opts = """{"model":"opus"}""")
        assertEquals("opus", row.toStartInfo().model)
    }

    private val claudeState = SessionUiState(
        log = listOf(0L to SessionEvent.Output(OutputContent.Mode("default"))), mode = "default")

    @Test
    fun slashOpensTheMenuAndClearStartsAgain() = runComposeUiTest {
        var cleared = 0
        setContent { SessionScreen("t", claudeState, {}, { _, _ -> }, {}, {}, onClear = { cleared++ }) }
        onNode(hasSetTextAction()).performTextInput("/cl")
        onNodeWithText("/clear", substring = true).performClick()
        assertEquals(1, cleared)
    }

    @Test
    fun theModelPickerSendsAModelTurn() = runComposeUiTest {
        val sent = mutableListOf<String>()
        setContent { SessionScreen("t", claudeState, { sent.add(it) }, { _, _ -> }, {}, {}) }
        onNode(hasSetTextAction()).performTextInput("/")
        onNodeWithText("/model", substring = true).performClick()
        onNodeWithText("Sonnet 5.5").performClick()
        assertEquals(listOf("/model claude-sonnet-5-5"), sent)
    }

    @Test
    fun theModelShowsInTheTranscriptAndTopBar() = runComposeUiTest {
        val st = claudeState.copy(log = claudeState.log + (1L to SessionEvent.Output(OutputContent.Model("claude-opus-5-5"))), model = "claude-opus-5-5")
        setContent { SessionScreen("t", st, {}, { _, _ -> }, {}, {}) }
        onNodeWithText("· model: Opus 5.5").assertIsDisplayed()
        onNodeWithContentDescription("Model").assertIsDisplayed()
    }

    @Test
    fun newSessionPassesTheChosenModel() = runComposeUiTest {
        var opts: String? = null
        val dispatch = Dispatch(
            projects = listOf(ProjectChoice("p", listOf(MachineRank("~fus", "/a", "master", false, 0, 0, emptyList())))),
            accounts = listOf(AccountRank("work", 10, false, emptyList())), hermes = emptyList())
        setContent { NewSessionScreen(dispatch, {}, { _, _, _, o -> opts = o }, {}) }
        onNodeWithText("p").performClick()
        onNodeWithText("Start").performClick()
        assertNull((Json.parseToJsonElement(opts!!) as JsonObject)["model"])
        onNodeWithContentDescription("Model").performClick()
        onNodeWithText("Haiku 5.5").performClick()
        onNodeWithText("Start").performClick()
        assertEquals("\"claude-haiku-5-5\"", (Json.parseToJsonElement(opts!!) as JsonObject)["model"].toString())
    }
}
