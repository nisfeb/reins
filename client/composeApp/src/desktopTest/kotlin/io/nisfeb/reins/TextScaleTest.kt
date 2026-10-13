package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.test.performClick
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.TextScale
import io.nisfeb.reins.urbit.MemoryPrefs
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class TextScaleTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun stepsByTenthsWithinBounds() {
        assertEquals(1.1f, TextScale.step(1.0f, +1))
        assertEquals(0.9f, TextScale.step(1.0f, -1))
        assertEquals(1.8f, TextScale.step(1.8f, +1))
        assertEquals(0.8f, TextScale.step(0.8f, -1))
        assertEquals(1.0f, TextScale.step(1.5f, 0))   // reset
        // float drift never accumulates
        var s = 1.0f
        repeat(7) { s = TextScale.step(s, +1) }
        assertEquals(1.7f, s)
        assertEquals("text 120%", TextScale.label(1.2f))
    }

    @Test
    fun theScaleIsKeptInPrefs() {
        val prefs = MemoryPrefs()
        assertEquals(1.0f, TextScale.load(prefs))
        TextScale.save(prefs, 1.3f)
        assertEquals(1.3f, TextScale.load(prefs))
        prefs.put("textScale", "nonsense")
        assertEquals(1.0f, TextScale.load(prefs))
        prefs.put("textScale", "9")
        assertEquals(1.8f, TextScale.load(prefs))
    }

    @Test
    fun ctrlPlusMinusAndZeroStepTheSessionText() = runComposeUiTest {
        val steps = mutableListOf<Int>()
        var scale by mutableStateOf(1.0f)
        setContent {
            SessionScreen("t", SessionUiState(), {}, { _, _ -> }, {}, {},
                textScale = scale, onTextScale = { steps.add(it); scale = TextScale.step(scale, it) })
        }
        val composer = onNode(hasSetTextAction())
        composer.performClick()
        composer.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Equals) } }
        composer.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Minus) } }
        composer.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Zero) } }
        assertEquals(listOf(1, -1, 0), steps)
        // the toast shows briefly (the test clock would otherwise run it out at once)
        mainClock.autoAdvance = false
        composer.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Equals) } }
        repeat(3) { mainClock.advanceTimeByFrame() }
        onNodeWithText("text 110%").assertIsDisplayed()
        mainClock.advanceTimeBy(2000)
        onNodeWithText("text 110%").assertDoesNotExist()
    }
}
