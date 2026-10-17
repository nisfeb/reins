package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.hasSetTextAction
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.OneSession
import io.nisfeb.reins.ui.PendingImage
import io.nisfeb.reins.ui.SessionScreen
import org.junit.Test
import kotlin.test.assertEquals

/**
 * The phone swaps one session for another in place (/clear, Restart,
 * handoff, a notification tap): nothing the old one remembered, its
 * "sending" echoes or attached images, may show on the new one.
 */
@OptIn(ExperimentalTestApi::class)
class SessionSwapTest {
    @Test
    fun aNewSidStartsWithNoEchoesOrImages() = runDesktopComposeUiTest(width = 400, height = 800) {
        var sid by mutableStateOf(Sid("~zod", "0v1"))
        var incoming by mutableStateOf(listOf(PendingImage("image/png", byteArrayOf(1))))
        setContent {
            OneSession(sid) {
                SessionScreen("t", SessionUiState(), {}, { _, _ -> }, {}, {},
                    incomingImages = incoming, onIncomingConsumed = { incoming = emptyList() })
            }
        }
        waitForIdle()
        assertEquals(1, count(hasContentDescription("Attached image 1")))
        onNode(hasSetTextAction()).performTextInput("hello there")
        onNodeWithContentDescription("Send").performClick()
        waitForIdle()
        assertEquals(1, count(hasText("hello there", substring = true)))
        // the turn sent with the image; attach another, still unsent
        incoming = listOf(PendingImage("image/png", byteArrayOf(2)))
        waitForIdle()
        assertEquals(1, count(hasContentDescription("Attached image 1")))

        sid = Sid("~zod", "0v2")
        waitForIdle()
        assertEquals(0, count(hasText("hello there", substring = true)))
        assertEquals(0, count(hasContentDescription("Attached image 1")))
        onNodeWithTag("composer").assertExists()
    }

    private fun androidx.compose.ui.test.ComposeUiTest.count(m: androidx.compose.ui.test.SemanticsMatcher) =
        onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes().size
}
