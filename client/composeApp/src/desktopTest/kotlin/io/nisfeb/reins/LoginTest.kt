package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.AccountState
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.DeviceUsage
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.LoginResult
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.login
import io.nisfeb.reins.ui.AccountRow
import io.nisfeb.reins.ui.AccountsScreen
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
class LoginTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun loginBodyIsPinned() {
        assertEquals(
            """{"action":"login","account":"work","token":"sk-ant-oat-xyz"}""",
            login("work", "sk-ant-oat-xyz").toString(),
        )
    }

    private class Feed : SessionFeed {
        val pokes = mutableListOf<Pair<String, JsonObject>>()
        var loginsResult: Map<String, List<LoginResult>> = emptyMap()
        override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = emptyFlow()
        override suspend fun sessionLog(sid: Sid, from: Long) = emptyList<LogEntry>()
        override suspend fun do_(host: String, command: JsonObject) { pokes += host to command }
        override suspend fun admin(action: String, ship: String) {}
        override suspend fun devices() = emptyList<Device>()
        override suspend fun usage(): Map<String, DeviceUsage> = emptyMap()
        override suspend fun logins(): Map<String, List<LoginResult>> = loginsResult
    }

    @Test
    fun storeLoginPokesTheHostThenRefreshesLogins() = runTest {
        val feed = Feed()
        feed.loginsResult = mapOf("~nec" to listOf(LoginResult("work", true, "logged in", 1)))
        val store = ReinsStore(feed, coroutineContext[ContinuationInterceptor] as CoroutineDispatcher, "~zod")
        store.login("~nec", "work", "sk-ant-oat-xyz")
        advanceUntilIdle()
        assertEquals(1, feed.pokes.size)
        assertEquals("~nec", feed.pokes[0].first)
        assertEquals(login("work", "sk-ant-oat-xyz"), feed.pokes[0].second)
        // after the poke it pulls /x/logins, so the result lands in the flow
        assertEquals(true, store.logins.value["~nec"]?.first()?.ok)
        store.dispose()
    }

    @Test
    fun dialogTakesATokenAndCallsTheLoginLambda() = runComposeUiTest {
        var seen: Triple<String, String, String>? = null
        setContent {
            AccountsScreen(
                accounts = listOf(AccountRow("work", "~nec", AccountState.LoggedOut)),
                nowSec = 0,
                embedded = true,
                onLogin = { h, a, t -> seen = Triple(h, a, t) },
                onBack = {},
            )
        }
        // the logged-out account shows its status, and a Log in action opens the dialog
        onNodeWithText("Logged out").assertExists()
        onNodeWithText("Log in…").performClick()
        onNodeWithText("Setup token").performTextInput("  sk-ant-oat-paste  ")
        // the dialog's confirm button ("Log in", no ellipsis) pokes the login
        onNodeWithText("Log in").performClick()
        // trimmed and passed straight through
        assertEquals(Triple("~nec", "work", "sk-ant-oat-paste"), seen)
    }

    @Test
    fun aLoggedInAccountShowsNoBlockedBanner() = runComposeUiTest {
        setContent {
            AccountsScreen(
                accounts = listOf(AccountRow("work", "~nec", AccountState.OK,
                    LoginResult("work", true, "logged in", 1))),
                nowSec = 0, embedded = true, onBack = {},
            )
        }
        onNodeWithText("OK").assertExists()
        onNodeWithText("Login verified").assertExists()
        onNodeWithText("Logged out").assertDoesNotExist()
    }

    @Test
    fun aFailedLoginSurfacesTheReason() = runComposeUiTest {
        setContent {
            AccountsScreen(
                accounts = listOf(AccountRow("work", "~nec", AccountState.LoggedOut,
                    LoginResult("work", false, "still logged out", 1))),
                nowSec = 0, embedded = true, onBack = {},
            )
        }
        onNodeWithText("Login failed: still logged out").assertExists()
    }
}
