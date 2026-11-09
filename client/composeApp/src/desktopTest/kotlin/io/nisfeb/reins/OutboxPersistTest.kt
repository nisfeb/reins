package io.nisfeb.reins

import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.OUTBOX_IMAGE_MAX_BYTES
import io.nisfeb.reins.reins.OUTBOX_MAX_AGE_MS
import io.nisfeb.reins.reins.OutboxFile
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.PokeOffline
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SendState
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.PendingImage
import io.nisfeb.reins.ui.offlineLabel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Sends waiting for a connection are kept in a file per ship, and come back after a restart. */
@OptIn(ExperimentalCoroutinesApi::class)
class OutboxPersistTest {
    private val sid = Sid("~zod", "0v2")
    private val other = Sid("~zod", "0v3")
    private val sidJson = """{"controller":"~zod","key":"0v2"}"""

    private class Feed : SessionFeed {
        /** Every queue poke that went through, in order. */
        val sent = mutableListOf<JsonObject>()
        var offline = false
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
            if (offline) throw PokeOffline("reins-queue: the ship could not be reached")
            sent.add(body)
        }
        override suspend fun openQueues(): Flow<JsonElement> = facts
    }

    private var now = 1_000_000L
    private val dir: File = Files.createTempDirectory("reins-outbox").toFile()

    private val stores = mutableListOf<ReinsStore>()

    /** A store as a fresh start of the app would make it, over [files]. */
    private fun TestScope.store(feed: SessionFeed, ship: String = "~zod", files: File = dir) = StandardTestDispatcher(testScheduler).let { d ->
        ReinsStore(feed, d, ship, clock = { now }, confirmDelaysMs = listOf(10), outboxFile = OutboxFile(files), outboxIo = d)
            .also { stores += it }
    }

    /** [runTest], with every store gone at the end: one still out of reach would retry for ever. */
    private fun outboxTest(body: suspend TestScope.() -> Unit) = runTest {
        try { body() } finally { stores.forEach { it.dispose() } }
    }

    private fun onFile(ship: String = "~zod") = OutboxFile(dir).load(ship, now).sends
    private fun ReinsStore.sends(s: Sid = sid) = turnSends.value[s].orEmpty()
    private fun JsonObject.text() = this["text"]!!.jsonPrimitive.content
    private fun JsonObject.cid() = this["cid"]!!.jsonPrimitive.content

    @Test
    fun aSendThatWaitsIsWrittenAndItsEditsAndDeletesToo() = outboxTest {
        val store = store(Feed().apply { offline = true })
        runCurrent()
        assertFalse(File(dir, "~zod.json").exists(), "nothing waits: no file")
        store.sendTurn(sid, "~nec", "a"); runCurrent()
        store.sendTurn(sid, "~nec", "b"); runCurrent()
        val (a, b) = store.sends()
        val saved = onFile()
        assertEquals(listOf("a", "b"), saved.map { it.text })
        assertEquals(listOf(a.cid, b.cid), saved.map { it.cid })
        assertEquals(listOf("~nec", "~nec"), saved.map { it.host })
        assertEquals(listOf(sid.key, sid.key), saved.map { it.key })
        assertEquals(listOf(now, now), saved.map { it.createdAt })
        // the first was tried (a poke went, as far as we know); the one behind it never was
        assertEquals(listOf(true, false), saved.map { it.tried })
        assertFalse(File(dir, "~zod.json.tmp").exists(), "written by rename")
        store.editOffline(sid, a.id, "a2"); runCurrent()
        assertEquals(listOf("a2", "b"), onFile().map { it.text })
        assertEquals("a", onFile()[0].typed)
        store.deleteOffline(sid, b.id); runCurrent()
        assertEquals(listOf("a2"), onFile().map { it.text })
        store.deleteOffline(sid, a.id); runCurrent()
        assertFalse(File(dir, "~zod.json").exists(), "the last one gone, so is the file")
    }

    @Test
    fun aRestartKeepsTheWaitingSendsTheirOrderAndTheirCids() = outboxTest {
        val first = store(Feed().apply { offline = true })
        first.sendTurn(sid, "~nec", "a"); runCurrent()
        first.sendTurn(other, "~bud", "b"); runCurrent()
        first.sendTurn(sid, "~nec", "c"); runCurrent()
        val cids = listOf(first.sends()[0].cid, first.sends(other)[0].cid, first.sends()[1].cid)
        // the app is killed: no dispose, nothing more from the first store
        now += 60_000
        val feed = Feed().apply { offline = true }
        val second = store(feed)
        // back before anything is sent, as sends waiting for a connection
        assertEquals(listOf("a", "c"), second.sends().map { it.text })
        assertEquals(listOf("b"), second.sends(other).map { it.text })
        assertTrue((second.sends() + second.sends(other)).all { it.state == SendState.Offline })
        assertEquals("~bud", second.sends(other).single().host)
        runCurrent()
        assertEquals(emptyList(), feed.sent)
        assertEquals(cids, onFile().map { it.cid }, "still on file while the ship is out of reach")
        feed.offline = false
        second.reconnectNow(); runCurrent()
        assertEquals(listOf("a", "b", "c"), feed.sent.map { it.text() })
        assertEquals(cids, feed.sent.map { it.cid() })
        // a new send's cid is none of the old ones
        second.sendTurn(sid, "~nec", "d"); runCurrent()
        assertFalse(feed.sent.last().cid() in cids)
        assertEquals(4, feed.sent.size)
    }

    @Test
    fun aRestoredSendGoesWithoutAReconnectOnceTheShipAnswers() = outboxTest {
        val first = store(Feed().apply { offline = true })
        first.sendTurn(sid, "~nec", "a"); runCurrent()
        val feed = Feed()
        val second = store(feed)
        runCurrent()
        assertEquals(listOf("a"), feed.sent.map { it.text() })
        assertEquals(SendState.Acked, second.sends().single().state)
    }

    @Test
    fun aDeliveredSendLeavesTheFile() = outboxTest {
        val feed = Feed().apply { offline = true }
        val store = store(feed)
        store.sendTurn(sid, "~nec", "a"); runCurrent()
        store.sendTurn(sid, "~nec", "b"); runCurrent()
        assertEquals(2, onFile().size)
        feed.offline = false
        store.reconnectNow(); runCurrent()
        assertEquals(listOf("a", "b"), feed.sent.map { it.text() })
        assertEquals(emptyList(), onFile())
        assertFalse(File(dir, "~zod.json").exists())
        // and a restart sends nothing again
        val again = Feed()
        store(again); runCurrent()
        assertEquals(emptyList(), again.sent)
    }

    @Test
    fun aSendOnItsWayFromTheOutboxIsOnFileAsTriedUntilItSettles() = outboxTest {
        val hung = object : SessionFeed by Feed() {
            val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
            var offline = true
            override suspend fun queueDo(body: JsonObject) {
                if (offline) throw PokeOffline("out of reach")
                gate.await()
            }
        }
        val store = store(hung)
        store.sendTurn(sid, "~nec", "a"); runCurrent()
        store.sendTurn(sid, "~nec", "b"); runCurrent()
        hung.offline = false
        store.reconnectNow(); runCurrent()
        // "a" is mid-poke: killed now, it must come back, and be looked for first
        assertEquals(SendState.Pending, store.sends()[0].state)
        assertEquals(listOf("a", "b"), onFile().map { it.text })
        assertEquals(listOf(true, false), onFile().map { it.tried })
        hung.gate.complete(Unit); runCurrent()
        assertEquals(emptyList(), onFile())
    }

    @Test
    fun aRestoredSendTheLogAlreadyHasIsNotSentAgain() = outboxTest {
        val first = store(Feed().apply { offline = true })
        first.sendTurn(sid, "~nec", "a"); runCurrent()
        // its poke had landed after all, just before the app went
        val feed = Feed().apply { log = listOf(LogEntry(0, SessionEvent.Output(OutputContent.User("a")))) }
        val second = store(feed)
        runCurrent()
        assertEquals(emptyList(), feed.sent)
        assertEquals(SendState.Acked, second.sends().single().state)
        assertEquals(emptyList(), onFile())
    }

    @Test
    fun aRestoredSendTheQueueHasIsNotSentAgain() = outboxTest {
        val first = store(Feed().apply { offline = true })
        first.sendTurn(sid, "~nec", "a"); runCurrent()
        val cid = first.sends().single().cid
        val feed = Feed().apply { offline = true }
        val second = store(feed)
        second.connectQueues(); runCurrent()
        feed.offline = false
        feed.facts.emit(Json.parseToJsonElement("""{"sid":$sidJson,"queue":[{"id":"0v7","cid":"$cid","text":"a","images":0,"at":1}]}"""))
        runCurrent()
        assertEquals(SendState.Queued, second.sends().single().state)
        assertEquals(emptyList(), feed.sent)
        assertEquals(emptyList(), onFile())
    }

    @Test
    fun oneShipsOutboxIsNeverAnothers() = outboxTest {
        val zod = store(Feed().apply { offline = true }, "~zod")
        val nec = store(Feed().apply { offline = true }, "~nec")
        zod.sendTurn(sid, "~bud", "from zod"); runCurrent()
        nec.sendTurn(Sid("~nec", "0v9"), "~bud", "from nec"); runCurrent()
        assertEquals(listOf("from zod"), onFile("~zod").map { it.text })
        assertEquals(listOf("from nec"), onFile("~nec").map { it.text })
        val feed = Feed()
        val back = store(feed, "~nec")
        runCurrent()
        assertEquals(listOf("from nec"), feed.sent.map { it.text() })
        assertEquals(emptyList(), back.sends())
        assertEquals(listOf("from zod"), onFile("~zod").map { it.text }, "zod's still waits")
        // a file put under another ship's name is not that ship's either
        File(dir, "~zod.json").copyTo(File(dir, "~bus.json"))
        val bus = Feed()
        store(bus, "~bus"); runCurrent()
        assertEquals(emptyList(), bus.sent)
    }

    @Test
    fun aSendTooOldIsDroppedAtRestore() = outboxTest {
        val first = store(Feed().apply { offline = true })
        first.sendTurn(sid, "~nec", "old"); runCurrent()
        now += OUTBOX_MAX_AGE_MS - 1_000
        // a retry in between moves when it was last tried, not its age
        first.reconnectNow(); runCurrent()
        first.sendTurn(sid, "~nec", "new"); runCurrent()
        assertEquals(listOf("old", "new"), onFile().map { it.text })
        now += 2_000
        val log = io.nisfeb.reins.reins.ActionLog()
        io.nisfeb.reins.reins.Actions.install(log)
        val feed = Feed()
        val second = store(feed)
        assertEquals(listOf("new"), second.sends().map { it.text })
        runCurrent()
        assertEquals(listOf("new"), feed.sent.map { it.text() })
        val line = log.entries().single { it.kind == "outbox.restore" }.detail
        assertTrue("expired=1" in line && "sends=1" in line, line)
        // all too old: nothing comes back and the file goes
        assertFalse(File(dir, "~zod.json").exists())
        store(Feed().apply { offline = true }).sendTurn(sid, "~nec", "x"); runCurrent()
        assertEquals(1, File(dir, "~zod.json").let { Json.parseToJsonElement(it.readText()).jsonObject["sends"]!!.jsonArray.size })
        now += OUTBOX_MAX_AGE_MS + 1
        val third = store(Feed())
        runCurrent()
        assertEquals(emptyList(), third.sends())
        assertFalse(File(dir, "~zod.json").exists())
    }

    @Test
    fun anUnreadableFileIsPutAsideAndTheOutboxStartsEmpty() = outboxTest {
        dir.mkdirs()
        for (bad in listOf("{\"v\":1,\"ship\":\"~zod\",\"sends\":[{\"contr", "", "not json", "[1,2]",
            """{"v":1,"ship":"~zod","sends":[{"controller":"~zod","key":"0v2","host":"~nec","text":"a","cid":"x.1","createdAt":1,"images":[{"mime":"image/png","data":"***"}]}]}""")) {
            File(dir, "~zod.json").writeText(bad)
            File(dir, "~zod.json.bad").delete()
            val feed = Feed().apply { offline = true }
            val store = store(feed)
            runCurrent()
            assertEquals(emptyMap(), store.turnSends.value)
            assertEquals(bad, File(dir, "~zod.json.bad").readText())
            assertFalse(File(dir, "~zod.json").exists())
            // and it works from there
            store.sendTurn(sid, "~nec", "a"); runCurrent()
            assertEquals(listOf("a"), onFile().map { it.text })
        }
    }

    @Test
    fun aDirectoryThatCannotBeWrittenLosesNothingInMemory() = outboxTest {
        val blocked = File(dir, "blocked").apply { writeText("a file where the directory should be") }
        val feed = Feed().apply { offline = true }
        val store = store(feed, files = blocked)
        store.sendTurn(sid, "~nec", "a"); runCurrent()
        feed.offline = false
        store.reconnectNow(); runCurrent()
        assertEquals(listOf("a"), feed.sent.map { it.text() })
    }

    @Test
    fun smallImagesComeBackAndLargeOnesWaitInMemoryAlone() = outboxTest {
        val small = PendingImage("image/png", byteArrayOf(1, 2, 3, -1))
        val big = PendingImage("image/jpeg", ByteArray(OUTBOX_IMAGE_MAX_BYTES + 1))
        val first = store(Feed().apply { offline = true })
        first.sendTurn(sid, "~nec", "pic", listOf(small)); runCurrent()
        first.sendTurn(sid, "~nec", "huge", listOf(big)); runCurrent()
        assertEquals(listOf("pic"), onFile().map { it.text })
        assertEquals("pic · 1 image · waiting for connection", offlineLabel(first.sends()[0]))
        assertEquals("huge · 1 image · waiting for connection (lost if the app closes)", offlineLabel(first.sends()[1]))
        val feed = Feed().apply { offline = true }
        val second = store(feed)
        val back = second.sends().single()
        assertEquals("image/png", back.images.single().mime)
        assertContentEquals(small.bytes, back.images.single().bytes)
        assertEquals(1, second.sentTurns.value[sid].orEmpty().size, "its thumbnail shows in the log again")
        feed.offline = false
        second.reconnectNow(); runCurrent()
        assertEquals(small.base64(), feed.sent.single()["images"]!!.jsonArray.single().jsonObject["data"]!!.jsonPrimitive.content)
    }

    @Test
    fun disposeWritesAChangeTheWriterHadNotGotTo() = outboxTest {
        val store = store(Feed().apply { offline = true })
        store.sendTurn(sid, "~nec", "a"); runCurrent()
        store.sendTurn(sid, "~nec", "b")
        // "b" waits behind "a" at once; the writer has not run yet
        assertEquals(listOf("a"), onFile().map { it.text })
        store.dispose()
        assertEquals(listOf("a", "b"), onFile().map { it.text })
    }
}
