package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.StatusTone
import io.nisfeb.reins.reins.TurnState
import io.nisfeb.reins.reins.placeOf
import io.nisfeb.reins.reins.rowStatus
import io.nisfeb.reins.ui.AskActions
import io.nisfeb.reins.ui.SessionsList
import io.nisfeb.reins.ui.SessionsOverview
import io.nisfeb.reins.ui.limitTone
import io.nisfeb.reins.ui.mentionsPullRequest
import io.nisfeb.reins.ui.rowAsk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a session wants, read off what the client knows of it, and answering it from the list. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class RowAskTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val sid = Sid("~zod", "0v1")
    private fun s(attention: String? = null, status: String = "running", agent: String = "claude-code") =
        SessionSummary(sid, "~zod", agent, "/w", status, 50, title = "fix it", project = "personal/reins", turn = TurnState.Idle, needsAttention = attention)
    private fun bash(cmd: String) = SessionEvent.PermissionRequest("r1", "Bash", """{"command":"$cmd"}""")
    private fun said(text: String) = SessionUiState(log = listOf(1L to SessionEvent.Output(OutputContent.Text(text))))

    @Test
    fun aShortCommandCanBeAllowedFromTheList() {
        val a = rowAsk(s(), SessionUiState(pendingPermission = bash("git push")), unread = false, canShip = false)!!
        assertEquals("git push", a.code)
        assertTrue(a.allow)
        assertEquals("r1", a.reqId)
    }

    @Test
    fun whatIsNotShownWholeCannotBeAllowedFromTheList() {
        val long = bash("x".repeat(2_000))
        assertFalse(rowAsk(s(), SessionUiState(pendingPermission = long), unread = false, canShip = false)!!.allow)
        val edit = SessionEvent.PermissionRequest("r2", "Edit", """{"file_path":"/w/a.kt","old_string":"a","new_string":"b"}""")
        assertFalse(rowAsk(s(), SessionUiState(pendingPermission = edit), unread = false, canShip = false)!!.allow)
    }

    @Test
    fun aLongNoteCannotBeAllowedFromTheList() {
        fun fetch(lines: Int) = SessionEvent.PermissionRequest("r3", "WebFetch",
            """{"url":"https://example.com","prompt":"${(1..lines).joinToString("\\n") { "line $it" }}"}""")
        assertFalse(rowAsk(s(), SessionUiState(pendingPermission = fetch(31)), unread = false, canShip = false)!!.allow)
        assertTrue(rowAsk(s(), SessionUiState(pendingPermission = fetch(10)), unread = false, canShip = false)!!.allow)
    }

    @Test
    fun aQuickReplyGoesOnce() = androidx.compose.ui.test.runComposeUiTest {
        var sent = 0
        setContent {
            io.nisfeb.reins.ui.AskBlock(s("asks"), io.nisfeb.reins.ui.RowAsk("Asks you", "Push it?", replies = listOf(io.nisfeb.reins.ui.AskReply("Yes"))),
                io.nisfeb.reins.ui.AskActions(send = { _, _ -> sent++ }))
        }
        repeat(2) { onNodeWithText("Yes").performClick() }
        assertEquals(1, sent)
    }

    @Test
    fun aQuestionInWordsIsAskedAndAnsweredInWords() {
        val a = rowAsk(s("asked a question"), said("All done.\n\nShould I push it?"), unread = false, canShip = false)!!
        assertEquals("Asks you", a.label)
        assertEquals("Should I push it?", a.text)
        assertTrue(a.canReply)
        // with nothing read of it yet, the ship's own word for it
        assertEquals("Turn failed", rowAsk(s("turn failed"), null, unread = false, canShip = false)!!.label)
    }

    @Test
    fun aNewResultWithAPullRequestCanBeShipped() {
        val done = said("Opened PR #12, checks are green.")
        assertTrue(rowAsk(s(), done, unread = true, canShip = true)!!.canShip)
        assertNull(rowAsk(s(), done, unread = false, canShip = true))
        assertNull(rowAsk(s(), done, unread = true, canShip = false))
        assertNull(rowAsk(s(), said("All tests pass."), unread = true, canShip = true))
        assertNull(rowAsk(s(status = "done"), done, unread = true, canShip = true))
        assertTrue(mentionsPullRequest("see https://github.com/x/y/pull/4"))
        assertFalse(mentionsPullRequest("the previous approach"))
    }

    @Test
    fun aPlaceNamesTheAgentOnlyWhenItIsNotClaude() {
        assertFalse("claude" in placeOf(s()))
        assertTrue(placeOf(s()).startsWith("reins on "))
        assertTrue("hermes" in placeOf(s(agent = "hermes")).lowercase())
    }

    @Test
    fun limitsTurnAmberThenRed() {
        assertEquals(listOf(StatusTone.Working, StatusTone.Attention, StatusTone.Attention, StatusTone.Error), listOf(69, 70, 89, 90).map(::limitTone))
    }

    @Test
    fun allowInTheSidebarAndOnThePageAnswerTheRequest() {
        val row = s("permission: Bash git push")
        val st = SessionUiState(pendingPermission = bash("git push"))
        listOf(true, false).forEach { page ->
            runComposeUiTest {
                val answers = mutableListOf<Pair<String, Boolean>>()
                var opened = 0
                val actions = AskActions(answer = { _, id, yes -> answers += id to yes })
                setContent {
                    if (page) SessionsOverview(listOf(row), { rowStatus(it, waiting = true) }, { rowAsk(it, st, false, false) }, actions,
                        { opened++ }, emptyList(), {}, {})
                    else SessionsList(listOf(row), { opened++ }, waiting = { true }, ask = { rowAsk(it, st, false, false) }, askActions = actions)
                }
                onNodeWithText("git push").assertIsDisplayed()
                onNodeWithText("Allow").performClick()
                onNodeWithText("Deny").performClick()
                assertEquals(listOf("r1" to true, "r1" to false), answers)
                assertEquals(0, opened)
            }
        }
    }

    /** A client that starts while a session waits reads what it waits for, without loading its history. */
    @Test
    fun aRunningSessionsLastEntriesSayWhatItAsks() = runTest {
        val asked = mutableListOf<Long>()
        val feed = object : SessionFeed {
            override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = emptyFlow()
            override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> {
                asked += from
                return listOf(LogEntry(48, SessionEvent.Output(OutputContent.Text("Pushing now."))), LogEntry(49, bash("git push")))
            }
            override suspend fun admin(action: String, ship: String) {}
            override suspend fun devices() = emptyList<io.nisfeb.reins.reins.Device>()
            override suspend fun sessions() = listOf(s("permission: Bash git push"))
            override suspend fun do_(host: String, command: JsonObject) {}
        }
        val store = ReinsStore(feed, coroutineContext[ContinuationInterceptor] as CoroutineDispatcher, "~zod")
        try {
            store.refreshSessions()
            runCurrent()
            val st = assertNotNull(store.sessions.value[sid])
            assertEquals("r1", st.pendingPermission?.reqId)
            assertEquals(emptyList(), st.log)
            assertEquals(listOf(48L, 49L), st.recent().map { it.first })
            assertEquals(listOf(10L), asked)
        } finally {
            store.dispose()
        }
    }
}
