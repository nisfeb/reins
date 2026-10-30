package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.QueuedMsg
import io.nisfeb.reins.reins.SendState
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.TurnSend
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.sendLabel
import org.junit.Test
import kotlin.test.assertEquals

/** The sends waiting for a connection show with the queue, after the ship's. */
@OptIn(ExperimentalTestApi::class)
class OutboxScreenTest {
    @Test
    fun waitingSendsShowWithTheQueueAndAreEditedHere() = runComposeUiTest {
        val did = mutableListOf<String>()
        setContent {
            SessionScreen(
                title = "t", state = SessionUiState(), onSend = {}, onAnswerPermission = { _, _ -> },
                onEnd = {}, onBack = {},
                queued = listOf(QueuedMsg("0v1", "on the ship", 0, 1)),
                turnSends = listOf(
                    TurnSend(1, "first", emptyList(), 0, SendState.Offline),
                    TurnSend(2, "second", emptyList(), 0, SendState.Offline),
                ),
                onEditOffline = { id, t -> did.add("edit $id $t") },
                onDeleteOffline = { did.add("delete $it") },
            )
        }
        onNodeWithText("3 queued").assertExists()
        onNodeWithText("on the ship").assertExists()
        onNodeWithText("first · waiting for connection").assertExists()
        onNodeWithText("first · waiting for connection").performClick()
        onNode(hasSetTextAction() and hasText("first")).performTextReplacement("first, edited")
        onNodeWithText("Save").performClick()
        onNodeWithContentDescription("Waiting message 2 menu").performClick()
        onNodeWithText("Delete").performClick()
        assertEquals(listOf("edit 1 first, edited", "delete 2"), did)
    }

    @Test
    fun aWaitingSendSaysSo() {
        assertEquals("waiting for connection", sendLabel(TurnSend(1, "a", emptyList(), 0, SendState.Offline), 10_000))
    }
}
