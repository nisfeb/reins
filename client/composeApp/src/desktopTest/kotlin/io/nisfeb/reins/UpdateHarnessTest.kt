package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.adminUpdateHarness
import io.nisfeb.reins.ui.DevicesScreen
import io.nisfeb.reins.ui.UpdateOffer
import io.nisfeb.reins.reins.UpdateMode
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
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
class UpdateHarnessTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun adminBodyIsPinned() {
        assertEquals(
            """{"action":"update-harness","ship":"~nec","key":"0v1.aaaaa","force":true}""",
            adminUpdateHarness("~nec", "0v1.aaaaa", true).toString(),
        )
    }

    private class Feed : SessionFeed {
        val calls = mutableListOf<String>()
        override suspend fun openSession(sid: Sid): Flow<SessionUpdate> {
            calls += "open ${sid.key}"
            return kotlinx.coroutines.flow.MutableSharedFlow() // open until disposed
        }
        override suspend fun sessionLog(sid: Sid, from: Long) = emptyList<LogEntry>()
        override suspend fun do_(host: String, command: JsonObject) {}
        override suspend fun admin(action: String, ship: String) {}
        override suspend fun devices() = emptyList<Device>()
        override suspend fun updateHarness(ship: String, key: String, force: Boolean) { calls += "update $ship $key $force" }
    }

    @Test
    fun theStoreSubscribesBeforeItAsks() = runTest {
        val feed = Feed()
        val store = ReinsStore(feed, coroutineContext[ContinuationInterceptor] as CoroutineDispatcher, "~zod")
        val sid = store.updateHarness("~nec", io.nisfeb.reins.reins.UpdateMode.Plain)
        advanceUntilIdle()
        assertEquals("~zod", sid.controller)
        assertEquals(listOf("open ${sid.key}", "update ~nec ${sid.key} false"), feed.calls)
        assertEquals("~nec", store.startInfo.value[sid]?.host)
        store.dispose()
    }

    private fun androidx.compose.ui.test.ComposeUiTest.machine(offer: () -> UpdateOffer?) {
        mainClock.autoAdvance = false   // DevicesScreen polls forever
        setContent { DevicesScreen("~zod", listOf(Device("~nec", true, "up")), null, {}, {}, updateOf = { if (it == "~nec") offer() else null }) }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.press(tag: String) { onNodeWithTag(tag).performClick(); mainClock.advanceTimeBy(500) }

    private fun androidx.compose.ui.test.ComposeUiTest.menu() {
        onNodeWithContentDescription("More for ~nec").performClick()
        mainClock.advanceTimeBy(500)
    }

    @Test
    fun updateAsksToConfirmAndForcesOnlyWithRunningSessions() = runComposeUiTest {
        var asked: UpdateMode? = null
        var running by androidx.compose.runtime.mutableStateOf(0)
        machine { UpdateOffer(running, null) { asked = it } }
        menu(); press("updateHarness:~nec")
        onNodeWithTag("forceUpdate").assertDoesNotExist()
        press("confirmUpdate")
        assertEquals(UpdateMode.Plain, asked)
        asked = null
        running = 2
        mainClock.advanceTimeBy(500)
        menu(); press("updateHarness:~nec")
        onNodeWithText("2 sessions are working", substring = true).assertExists()
        onNodeWithText("Cancel").performClick()
        mainClock.advanceTimeBy(500)
        assertNull(asked)
        // with sessions at work, when idle is the default and Force the second
        menu(); press("updateHarness:~nec")
        press("confirmUpdate")
        assertEquals(UpdateMode.WhenIdle, asked)
        menu(); press("updateHarness:~nec")
        press("forceUpdate")
        assertEquals(UpdateMode.Force, asked)
    }

    @Test
    fun onlyAnOwnerForces() = runComposeUiTest {
        machine { UpdateOffer(1, "only an owner may") {} }
        menu(); press("updateHarness:~nec")
        onNodeWithTag("forceUpdate").assertIsNotEnabled()
        onNodeWithText("Force: only an owner may", substring = true).assertExists()
    }

    @Test
    fun noUpdateWithoutSupport() = runComposeUiTest {
        machine { null }
        menu()
        onNodeWithTag("harnessSettings:~nec").assertExists()
        onNodeWithTag("updateHarness:~nec").assertDoesNotExist()
    }
}
