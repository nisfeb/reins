package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.SessionScreen
import org.junit.Test

/** A dismissed session error stays gone when the screen is built again (a tab switch, coming back). */
@OptIn(ExperimentalTestApi::class)
class DismissErrorTest {
    private val msg = "answer unconfirmed: the ship did not answer; check before trying again"

    @Test
    fun aDismissedErrorDoesNotComeBackOnAFreshScreen() = runComposeUiTest {
        // the store's state for the session, as SessionPane hands it in
        var state by mutableStateOf(SessionUiState(error = msg))
        var shown by mutableStateOf(true)
        setContent {
            if (shown) SessionScreen("t", state, {}, { _, _ -> }, {}, {},
                onDismissError = { state = state.copy(error = null) })
        }
        onNodeWithText(msg).assertExists()
        onNodeWithContentDescription("Dismiss error").performClick()
        waitForIdle()
        onNodeWithText(msg).assertDoesNotExist()
        // the screen goes and comes back: a fresh composition
        shown = false; waitForIdle(); shown = true; waitForIdle()
        onNodeWithText(msg).assertDoesNotExist()
    }
}
