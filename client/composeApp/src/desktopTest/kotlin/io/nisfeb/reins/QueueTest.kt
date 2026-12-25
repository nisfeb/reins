package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.PokeRefused
import io.nisfeb.reins.reins.QueuedMsg
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SendState
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.SubscribeRefused
import io.nisfeb.reins.reins.TurnSend
import io.nisfeb.reins.reins.parseQueue
import io.nisfeb.reins.reins.queueAdopt
import io.nisfeb.reins.reins.queueDelete
import io.nisfeb.reins.reins.queueEdit
import io.nisfeb.reins.reins.queueMove
import io.nisfeb.reins.reins.queueNow
import io.nisfeb.reins.reins.queueSend
import io.nisfeb.reins.reins.sendTurn
import io.nisfeb.reins.ui.SessionScreen
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Queued and editable messages (v0.2.16), client side. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class QueueTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val sid = Sid("~zod", "0v2")
    private val sidJson = """{"controller":"~zod","key":"0v2"}"""

    @Test
    fun queuePokesHaveTheDesksShape() {
        assertEquals("""{"action":"send","sid":$sidJson,"text":"hi","now":false,"cid":"c1"}""", queueSend(sid, "hi", emptyList(), false, "c1").toString())
        assertEquals("""{"action":"send","sid":$sidJson,"text":"hi","now":true,"cid":"c1"}""", queueSend(sid, "hi", emptyList(), true, "c1").toString())
        assertEquals("""{"action":"edit","sid":$sidJson,"id":"0v7","text":"b"}""", queueEdit(sid, "0v7", "b").toString())
        assertEquals("""{"action":"delete","sid":$sidJson,"id":"0v7"}""", queueDelete(sid, "0v7").toString())
        assertEquals("""{"action":"move","sid":$sidJson,"id":"0v7","to":2}""", queueMove(sid, "0v7", 2).toString())
        assertEquals("""{"action":"now","sid":$sidJson,"id":"0v7"}""", queueNow(sid, "0v7").toString())
        val to = Sid("~zod", "0v9")
        assertEquals("""{"action":"adopt","sid":$sidJson,"to":{"controller":"~zod","key":"0v9"}}""", queueAdopt(sid, to).toString())
    }

    @Test
    fun aQueueFactParses() {
        val j = Json.parseToJsonElement("""{"sid":$sidJson,"queue":[{"id":"0v7","text":"a","images":2,"at":1700000000000}]}""")
        assertEquals(sid to listOf(QueuedMsg("0v7", "a", 2, 1700000000000)), parseQueue(j))
        // the client's id and whether it is being sent, from v0.2.16 on
        val k = Json.parseToJsonElement("""{"sid":$sidJson,"queue":[{"id":"0v7","cid":"c1","text":"a","images":0,"at":1,"sending":true}]}""")
        assertEquals(sid to listOf(QueuedMsg("0v7", "a", 0, 1, cid = "c1", sending = true)), parseQueue(k))
        assertEquals(null, parseQueue(Json.parseToJsonElement("""{"nope":1}""")))
    }

    private open class Feed : SessionFeed {
        val queuePokes = mutableListOf<JsonObject>()
        val doPokes = mutableListOf<JsonObject>()
        val facts = MutableSharedFlow<JsonElement>(extraBufferCapacity = 16)
        var refuseQueue = false
        var queueError: Exception? = null
        override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = emptyFlow()
        override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> = emptyList()
        override suspend fun do_(host: String, command: JsonObject) { doPokes.add(command) }
        override suspend fun admin(action: String, ship: String) {}
        override suspend fun devices(): List<Device> = emptyList()
        override suspend fun queueDo(body: JsonObject) {
            if (refuseQueue) throw PokeRefused("no such mark")
            queueError?.let { throw it }
            queuePokes.add(body)
        }
        override suspend fun openQueues(): Flow<JsonElement> = facts
    }

    @Test
    fun aSendGoesThroughTheQueueAndAQueuedOneIsMarked() = runTest {
        val feed = Feed()
        val store = ReinsStore(feed, StandardTestDispatcher(testScheduler), "~zod")
        store.connectQueues(); advanceUntilIdle()
        store.sendTurn(sid, "~nec", "a"); advanceUntilIdle()
        val cid = store.turnSends.value[sid]!!.last().cid
        assertTrue(cid.isNotEmpty())
        assertEquals(listOf(queueSend(sid, "a", emptyList(), false, cid)), feed.queuePokes)
        assertEquals(emptyList(), feed.doPokes)
        // the same text from another client is not this send
        feed.facts.emit(Json.parseToJsonElement("""{"sid":$sidJson,"queue":[{"id":"0v6","cid":"other","text":"a","images":0,"at":1}]}"""))
        advanceUntilIdle()
        assertEquals(SendState.Acked, store.turnSends.value[sid]?.last()?.state)
        // being sent is not queued
        feed.facts.emit(Json.parseToJsonElement("""{"sid":$sidJson,"queue":[{"id":"0v7","cid":"$cid","text":"a","images":0,"at":1,"sending":true}]}"""))
        advanceUntilIdle()
        assertEquals(SendState.Acked, store.turnSends.value[sid]?.last()?.state)
        feed.facts.emit(Json.parseToJsonElement("""{"sid":$sidJson,"queue":[{"id":"0v7","cid":"$cid","text":"a","images":0,"at":1}]}"""))
        advanceUntilIdle()
        assertEquals(listOf(QueuedMsg("0v7", "a", 0, 1, cid = cid)), store.queues.value[sid])
        assertEquals(SendState.Queued, store.turnSends.value[sid]?.last()?.state)
        // edits from here: edit, move, delete, send now; and send now from the composer
        store.editQueued(sid, "0v7", "a2")
        store.moveQueued(sid, "0v7", 1)
        store.deleteQueued(sid, "0v7")
        store.sendQueuedNow(sid, "0v7")
        store.sendTurn(sid, "~nec", "now!", now = true)
        advanceUntilIdle()
        val nowCid = store.turnSends.value[sid]!!.last().cid
        assertEquals(listOf(queueEdit(sid, "0v7", "a2"), queueMove(sid, "0v7", 1), queueDelete(sid, "0v7"),
            queueNow(sid, "0v7"), queueSend(sid, "now!", emptyList(), true, nowCid)), feed.queuePokes.drop(1))
        // an emptied queue drops the session
        feed.facts.emit(Json.parseToJsonElement("""{"sid":$sidJson,"queue":[]}"""))
        advanceUntilIdle()
        assertEquals(null, store.queues.value[sid])
        store.dispose()
    }

    @Test
    fun anOlderDeskTakesTheSendDirectly() = runTest {
        // the queue poke refused: the turn goes as before
        val feed = Feed().apply { refuseQueue = true }
        val store = ReinsStore(feed, StandardTestDispatcher(testScheduler), "~zod")
        store.sendTurn(sid, "~nec", "a"); advanceUntilIdle()
        assertEquals(listOf(sendTurn(sid, "a")), feed.doPokes)
        assertEquals(SendState.Acked, store.turnSends.value[sid]?.last()?.state)
        // no /queue on the ship: no queue poke is tried at all
        val old = object : Feed() {
            override suspend fun openQueues(): Flow<JsonElement> = flow { throw SubscribeRefused("no path") }
        }
        val store2 = ReinsStore(old, StandardTestDispatcher(testScheduler), "~zod")
        store2.connectQueues(); advanceUntilIdle()
        store2.sendTurn(sid, "~nec", "b"); advanceUntilIdle()
        assertEquals(emptyList(), old.queuePokes)
        assertEquals(listOf(sendTurn(sid, "b")), old.doPokes)
        store.dispose(); store2.dispose()
    }

    @Test
    fun aRestartAdoptsTheOldQueue() = runTest {
        val feed = Feed()
        val store = ReinsStore(feed, StandardTestDispatcher(testScheduler), "~zod")
        store.connectQueues(); advanceUntilIdle()
        val to = Sid("~zod", "0v9")
        store.adoptQueue(sid, to); advanceUntilIdle()
        assertEquals(emptyList(), feed.queuePokes)       // nothing queued: nothing to adopt
        feed.facts.emit(Json.parseToJsonElement("""{"sid":$sidJson,"queue":[{"id":"0v7","text":"a","images":0,"at":1}]}"""))
        advanceUntilIdle()
        store.adoptQueue(sid, to); advanceUntilIdle()
        assertEquals(listOf(queueAdopt(sid, to)), feed.queuePokes)
        store.dispose()
    }

    @Test
    fun queuedMessagesShowAsChipsAndAreEdited() = runComposeUiTest {
        var queued by mutableStateOf(listOf(QueuedMsg("0v1", "first", 0, 1), QueuedMsg("0v2", "second", 1, 2)))
        val did = mutableListOf<String>()
        setContent {
            SessionScreen(
                title = "t", state = SessionUiState(), onSend = {}, onAnswerPermission = { _, _ -> },
                onEnd = {}, onBack = {},
                queued = queued,
                onEditQueued = { id, t -> did.add("edit $id $t") },
                onDeleteQueued = { did.add("delete $it") },
                onMoveQueued = { id, to -> did.add("move $id $to") },
                onSendQueuedNow = { did.add("now $it") },
            )
        }
        onNodeWithText("2 queued").performClick()   // folded until asked
        onNodeWithText("first").assertExists()
        onNodeWithText("second · 1 image").assertExists()
        // tap to edit in place
        onNodeWithText("first").performClick()
        onNode(hasSetTextAction() and hasText("first")).performTextReplacement("first, edited")
        onNodeWithText("Save").performClick()
        // the menu: move, send now, delete
        onNodeWithContentDescription("Queued message 2 menu").performClick()
        onNodeWithText("Move up").performClick()
        onNodeWithContentDescription("Queued message 1 menu").performClick()
        onNodeWithText("Send now").performClick()
        onNodeWithContentDescription("Queued message 2 menu").performClick()
        onNodeWithText("Delete").performClick()
        assertEquals(listOf("edit 0v1 first, edited", "move 0v2 0", "now 0v1", "delete 0v2"), did)
        queued = emptyList()
        waitForIdle()
        onNodeWithText("2 queued").assertDoesNotExist()
    }

    @Test
    fun aLongPressOnSendSendsNow() = runComposeUiTest {
        val now = mutableListOf<String>()
        val plain = mutableListOf<String>()
        setContent {
            SessionScreen(
                title = "t", state = SessionUiState(), onSend = { plain.add(it) }, onAnswerPermission = { _, _ -> },
                onEnd = {}, onBack = {},
                onSendNow = { t, _ -> now.add(t) },
            )
        }
        onNode(hasSetTextAction()).performTextInput("hurry")
        onNodeWithContentDescription("Send").performTouchInput { longClick() }
        waitForIdle()
        assertEquals(listOf("hurry"), now)
        assertEquals(emptyList(), plain)
    }

    @Test
    fun aQueuedSendLeavesNoSendingLine() = runComposeUiTest {
        var sends by mutableStateOf(listOf<TurnSend>())
        setContent {
            SessionScreen(
                title = "t", state = SessionUiState(), onSend = {}, onAnswerPermission = { _, _ -> },
                onEnd = {}, onBack = {}, turnSends = sends,
            )
        }
        onNode(hasSetTextAction()).performTextInput("later")
        onNodeWithContentDescription("Send").performClick()
        onNodeWithText("later  sending…").assertExists()
        sends = listOf(TurnSend(1, "later", emptyList(), 0, SendState.Queued))
        waitForIdle()
        onNodeWithText("later  sending…").assertDoesNotExist()
        assertTrue(true)
    }

    @Test
    fun anUnconfirmedSendLandedOnlyIfItsOwnIdIsQueued() = runTest {
        val feed = Feed().apply { queueError = io.nisfeb.reins.reins.PokeUnconfirmed("no ack") }
        val store = ReinsStore(feed, StandardTestDispatcher(testScheduler), "~zod", confirmDelaysMs = listOf(10, 10))
        store.connectQueues(); advanceUntilIdle()
        // another client's message with the same text
        feed.facts.emit(Json.parseToJsonElement("""{"sid":$sidJson,"queue":[{"id":"0v6","cid":"other","text":"a","images":0,"at":1}]}"""))
        advanceUntilIdle()
        store.sendTurn(sid, "~nec", "a"); advanceUntilIdle()
        assertEquals(SendState.Unconfirmed, store.turnSends.value[sid]?.last()?.state)
        store.dispose()
    }

    @Test
    fun aQueueRefusalIsShownAndNotSentAnotherWay() = runTest {
        val feed = Feed().apply { queueError = PokeRefused("[%leaf \"reins-queue: the queue is full (20 at most)\"]") }
        val store = ReinsStore(feed, StandardTestDispatcher(testScheduler), "~zod")
        store.sendTurn(sid, "~nec", "a"); advanceUntilIdle()
        assertEquals(emptyList(), feed.doPokes)
        assertEquals(SendState.Failed, store.turnSends.value[sid]?.last()?.state)
        assertEquals("send refused: the queue is full (20 at most)", store.problem.value)
        feed.queueError = PokeRefused("[%leaf \"reins-queue: a message needs text or an image\"]")
        store.editQueued(sid, "0v7", ""); advanceUntilIdle()
        assertEquals("edit refused: a message needs text or an image", store.problem.value)
        store.dispose()
    }

    @Test
    fun aMessageBeingSentShowsSoAndHasNoMenu() = runComposeUiTest {
        setContent {
            SessionScreen(
                title = "t", state = SessionUiState(), onSend = {}, onAnswerPermission = { _, _ -> },
                onEnd = {}, onBack = {},
                queued = listOf(QueuedMsg("0v1", "first", 0, 1, sending = true), QueuedMsg("0v2", "second", 0, 2)),
            )
        }
        onNodeWithText("2 queued").performClick()
        onNodeWithText("first · sending…").assertExists()
        onNodeWithContentDescription("Queued message 1 menu").assertDoesNotExist()
        onNodeWithContentDescription("Queued message 2 menu").assertExists()
    }

    @Test
    fun aMessageItsHostNeverAnsweredSaysSo() = runComposeUiTest {
        val j = Json.parseToJsonElement("""{"sid":$sidJson,"queue":[{"id":"0v1","text":"first","images":0,"at":1,"held":true}]}""")
        val held = parseQueue(j)!!.second
        assertEquals(listOf(QueuedMsg("0v1", "first", 0, 1, held = true)), held)
        val did = mutableListOf<String>()
        setContent {
            SessionScreen(
                title = "t", state = SessionUiState(), onSend = {}, onAnswerPermission = { _, _ -> },
                onEnd = {}, onBack = {}, queued = held,
                onSendQueuedNow = { did.add("now $it") }, onDeleteQueued = { did.add("delete $it") },
            )
        }
        onNodeWithText("first · no answer from host; tap send now or delete").assertExists()
        onNodeWithContentDescription("Queued message 1 menu").performClick()
        onNodeWithText("Send now").performClick()
        assertEquals(listOf("now 0v1"), did)
    }
}
