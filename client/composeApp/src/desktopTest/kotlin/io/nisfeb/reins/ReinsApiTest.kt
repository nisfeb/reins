package io.nisfeb.reins

import io.nisfeb.reins.net.loggedInSession
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.ReinsApi
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.adminAction
import io.nisfeb.reins.reins.sendTurn
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class ReinsApiTest {

    // Hard wall-clock backstop for EVERY test. A JUnit Timeout rule interrupts
    // the test thread (unlike withTimeout, which only cancels a coroutine), so
    // a wedged SSE collector or a runBlocking parked on a never-completing
    // child can never hang the JVM/gradle worker indefinitely again.
    @get:Rule
    val timeout: Timeout = Timeout.seconds(20)

    private lateinit var server: MockWebServer
    private lateinit var api: ReinsApi

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
        api = ReinsApi(loggedInSession(server))
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun devicesHitsScryPathAndParses() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """{"devices":[{"ship":"~bus","online":true,"harness":"claude"}]}""",
            ),
        )
        val devices = api.devices()
        assertEquals(1, devices.size)
        assertEquals("~bus", devices[0].ship)
        assertTrue(devices[0].online)
        assertEquals("claude", devices[0].harness)

        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/~/scry/reins/devices.json", req.path)
    }

    @Test
    fun inventoryHitsScryPathAndParses() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """{"harness":"running","agents":[{"id":"a1","type":"cli","name":"Claude","meta":""}]}""",
            ),
        )
        val (status, agents) = api.inventory()
        assertEquals("running", status)
        assertEquals(1, agents.size)
        assertEquals("a1", agents[0].id)

        val req = server.takeRequest()
        assertEquals("/~/scry/reins/inventory.json", req.path)
    }

    // the ship's /x/inventory/<ship> body (v0.2.7): the device's harness as
    // the controller last saw it and the agents from its latest report
    @Test
    fun aDevicesInventoryParses() = runTest {
        server.enqueue(MockResponse().setBody(
            """{"harness":"up","agents":[{"id":"claude-code","type":"claude-code","name":"Claude Code","meta":"{\"accounts\":[\"work\"]}"}]}"""))
        val (harness, agents) = api.inventory("~nec")
        assertEquals("up", harness)
        assertEquals(listOf("claude-code"), agents.map { it.id })
        assertEquals("Claude Code", agents[0].name)
        server.enqueue(MockResponse().setBody("""{"harness":"down","agents":[]}"""))
        assertEquals("down" to emptyList(), api.inventory("~bus"))
    }

    @Test
    fun inventoryForShipUsesShipScopedPath() = runTest {
        server.enqueue(
            MockResponse().setBody("""{"harness":"running","agents":[]}"""),
        )
        api.inventory("~bus")
        val req = server.takeRequest()
        assertEquals("/~/scry/reins/inventory/~bus.json", req.path)
    }

    @Test
    fun sessionsHitsScryPathAndParses() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """[{"sid":{"controller":"~zod","key":"0v3.abcde.fghij"},"host":"~bus","agentId":"a1","cwd":"/tmp","status":"running","events":5}]""",
            ),
        )
        val sessions = api.sessions()
        assertEquals(1, sessions.size)
        assertEquals("~bus", sessions[0].host)
        assertEquals(5L, sessions[0].events)

        val req = server.takeRequest()
        assertEquals("/~/scry/reins/sessions.json", req.path)
    }

    @Test
    fun sessionLogHitsScryPathAndParses() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """[{"seq":2,"event":{"type":"status","status":"done","detail":""}}]""",
            ),
        )
        val sid = Sid("~zod", "0v3.abcde.fghij")
        val log = api.sessionLog(sid, 2)
        assertEquals(1, log.size)
        assertEquals(2L, log[0].seq)

        val req = server.takeRequest()
        assertEquals("/~/scry/reins/session/~zod/0v3.abcde.fghij/log/2.json", req.path)
    }

    @Test
    fun scryFailureThrowsWithHttpCode() = runTest {
        server.enqueue(MockResponse().setResponseCode(404))
        try {
            api.devices()
            fail("expected error on HTTP failure")
        } catch (e: Exception) {
            assertTrue("404" in e.message.orEmpty(), e.message.orEmpty())
        }
    }

    @Test
    fun doPutsReinsDoEnvelope() = runTest {
        // Channel PUTs return 204 from Eyre.
        ackPokes()
        val sid = Sid("~zod", "0v3.abcde.fghij")
        api.do_("~bus", sendTurn(sid, "hello"))

        val req = takePoke()
        assertEquals("PUT", req.method)
        assertTrue(req.path!!.startsWith("/~/channel/"), req.path)
        val msg = soleMessage(req.body.readUtf8())
        assertEquals("poke", msg["action"]!!.jsonPrimitive.content)
        assertEquals("reins", msg["app"]!!.jsonPrimitive.content)
        assertEquals("reins-do", msg["mark"]!!.jsonPrimitive.content)
        val json = msg["json"] as JsonObject
        assertEquals("~bus", json["host"]!!.jsonPrimitive.content)
        val command = json["command"] as JsonObject
        assertEquals("send-turn", command["action"]!!.jsonPrimitive.content)
        assertEquals("hello", command["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun inventoryMalformedThrows() = runTest {
        server.enqueue(MockResponse().setBody("""{"not":"inventory"}"""))
        try {
            api.inventory()
            fail("expected error on malformed inventory")
        } catch (e: Exception) {
            assertTrue("inventory" in e.message.orEmpty(), e.message.orEmpty())
        }
    }

    // Real-time runBlocking (not runTest's virtual clock): the SSE stream runs on
    // Dispatchers.IO real threads, so a virtual-time withTimeout would fire before
    // the network event arrives.
    @Test
    fun openSessionEmitsParsedUpdateForMatchingSid() = runBlocking {
        val sid = Sid("~zod", "0v3.abcde.fghij")
        // The SSE GET carries one reins-update fact for our sid; the subscribe
        // PUT just gets a 204. A Dispatcher routes by method since the SSE GET
        // and the subscribe/ack PUTs all hit the same /~/channel/<id> URL.
        // Real Eyre %fact envelope: the reins-update payload is nested under
        // "json", alongside id/mark/response — openSession must unwrap it.
        val fact = """{"id":1,"response":"diff","mark":"reins-update","json":{""" +
            """"sid":{"controller":"~zod","key":"0v3.abcde.fghij"},""" +
            """"seq":0,"event":{"type":"status","status":"running","detail":""}}}"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.method == "GET") {
                    MockResponse()
                        .setHeader("Content-Type", "text/event-stream")
                        .setBody("id: 1\ndata: $fact\n\n")
                } else {
                    MockResponse().setResponseCode(204)
                }
        }

        try {
            val update = withTimeout(5_000) { api.openSession(sid).first() }
            assertEquals(sid, update.sid)
            assertEquals(0L, update.seq)
        } finally {
            // Always tear down the shared SSE scope + EventSource so no OkHttp /
            // MockWebServer threads leak and the JVM can exit cleanly.
            api.close()
        }
    }

    // A session's flow keeps only its own subscription's frames: a fact
    // answering another subscription is skipped, whatever sid it carries.
    @Test
    fun openSessionKeepsOnlyItsOwnSubscriptionsFacts() = runBlocking {
        val sid = Sid("~zod", "0v3.abcde.fghij")
        fun fact(subId: Int, seq: Int) = """{"id":$subId,"response":"diff","mark":"reins-update","json":{""" +
            """"sid":{"controller":"~zod","key":"0v3.abcde.fghij"},""" +
            """"seq":$seq,"event":{"type":"status","status":"running","detail":""}}}"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.method == "GET") {
                    MockResponse()
                        .setHeader("Content-Type", "text/event-stream")
                        .setBody("id: 1\ndata: ${fact(9, 0)}\n\nid: 2\ndata: ${fact(1, 1)}\n\n")
                } else {
                    MockResponse().setResponseCode(204)
                }
        }
        try {
            val update = withTimeout(5_000) { api.openSession(sid).first() }
            assertEquals(1L, update.seq, "subscription 9's fact is not ours")
        } finally {
            api.close()
        }
    }

    // Acks go off the delivery path, coalesced to the newest id (Eyre's ack
    // is cumulative), and one the ship fails does not end the stream.
    @Test
    fun acksAreCoalescedAndAFailedOneDoesNotKillTheStream() = runBlocking {
        val sid = Sid("~zod", "0v3.abcde.fghij")
        fun fact(seq: Int) = """{"id":1,"response":"diff","mark":"reins-update","json":{""" +
            """"sid":{"controller":"~zod","key":"0v3.abcde.fghij"},""" +
            """"seq":$seq,"event":{"type":"status","status":"running","detail":""}}}"""
        val ackIds = java.util.concurrent.CopyOnWriteArrayList<Long>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.method == "GET") {
                    val events = (0..2).joinToString("") { "id: ${it + 1}\ndata: ${fact(it)}\n\n" }
                    MockResponse().setHeader("Content-Type", "text/event-stream").setBody(events + ":\n".repeat(40_000))
                        .throttleBody(2048, 100, java.util.concurrent.TimeUnit.MILLISECONDS)
                } else {
                    val msg = soleMessage(request.body.readUtf8())
                    if (msg["action"]?.jsonPrimitive?.content == "ack") {
                        ackIds.add(msg["event-id"]!!.jsonPrimitive.content.toLong())
                        MockResponse().setResponseCode(500) // every ack fails
                    } else MockResponse().setResponseCode(204)
                }
        }
        val got = java.util.concurrent.CopyOnWriteArrayList<Long>()
        // collecting all along: the stream (and its acks) runs while someone reads it
        val collector = launch { runCatching { api.openSession(sid).collect { got.add(it.seq) } } }
        try {
            withTimeout(5_000) { while (ackIds.size < 2) delay(10) }
            assertEquals(listOf(0L, 1L, 2L), got.toList(), "the failed acks did not end the stream")
            assertTrue(ackIds.all { it == 3L }, "one ack for the burst, its newest id, retried: $ackIds")
        } finally {
            collector.cancelAndJoin()
            api.close()
        }
    }

    // An event the client cannot read is acked all the same, or it would
    // sit unacked on the ship until the subscription is kicked.
    @Test
    fun anUnreadableEventIsStillAcked() = runBlocking {
        val sid = Sid("~zod", "0v3.abcde.fghij")
        val ackIds = java.util.concurrent.CopyOnWriteArrayList<Long>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.method == "GET") {
                    MockResponse().setHeader("Content-Type", "text/event-stream").setBody("id: 4\ndata: {not json\n\n" + ":\n".repeat(2000))
                        .throttleBody(256, 100, java.util.concurrent.TimeUnit.MILLISECONDS)
                } else {
                    val msg = soleMessage(request.body.readUtf8())
                    if (msg["action"]?.jsonPrimitive?.content == "ack") ackIds.add(msg["event-id"]!!.jsonPrimitive.content.toLong())
                    MockResponse().setResponseCode(204)
                }
        }
        val collector = launch { runCatching { api.openSession(sid).first() } }
        try {
            withTimeout(5_000) { while (ackIds.isEmpty()) delay(10) }
            assertEquals(listOf(4L), ackIds.toList())
        } finally {
            collector.cancelAndJoin()
            api.close()
        }
    }

    // Tearing the client down asks Eyre to drop the channel, not only our end.
    @Test
    fun disposeDeletesTheChannel() = runBlocking {
        val puts = java.util.concurrent.CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.method == "GET") {
                    MockResponse().setHeader("Content-Type", "text/event-stream").setBody(":\n".repeat(2000))
                        .throttleBody(256, 100, java.util.concurrent.TimeUnit.MILLISECONDS)
                } else {
                    puts.add(request.body.readUtf8())
                    MockResponse().setResponseCode(204)
                }
        }
        api.openSession(Sid("~zod", "0v3.abcde.fghij")) // the subscribe creates the channel
        api.dispose()
        withTimeout(5_000) { while (puts.none { "\"action\":\"delete\"" in it }) delay(10) }
    }

    // An older ship nacks the /from path: Eyre sends a subscribe response
    // with err for our id, which must surface as SubscribeRefused.
    @Test
    fun aNackedSessionSubscribeThrowsSubscribeRefused() = runBlocking {
        val sid = Sid("~zod", "0v3.abcde.fghij")
        val nack = """{"id":1,"response":"subscribe","err":"crash"}"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.method == "GET") {
                    MockResponse().setHeader("Content-Type", "text/event-stream").setBody("id: 1\ndata: $nack\n\n")
                } else {
                    MockResponse().setResponseCode(204)
                }
        }
        try {
            val r = withTimeout(5_000) { runCatching { api.openSessionFrom(sid, 4).first() } }
            assertTrue(r.exceptionOrNull() is io.nisfeb.reins.reins.SubscribeRefused, "$r")
        } finally {
            api.close()
        }
    }

    // F1: two concurrent openSession collectors share ONE SSE stream and the
    // event is acked exactly ONCE (in the shared upstream collector), not once
    // per session. We drive a single fact and count the ack PUTs after both
    // sessions have received it.
    @Test
    fun sharedStreamAcksEachEventExactlyOnce() = runBlocking {
        val sidA = Sid("~zod", "0v3.abcde.fghij")
        val sidB = Sid("~zod", "0v4.bcdef.ghijk")
        // Both sessions match the SAME fact's sid? No — each filters its own.
        // To prove "ack once even with two collectors", emit one fact for sidA
        // and confirm exactly one ack regardless of two live collectors. B
        // subscribes first (id 1), so A's subscription, and its fact, is id 2;
        // the event's own id on the stream is 7.
        val fact = """{"id":2,"response":"diff","mark":"reins-update","json":{""" +
            """"sid":{"controller":"~zod","key":"0v3.abcde.fghij"},""" +
            """"seq":0,"event":{"type":"status","status":"running","detail":""}}}"""

        val acks = java.util.concurrent.atomic.AtomicInteger(0)
        val subscribes = java.util.concurrent.atomic.AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.method == "GET") {
                    // held open a while: acks go a beat after the event
                    MockResponse()
                        .setHeader("Content-Type", "text/event-stream")
                        .setBody("id: 7\ndata: $fact\n\n" + ":\n".repeat(2000))
                        .throttleBody(256, 100, java.util.concurrent.TimeUnit.MILLISECONDS)
                } else {
                    val body = request.body.readUtf8()
                    if ("\"action\":\"ack\"" in body) acks.incrementAndGet()
                    if ("\"action\":\"subscribe\"" in body) subscribes.incrementAndGet()
                    MockResponse().setResponseCode(204)
                }
        }

        // Two concurrent collectors. A receives the matching fact; B is a second
        // live subscriber that keeps the shared stream alive but filters the
        // single fact out, so its .first() NEVER completes. Capture it in an
        // explicit Job and
        // cancelAndJoin() it before returning, otherwise it stays a child of this
        // runBlocking and deadlocks the test (the original 36-minute hang).
        val bCollector: Job = launch { runCatching { api.openSession(sidB).first() } }
        try {
            withTimeout(5_000) { while (subscribes.get() < 1) delay(10) }
            val collectA = async {
                withTimeout(5_000) { api.openSession(sidA).first() }
            }
            val got = collectA.await()
            assertEquals(sidA, got.sid)

            // Give the shared collector a beat to send the single ack.
            withTimeout(5_000) {
                while (acks.get() < 1) delay(10)
            }
            delay(200) // window for any erroneous extra acks
            assertEquals(1, acks.get(), "event must be acked exactly once across both sessions")
            assertTrue(subscribes.get() >= 1, "each session subscribes")
        } finally {
            // Stop the never-completing sidB collector so runBlocking has no
            // child still parked on .first(), then tear down the SSE scope.
            bCollector.cancelAndJoin()
            api.close()
        }
    }

    // A kick arrives as an Eyre quit frame ({"id":N,"response":"quit"}, no
    // "json" payload). It MUST surface as a throw from the openTasks flow —
    // silently dropping it (the old mapNotNull behavior) parked the store's
    // reconnect loop forever on a dead subscription.
    @Test
    fun openTasksThrowsOnQuitFrame() = runBlocking {
        // Fresh ReinsApi: the /tasks subscribe is the first channel message, so
        // its request id is 1 — the quit frame references that subscription.
        val quit = """{"id":1,"response":"quit"}"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.method == "GET") {
                    MockResponse()
                        .setHeader("Content-Type", "text/event-stream")
                        .setBody("id: 9\ndata: $quit\n\n")
                } else {
                    MockResponse().setResponseCode(204)
                }
        }
        try {
            val flow = api.openTasks()
            val ex = runCatching { withTimeout(5_000) { flow.first() } }.exceptionOrNull()
            assertTrue(
                ex is java.io.IOException && "kicked" in (ex.message ?: ""),
                "quit frame must throw out of the tasks flow; got $ex",
            )
        } finally {
            api.close()
        }
    }

    // SSE death (server closes the stream) must also surface as a throw — a
    // plain SharedFlow swallows upstream termination and collectors park
    // forever, which froze the task list on every real drop.
    @Test
    fun openTasksThrowsWhenStreamDies() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.method == "GET") {
                    // The SSE body completes immediately: a server-side close.
                    MockResponse()
                        .setHeader("Content-Type", "text/event-stream")
                        .setBody("")
                } else {
                    MockResponse().setResponseCode(204)
                }
        }
        try {
            val flow = api.openTasks()
            val ex = runCatching { withTimeout(5_000) { flow.first() } }.exceptionOrNull()
            assertTrue(
                ex is java.io.IOException && "stream closed" in (ex.message ?: ""),
                "stream death must throw out of the tasks flow; got $ex",
            )
        } finally {
            api.close()
        }
    }

    // Reconnect: after the shared SSE dies, reopening the session must PUT a
    // fresh subscribe (which recreates the channel if Eyre reaped it), drop the
    // old subscription, and open a NEW SSE GET that delivers facts again.
    @Test
    fun reopenAfterStreamDeathResubscribesOnAFreshStream() = runBlocking {
        val sid = Sid("~zod", "0v3.abcde.fghij")
        // the fresh channel's first request, so its subscription is id 1
        val fact = """{"id":1,"response":"diff","mark":"reins-update","json":{""" +
            """"sid":{"controller":"~zod","key":"0v3.abcde.fghij"},""" +
            """"seq":5,"event":{"type":"status","status":"running","detail":""}}}"""
        val gets = java.util.concurrent.atomic.AtomicInteger(0)
        val puts = java.util.concurrent.CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.method == "GET") {
                    val body = if (gets.incrementAndGet() == 1) "" else "id: 2\ndata: $fact\n\n"
                    MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)
                } else {
                    puts.add(request.body.readUtf8())
                    MockResponse().setResponseCode(204)
                }
        }
        try {
            val first = api.openSession(sid)
            val ex = runCatching { withTimeout(5_000) { first.first() } }.exceptionOrNull()
            assertTrue(ex is java.io.IOException, "first stream dies; got $ex")
            val again = api.openSession(sid)
            val got = withTimeout(5_000) { again.first() }
            assertEquals(5L, got.seq)
            assertEquals(2, gets.get(), "a fresh SSE GET after the death")
            assertEquals(2, puts.count { "\"action\":\"subscribe\"" in it })
            // the dead channel is replaced, and Eyre asked to drop it with
            // every subscription on it
            withTimeout(2_000) { while (puts.none { "\"action\":\"delete\"" in it }) delay(10) }
        } finally {
            api.close()
        }
    }

    @Test
    fun adminPutsReinsAdminEnvelope() = runTest {
        ackPokes()
        api.admin("allow", "~bus")

        val req = takePoke()
        assertEquals("PUT", req.method)
        val msg = soleMessage(req.body.readUtf8())
        assertEquals("poke", msg["action"]!!.jsonPrimitive.content)
        assertEquals("reins", msg["app"]!!.jsonPrimitive.content)
        assertEquals("reins-admin", msg["mark"]!!.jsonPrimitive.content)
        val json = msg["json"] as JsonObject
        assertEquals("allow", json["action"]!!.jsonPrimitive.content)
        assertEquals("~bus", json["ship"]!!.jsonPrimitive.content)
        // Sanity: the builder we mirror produces the same shape.
        assertEquals(adminAction("allow", "~bus"), json)
    }

    // -- tasks (Task 4) -----------------------------------------------------

    @Test
    fun tasksHitsScryPathAndParses() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """[{"id":"0v4.cr3v0","project":"reins","item":"ship it",""" +
                    """"assignee":{"device":"~tyr","agent":"echo","model":"opus"},""" +
                    """"cwd":"/tmp","status":"open","created":"~2026.6.29","creator":"~tyr",""" +
                    """"lastPrompted":null,"session":null}]""",
            ),
        )
        val tasks = api.tasks()
        assertEquals(1, tasks.size)
        assertEquals("0v4.cr3v0", tasks[0].id)
        assertEquals(Assignee("~tyr", "echo", "opus"), tasks[0].assignee)

        val req = server.takeRequest()
        assertEquals("/~/scry/reins/tasks.json", req.path)
    }

    @Test
    fun taskHostHitsScryPathAndParses() = runTest {
        server.enqueue(MockResponse().setBody("""{"host":"~tyr","tick":"~m30"}"""))
        val th = api.taskHost()
        assertEquals("~tyr", th.host)
        assertEquals("~m30", th.tick)

        val req = server.takeRequest()
        assertEquals("/~/scry/reins/task-host.json", req.path)
    }

    @Test
    fun addTaskPutsReinsTaskDoEnvelope() = runTest {
        ackPokes()
        api.addTask("reins", "ship it", Assignee("~tyr", "echo", "opus"), "/tmp")

        val req = takePoke()
        assertEquals("PUT", req.method)
        val msg = soleMessage(req.body.readUtf8())
        assertEquals("poke", msg["action"]!!.jsonPrimitive.content)
        assertEquals("reins", msg["app"]!!.jsonPrimitive.content)
        assertEquals("reins-task-do", msg["mark"]!!.jsonPrimitive.content)
        val json = msg["json"] as JsonObject
        assertEquals("add", json["action"]!!.jsonPrimitive.content)
        assertEquals("reins", json["project"]!!.jsonPrimitive.content)
        assertEquals("ship it", json["item"]!!.jsonPrimitive.content)
        assertEquals("/tmp", json["cwd"]!!.jsonPrimitive.content)
        val assignee = json["assignee"] as JsonObject
        assertEquals("~tyr", assignee["device"]!!.jsonPrimitive.content)
        assertEquals("echo", assignee["agent"]!!.jsonPrimitive.content)
        assertEquals("opus", assignee["model"]!!.jsonPrimitive.content)
    }

    @Test
    fun setTaskStatusPutsReinsTaskDoEnvelope() = runTest {
        ackPokes()
        api.setTaskStatus("0v4.cr3v0", "done")

        val req = takePoke()
        val msg = soleMessage(req.body.readUtf8())
        assertEquals("reins-task-do", msg["mark"]!!.jsonPrimitive.content)
        val json = msg["json"] as JsonObject
        assertEquals("set-status", json["action"]!!.jsonPrimitive.content)
        assertEquals("0v4.cr3v0", json["id"]!!.jsonPrimitive.content)
        assertEquals("done", json["status"]!!.jsonPrimitive.content)
    }

    @Test
    fun deleteTaskPutsReinsTaskDoEnvelope() = runTest {
        ackPokes()
        api.deleteTask("0v4.cr3v0")

        val req = takePoke()
        val msg = soleMessage(req.body.readUtf8())
        assertEquals("reins-task-do", msg["mark"]!!.jsonPrimitive.content)
        val json = msg["json"] as JsonObject
        assertEquals("delete", json["action"]!!.jsonPrimitive.content)
        assertEquals("0v4.cr3v0", json["id"]!!.jsonPrimitive.content)
    }

    @Test
    fun setTaskHostPutsReinsAdminEnvelope() = runTest {
        ackPokes()
        api.setTaskHost("~tyr")

        val req = takePoke()
        val msg = soleMessage(req.body.readUtf8())
        assertEquals("reins-admin", msg["mark"]!!.jsonPrimitive.content)
        val json = msg["json"] as JsonObject
        assertEquals("set-task-host", json["action"]!!.jsonPrimitive.content)
        assertEquals("~tyr", json["host"]!!.jsonPrimitive.content)
    }

    @Test
    fun setTaskHostNullPutsJsonNull() = runTest {
        ackPokes()
        api.setTaskHost(null)

        val req = takePoke()
        val msg = soleMessage(req.body.readUtf8())
        val json = msg["json"] as JsonObject
        assertEquals("set-task-host", json["action"]!!.jsonPrimitive.content)
        // host present and JSON null (the ship requires the field even to clear).
        assertTrue(json.containsKey("host"), json.toString())
        assertTrue(json["host"] is kotlinx.serialization.json.JsonNull, json.toString())
    }

    @Test
    fun setTickPutsReinsAdminEnvelope() = runTest {
        ackPokes()
        api.setTick("~m30")

        val req = takePoke()
        val msg = soleMessage(req.body.readUtf8())
        assertEquals("reins-admin", msg["mark"]!!.jsonPrimitive.content)
        val json = msg["json"] as JsonObject
        assertEquals("set-tick", json["action"]!!.jsonPrimitive.content)
        assertEquals("~m30", json["interval"]!!.jsonPrimitive.content)
    }

    // Real-time runBlocking: the SSE stream runs on real Dispatchers.IO threads.
    @Test
    fun openTasksEmitsParsedSnapshot() = runBlocking {
        val fact = """{"id":1,"response":"diff","mark":"reins-task-update","json":{""" +
            """"type":"snapshot","task":{"id":"0v4.cr3v0","project":"reins","item":"ship it",""" +
            """"assignee":{"device":"~tyr","agent":"echo","model":"opus"},""" +
            """"cwd":"/tmp","status":"open","created":"~2026.6.29","creator":"~tyr",""" +
            """"lastPrompted":null,"session":null}}}"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.method == "GET") {
                    MockResponse()
                        .setHeader("Content-Type", "text/event-stream")
                        .setBody("id: 1\ndata: $fact\n\n")
                } else {
                    MockResponse().setResponseCode(204)
                }
        }

        try {
            val update = withTimeout(5_000) { api.openTasks().first() }
            val snap = update as io.nisfeb.reins.reins.TaskUpdate.Snapshot
            assertEquals("0v4.cr3v0", snap.task.id)
        } finally {
            api.close()
        }
    }

    /**
     * Serve a channel that acks pokes: its event stream carries Eyre's poke
     * ack for each of the first ten message ids, and every PUT gets a 204.
     */
    private fun ackPokes() {
        val acks = (1..10).joinToString("") { "data: {\"id\":$it,\"response\":\"poke\",\"ok\":\"ok\"}\n\n" }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.method == "GET") {
                    MockResponse().setHeader("Content-Type", "text/event-stream").setBody(acks + ":\n".repeat(2000))
                        .throttleBody(256, 100, java.util.concurrent.TimeUnit.MILLISECONDS)
                } else {
                    MockResponse().setResponseCode(204)
                }
        }
    }

    /** The next poke PUT, skipping the event stream's GET and any other channel PUTs. */
    private fun takePoke(): RecordedRequest {
        while (true) {
            val r = server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS) ?: fail("no poke PUT")
            if (r.method == "PUT" && "\"action\":\"poke\"" in r.body.clone().readUtf8()) return r
        }
    }

    /** The channel PUTs a one-element JSON array of action messages; return the sole object. */
    private fun soleMessage(body: String): JsonObject {
        val arr = Json.parseToJsonElement(body) as JsonArray
        return arr.single() as JsonObject
    }
    // a follow cancelled while its subscribe PUT is in flight (it lands all
    // the same) drops the subscription instead of leaking it on the ship
    @Test
    fun aSubscribeCancelledInFlightIsDropped() = runBlocking {
        val gate = java.util.concurrent.CountDownLatch(1)
        val puts = java.util.concurrent.CopyOnWriteArrayList<JsonObject>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method != "PUT") return MockResponse().setResponseCode(404)
                val msg = (Json.parseToJsonElement(request.body.readUtf8()) as JsonArray)[0] as JsonObject
                puts += msg
                if (msg["action"]?.jsonPrimitive?.content == "subscribe") gate.await(5, java.util.concurrent.TimeUnit.SECONDS)
                return MockResponse().setResponseCode(204)
            }
        }
        val sid = Sid("~zod", "0v3.abcde.fghij")
        val follow = launch(kotlinx.coroutines.Dispatchers.IO) { api.openSession(sid) }
        withTimeout(5_000) { while (puts.isEmpty()) delay(10) }
        follow.cancel()
        gate.countDown()
        follow.join()
        val subId = puts[0]["id"]!!.jsonPrimitive.content
        withTimeout(5_000) { while (puts.size < 2) delay(10) }
        assertEquals("unsubscribe", puts[1]["action"]!!.jsonPrimitive.content)
        assertEquals(subId, puts[1]["subscription"]!!.jsonPrimitive.content)
        api.closeSession(sid) // already dropped: nothing more
        delay(100)
        assertEquals(2, puts.size, "$puts")
    }
}
