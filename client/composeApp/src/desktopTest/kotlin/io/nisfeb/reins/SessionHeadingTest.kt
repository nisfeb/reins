package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.SessionScreen
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

@OptIn(ExperimentalTestApi::class)
class SessionHeadingTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun theHeaderShowsTheTitleThenThePlace() = runComposeUiTest {
        setContent {
            SessionScreen("Fix the build", SessionUiState(status = "running"), {}, { _, _ -> }, {}, {},
                subtitle = "reins on ~zod, work account")
        }
        onNodeWithText("Fix the build").assertIsDisplayed()
        onNodeWithText("reins on ~zod, work account").assertIsDisplayed()
    }
}
