package io.nisfeb.reins

import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.adminAction
import io.nisfeb.reins.reins.answerPermission
import io.nisfeb.reins.reins.endSession
import io.nisfeb.reins.reins.parseDevices
import io.nisfeb.reins.reins.parseEvent
import io.nisfeb.reins.reins.parseInventory
import io.nisfeb.reins.reins.parseLogEntries
import io.nisfeb.reins.reins.parseSessions
import io.nisfeb.reins.reins.parseUpdate
import io.nisfeb.reins.reins.reinsDo
import io.nisfeb.reins.reins.sendTurn
import io.nisfeb.reins.reins.startSession
import kotlinx.serialization.json.Json
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WireShapesTest {

    private val sid = Sid("~zod", "0v3.abcde.fghij")

    // ---------- builders ----------

    @Test
    fun startSessionPoke() {
        val json = reinsDo("~tyr", startSession(sid, "claude-code", "/tmp/x", "{}"))
        assertEquals(
            """{"host":"~tyr","command":{"action":"start-session","sid":{"controller":"~zod","key":"0v3.abcde.fghij"},"agentId":"claude-code","cwd":"/tmp/x","opts":"{}"}}""",
            json.toString(),
        )
    }

    @Test
    fun sendTurnPoke() {
        val json = reinsDo("~tyr", sendTurn(sid, "hello there"))
        assertEquals(
            """{"host":"~tyr","command":{"action":"send-turn","sid":{"controller":"~zod","key":"0v3.abcde.fghij"},"text":"hello there"}}""",
            json.toString(),
        )
    }

    @Test
    fun answerPermissionAllow() {
        val json = reinsDo("~tyr", answerPermission(sid, "req-1", true))
        assertEquals(
            """{"host":"~tyr","command":{"action":"answer-permission","sid":{"controller":"~zod","key":"0v3.abcde.fghij"},"reqId":"req-1","verdict":"allow"}}""",
            json.toString(),
        )
    }

    @Test
    fun answerPermissionDeny() {
        val json = reinsDo("~tyr", answerPermission(sid, "req-1", false))
        assertEquals(
            """{"host":"~tyr","command":{"action":"answer-permission","sid":{"controller":"~zod","key":"0v3.abcde.fghij"},"reqId":"req-1","verdict":"deny"}}""",
            json.toString(),
        )
    }

    @Test
    fun endSessionPoke() {
        val json = reinsDo("~tyr", endSession(sid))
        assertEquals(
            """{"host":"~tyr","command":{"action":"end-session","sid":{"controller":"~zod","key":"0v3.abcde.fghij"}}}""",
            json.toString(),
        )
    }

    @Test
    fun adminAllow() {
        assertEquals(
            """{"action":"allow","ship":"~tyr"}""",
            adminAction("allow", "~tyr").toString(),
        )
    }

    @Test
    fun adminDisallow() {
        assertEquals(
            """{"action":"disallow","ship":"~tyr"}""",
            adminAction("disallow", "~tyr").toString(),
        )
    }

    @Test
    fun adminWatchDevice() {
        assertEquals(
            """{"action":"watch-device","ship":"~tyr"}""",
            adminAction("watch-device", "~tyr").toString(),
        )
    }

    // ---------- parseUpdate ----------

    @Test
    fun parseUpdateOutputText() {
        val sample = """{"sid":{"controller":"~zod","key":"0v3.abcde.fghij"},"seq":7,"event":{"type":"output","content":"{\"text\":\"hi\"}"}}"""
        val u = parseUpdate(Json.parseToJsonElement(sample))!!
        assertEquals(Sid("~zod", "0v3.abcde.fghij"), u.sid)
        assertEquals(7L, u.seq)
        val ev = u.event as SessionEvent.Output
        assertEquals(OutputContent.Text("hi"), ev.content)
    }

    @Test
    fun parseUpdateMalformedReturnsNull() {
        assertNull(parseUpdate(Json.parseToJsonElement("""{"nope":true}""")))
        assertNull(parseUpdate(Json.parseToJsonElement("""[1,2,3]""")))
        assertNull(parseUpdate(Json.parseToJsonElement(""""string"""")))
    }

    // ---------- parseEvent variants ----------

    @Test
    fun parseEventOutputText() {
        val sample = """{"type":"output","content":"{\"text\":\"hello\"}"}"""
        val ev = parseEvent(Json.parseToJsonElement(sample)) as SessionEvent.Output
        assertEquals(OutputContent.Text("hello"), ev.content)
    }

    @Test
    fun parseEventOutputToolUse() {
        val sample = """{"type":"output","content":"{\"toolUse\":{\"name\":\"bash\",\"input\":\"ls -la\"}}"}"""
        val ev = parseEvent(Json.parseToJsonElement(sample)) as SessionEvent.Output
        assertEquals(OutputContent.ToolUse("bash", "ls -la"), ev.content)
    }

    @Test
    fun parseEventOutputRawWhenContentNotJson() {
        val sample = """{"type":"output","content":"not json at all"}"""
        val ev = parseEvent(Json.parseToJsonElement(sample)) as SessionEvent.Output
        assertEquals(OutputContent.Raw("not json at all"), ev.content)
    }

    @Test
    fun parseEventPermissionRequest() {
        val sample = """{"type":"permission-request","reqId":"r-9","tool":"bash","input":"{\"cmd\":\"rm\"}"}"""
        val ev = parseEvent(Json.parseToJsonElement(sample)) as SessionEvent.PermissionRequest
        assertEquals("r-9", ev.reqId)
        assertEquals("bash", ev.tool)
        assertEquals("""{"cmd":"rm"}""", ev.input)
    }

    @Test
    fun parseEventStatus() {
        val sample = """{"type":"status","status":"running","detail":"working"}"""
        val ev = parseEvent(Json.parseToJsonElement(sample)) as SessionEvent.Status
        assertEquals("running", ev.status)
        assertEquals("working", ev.detail)
    }

    @Test
    fun parseEventUnknownType() {
        val sample = """{"type":"sometype-from-the-future","blah":1}"""
        val ev = parseEvent(Json.parseToJsonElement(sample))
        assertTrue(ev is SessionEvent.Unknown)
    }

    @Test
    fun parseEventMalformedReturnsUnknown() {
        assertTrue(parseEvent(Json.parseToJsonElement("""[1,2]""")) is SessionEvent.Unknown)
        assertTrue(parseEvent(Json.parseToJsonElement(""""hi"""")) is SessionEvent.Unknown)
        assertTrue(parseEvent(Json.parseToJsonElement("""{"no-type":1}""")) is SessionEvent.Unknown)
    }

    // ---------- parseDevices ----------

    @Test
    fun parseDevicesSample() {
        val sample = """{"devices":[{"ship":"~tyr","online":true,"harness":"up"}]}"""
        val devices = parseDevices(Json.parseToJsonElement(sample))
        assertEquals(1, devices.size)
        assertEquals("~tyr", devices[0].ship)
        assertEquals(true, devices[0].online)
        assertEquals("up", devices[0].harness)
    }

    @Test
    fun parseDevicesMalformedReturnsEmpty() {
        assertEquals(emptyList(), parseDevices(Json.parseToJsonElement("""{"nope":1}""")))
        assertEquals(emptyList(), parseDevices(Json.parseToJsonElement("""[1,2]""")))
    }

    // ---------- parseInventory ----------

    @Test
    fun parseInventorySample() {
        val sample = """{"harness":"up","agents":[{"id":"echo","type":"echo","name":"Echo Agent","meta":"{}"}]}"""
        val inv = parseInventory(Json.parseToJsonElement(sample))!!
        assertEquals("up", inv.harness)
        assertEquals(1, inv.agents.size)
        assertEquals("echo", inv.agents[0].id)
        assertEquals("echo", inv.agents[0].type)
        assertEquals("Echo Agent", inv.agents[0].name)
        assertEquals("{}", inv.agents[0].meta)
    }

    @Test
    fun parseInventoryMalformedReturnsNull() {
        assertNull(parseInventory(Json.parseToJsonElement("""[1,2]""")))
    }

    // ---------- parseSessions ----------

    @Test
    fun parseSessionsSample() {
        val sample = """[{"sid":{"controller":"~zod","key":"0v3.abcde.fghij"},"host":"~tyr","agentId":"echo","cwd":"/tmp","status":"running","events":4}]"""
        val sessions = parseSessions(Json.parseToJsonElement(sample))
        assertEquals(1, sessions.size)
        val s = sessions[0]
        assertEquals(Sid("~zod", "0v3.abcde.fghij"), s.sid)
        assertEquals("~tyr", s.host)
        assertEquals("echo", s.agentId)
        assertEquals("/tmp", s.cwd)
        assertEquals("running", s.status)
        assertEquals(4L, s.events)
    }

    @Test
    fun parseSessionsMalformedReturnsEmpty() {
        assertEquals(emptyList(), parseSessions(Json.parseToJsonElement("""{"nope":1}""")))
    }

    // ---------- parseLogEntries ----------

    @Test
    fun parseLogEntriesAscending() {
        val sample = """[{"seq":0,"event":{"type":"status","status":"starting","detail":""}},{"seq":1,"event":{"type":"output","content":"{\"text\":\"a\"}"}}]"""
        val log = parseLogEntries(Json.parseToJsonElement(sample))
        assertEquals(2, log.size)
        assertEquals(0L, log[0].seq)
        assertEquals(1L, log[1].seq)
        assertTrue(log[0].event is SessionEvent.Status)
        assertTrue(log[1].event is SessionEvent.Output)
    }

    @Test
    fun parseLogEntriesMalformedReturnsEmpty() {
        assertEquals(emptyList(), parseLogEntries(Json.parseToJsonElement("""{"nope":1}""")))
    }
}
