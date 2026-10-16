package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.SessionScreen
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

/** A session stuck on a logged-out account can log it back in from its banner. */
@OptIn(ExperimentalTestApi::class)
class SessionLoginTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun aLoggedOutSessionOffersLogInEvenWithNoOtherAccount() = runComposeUiTest {
        var token: String? = null
        setContent {
            SessionScreen("t", SessionUiState(), {}, { _, _ -> }, {}, {},
                accountBlocked = "Account \"claude2\" is logged out.",
                onLogin = { token = it }, loginAccount = "claude2")
        }
        // no other account to switch to, yet the banner still shows, with Log in
        onNodeWithText("Account \"claude2\" is logged out.").assertExists()
        onNodeWithText("Switch account").assertDoesNotExist()
        onNodeWithText("Log in…").performClick()
        onNodeWithText("Log in claude2").assertExists()
        onNodeWithText("Setup token").performTextInput("  sk-ant-oat-x  ")
        onNodeWithText("Log in").performClick()
        assertEquals("sk-ant-oat-x", token)
    }

    @Test
    fun aRateLimitedSessionOffersNoLogIn() = runComposeUiTest {
        setContent {
            SessionScreen("t", SessionUiState(), {}, { _, _ -> }, {}, {},
                accountBlocked = "Account \"claude2\" is rate-limited.",
                switchAccounts = listOf("claude1"), onSwitchAccount = {})
        }
        onNodeWithText("Switch account").assertExists()
        onNodeWithText("Log in…").assertDoesNotExist()
    }
}
