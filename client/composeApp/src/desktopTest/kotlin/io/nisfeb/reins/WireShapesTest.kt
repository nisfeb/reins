package io.nisfeb.reins

import io.nisfeb.reins.reins.AccountRank
import io.nisfeb.reins.reins.parseSeenFact
import io.nisfeb.reins.reins.seenDo
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.HermesSpend
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.claudeSessionId
import io.nisfeb.reins.reins.loggedSessionId
import io.nisfeb.reins.reins.resumeKey
import io.nisfeb.reins.reins.withResume
import io.nisfeb.reins.reins.parseDispatch
import io.nisfeb.reins.reins.startOpts
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.TaskUpdate
import io.nisfeb.reins.reins.adminAction
import io.nisfeb.reins.reins.adminSetTaskHost
import io.nisfeb.reins.reins.adminSetTick
import io.nisfeb.reins.reins.answerPermission
import io.nisfeb.reins.reins.endSession
import io.nisfeb.reins.reins.parseDevices
import io.nisfeb.reins.reins.parseEvent
import io.nisfeb.reins.reins.parseInventory
import io.nisfeb.reins.reins.parseLogEntries
import io.nisfeb.reins.reins.parseSessions
import io.nisfeb.reins.reins.parseTask
import io.nisfeb.reins.reins.parseTaskHost
import io.nisfeb.reins.reins.parseTaskUpdate
import io.nisfeb.reins.reins.parseTasks
import io.nisfeb.reins.reins.parseUpdate
import io.nisfeb.reins.reins.reinsDo
import io.nisfeb.reins.reins.sendTurn
import io.nisfeb.reins.reins.startSession
import io.nisfeb.reins.reins.taskAdd
import io.nisfeb.reins.reins.taskDelete
import io.nisfeb.reins.reins.taskSetStatus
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
    fun parseSessionsCarriesStartOptionsAndTitle() {
        val sample = """[{"sid":{"controller":"~zod","key":"0v3.abcde.fghij"},"host":"~tyr","agentId":"claude-code","cwd":"/w","status":"done","events":9,"title":"fix it","project":"p/x","account":"work","mode":"plan","opts":"{}","created":100,"active":250}]"""
        val s = parseSessions(Json.parseToJsonElement(sample)).single()
        assertEquals("fix it", s.title)
        assertEquals("p/x", s.project)
        assertEquals("work", s.account)
        assertEquals("plan", s.mode)
        assertEquals("{}", s.opts)
        assertEquals(100L, s.created)
        assertEquals(250L, s.active)
        // an older desk's row has none of them
        val old = parseSessions(Json.parseToJsonElement(
            """[{"sid":{"controller":"~zod","key":"0v3.abcde.fghij"},"host":"~tyr"}]""")).single()
        assertEquals("", old.title)
        assertEquals(0L, old.active)
    }

    @Test
    fun parseSessionsSpendBothWays() {
        // a newer desk carries spend: usd in micro-dollars, tokens
        val withSpend = parseSessions(Json.parseToJsonElement(
            """[{"sid":{"controller":"~zod","key":"0v3.abcde.fghij"},"host":"~tyr","spend":{"usd":420000,"tokens":15000}}]""")).single()
        assertEquals(420000L, withSpend.spend.usdMicros)
        assertEquals(15000L, withSpend.spend.tokens)
        assertEquals("$0.42", withSpend.spend.label())
        // an older desk omits spend: it defaults to zero with an empty label
        val without = parseSessions(Json.parseToJsonElement(
            """[{"sid":{"controller":"~zod","key":"0v3.abcde.fghij"},"host":"~tyr"}]""")).single()
        assertEquals(0L, without.spend.usdMicros)
        assertEquals(0L, without.spend.tokens)
        assertEquals("", without.spend.label())
    }

    @Test
    fun parseSessionsGitBothWays() {
        // F2: a newer desk carries git state; an older one omits it or sends null
        val withGit = parseSessions(Json.parseToJsonElement(
            """[{"sid":{"controller":"~zod","key":"0v3.abcde.fghij"},"host":"~tyr","git":{"branch":"main","ahead":2,"behind":1,"dirty":3,"commits":4}}]""")).single()
        val g = withGit.git!!
        assertEquals("main", g.branch)
        assertEquals(2L, g.ahead)
        assertEquals(1L, g.behind)
        assertEquals(3L, g.dirty)
        assertEquals(4L, g.commits)
        assertEquals("main +2 -1 ~3 c4", g.label())
        // git absent → null
        val without = parseSessions(Json.parseToJsonElement(
            """[{"sid":{"controller":"~zod","key":"0v3.abcde.fghij"},"host":"~tyr"}]""")).single()
        assertNull(without.git)
        // git null → null
        val nulled = parseSessions(Json.parseToJsonElement(
            """[{"sid":{"controller":"~zod","key":"0v3.abcde.fghij"},"host":"~tyr","git":null}]""")).single()
        assertNull(nulled.git)
    }

    @Test
    fun parseSessionsNeedsAttentionBothWays() {
        // F3: a newer desk carries a needsAttention object with a reason
        val withNa = parseSessions(Json.parseToJsonElement(
            """[{"sid":{"controller":"~zod","key":"0v3.abcde.fghij"},"host":"~tyr","needsAttention":{"reason":"turn failed"}}]""")).single()
        assertEquals("turn failed", withNa.needsAttention)
        // absent → null (an older desk)
        val without = parseSessions(Json.parseToJsonElement(
            """[{"sid":{"controller":"~zod","key":"0v3.abcde.fghij"},"host":"~tyr"}]""")).single()
        assertNull(without.needsAttention)
        // null → null
        val nulled = parseSessions(Json.parseToJsonElement(
            """[{"sid":{"controller":"~zod","key":"0v3.abcde.fghij"},"host":"~tyr","needsAttention":null}]""")).single()
        assertNull(nulled.needsAttention)
    }

    @Test
    fun parseSessionsSeenAndTheSeenPoke() {
        // state-22: the ship's read mark; absent or null on an older desk
        fun one(extra: String) = parseSessions(Json.parseToJsonElement(
            """[{"sid":{"controller":"~zod","key":"0v3"},"host":"~tyr"$extra}]""")).single()
        assertEquals(1796924153L, one(",\"seen\":1796924153").seen)
        assertNull(one("").seen)
        assertNull(one(",\"seen\":null").seen)
        assertEquals(
            """{"sid":{"controller":"~zod","key":"0v3"},"active":5}""",
            seenDo(Sid("~zod", "0v3"), 5).toString())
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

    // ---------- task builders ----------

    private val assignee = Assignee("~tyr", "echo", "opus")

    @Test
    fun taskAddPoke() {
        assertEquals(
            """{"action":"add","project":"reins","item":"ship it","assignee":{"device":"~tyr","agent":"echo","model":"opus"},"cwd":"/tmp"}""",
            taskAdd("reins", "ship it", assignee, "/tmp").toString(),
        )
    }

    @Test
    fun taskSetStatusPoke() {
        assertEquals(
            """{"action":"set-status","id":"0v4.cr3v0","status":"done"}""",
            taskSetStatus("0v4.cr3v0", "done").toString(),
        )
    }

    @Test
    fun taskDeletePoke() {
        assertEquals(
            """{"action":"delete","id":"0v4.cr3v0"}""",
            taskDelete("0v4.cr3v0").toString(),
        )
    }

    @Test
    fun adminSetTaskHostShip() {
        assertEquals(
            """{"action":"set-task-host","host":"~tyr"}""",
            adminSetTaskHost("~tyr").toString(),
        )
    }

    @Test
    fun adminSetTaskHostNullClears() {
        assertEquals(
            """{"action":"set-task-host","host":null}""",
            adminSetTaskHost(null).toString(),
        )
    }

    @Test
    fun adminSetTickInterval() {
        assertEquals(
            """{"action":"set-tick","interval":"~m30"}""",
            adminSetTick("~m30").toString(),
        )
    }

    @Test
    fun adminSetTickNullClears() {
        assertEquals(
            """{"action":"set-tick","interval":null}""",
            adminSetTick(null).toString(),
        )
    }

    // ---------- parseTask ----------

    private val taskJsonPopulated =
        """{"id":"0v4.cr3v0","project":"reins","item":"ship it",""" +
            """"assignee":{"device":"~tyr","agent":"echo","model":"opus"},""" +
            """"cwd":"/tmp","status":"open","created":"~2026.6.29..12.00.00..0000","creator":"~tyr",""" +
            """"lastPrompted":"~2026.6.29..13.00.00..0000","session":{"controller":"~tyr","key":"0v3.abcde.fghij"}}"""

    private val taskJsonNulls =
        """{"id":"0v4.cr3v0","project":"reins","item":"ship it",""" +
            """"assignee":{"device":"~tyr","agent":"echo","model":"opus"},""" +
            """"cwd":"/tmp","status":"open","created":"~2026.6.29..12.00.00..0000","creator":"~tyr",""" +
            """"lastPrompted":null,"session":null}"""

    @Test
    fun parseTaskPopulated() {
        val t = parseTask(Json.parseToJsonElement(taskJsonPopulated))!!
        assertEquals("0v4.cr3v0", t.id)
        assertEquals("reins", t.project)
        assertEquals("ship it", t.item)
        assertEquals(Assignee("~tyr", "echo", "opus"), t.assignee)
        assertEquals("/tmp", t.cwd)
        assertEquals("open", t.status)
        assertEquals("~tyr", t.creator)
        assertEquals("~2026.6.29..13.00.00..0000", t.lastPrompted)
        assertEquals(Sid("~tyr", "0v3.abcde.fghij"), t.session)
    }

    @Test
    fun parseTaskNullLastPromptedAndSession() {
        val t = parseTask(Json.parseToJsonElement(taskJsonNulls))!!
        assertNull(t.lastPrompted)
        assertNull(t.session)
    }

    @Test
    fun parseTaskMalformedReturnsNull() {
        assertNull(parseTask(Json.parseToJsonElement("""{"id":"0v4"}""")))
        assertNull(parseTask(Json.parseToJsonElement("""[1,2]""")))
        // missing assignee field.
        assertNull(parseTask(Json.parseToJsonElement("""{"id":"x","project":"p","item":"i","cwd":"/","status":"open","created":"c","creator":"~z"}""")))
    }

    @Test
    fun parseTasksArray() {
        val tasks = parseTasks(Json.parseToJsonElement("""[$taskJsonNulls]"""))
        assertEquals(1, tasks.size)
        assertEquals("0v4.cr3v0", tasks[0].id)
    }

    @Test
    fun parseTasksMalformedReturnsEmpty() {
        assertEquals(emptyList(), parseTasks(Json.parseToJsonElement("""{"nope":1}""")))
    }

    // ---------- parseTaskUpdate ----------

    @Test
    fun parseTaskUpdateSnapshot() {
        val u = parseTaskUpdate(Json.parseToJsonElement("""{"type":"snapshot","task":$taskJsonNulls}"""))
        assertTrue(u is TaskUpdate.Snapshot)
        assertEquals("0v4.cr3v0", (u as TaskUpdate.Snapshot).task.id)
    }

    @Test
    fun parseTaskUpdateRemoved() {
        val u = parseTaskUpdate(Json.parseToJsonElement("""{"type":"removed","id":"0v4.cr3v0"}"""))
        assertTrue(u is TaskUpdate.Removed)
        assertEquals("0v4.cr3v0", (u as TaskUpdate.Removed).id)
    }

    @Test
    fun parseTaskUpdateMalformedReturnsNull() {
        assertNull(parseTaskUpdate(Json.parseToJsonElement("""{"type":"snapshot","task":{"id":"x"}}""")))
        assertNull(parseTaskUpdate(Json.parseToJsonElement("""{"type":"removed"}""")))
        assertNull(parseTaskUpdate(Json.parseToJsonElement("""{"type":"unknown"}""")))
        assertNull(parseTaskUpdate(Json.parseToJsonElement("""[1,2]""")))
    }

    // ---------- parseTaskHost ----------

    @Test
    fun parseTaskHostPopulated() {
        val th = parseTaskHost(Json.parseToJsonElement("""{"host":"~tyr","tick":"~m30"}"""))
        assertEquals("~tyr", th.host)
        assertEquals("~m30", th.tick)
    }

    @Test
    fun parseTaskHostNulls() {
        val th = parseTaskHost(Json.parseToJsonElement("""{"host":null,"tick":null}"""))
        assertNull(th.host)
        assertNull(th.tick)
    }

    @Test
    fun parseTaskHostMalformedReturnsNulls() {
        val th = parseTaskHost(Json.parseToJsonElement("""[1,2]"""))
        assertNull(th.host)
        assertNull(th.tick)
    }

    @Test fun parseDispatchReadsAllThreeLists() {
        val j = Json.parseToJsonElement("""
          {"projects":[{"name":"personal/reins","machines":[{"ship":"~fus","path":"/p","branch":"master",
            "dirty":true,"ahead":2,"behind":0,"reasons":["dirty","2 unpushed"]}]}],
           "accounts":[{"account":"work","worst":12,"limited":false,"reasons":["12% used"]}],
           "hermes":[{"ship":"~fus","todayCents":120,"capCents":500,"remainingCents":null}]}""")
        val d = parseDispatch(j)
        assertEquals("personal/reins", d.projects[0].name)
        assertEquals(MachineRank("~fus", "/p", "master", true, 2, 0, listOf("dirty", "2 unpushed")), d.projects[0].machines[0])
        assertEquals(AccountRank("work", 12, false, listOf("12% used")), d.accounts[0])
        assertEquals(HermesSpend("~fus", 120, 500, null), d.hermes[0])
    }

    @Test fun parseDispatchDegradesOnGarbage() {
        val d = parseDispatch(Json.parseToJsonElement("""{"projects":[{"name":1}],"accounts":"x"}"""))
        assertEquals(Dispatch(emptyList(), emptyList(), emptyList()), d)
    }

    @Test fun startOptsOmitsNulls() {
        assertEquals("""{"account":"work","project":"personal/reins"}""", startOpts("work", "personal/reins", null, null))
        assertEquals("""{"resume":"s1"}""", startOpts(null, null, null, "s1"))
    }

    @Test fun claudeSessionIdFindsTheLoggedId() {
        val log = listOf(0L to SessionEvent.Output(OutputContent.Raw("""{"claudeSession":"sess-1"}""")),
                         1L to SessionEvent.Output(OutputContent.Text("hi")))
        assertEquals("sess-1", claudeSessionId(log))
        assertEquals(null, claudeSessionId(emptyList()))
    }

    @Test fun anAcpAgentsLoggedIdIsWhatItsRestartResumes() {
        val log = listOf(0L to SessionEvent.Output(OutputContent.Raw("""{"acpSession":"a-1"}""")),
                         1L to SessionEvent.Output(OutputContent.Text("hi")))
        assertEquals("a-1", loggedSessionId(log, resumeKey("antigravity")!!))
        assertEquals("a-1", loggedSessionId(log, resumeKey("hermes")!!))
        assertEquals(null, loggedSessionId(log, resumeKey("claude-code")!!))
        assertEquals(null, claudeSessionId(log))
        assertEquals(null, resumeKey("shell"))
    }

    @Test fun withResumeKeepsTheStartsOptsAndNamesTheConversation() {
        assertEquals("""{"project":"p","model":"m","resume":"a-2"}""",
            withResume("""{"project":"p","model":"m","resume":"a-1"}""", "a-2"))
        assertEquals("""{"general":true,"resume":"a-1"}""", withResume("""{"general":true}""", "a-1"))
        assertEquals("""{"general":true}""", withResume("""{"general":true}""", null))
    }

    @Test fun parseSeenFactReadsCrossDeviceSeenUpdate() {
        val el = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"seen":{"sid":{"controller":"~zod","key":"0v1"},"active":500}}"""
        )
        assertEquals(Sid("~zod", "0v1") to 500L, parseSeenFact(el))
        assertEquals(null, parseSeenFact(kotlinx.serialization.json.Json.parseToJsonElement("""{"forgotten":[]}""")))
    }
}
