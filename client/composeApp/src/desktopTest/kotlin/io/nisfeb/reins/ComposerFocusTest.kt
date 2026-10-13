package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.focusComposerOnOpen
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ComposerFocusTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun aFreshStartFocusesTheComposerAndAReopenDoesNotOnTouch() {
        assertEquals(true, focusComposerOnOpen(fresh = true, desktop = false))
        assertEquals(false, focusComposerOnOpen(fresh = false, desktop = false))
        assertEquals(true, focusComposerOnOpen(fresh = false, desktop = true))   // desktop always
    }

    @Test
    fun aFreshStartScreenFocusesTheComposer() = runComposeUiTest {
        setContent { SessionScreen("t", SessionUiState(), {}, { _, _ -> }, {}, {}, focusComposer = true) }
        waitForIdle()
        onNode(hasSetTextAction()).assertIsFocused()
    }

    @Test
    fun aReopenedScreenLeavesItAlone() = runComposeUiTest {
        setContent { SessionScreen("t", SessionUiState(), {}, { _, _ -> }, {}, {}) }
        waitForIdle()
        onNode(hasSetTextAction()).assertIsNotFocused()
    }
}
