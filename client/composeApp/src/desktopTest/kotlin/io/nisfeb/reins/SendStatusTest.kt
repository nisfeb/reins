package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.SendState
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.TurnSend
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.sendFor
import io.nisfeb.reins.ui.sendLabel
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class SendStatusTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private fun send(state: SendState, at: Long = 0) = TurnSend(1, "hi", emptyList(), at, state)

    @Test
    fun labels() {
        assertEquals("sending…", sendLabel(null, 10_000))
        assertEquals("sending…", sendLabel(send(SendState.Pending, 8_000), 10_000))
        assertEquals("reconnecting…", sendLabel(send(SendState.Pending, 6_000), 10_000))
        assertEquals("sending…", sendLabel(send(SendState.Acked, 0), 10_000))
        assertEquals("not sent", sendLabel(send(SendState.Failed), 10_000))
        assertEquals("unconfirmed", sendLabel(send(SendState.Unconfirmed), 10_000))
        val a = send(SendState.Failed).copy(id = 1)
        val b = send(SendState.Pending).copy(id = 2)
        assertEquals(b, sendFor("hi", listOf(a, b)))
        assertEquals(null, sendFor("other", listOf(a, b)))
    }

    @Test
    fun aStuckSendSaysReconnectingThenNotSentWithRetry() = runComposeUiTest {
        var sends by mutableStateOf(listOf<TurnSend>())
        var retried: TurnSend? = null
        setContent {
            SessionScreen(
                title = "t", state = SessionUiState(), onSend = {}, onAnswerPermission = { _, _ -> },
                onEnd = {}, onBack = {},
                turnSends = sends, onRetry = { retried = it },
            )
        }
        onNode(hasSetTextAction()).performTextInput("hi")
        onNodeWithContentDescription("Send").performClick()
        onNodeWithText("› hi  sending…").assertExists()
        sends = listOf(TurnSend(1, "hi", emptyList(), startedAt = 0, state = SendState.Pending))
        waitForIdle()
        onNodeWithText("› hi  reconnecting…").assertExists()
        sends = listOf(TurnSend(1, "hi", emptyList(), startedAt = 0, state = SendState.Failed))
        waitForIdle()
        onNodeWithText("› hi  not sent").assertExists()
        onNodeWithText("Retry").performClick()
        assertEquals(1L, retried?.id)
        // the text stays where it was
        onNodeWithText("› hi  not sent").assertExists()
    }
}
