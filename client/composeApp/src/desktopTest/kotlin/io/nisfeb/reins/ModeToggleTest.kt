package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.AccountRank
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.modeLabel
import io.nisfeb.reins.reins.parseEvent
import io.nisfeb.reins.reins.setMode
import io.nisfeb.reins.reins.startOpts
import io.nisfeb.reins.ui.NewSessionScreen
import io.nisfeb.reins.ui.SessionScreen
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
class ModeToggleTest {
    private val sid = Sid("~zod", "0v1")

    @Test
    fun setModeBuilder() {
        assertEquals(
            """{"action":"set-mode","sid":{"controller":"~zod","key":"0v1"},"mode":"auto"}""",
            setMode(sid, "auto").toString(),
        )
    }

    @Test
    fun setTitleBuilder() {
        assertEquals(
            """{"action":"set-title","sid":{"controller":"~zod","key":"0v1"},"title":"the build"}""",
            io.nisfeb.reins.reins.setTitle(sid, "the build").toString(),
        )
    }

    @Test
    fun storeSetTitlePokesTheHost() = runTest {
        val feed = Feed()
        val store = ReinsStore(feed, dispatcher(), "~zod")
        val s = store.startSession("~bus", "claude-code", "/tmp")
        advanceUntilIdle()
        store.setTitle(s, "~bus", "the build")
        advanceUntilIdle()
        assertEquals("~bus" to io.nisfeb.reins.reins.setTitle(s, "the build"), feed.pokes.last())
        store.dispose()
    }

    @Test
    fun startOptsCarriesPermissionModeOnlyWhenGiven() {
        assertEquals("""{"account":"w","permissionMode":"plan"}""", startOpts("w", null, null, null, "plan"))
        assertEquals("""{"account":"w"}""", startOpts("w", null, null, null))
    }

    private fun outputEvent(content: String) = parseEvent(buildJsonObject {
        put("type", "output"); put("content", content)
    })

    @Test
    fun modeOutputParses() {
        assertEquals(SessionEvent.Output(OutputContent.Mode("acceptEdits")), outputEvent("""{"mode":"acceptEdits"}"""))
        assertEquals(SessionEvent.Output(OutputContent.Raw("""{"mode":3}""")), outputEvent("""{"mode":3}"""))
    }

    @Test
    fun labels() {
        assertEquals("Manual", modeLabel("default"))
        assertEquals("Auto", modeLabel("auto"))
        assertEquals("Accept edits", modeLabel("acceptEdits"))
        assertEquals("Plan", modeLabel("plan"))
    }

    private class Feed : SessionFeed {
        val flow = MutableSharedFlow<SessionUpdate>(extraBufferCapacity = 16)
        val pokes = mutableListOf<Pair<String, JsonObject>>()
        override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = flow
        override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> = emptyList()
        override suspend fun do_(host: String, command: JsonObject) { pokes.add(host to command) }
        override suspend fun admin(action: String, ship: String) {}
        override suspend fun devices(): List<Device> = emptyList()
    }

    private fun TestScope.dispatcher() = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher

    @Test
    fun storeSetModePokesAndTracksReportedMode() = runTest {
        val feed = Feed()
        val store = ReinsStore(feed, dispatcher(), "~zod")
        val s = store.startSession("~bus", "claude-code", "/tmp")
        advanceUntilIdle()
        assertNull(store.sessions.value[s]!!.mode)
        feed.flow.emit(SessionUpdate(s, 0, SessionEvent.Output(OutputContent.Mode("default"))))
        advanceUntilIdle()
        assertEquals("default", store.sessions.value[s]!!.mode)
        store.setMode(s, "~bus", "plan")
        advanceUntilIdle()
        assertEquals("~bus" to setMode(s, "plan"), feed.pokes.last())
        feed.flow.emit(SessionUpdate(s, 1, SessionEvent.Output(OutputContent.Mode("plan"))))
        advanceUntilIdle()
        assertEquals("plan", store.sessions.value[s]!!.mode)
        store.dispose()
    }

    @Test
    fun chipShownBeforeAnyModeAndMenuSetsMode() = runComposeUiTest {
        var state by androidx.compose.runtime.mutableStateOf(SessionUiState())
        val chosen = mutableListOf<String>()
        setContent {
            SessionScreen("t", state, {}, { _, _ -> }, {}, {}, onSetMode = { chosen.add(it) })
        }
        // no mode reported yet: the chip still shows, so the mode can be set
        onNodeWithText("Mode").assertExists()
        state = SessionUiState(
            log = listOf(0L to SessionEvent.Output(OutputContent.Mode("default"))),
            mode = "default",
        )
        waitForIdle()
        onNodeWithText("Mode: Manual").assertExists()
        onNodeWithContentDescription("Permission mode").performClick()
        onNodeWithText("Accept edits").performClick()
        assertEquals(listOf("acceptEdits"), chosen)
    }

    private fun summary(agent: String, mode: String = "") =
        io.nisfeb.reins.reins.SessionSummary(sid, "~bus", agent, "/tmp", "running", 0, mode = mode)

    @Test
    fun antigravitySessionWithNoReportedModeCanBeMadeAuto() = runComposeUiTest {
        val chosen = mutableListOf<String>()
        setContent {
            SessionScreen("t", SessionUiState(), {}, { _, _ -> }, {}, {},
                onSetMode = { chosen.add(it) }, summary = summary("antigravity"))
        }
        onNodeWithContentDescription("Permission mode").performClick()
        onNodeWithText("Auto").performClick()
        assertEquals(listOf("auto"), chosen)
    }

    @Test
    fun chipReadsTheListedModeAndHidesForAgentsWithoutModes() = runComposeUiTest {
        var s by androidx.compose.runtime.mutableStateOf(summary("antigravity", "default"))
        setContent {
            SessionScreen("t", SessionUiState(), {}, { _, _ -> }, {}, {}, onSetMode = {}, summary = s)
        }
        onNodeWithText("Manual").assertExists()
        s = summary("codex")
        waitForIdle()
        onNodeWithContentDescription("Permission mode").assertDoesNotExist()
    }

    private val dispatch = Dispatch(
        projects = listOf(ProjectChoice("p", listOf(MachineRank("~fus", "/a", "master", false, 0, 0, emptyList())))),
        accounts = listOf(AccountRank("work", 10, false, emptyList())),
        hermes = emptyList(),
    )

    @Test
    fun newSessionPickerDefaultsToLastModeAndRemembersChoice() = runComposeUiTest {
        var opts: String? = null
        val remembered = mutableListOf<String>()
        setContent {
            NewSessionScreen(dispatch, {}, { _, _, _, o, _ -> opts = o }, {},
                initialMode = "auto", onModeChosen = { remembered.add(it) })
        }
        onNodeWithText("p").performClick()
        onNodeWithText("Start").performClick()
        assertEquals("auto", (Json.parseToJsonElement(opts!!) as JsonObject)["permissionMode"]?.let { it.toString().trim('"') })
        onNodeWithText("Change").performClick()
        pickIn("Permissions", "Plan")
        assertEquals(listOf("plan"), remembered)
        onNodeWithText("Start").performClick()
        assertEquals("plan", (Json.parseToJsonElement(opts!!) as JsonObject)["permissionMode"]?.let { it.toString().trim('"') })
    }
}
