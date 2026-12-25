package io.nisfeb.reins

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.QueuedMsg
import io.nisfeb.reins.reins.SendState
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.TurnSend
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.dayOf
import io.nisfeb.reins.ui.rowTime
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The transcript shows when each row happened, and keeps it out of what is copied. */
@OptIn(ExperimentalTestApi::class)
class RowTimeUiTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private class Clip : ClipboardManager {
        var copied: AnnotatedString? = null
        override fun getText(): AnnotatedString? = copied
        override fun setText(annotatedString: AnnotatedString) { copied = annotatedString }
    }

    private val now = 1_793_000_000_000L          // fixed: the screen's clock
    private val delivered = now - 2 * 86_400_000L // two days before
    private val answered = now - 60_000L          // a minute before

    private fun timesShown(nodes: androidx.compose.ui.test.SemanticsNodeInteractionCollection) =
        nodes.fetchSemanticsNodes().map { n -> n.config[SemanticsProperties.Text].joinToString("") { it.text } }

    @Test
    fun rowsShowTheirTimesAndCopiesLeaveThemOut() = runComposeUiTest {
        val clip = Clip()
        val state = SessionUiState(
            log = listOf(
                0L to SessionEvent.Output(OutputContent.User("hello")),
                1L to SessionEvent.Output(OutputContent.Text("hi there")),
                2L to SessionEvent.Output(OutputContent.Note("old note")),
            ),
            // the note is old history: no time
            stamps = mapOf(0L to delivered, 1L to answered),
        )
        setContent {
            CompositionLocalProvider(LocalClipboardManager provides clip) {
                SessionScreen("t", state, {}, { _, _ -> }, {}, {}, clock = { now })
            }
        }
        val today = dayOf(now)
        assertEquals(listOf(rowTime(delivered, today), rowTime(answered, today)), timesShown(onAllNodesWithTag("rowTime")))
        assertTrue(' ' in rowTime(delivered, today), "another day has its date")
        // the time is its own node, not part of the message's text
        onNodeWithText("hello").assertExists()
        onNodeWithText("hi there").assertExists()
        // the copy menu gives the words alone
        onAllNodesWithContentDescription("Message actions")[0].performClick()
        onNodeWithText("Copy text").performClick()
        assertEquals("hello", clip.copied?.text)
    }

    @Test
    fun aSendShowsWhenItWasSentAndAQueuedOneSaysQueued() = runComposeUiTest {
        var sends by mutableStateOf(listOf<TurnSend>())
        var queued by mutableStateOf(listOf<QueuedMsg>())
        setContent {
            SessionScreen(
                title = "t", state = SessionUiState(), onSend = {}, onAnswerPermission = { _, _ -> },
                onEnd = {}, onBack = {}, clock = { now }, turnSends = sends, queued = queued,
            )
        }
        onNode(hasSetTextAction()).performTextInput("hi")
        onNodeWithContentDescription("Send").performClick()
        sends = listOf(TurnSend(1, "hi", emptyList(), startedAt = answered, state = SendState.Pending))
        waitForIdle()
        onNodeWithText("hi  ", substring = true).assertExists()
        assertEquals(listOf(rowTime(answered, dayOf(now))), timesShown(onAllNodesWithTag("rowTime")))

        // our ship queued it: it leaves the transcript for the queue, saying when
        sends = listOf(TurnSend(1, "hi", emptyList(), startedAt = answered, state = SendState.Queued))
        queued = listOf(QueuedMsg("0v1", "hi", 0, answered / 1000))
        waitForIdle()
        onNodeWithText("1 queued", substring = true).performClick()
        val q = timesShown(onAllNodesWithTag("rowTime"))
        assertEquals(1, q.size, "$q")
        assertTrue(q.single().startsWith("queued "), q.single())
    }
}
