package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.parseEvent
import io.nisfeb.reins.ui.Echo
import io.nisfeb.reins.ui.GrowAction
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.onTranscriptGrow
import io.nisfeb.reins.ui.pendingEchoes
import io.nisfeb.reins.ui.toolLine
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The terminal-style session screen and logged user turns. */
@OptIn(ExperimentalTestApi::class)
class TerminalSessionTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private fun user(t: String) = SessionEvent.Output(OutputContent.User(t))
    private fun text(t: String) = SessionEvent.Output(OutputContent.Text(t))
    private fun logOf(vararg e: SessionEvent) = e.mapIndexed { i, ev -> i.toLong() to ev }

    @Test
    fun userOutputParses() {
        val ev = parseEvent(buildJsonObject { put("type", "output"); put("content", """{"user":"hi \"x\""}""") })
        assertEquals(SessionEvent.Output(OutputContent.User("hi \"x\"")), ev)
    }

    @Test
    fun echoesLeaveOnlyWhenTheirOwnLoggedTurnArrives() {
        // "yes" was already said once before this echo was sent.
        val before = logOf(user("yes"))
        val echoes = listOf(Echo("yes", afterSeq = 0), Echo("go", afterSeq = 0))
        assertEquals(echoes, pendingEchoes(before, echoes))
        val after = logOf(user("yes"), text("ok"), user("yes"))
        assertEquals(listOf(Echo("go", 0)), pendingEchoes(after, echoes))
    }

    @Test
    fun twoIdenticalEchoesEachWaitForATurnOfTheirOwn() {
        val echoes = listOf(Echo("yes", afterSeq = 0), Echo("yes", afterSeq = 0))
        val one = logOf(user("x"), user("yes"))
        val left = pendingEchoes(one, echoes)
        // the second still waits, and only for a turn after the one the first took
        assertEquals(listOf(Echo("yes", afterSeq = 1)), left)
        assertEquals(left, pendingEchoes(one, left))
        assertEquals(emptyList(), pendingEchoes(logOf(user("x"), user("yes"), user("yes")), left))
    }

    @Test
    fun aTrimmedLogDoesNotBringBackAnEcho() {
        // "yes" said at seq 0, sent again from here after seq 1, logged at seq 2
        val echo = Echo("yes", afterSeq = 1)
        assertEquals(emptyList(), pendingEchoes(logOf(user("yes"), text("ok"), user("yes")), listOf(echo)))
        // the client's trim drops seq 0: the echo's own turn still clears it
        val trimmed = listOf(1L to text("ok"), 2L to user("yes"))
        assertEquals(emptyList(), pendingEchoes(trimmed, listOf(echo)))
    }

    @Test
    fun aMatchedEchoIsDroppedSoATrimCannotResurrectIt() = runComposeUiTest {
        var state by mutableStateOf(SessionUiState(log = logOf(user("yes"), text("ok"))))
        setContent { SessionScreen("t", state, {}, { _, _ -> }, {}, {}) }
        onNode(hasSetTextAction()).performTextInput("yes")
        onNode(androidx.compose.ui.test.hasContentDescription("Send")).performClick()
        waitForIdle()
        assertEquals(1, onAllNodes(androidx.compose.ui.test.hasText("sending", substring = true), useUnmergedTree = true).fetchSemanticsNodes().size)
        state = SessionUiState(log = logOf(user("yes"), text("ok"), user("yes")))
        waitForIdle()
        assertEquals(0, onAllNodes(androidx.compose.ui.test.hasText("sending", substring = true), useUnmergedTree = true).fetchSemanticsNodes().size)
        // the trim drops the earlier "yes", and with it every "yes" but one
        state = SessionUiState(log = listOf(1L to text("ok"), 2L to user("yes")))
        waitForIdle()
        assertEquals(0, onAllNodes(androidx.compose.ui.test.hasText("sending", substring = true), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun growFollowsOnlyWhenPinnedToTheBottom() {
        assertEquals(GrowAction.Follow, onTranscriptGrow(following = true))
        assertEquals(GrowAction.ShowPill, onTranscriptGrow(following = false))
    }

    @Test
    fun toolLineTruncatesLongInput() {
        assertEquals("⏺ Bash(ls -la)", toolLine("Bash", "ls -la"))
        val long = toolLine("Bash", "x".repeat(500))
        assertTrue(long.length <= 100 && long.endsWith("…)"), long)
    }

    private fun ComposeUiTest.screen(
        state: () -> SessionUiState,
        onSend: (String) -> Unit = {},
        onAnswer: (String, Boolean) -> Unit = { _, _ -> },
    ) = setContent { SessionScreen("t", state(), onSend, onAnswer, {}, {}) }

    @Test
    fun userLinesRenderInLogOrderWithAgentOutput() = runComposeUiTest {
        screen({ SessionUiState(log = logOf(user("one"), text("reply one"), user("two"))) })
        val a = onNodeWithText("› one").getUnclippedBoundsInRoot().top
        val b = onNodeWithText("reply one").getUnclippedBoundsInRoot().top
        val c = onNodeWithText("› two").getUnclippedBoundsInRoot().top
        assertTrue(a < b && b < c, "order $a $b $c")
    }

    @Test
    fun enterSendsAndTheEchoGoesWhenTheLoggedTurnArrives() = runComposeUiTest {
        var state by mutableStateOf(SessionUiState())
        val sent = mutableListOf<String>()
        screen({ state }, onSend = { sent.add(it) })
        val box = onNode(hasSetTextAction())
        box.performClick()
        box.performTextInput("hello")
        box.performKeyInput { pressKey(Key.Enter) }
        assertEquals(listOf("hello"), sent)
        onNodeWithText("sending…", substring = true).assertExists()
        state = SessionUiState(log = logOf(user("hello")))
        waitForIdle()
        onNodeWithText("sending…", substring = true).assertDoesNotExist()
        onNodeWithText("› hello").assertExists()
    }

    @Test
    fun shiftEnterInsertsANewline() = runComposeUiTest {
        val sent = mutableListOf<String>()
        screen({ SessionUiState() }, onSend = { sent.add(it) })
        val box = onNode(hasSetTextAction())
        box.performClick()
        box.performTextInput("a")
        box.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
        box.performTextInput("b")
        assertEquals(emptyList(), sent)
        assertEquals("a\nb", box.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    @Test
    fun upAndDownRecallThisSessionsInputs() = runComposeUiTest {
        screen({ SessionUiState(log = logOf(user("first"), text("r"), user("second"))) })
        val box = onNode(hasSetTextAction())
        fun value() = box.fetchSemanticsNode().config[SemanticsProperties.EditableText].text
        box.performClick()
        box.performKeyInput { pressKey(Key.DirectionUp) }
        assertEquals("second", value())
        box.performKeyInput { pressKey(Key.DirectionUp) }
        assertEquals("first", value())
        box.performKeyInput { pressKey(Key.DirectionDown) }
        assertEquals("second", value())
        box.performKeyInput { pressKey(Key.DirectionDown) }
        assertEquals("", value())
    }

    private val pending = SessionEvent.PermissionRequest("req-1", "bash", """{"cmd":"ls"}""")

    @Test
    fun inlinePermissionAllowButtonAnswers() = runComposeUiTest {
        val answers = mutableListOf<Pair<String, Boolean>>()
        screen({ SessionUiState(log = logOf(pending), pendingPermission = pending) }, onAnswer = { r, a -> answers.add(r to a) })
        onNodeWithText("? bash").assertExists()
        onNodeWithText("cmd: ls").assertExists()
        onNodeWithText("deny (Alt+D)").assertExists()
        onNodeWithText("allow (Alt+A)").performClick()
        assertEquals(listOf("req-1" to true), answers)
    }

    @Test
    fun bareLettersTypeInsteadOfAnswering() = runComposeUiTest {
        val answers = mutableListOf<Pair<String, Boolean>>()
        screen({ SessionUiState(pendingPermission = pending) }, onAnswer = { r, a -> answers.add(r to a) })
        val box = onNode(hasSetTextAction())
        box.performClick()
        box.performKeyInput { pressKey(Key.A) }
        box.performTextInput("ctually")
        assertEquals(emptyList(), answers)
        assertTrue(box.fetchSemanticsNode().config[SemanticsProperties.EditableText].text.endsWith("ctually"))
    }

    @Test
    fun altAAllowsAndAltDDenies() = runComposeUiTest {
        val answers = mutableListOf<Pair<String, Boolean>>()
        screen({ SessionUiState(pendingPermission = pending) }, onAnswer = { r, a -> answers.add(r to a) })
        val box = onNode(hasSetTextAction())
        box.performClick()
        box.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.A) } }
        box.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.D) } }
        assertEquals(listOf("req-1" to true, "req-1" to false), answers)
        assertEquals("", box.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    @Test
    fun upOnlyRecallsWithTheCaretAtTheStart() = runComposeUiTest {
        screen({ SessionUiState(log = logOf(user("first"))) })
        val box = onNode(hasSetTextAction())
        fun value() = box.fetchSemanticsNode().config[SemanticsProperties.EditableText].text
        box.performClick()
        box.performTextInput("draft")
        box.performKeyInput { pressKey(Key.DirectionUp) }
        assertEquals("draft", value())
    }
}
