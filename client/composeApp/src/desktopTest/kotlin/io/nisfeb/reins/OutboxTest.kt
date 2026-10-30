package io.nisfeb.reins

import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.PokeOffline
import io.nisfeb.reins.reins.PokeUnconfirmed
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SendState
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.queueSend
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

/** Sends made while the ship is out of reach wait here, then go in order. */
@OptIn(ExperimentalCoroutinesApi::class)
class OutboxTest {
    private val sid = Sid("~zod", "0v2")
    private val sidJson = """{"controller":"~zod","key":"0v2"}"""

    private class Feed : SessionFeed {
        /** Every queue poke that went through, in order. */
        val sent = mutableListOf<JsonObject>()
        /** Every queue poke tried, through or not. */
        var tries = 0
        var offline = false
        /** Thrown (once) instead of an ack. */
        var unacked: Exception? = null
        var log: List<LogEntry> = emptyList()
        val facts = MutableSharedFlow<JsonElement>(extraBufferCapacity = 16)
        override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = emptyFlow()
        override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> {
            if (offline) throw PokeOffline("scry: out of reach")
            return log.filter { it.seq >= from }
        }
        override suspend fun do_(host: String, command: JsonObject) {}
        override suspend fun admin(action: String, ship: String) {}
        override suspend fun devices(): List<Device> = emptyList()
        override suspend fun queueDo(body: JsonObject) {
            tries++
            if (offline) throw PokeOffline("reins-queue: the ship could not be reached")
            sent.add(body)
            unacked?.let { unacked = null; throw it }
        }
        override suspend fun openQueues(): Flow<JsonElement> = facts
    }

    private fun TestScope.store(feed: Feed) =
        ReinsStore(feed, StandardTestDispatcher(testScheduler), "~zod", confirmDelaysMs = listOf(10))

    private fun ReinsStore.sends() = turnSends.value[sid].orEmpty()
    private fun JsonObject.text() = this["text"]!!.jsonPrimitive.content

    @Test
    fun offlineSendsWaitAndGoInOrderOnReconnect() = runTest {
        val feed = Feed().apply { offline = true }
        val store = store(feed)
        store.sendTurn(sid, "~nec", "a"); runCurrent()
        // one behind it waits without a try, a send now too
        store.sendTurn(sid, "~nec", "b")
        store.sendTurn(sid, "~nec", "c", now = true)
        runCurrent()
        assertEquals(listOf(SendState.Offline, SendState.Offline, SendState.Offline), store.sends().map { it.state })
        assertEquals(1, feed.tries)
        // still out of reach: the worker's retries change nothing
        advanceTimeBy(5_000); runCurrent()
        assertEquals(emptyList(), feed.sent)
        feed.offline = false
        store.reconnectNow(); runCurrent()
        val s = store.sends()
        assertEquals(listOf("a", "b", "c"), feed.sent.map { it.text() })
        // each as a plain send with its own cid
        assertEquals(s.map { queueSend(sid, it.text, emptyList(), false, it.cid) }, feed.sent)
        assertEquals(listOf(SendState.Acked, SendState.Acked, SendState.Acked), s.map { it.state })
        advanceTimeBy(120_000); runCurrent()
        assertEquals(3, feed.sent.size, "nothing goes twice")
    }

    @Test
    fun theQueuesFeedComingBackFlushesTheOutbox() = runTest {
        val feed = Feed().apply { offline = true }
        val store = store(feed)
        store.connectQueues()
        store.sendTurn(sid, "~nec", "a"); runCurrent()
        assertEquals(SendState.Offline, store.sends().single().state)
        feed.offline = false
        feed.facts.emit(Json.parseToJsonElement("""{"sid":$sidJson,"queue":[]}""")); runCurrent()
        assertEquals(listOf("a"), feed.sent.map { it.text() })
        assertEquals(SendState.Acked, store.sends().single().state)
    }

