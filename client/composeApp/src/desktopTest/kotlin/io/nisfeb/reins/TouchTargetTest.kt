package io.nisfeb.reins

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.LocalTouchTargets
import io.nisfeb.reins.ui.PendingImage
import io.nisfeb.reins.ui.SessionScreen
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** On a touch screen the composer's Attach, Send and remove-image controls are finger-sized; a pointer keeps them compact. */
@OptIn(ExperimentalTestApi::class)
class TouchTargetTest {
    private fun composer(touch: Boolean, check: androidx.compose.ui.test.ComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = 400, height = 800) {
            var incoming = listOf(PendingImage("image/png", byteArrayOf(1)))
            setContent {
                CompositionLocalProvider(LocalTouchTargets provides touch) {
                    SessionScreen("t", SessionUiState(), {}, { _, _ -> }, {}, {},
                        incomingImages = incoming, onIncomingConsumed = { incoming = emptyList() })
                }
            }
            waitForIdle()
            check()
        }

    @Test
    fun aTouchScreenGetsFingerSizedTargets() = composer(touch = true) {
        for (d in listOf("Attach", "Send", "Remove image 1")) {
            val b = onNodeWithContentDescription(d).getBoundsInRoot()
            assertTrue(b.right - b.left >= 48.dp && b.bottom - b.top >= 48.dp, "$d is ${b.right - b.left} x ${b.bottom - b.top}")
        }
        onNodeWithContentDescription("Remove image 1").performClick()
        waitForIdle()
        assertEquals(0, onAllNodes(androidx.compose.ui.test.hasContentDescription("Attached image 1")).fetchSemanticsNodes().size)
    }

    @Test
    fun aPointerKeepsTheComposerCompact() = composer(touch = false) {
        val b = onNodeWithContentDescription("Send").getBoundsInRoot()
        assertEquals(32.dp, b.bottom - b.top)
    }
}
