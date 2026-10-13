package io.nisfeb.reins

import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.terminalPalette
import io.nisfeb.reins.ui.theme.ReinsTheme
import io.nisfeb.reins.ui.theme.contrast
import io.nisfeb.reins.ui.theme.talonColors
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class UserTurnBandTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun theBandReadsInBothThemes() {
        for (dark in listOf(false, true)) {
            val s = talonColors(dark)
            val p = terminalPalette(s)
            assertEquals(s.surfaceContainerHigh, p.userBand)
            assertNotEquals(p.bg, p.userBand)
            for ((name, c) in listOf("text" to p.userText, "prompt" to p.userAccent, "dim" to p.userDim)) {
                assertTrue(contrast(c, p.userBand) >= 4.5f, "${if (dark) "dark" else "light"} $name on the band")
            }
        }
    }

    @Test
    fun aUserTurnIsABandSetApartFromTheOutput() = runComposeUiTest {
        val log = listOf(
            0L to SessionEvent.Output(OutputContent.Text("before")),
            1L to SessionEvent.Output(OutputContent.User("my question")),
            2L to SessionEvent.Output(OutputContent.Text("after")),
        )
        setContent { ReinsTheme(darkTheme = false) { SessionScreen("t", SessionUiState(log = log), {}, { _, _ -> }, {}, {}) } }
        val bands = onAllNodesWithTag("userTurn", useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(1, bands.size)
        val band = onNodeWithTag("userTurn", useUnmergedTree = true)
        val px = band.captureToImage().toPixelMap()
        // inside the band, right of the accent bar: the band colour, not the page
        assertEquals(talonColors(false).surfaceContainerHigh, px[px.width - 4, px.height / 2])
        // left edge: the accent bar
        assertNotEquals(talonColors(false).surfaceContainerHigh, px[1, px.height / 2])
        val density = density.density
        fun box(text: String) = onNodeWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNode()
            .let { it.positionInRoot.y / density to (it.positionInRoot.y + it.size.height) / density }
        val b = band.fetchSemanticsNode().let { it.positionInRoot.y / density to (it.positionInRoot.y + it.size.height) / density }
        assertTrue(b.first - box("before").second >= 12f, "12dp above the band: ${b.first - box("before").second}")
        assertTrue(box("after").first - b.second >= 8f, "8dp below the band: ${box("after").first - b.second}")
    }

    @Test
    fun aTurnInFlightIsABandToo() = runComposeUiTest {
        setContent { ReinsTheme(darkTheme = true) { SessionScreen("t", SessionUiState(), {}, { _, _ -> }, {}, {}) } }
        onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("hello")
        onNode(androidx.compose.ui.test.hasContentDescription("Send")).performClick()
        onNodeWithText("› hello", substring = true, useUnmergedTree = true).assertExists()
        assertEquals(1, onAllNodesWithTag("userTurn", useUnmergedTree = true).fetchSemanticsNodes().size)
    }
}