    @Test
    fun offlineSendsAreEditedAndDeletedHereAlone() = runTest {
        val feed = Feed().apply { offline = true }
        val store = store(feed)
        store.sendTurn(sid, "~nec", "a"); runCurrent()
        store.sendTurn(sid, "~nec", "b"); runCurrent()
        val (a, b) = store.sends()
        val tries = feed.tries
        store.editOffline(sid, a.id, "a2")
        store.deleteOffline(sid, b.id)
        runCurrent()
        assertEquals(tries, feed.tries, "no poke for a local change")
        assertEquals("a2", store.sends()[0].text)
        assertEquals("a", store.sends()[0].typed)
        assertEquals(SendState.Withdrawn, store.sends()[1].state)
        // a blank edit is no edit
        store.editOffline(sid, a.id, " ")
        assertEquals("a2", store.sends()[0].text)
        feed.offline = false
        store.reconnectNow(); runCurrent()
        assertEquals(listOf("a2"), feed.sent.map { it.text() })
        assertEquals(SendState.Withdrawn, store.sends()[1].state)
    }

    @Test
    fun anOfflineSendTheQueueHasLandedAndIsNotSentAgain() = runTest {
        val feed = Feed().apply { offline = true }
        val store = store(feed)
        store.connectQueues()
        store.sendTurn(sid, "~nec", "a"); runCurrent()
        val cid = store.sends().single().cid
        feed.offline = false
        // its PUT got through after all: the queue has it
        feed.facts.emit(Json.parseToJsonElement("""{"sid":$sidJson,"queue":[{"id":"0v7","cid":"$cid","text":"a","images":0,"at":1}]}"""))
        runCurrent()
        assertEquals(SendState.Queued, store.sends().single().state)
        store.reconnectNow(); runCurrent()
        assertEquals(emptyList(), feed.sent)
    }

    private fun userTurn(seq: Long, text: String) =
        LogEntry(seq, SessionEvent.Output(OutputContent.User(text)))

    @Test
    fun anUnconfirmedSendInTheLogIsNotResent() = runTest {
        val feed = Feed().apply { unacked = PokeUnconfirmed("no ack") }
        val store = store(feed)
        store.sendTurn(sid, "~nec", "a"); advanceTimeBy(1_000); runCurrent()
        assertEquals(SendState.Unconfirmed, store.sends().single().state)
        // the mirror catches up later: the turn is there
        feed.log = listOf(userTurn(0, "a"))
        store.reconnectNow(); runCurrent()
        assertEquals(SendState.Acked, store.sends().single().state)
        assertEquals(1, feed.sent.size, "not resent")
    }

    @Test
    fun anUnconfirmedSendTheQueueHasIsNotResent() = runTest {
        val feed = Feed().apply { unacked = PokeUnconfirmed("no ack") }
        val store = store(feed)
        store.connectQueues()
        store.sendTurn(sid, "~nec", "a"); advanceTimeBy(1_000); runCurrent()
        assertEquals(SendState.Unconfirmed, store.sends().single().state)
        val cid = store.sends().single().cid
        feed.facts.emit(Json.parseToJsonElement("""{"sid":$sidJson,"queue":[{"id":"0v7","cid":"$cid","text":"a","images":0,"at":1}]}"""))
        runCurrent()
        assertEquals(SendState.Queued, store.sends().single().state)
        store.reconnectNow(); runCurrent()
        assertEquals(1, feed.sent.size, "not resent")
    }

    @Test
    fun anUnconfirmedSendFoundNowhereIsResentOnReconnect() = runTest {
        val feed = Feed().apply { unacked = PokeUnconfirmed("no ack") }
        val store = store(feed)
        store.sendTurn(sid, "~nec", "a"); advanceTimeBy(1_000); runCurrent()
        assertEquals(SendState.Unconfirmed, store.sends().single().state)
        val cid = store.sends().single().cid
        store.reconnectNow(); runCurrent()
        assertEquals(SendState.Acked, store.sends().single().state)
        // the same cid, so the queue drops it should the first have landed
        assertEquals(listOf(cid, cid), feed.sent.map { it["cid"]!!.jsonPrimitive.content })
    }
}
