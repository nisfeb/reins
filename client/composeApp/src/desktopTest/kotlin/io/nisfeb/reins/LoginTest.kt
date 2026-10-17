package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.AccountEntry
import io.nisfeb.reins.reins.AccountMachine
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
                accounts = listOf(AccountEntry(
                    "work", emptyList(), AccountState.OK,
                    listOf(AccountMachine("~nec", loggedOut = true, account = "work")),
                )),
                nowSec = 0,
                embedded = true,
                onLogin = { h, a, t -> seen = Triple(h, a, t) },
                onBack = {},
            )
        }
        // the machine's login line shows it is out, and a Log in action opens the dialog
        onNodeWithText("Logged out").assertExists()
        onNodeWithText("Log in…").performClick()
        onNodeWithText("Setup token").performTextInput("  sk-ant-oat-paste  ")
        // the dialog's confirm button ("Log in", no ellipsis) pokes the login
        onNodeWithText("Log in").performClick()
        // trimmed and passed straight through
        assertEquals(Triple("~nec", "work", "sk-ant-oat-paste"), seen)
    }

    @Test
    fun aLoggedInAccountShowsNoLoggedOutLine() = runComposeUiTest {
        setContent {
            AccountsScreen(
                accounts = listOf(AccountEntry(
                    "work", emptyList(), AccountState.OK,
                    listOf(AccountMachine("~nec", loggedOut = false, account = "work")),
                )),
                nowSec = 0, embedded = true, onBack = {},
            )
        }
        // the global chip is OK, the machine line shows logged in, nothing says logged out
        onNodeWithText("OK").assertExists()
        onNodeWithText("Logged in ✓").assertExists()
        onNodeWithText("Logged out").assertDoesNotExist()
    }

    @Test
    fun oneCardPerAccountWithAPerMachineLoginLine() = runComposeUiTest {
        setContent {
            AccountsScreen(
                accounts = listOf(AccountEntry(
                    "work", emptyList(), AccountState.OK,
                    listOf(AccountMachine("~nec", loggedOut = false, account = "work"), AccountMachine("~bus", loggedOut = true, account = "work")),
                )),
                nowSec = 0, embedded = true, onBack = {},
            )
        }
        // the account appears once; each machine gets its own login line
        onNodeWithText("work").assertExists()
        onNodeWithText("Logged in ✓").assertExists()
        onNodeWithText("Logged out").assertExists()
    }

    @Test
    fun aCardTitledByItsLoginLogsInWithEachMachinesOwnId() = runComposeUiTest {
        var seen: Triple<String, String, String>? = null
        setContent {
            AccountsScreen(
                accounts = listOf(AccountEntry(
                    "me@x.io", emptyList(), AccountState.OK,
                    listOf(AccountMachine("~bus", loggedOut = false, account = "claude1"),
                           AccountMachine("~nec", loggedOut = true, account = "claude2")),
                )),
                nowSec = 0, embedded = true,
                onLogin = { h, a, t -> seen = Triple(h, a, t) },
                onBack = {},
            )
        }
        // titled by the login; each machine line names the id it uses there
        onNodeWithText("me@x.io").assertExists()
        onNodeWithText("~bus · claude1").assertExists()
        onNodeWithText("~nec · claude2").assertExists()
        onNodeWithText("Log in…").performClick()
        onNodeWithText("Setup token").performTextInput("tok")
        onNodeWithText("Log in").performClick()
        assertEquals(Triple("~nec", "claude2", "tok"), seen)
    }

    @Test
    fun anAccountThatLooksLoggedInCanStillLogIn() = runComposeUiTest {
        var seen: Triple<String, String, String>? = null
        setContent {
            AccountsScreen(
                accounts = listOf(AccountEntry(
                    "work", emptyList(), AccountState.OK,
                    listOf(AccountMachine("~nec", loggedOut = false, account = "work")),
                )),
                nowSec = 0, embedded = true,
                onLogin = { h, a, t -> seen = Triple(h, a, t) },
                onBack = {},
            )
        }
        // the app may be wrong about "logged in" (an expired login): the action is there anyway
        onNodeWithText("Logged in ✓").assertExists()
        onNodeWithText("Log in again…").performClick()
        onNodeWithText("Setup token").performTextInput("tok")
        onNodeWithText("Log in").performClick()
        assertEquals(Triple("~nec", "work", "tok"), seen)
    }
}
