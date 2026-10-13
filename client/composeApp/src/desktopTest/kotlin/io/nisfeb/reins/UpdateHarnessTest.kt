package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.adminUpdateHarness
import io.nisfeb.reins.ui.AgentsScreen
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

    @Test
    fun updateAsksToConfirmAndForcesOnlyWithRunningSessions() = runComposeUiTest {
        var asked: io.nisfeb.reins.reins.UpdateMode? = null
        var running by androidx.compose.runtime.mutableStateOf(0)
        setContent {
            AgentsScreen("~nec", emptyList(), {}, { _, _ -> }, {},
                onUpdateHarness = { asked = it }, runningOnDevice = running)
        }
        onNodeWithText("Update harness").performClick()
        onNodeWithText("Update", substring = false).performClick()
        assertEquals(io.nisfeb.reins.reins.UpdateMode.Plain, asked)
        asked = null
        running = 2
        onNodeWithText("Update harness").performClick()
        onNodeWithText("2 sessions are working", substring = true).assertExists()
        onNodeWithText("Cancel").performClick()
        assertNull(asked)
        onNodeWithText("Update harness").performClick()
        onNodeWithText("Force").performClick()
        assertEquals(io.nisfeb.reins.reins.UpdateMode.Force, asked)
    }

    @Test
    fun noUpdateButtonWithoutSupport() = runComposeUiTest {
        setContent { AgentsScreen("~nec", emptyList(), {}, { _, _ -> }, {}) }
        onNodeWithText("Update harness").assertDoesNotExist()
    }
}
