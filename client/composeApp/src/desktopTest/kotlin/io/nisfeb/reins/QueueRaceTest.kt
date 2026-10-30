package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.DELETE_GONE
import io.nisfeb.reins.reins.CHANGE_SENDING
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.EDIT_GONE
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.PokeRefused
import io.nisfeb.reins.reins.QueueNotice
import io.nisfeb.reins.reins.QueuedMsg
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.queueEdit
import io.nisfeb.reins.ui.SessionScreen
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** An edit or delete of a queued message that was sent meanwhile (an outage hid it). */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
class QueueRaceTest {
    private val sid = Sid("~zod", "0v2")
    private val sidJson = """{"controller":"~zod","key":"0v2"}"""

    // the refusal as the owner saw it
    private val gone = "reins-queue: that message is not queued (sent already?)\n" +
        (1..19).joinToString("\n") { "/app/reins/hoon:<[2.398 $it].[2.398 78]>" }

    private class Feed : SessionFeed {
        var error: Exception? = null
        /** Holds the poke until completed, so what shows meanwhile is seen. */
        var gate: CompletableDeferred<Unit>? = null
        val pokes = mutableListOf<JsonObject>()
        var shipQueues: Map<Sid, List<QueuedMsg>> = emptyMap()
        var queueReads = 0
        val facts = MutableSharedFlow<JsonElement>(extraBufferCapacity = 16)
        override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = emptyFlow()
        override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> = emptyList()
        override suspend fun do_(host: String, command: JsonObject) {}
        override suspend fun admin(action: String, ship: String) {}
        override suspend fun devices(): List<Device> = emptyList()
        override suspend fun queueDo(body: JsonObject) {
            pokes.add(body)
            gate?.await()
            error?.let { throw it }
        }
        override suspend fun openQueues(): Flow<JsonElement> = facts
        override suspend fun queues(): Map<Sid, List<QueuedMsg>> { queueReads++; return shipQueues }
    }

    private suspend fun kotlinx.coroutines.test.TestScope.queued(feed: Feed, store: ReinsStore, vararg msgs: Pair<String, String>) {
        store.connectQueues(); runCurrent()
        val q = msgs.joinToString(",") { (id, t) -> """{"id":"$id","text":"$t","images":0,"at":1}""" }
        feed.facts.emit(Json.parseToJsonElement("""{"sid":$sidJson,"queue":[$q]}""")); runCurrent()
    }

    @Test
    fun anEditShowsAtOnceAndARefusalTakesItBack() = runTest {
        val feed = Feed()
        val store = ReinsStore(feed, StandardTestDispatcher(testScheduler), "~zod")
        queued(feed, store, "0v7" to "a")
        feed.gate = CompletableDeferred()
        feed.error = PokeRefused("reins-queue: a message is 32 KB at most\n/app/reins/hoon:<[1 1].[1 2]>")
        store.editQueued(sid, "0v7", "a2"); runCurrent()
        assertEquals("a2", store.queues.value[sid]?.single()?.text)
        feed.gate!!.complete(Unit); runCurrent()
        assertEquals("a", store.queues.value[sid]?.single()?.text)
        assertEquals("edit refused: a message is 32 KB at most", store.problem.value)
        assertNull(store.sessions.value[sid]?.notice)
    }

    @Test
    fun anEditOfOneSentMeanwhileIsANoticeWithItsText() = runTest {
        val feed = Feed()
        val store = ReinsStore(feed, StandardTestDispatcher(testScheduler), "~zod")
        queued(feed, store, "0v7" to "a", "0v8" to "b")
        feed.error = PokeRefused(gone)
        // the ship has since sent it: only the other waits
        feed.shipQueues = mapOf(sid to listOf(QueuedMsg("0v8", "b", 0, 1)))
        store.editQueued(sid, "0v7", "a2"); runCurrent()
        assertEquals(listOf(queueEdit(sid, "0v7", "a2")), feed.pokes)
        assertEquals(QueueNotice(EDIT_GONE, resend = "a2"), store.sessions.value[sid]?.notice)
        assertEquals("That message was already sent, so your edit wasn't applied.", EDIT_GONE)
        // no error, no trace, anywhere
        assertNull(store.problem.value)
        assertNull(store.sessions.value[sid]?.error)
        // the queue was read again
        assertEquals(1, feed.queueReads)
        assertEquals(listOf("b"), store.queues.value[sid]?.map { it.text })
        store.clearNotice(sid)
        assertNull(store.sessions.value[sid]?.notice)
    }

    @Test
    fun aDeleteOfOneSentMeanwhileSaysSo() = runTest {
        val feed = Feed()
        val store = ReinsStore(feed, StandardTestDispatcher(testScheduler), "~zod")
        queued(feed, store, "0v7" to "a")
        feed.error = PokeRefused(gone)
        store.deleteQueued(sid, "0v7"); runCurrent()
        assertEquals(QueueNotice(DELETE_GONE), store.sessions.value[sid]?.notice)
        assertEquals("That message was already sent.", DELETE_GONE)
        assertNull(store.queues.value[sid])
        assertNull(store.problem.value)
    }

    @Test
    fun oneBeingSentCannotBeChanged() = runTest {
        val feed = Feed()
        val store = ReinsStore(feed, StandardTestDispatcher(testScheduler), "~zod")
        queued(feed, store, "0v7" to "a", "0v8" to "b")
        feed.shipQueues = mapOf(sid to listOf(QueuedMsg("0v7", "a", 0, 1, sending = true), QueuedMsg("0v8", "b", 0, 1)))
        feed.error = PokeRefused("reins-queue: that message is being sent\n/app/reins/hoon:<[2.398 14].[2.398 78]>")
        store.editQueued(sid, "0v7", "a2"); runCurrent()
        assertEquals(QueueNotice(CHANGE_SENDING), store.sessions.value[sid]?.notice)
        assertEquals("That message is being sent and can't be changed now.", CHANGE_SENDING)
        assertEquals("a", store.queues.value[sid]?.first()?.text)
        // a delete is taken back the same way: gone at once, then back
        store.clearNotice(sid)
        feed.gate = CompletableDeferred()
        store.deleteQueued(sid, "0v7"); runCurrent()
        assertEquals(listOf("b"), store.queues.value[sid]?.map { it.text })
        feed.gate!!.complete(Unit); runCurrent()
        assertEquals(QueueNotice(CHANGE_SENDING), store.sessions.value[sid]?.notice)
        assertEquals(listOf("a", "b"), store.queues.value[sid]?.map { it.text })
    }

    @Test
    fun theNoticeOffersTheEditedTextAsANewMessage() = runComposeUiTest {
        val sent = mutableListOf<String>()
        var dismissed = 0
        setContent {
            SessionScreen(
                title = "t", state = SessionUiState(notice = QueueNotice(EDIT_GONE, resend = "a2")),
                onSend = { sent.add(it) }, onSendWithImages = { t, _ -> sent.add(t) },
                onAnswerPermission = { _, _ -> }, onEnd = {}, onBack = {},
                onDismissNotice = { dismissed++ },
            )
        }
        onNodeWithText(EDIT_GONE).assertExists()
        onNodeWithText("Send edited text").performClick()
        assertEquals(listOf("a2"), sent)
        assertEquals(1, dismissed)
        onNodeWithContentDescription("Dismiss notice").performClick()
        assertEquals(2, dismissed)
    }
}
