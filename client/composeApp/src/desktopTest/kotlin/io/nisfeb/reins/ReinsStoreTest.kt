package io.nisfeb.reins

import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.HandoffProgress
import io.nisfeb.reins.reins.HandoffRequest
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.Notice
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.PokeUnconfirmed
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SendState
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.StartInfo
import io.nisfeb.reins.reins.SubscribeRefused
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.reins.TaskHost
import io.nisfeb.reins.reins.TaskUpdate
import io.nisfeb.reins.reins.forgetSession
import io.nisfeb.reins.reins.resumeOffer
import io.nisfeb.reins.reins.startOpts
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReinsStoreTest {

    private val controller = "~zod"
    private val sid = Sid(controller, "0v3.abcde.fghij")

    /** Records the call order and lets the test drive the per-session feed flow. */
    private open class FakeFeed : SessionFeed {
        val feed = MutableSharedFlow<SessionUpdate>(extraBufferCapacity = 64)
        val calls = mutableListOf<String>()
        val pokes = mutableListOf<JsonObject>()
        var logResponse: (Long) -> List<LogEntry> = { emptyList() }
        var deviceResponse: List<Device> = emptyList()

        // F2: gate do_ on openSession having returned. If a poke ever runs
        // before the subscribe completes, this flips and the test fails.
        var subscribed = false
        var pokeBeforeSubscribe = false

        override suspend fun openSession(sid: Sid): Flow<SessionUpdate> {
            calls.add("openSession")
            subscribed = true
            return feed
        }

        override suspend fun openSessionFrom(sid: Sid, from: Long): Flow<SessionUpdate> {
            calls.add("openSessionFrom($from)")
            subscribed = true
            return feed
        }

        override suspend fun closeSession(sid: Sid) {
            calls.add("closeSession")
        }

        override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> {
            calls.add("sessionLog($from)")
            return logResponse(from)
        }

        override suspend fun do_(host: String, command: JsonObject) {
            if (!subscribed) pokeBeforeSubscribe = true
            calls.add("do_")
            pokes.add(command)
        }

        override suspend fun admin(action: String, ship: String) {
            calls.add("admin")
        }

        override suspend fun devices(): List<Device> {
            calls.add("devices")
            return deviceResponse
        }

        // -- tasks --
        val taskFeed = MutableSharedFlow<TaskUpdate>(extraBufferCapacity = 64)
        var tasksResponse: List<Task> = emptyList()
        var taskHostResponse: TaskHost = TaskHost(null, null)

        override suspend fun openTasks(): Flow<TaskUpdate> {
            calls.add("openTasks")
            return taskFeed
        }

        override suspend fun tasks(): List<Task> {
            calls.add("tasks")
            return tasksResponse
        }

        override suspend fun taskHost(): TaskHost {
            calls.add("taskHost")
            return taskHostResponse
        }

        override suspend fun addTask(project: String, item: String, assignee: Assignee, cwd: String) {
            calls.add("addTask($project,$item,$cwd)")
        }

        override suspend fun setTaskStatus(id: String, status: String) {
            calls.add("setTaskStatus($id,$status)")
        }

        override suspend fun deleteTask(id: String) {
            calls.add("deleteTask($id)")
        }

        override suspend fun setTaskHost(host: String?) {
            calls.add("setTaskHost($host)")
        }

        override suspend fun setTick(interval: String?) {
            calls.add("setTick($interval)")
        }
    }

    private fun task(id: String, status: String = "open"): Task =
        Task(id, "reins", "item-$id", Assignee("~tyr", "echo", "opus"), "/tmp", status, "~2026.6.29", "~tyr", null, null)

    private fun output(text: String): SessionEvent =
        SessionEvent.Output(OutputContent.Text(text))

    /**
     * The dispatcher [runTest] already installs (a StandardTestDispatcher backed
     * by the test scheduler). We inject it into the store so `advanceUntilIdle`
     * deterministically drains the store's launched coroutines — and so the test
     * never has to reference the dispatcher *factory* functions, which live in a
     * coroutines-test source set not visible to common metadata compilation.
     */
    private fun TestScope.testDispatcher(): CoroutineDispatcher =
        coroutineContext[ContinuationInterceptor] as CoroutineDispatcher

    private fun TestScope.newStore(feed: SessionFeed) =
        ReinsStore(feed, testDispatcher(), controller)

    @Test
    fun startSessionRemembersCwdAndOpts() = runTest {
        val store = newStore(FakeFeed())
        val sid = store.startSession("~bus", "claude-code", "/work/x", startOpts("work", "p/x", "opus", null))
        advanceUntilIdle()
        assertEquals(StartInfo("~bus", "/work/x", "work", "p/x", model = "opus", agent = "claude-code"), store.startInfo.value[sid])
        val bare = store.startSession("~bus", "a1", "/tmp")
        advanceUntilIdle()
        assertEquals(StartInfo("~bus", "/tmp", null, null, agent = "a1"), store.startInfo.value[bare])
        store.dispose()
    }

    @Test
    fun aFirstMessageGoesOnceTheStartIsAcked() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        val sid = store.startSession("~bus", "a1", "/tmp", first = "Fix the flaky test")
        // on screen at once, before anything went
        assertEquals(listOf("Fix the flaky test" to SendState.Pending), store.turnSends.value[sid]?.map { it.text to it.state })
        advanceUntilIdle()
        assertEquals(listOf("start-session", "send-turn"), feed.pokes.map { it["action"]!!.jsonPrimitive.content })
        store.dispose()
    }

    @Test
    fun aFirstMessageWhoseStartFailedIsKeptAndGoesWithItsRetry() = runTest {
        var answers = false
        val feed = object : FakeFeed() {
            override suspend fun do_(host: String, command: JsonObject) {
                super.do_(host, command)
                if (!answers) throw PokeUnconfirmed("no ack")
            }
        }
        val store = newStore(feed)
        val sid = store.startSession("~bus", "a1", "/tmp", first = "Fix the flaky test")
        advanceUntilIdle()
        assertTrue(store.sessions.value[sid]!!.startUnconfirmed)
        assertEquals(listOf("start-session"), feed.pokes.map { it["action"]!!.jsonPrimitive.content })
        assertEquals(listOf(SendState.Failed), store.turnSends.value[sid]?.map { it.state })
        answers = true
        store.retryStart(sid)
        advanceUntilIdle()
        assertEquals(listOf("start-session", "start-session", "send-turn"), feed.pokes.map { it["action"]!!.jsonPrimitive.content })
        store.dispose()
    }

    @Test
    fun aFirstMessageWhoseStartWasRefusedSaysItWasNotSent() = runTest {
        val feed = object : FakeFeed() {
            override suspend fun do_(host: String, command: JsonObject) {
                super.do_(host, command)
                throw io.nisfeb.reins.reins.PokeRefused("no such agent")
            }
        }
        val store = newStore(feed)
        val sid = store.startSession("~bus", "a1", "/tmp", first = "Fix the flaky test")
        advanceUntilIdle()
        assertEquals(listOf("start-session"), feed.pokes.map { it["action"]!!.jsonPrimitive.content })
        assertEquals(listOf("Fix the flaky test" to SendState.Failed), store.turnSends.value[sid]?.map { it.text to it.state })
        assertTrue(store.sessions.value[sid]!!.error != null)
        store.dispose()
    }

    @Test
    fun retryingAFirstMessageSendsItsStartFirst() = runTest {
        for (listed in listOf(false, true)) {
            var refuse = true
            var sid: Sid? = null
            val feed = object : FakeFeed() {
                override suspend fun do_(host: String, command: JsonObject) {
                    super.do_(host, command)
                    if (refuse) throw io.nisfeb.reins.reins.PokeRefused("no such agent")
                }
                override suspend fun sessions() =
                    if (listed) listOf(SessionSummary(sid!!, "~bus", "a1", "/tmp", "running", 0)) else emptyList()
            }
            val store = newStore(feed)
            sid = store.startSession("~bus", "a1", "/tmp", first = "Fix the flaky test")
            advanceUntilIdle()
            refuse = false
            val id = store.turnSends.value[sid]!!.single().id
            store.retryTurn(sid, "~bus", id)
            store.retryTurn(sid, "~bus", id)   // a double tap starts it once
            advanceUntilIdle()
            // one that runs after all is not started again
            assertEquals(listOf("start-session") + (if (listed) emptyList() else listOf("start-session")) + "send-turn",
                feed.pokes.map { it["action"]!!.jsonPrimitive.content })
            assertEquals(SendState.Acked, store.turnSends.value[sid]!!.single().state)
            store.dispose()
        }
    }

    @Test
    fun anAnsweredRequestStaysAnsweredWhenTheTailArrivesLate() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val s = sid
        val feed = object : FakeFeed() {
            override suspend fun sessions() = listOf(SessionSummary(s, "~bus", "claude-code", "/w", "running", 5))
            override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> { gate.await(); return listOf(LogEntry(4, output("hello"))) }
        }
        val store = newStore(feed)
        store.refreshSessions()
        runCurrent()
        feed.feed.emit(SessionUpdate(s, 5, SessionEvent.PermissionRequest("perm-1", "Bash", "{}")))
        runCurrent()
        assertEquals("perm-1", store.sessions.value[s]?.pendingPermission?.reqId)
        store.answerPermission(s, "perm-1", "~bus", true)
        gate.complete(Unit)
        runCurrent()
        assertEquals(1, store.sessions.value[s]?.tail?.size)
        assertNull(store.sessions.value[s]?.pendingPermission)
        store.dispose()
    }

    @Test
    fun refreshSessionsLoadsTheShipList() = runTest {
        val feed = object : FakeFeed() {
            override suspend fun sessions(): List<SessionSummary> =
                listOf(SessionSummary(sid, "~tyr", "echo", "/w", "running", 2, title = "hi"))
        }
        val store = newStore(feed)
        store.refreshSessions()
        advanceUntilIdle()
        assertEquals(listOf("hi"), store.summaries.value.map { it.title })
        store.dispose()
    }

    @Test
    fun openExistingSubscribesOnceAndBackfills() = runTest {
        val feed = FakeFeed()
        feed.logResponse = { from -> if (from == 0L) listOf(LogEntry(0, output("old"))) else emptyList() }
        val store = newStore(feed)
        store.openExisting(sid)
        store.openExisting(sid) // already followed: no second subscribe
        advanceUntilIdle()
        assertEquals(1, feed.calls.count { it.startsWith("open") })
        feed.feed.emit(SessionUpdate(sid, 1L, output("new")))
        advanceUntilIdle()
        assertEquals(listOf(0L, 1L), store.sessions.value[sid]!!.log.map { it.first })
        assertTrue(feed.pokes.isEmpty()) // attaching never starts anything
        store.dispose()
    }

    @Test
    fun liveEventsAreTimedButReplayedOnesAreNot() = runTest {
        val feed = FakeFeed()
        var now = 7_000L
        val store = ReinsStore(feed, testDispatcher(), controller, clock = { now })
        // two events were logged before we attached: their time is unknown
        feed.logResponse = { from -> listOf(LogEntry(0, output("a")), LogEntry(1, output("b"))).filter { it.seq >= from } }
        store.openExisting(sid, quietBelow = 2)
        advanceUntilIdle()
        now = 9_000L
        feed.feed.emit(SessionUpdate(sid, 2, SessionEvent.Output(OutputContent.User("go"))))
        advanceUntilIdle()
        assertNull(store.eventSeenAt(sid, 0))
        assertNull(store.eventSeenAt(sid, 1))
        assertEquals(9_000L, store.eventSeenAt(sid, 2))
        // only what the working row needs: the latest turn and newest output
        now = 10_000L
        feed.feed.emit(SessionUpdate(sid, 3, output("on it")))
        advanceUntilIdle()
        now = 11_000L
        feed.feed.emit(SessionUpdate(sid, 4, SessionEvent.Output(OutputContent.User("more"))))
        advanceUntilIdle()
        assertNull(store.eventSeenAt(sid, 2), "an older turn is forgotten")
        assertEquals(10_000L, store.eventSeenAt(sid, 3))
        assertEquals(11_000L, store.eventSeenAt(sid, 4))
        // a finished session keeps nothing
        feed.feed.emit(SessionUpdate(sid, 5, SessionEvent.Status("done", "")))
        advanceUntilIdle()
        assertNull(store.eventSeenAt(sid, 3))
        assertNull(store.eventSeenAt(sid, 4))
        store.dispose()
    }

    @Test
    fun liveEventsRaiseNoticesButReplayedOnesDoNot() = runTest {
        val feed = FakeFeed()
        var now = 0L
        val store = ReinsStore(feed, testDispatcher(), controller, clock = { now })
        val got = mutableListOf<Notice>()
        val collector = launch { store.notices.collect { got.add(it) } }
        // two events were already logged when we attached: never notify
        store.openExisting(sid, quietBelow = 2)
        advanceUntilIdle()
        feed.feed.emit(SessionUpdate(sid, 0, SessionEvent.PermissionRequest("old", "Bash", "{}")))
        feed.feed.emit(SessionUpdate(sid, 1, SessionEvent.Status("running", "turn failed: x")))
        advanceUntilIdle()
        assertTrue(got.isEmpty())
        // a new turn: logged at t=0, done at t=45 s
        feed.feed.emit(SessionUpdate(sid, 2, SessionEvent.Output(OutputContent.User("go"))))
        advanceUntilIdle()
        now = 45_000
        feed.feed.emit(SessionUpdate(sid, 3, SessionEvent.Status("running", "turn done")))
        feed.feed.emit(SessionUpdate(sid, 4, SessionEvent.PermissionRequest("r", "Edit", "{}")))
        advanceUntilIdle()
        assertEquals(listOf(Notice.TurnDone(sid, "turn done"), Notice.Permission(sid, "Edit", "r", "{}")), got)
        // the open, focused session stays quiet
        store.focused.value = sid
        feed.feed.emit(SessionUpdate(sid, 5, SessionEvent.Status("done", "")))
        advanceUntilIdle()
        assertEquals(2, got.size)
        collector.cancel()
        store.dispose()
    }

    @Test
    fun outputAfterAPermissionClearsTheStuckWaitingState() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.openExisting(sid)
        advanceUntilIdle()
        // a permission request: the session is waiting on input
        feed.feed.emit(SessionUpdate(sid, 0L, SessionEvent.PermissionRequest("r", "Bash", "{}")))
        advanceUntilIdle()
        assertTrue(store.sessions.value[sid]!!.pendingPermission != null)
        // answered elsewhere / auto-allowed, the agent proceeds, and the turn
        // ends on a "running" status (which used to leave it stuck waiting)
        feed.feed.emit(SessionUpdate(sid, 1L, output("on it")))
        feed.feed.emit(SessionUpdate(sid, 2L, SessionEvent.Status("running", "turn done")))
        advanceUntilIdle()
        assertNull(store.sessions.value[sid]!!.pendingPermission)
        store.dispose()
    }

    @Test
    fun refreshFollowsOnlyRunningSessionsFromTheirCurrentEnd() = runTest {
        val feed = object : FakeFeed() {
            override suspend fun sessions(): List<SessionSummary> = listOf(
                SessionSummary(sid, "~tyr", "echo", "/w", "running", 7),
                SessionSummary(Sid(controller, "0v9.zzzzz"), "~tyr", "echo", "/w", "done", 4),
                SessionSummary(Sid(controller, "0v8.yyyyy"), "~tyr", "echo", "/w", "orphaned", 4),
                SessionSummary(Sid(controller, "0v7.xxxxx"), "~tyr", "echo", "/w", "unreachable", 4),
            )
        }
        val store = newStore(feed)
        store.refreshSessions()
        advanceUntilIdle()
        // the running one only, subscribed from its current end; just its last entries are read, for the list
        assertEquals(listOf("openSessionFrom(7)"), feed.calls.filter { it.startsWith("open") })
        assertEquals(listOf("sessionLog(0)"), feed.calls.filter { it.startsWith("sessionLog") })
        assertTrue(store.sessions.value[sid]!!.log.isEmpty())
        store.refreshSessions() // already followed: not again
        advanceUntilIdle()
        assertEquals(1, feed.calls.count { it.startsWith("open") })
        store.dispose()
    }

    @Test
    fun anOlderShipRefusingTheFromPathFallsBackToTheBasePath() = runTest {
        val other = Sid(controller, "0v8.yyyyy")
        val feed = object : FakeFeed() {
            override suspend fun sessions(): List<SessionSummary> = listOf(
                SessionSummary(sid, "~tyr", "echo", "/w", "running", 7),
            )
            override suspend fun openSessionFrom(sid: Sid, from: Long): Flow<SessionUpdate> {
                calls.add("openSessionFrom($from)")
                return flow { throw SubscribeRefused("no such path") }
            }
        }
        val store = newStore(feed)
        store.refreshSessions()
        advanceUntilIdle()
        // refused once, then straight to the base path: no backoff loop
        assertEquals(listOf("openSessionFrom(7)", "openSession"), feed.calls.filter { it.startsWith("open") })
        // the base path replays the whole log; only the new end lands
        feed.feed.emit(SessionUpdate(sid, 0, output("old")))
        feed.feed.emit(SessionUpdate(sid, 7, output("new")))
        advanceUntilIdle()
        assertEquals(listOf(7L), store.sessions.value[sid]!!.log.map { it.first })
        // later follows skip the refused path altogether
        store.openExisting(other)
        advanceUntilIdle()
        assertEquals(1, feed.calls.count { it.startsWith("openSessionFrom") })
        store.dispose()
    }

    // one refusal may have been passing: the feed is asked again after a
    // while, or at once on a reconnect
    @Test
    fun aRefusedFeedIsAskedAgainLaterOrOnReconnect() = runTest {
        var now = 1_000L
        val feed = object : FakeFeed() {
            override suspend fun sessions(): List<SessionSummary> = listOf(
                SessionSummary(sid, "~tyr", "echo", "/w", "running", 0),
            )
            override suspend fun openSession(sid: Sid): Flow<SessionUpdate> {
                calls.add("openSession")
                return flow { throw SubscribeRefused("not now") }
            }
        }
        val store = ReinsStore(feed, testDispatcher(), controller, clock = { now })
        fun opens() = feed.calls.count { it.startsWith("open") }
        store.refreshSessions()
        advanceUntilIdle()
        assertEquals(1, opens())
        now += 60_000
        store.refreshSessions()
        advanceUntilIdle()
        assertEquals(1, opens(), "not asked again at once")
        now += 5 * 60_000
        store.refreshSessions()
        advanceUntilIdle()
        assertEquals(2, opens(), "asked again once the refusal is old")
        store.reconnectNow()
        store.refreshSessions()
        advanceUntilIdle()
        assertEquals(3, opens(), "and on a reconnect")
        store.dispose()
    }

    @Test
    fun aRefusedFeedThatComesThroughClearsItsRefusal() = runTest {
        var refuse = true
        val feed = object : FakeFeed() {
            override suspend fun sessions(): List<SessionSummary> = listOf(
                SessionSummary(sid, "~tyr", "echo", "/w", "running", 0),
            )
            override suspend fun openSession(sid: Sid): Flow<SessionUpdate> =
                if (refuse) flow { throw SubscribeRefused("not now") } else super.openSession(sid)
        }
        val store = newStore(feed)
        store.refreshSessions()
        advanceUntilIdle()
        assertTrue(store.sessions.value[sid]!!.error.orEmpty().contains("refused this session's feed"))
        refuse = false
        store.reconnectNow()
        store.refreshSessions()
        advanceUntilIdle()
        feed.feed.emit(SessionUpdate(sid, 0, output("hi")))
        advanceUntilIdle()
        assertNull(store.sessions.value[sid]!!.error)
        store.dispose()
    }

    @Test
    fun followStopsAndUnsubscribesAtATerminalStatus() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.openExisting(sid)
        advanceUntilIdle()
        assertEquals(1, feed.feed.subscriptionCount.value)
        feed.feed.emit(SessionUpdate(sid, 0, SessionEvent.Status("running", "")))
        feed.feed.emit(SessionUpdate(sid, 1, SessionEvent.Status("done", "")))
        advanceUntilIdle()
        assertEquals(0, feed.feed.subscriptionCount.value)
        assertEquals(1, feed.calls.count { it == "closeSession" })
        assertEquals("done", store.sessions.value[sid]!!.status)
        store.dispose()
    }

    @Test
    fun openingAPartlyFollowedSessionFillsInItsHistory() = runTest {
        val feed = object : FakeFeed() {
            override suspend fun sessions(): List<SessionSummary> =
                listOf(SessionSummary(sid, "~tyr", "echo", "/w", "running", 2))
        }
        feed.logResponse = { from -> (from until 2L).map { LogEntry(it, output("h$it")) } }
        val store = newStore(feed)
        store.refreshSessions()
        advanceUntilIdle()
        feed.feed.emit(SessionUpdate(sid, 2, output("live")))
        advanceUntilIdle()
        assertEquals(listOf(2L), store.sessions.value[sid]!!.log.map { it.first })
        store.openExisting(sid)
        advanceUntilIdle()
        assertEquals(listOf(0L, 1L, 2L), store.sessions.value[sid]!!.log.map { it.first })
        assertEquals(1, feed.calls.count { it.startsWith("open") }) // no second subscribe
        store.dispose()
    }

    @Test
    fun aLaterUserTurnRestartsTheTurnClock() = runTest {
        val feed = FakeFeed()
        var now = 0L
        val store = ReinsStore(feed, testDispatcher(), controller, clock = { now })
        val got = mutableListOf<Notice>()
        val collector = launch { store.notices.collect { got.add(it) } }
        store.openExisting(sid)
        advanceUntilIdle()
        // a turn whose end we never saw, then a fresh one 100 s later
        feed.feed.emit(SessionUpdate(sid, 0, SessionEvent.Output(OutputContent.User("one"))))
        advanceUntilIdle()
        now = 100_000
        feed.feed.emit(SessionUpdate(sid, 1, SessionEvent.Output(OutputContent.User("two"))))
        advanceUntilIdle()
        now = 110_000
        feed.feed.emit(SessionUpdate(sid, 2, SessionEvent.Status("running", "turn done")))
        advanceUntilIdle()
        assertTrue(got.isEmpty()) // 10 s turn: no notice
        collector.cancel()
        store.dispose()
    }

    @Test
    fun resumeOfferGate() {
        val info = StartInfo("~bus", "/w", "work", "p/x")
        val log = listOf(0L to SessionEvent.Output(OutputContent.Raw("""{"claudeSession":"abc"}""")))
        assertEquals("abc", resumeOffer(info, "orphaned", log))
        assertEquals("abc", resumeOffer(info, "failed", log))
        assertNull(resumeOffer(info, "running", log))
        assertNull(resumeOffer(null, "orphaned", log))
        assertNull(resumeOffer(info, "orphaned", emptyList()))
    }

    @Test
    fun inOrderUpdatesAppend() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)

        store.startSession("~bus", "a1", "/tmp")
        advanceUntilIdle()

        for (seq in 0L..3L) feed.feed.emit(SessionUpdate(sid, seq, output("e$seq")))
        advanceUntilIdle()

        val log = store.sessions.value[sid]!!.log
        assertEquals(4, log.size)
        assertEquals(listOf(0L, 1L, 2L, 3L), log.map { it.first })
        store.dispose()
    }

    @Test
    fun duplicateSeqIgnored() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.startSession("~bus", "a1", "/tmp")
        advanceUntilIdle()

        feed.feed.emit(SessionUpdate(sid, 0L, output("zero")))
        feed.feed.emit(SessionUpdate(sid, 1L, output("one")))
        feed.feed.emit(SessionUpdate(sid, 0L, output("zero-again")))
        advanceUntilIdle()

        val log = store.sessions.value[sid]!!.log
        assertEquals(listOf(0L, 1L), log.map { it.first })
        assertEquals(OutputContent.Text("zero"), (log[0].second as SessionEvent.Output).content)
        store.dispose()
    }

    @Test
    fun gapTriggersBackfillAndHeals() = runTest {
        val feed = FakeFeed()
        // Backfill from seq 2 returns the missing 2 and 3.
        feed.logResponse = { from ->
            if (from == 2L) listOf(LogEntry(2L, output("two")), LogEntry(3L, output("three")))
            else emptyList()
        }
        val store = newStore(feed)
        store.startSession("~bus", "a1", "/tmp")
        advanceUntilIdle()

        // Arrives 0, 1, then 4 (gap at 2,3).
        feed.feed.emit(SessionUpdate(sid, 0L, output("zero")))
        feed.feed.emit(SessionUpdate(sid, 1L, output("one")))
        feed.feed.emit(SessionUpdate(sid, 4L, output("four")))
        advanceUntilIdle()

        assertTrue("sessionLog(2)" in feed.calls, feed.calls.toString())
        val log = store.sessions.value[sid]!!.log
        assertEquals(listOf(0L, 1L, 2L, 3L, 4L), log.map { it.first })
        store.dispose()
    }

    @Test
    fun backlogReplayFromZero() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.startSession("~bus", "a1", "/tmp")
        advanceUntilIdle()

        // First fact is seq 3 with next-expected 0: gap triggers backfill 0..3.
        feed.logResponse = { from ->
            if (from == 0L) (0L..3L).map { LogEntry(it, output("e$it")) } else emptyList()
        }
        feed.feed.emit(SessionUpdate(sid, 3L, output("e3")))
        advanceUntilIdle()

        val log = store.sessions.value[sid]!!.log
        assertEquals(listOf(0L, 1L, 2L, 3L), log.map { it.first })
        store.dispose()
    }

    @Test
    fun permissionRequestSetAndCleared() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.startSession("~bus", "a1", "/tmp")
        advanceUntilIdle()

        feed.feed.emit(
            SessionUpdate(sid, 0L, SessionEvent.PermissionRequest("r1", "bash", "ls")),
        )
        advanceUntilIdle()
        assertEquals("r1", store.sessions.value[sid]!!.pendingPermission?.reqId)

        store.answerPermission(sid, "r1", "~bus", true)
        advanceUntilIdle()
        assertNull(store.sessions.value[sid]!!.pendingPermission)
        store.dispose()
    }

    @Test
    fun terminalStatusFlipsStatus() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.startSession("~bus", "a1", "/tmp")
        advanceUntilIdle()

        feed.feed.emit(SessionUpdate(sid, 0L, SessionEvent.Status("done", "exited")))
        advanceUntilIdle()
        assertEquals("done", store.sessions.value[sid]!!.status)
        store.dispose()
    }

    @Test
    fun subscribePrecedesPoke() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)

        store.startSession("~bus", "a1", "/tmp")
        advanceUntilIdle()

        val openIdx = feed.calls.indexOf("openSession")
        val pokeIdx = feed.calls.indexOf("do_")
        assertTrue(openIdx >= 0 && pokeIdx >= 0, feed.calls.toString())
        assertTrue(openIdx < pokeIdx, "openSession must precede do_: ${feed.calls}")
        // F2: not just call order — the poke must observe a completed subscribe.
        // do_ flips pokeBeforeSubscribe if it runs before openSession returned.
        assertTrue(!feed.pokeBeforeSubscribe, "poke ran before subscribe completed")
        store.dispose()
    }

    @Test
    fun feedErrorMarksSessionReconnecting() = runTest {
        // F4: a feed whose flow errors (an SSE drop) must not silently freeze.
        // A drop is recoverable, so it shows as reconnecting, not an error.
        val feed = object : SessionFeed {
            override suspend fun openSession(sid: Sid): Flow<SessionUpdate> =
                flow { throw RuntimeException("sse dropped") }
            override suspend fun sessionLog(sid: Sid, from: Long) = emptyList<LogEntry>()
            override suspend fun do_(host: String, command: JsonObject) {}
            override suspend fun admin(action: String, ship: String) {}
            override suspend fun devices() = emptyList<Device>()
        }
        val store = ReinsStore(feed, testDispatcher(), controller)
        val sid = store.startSession("~bus", "a1", "/tmp")
        runCurrent() // the feed retries forever, so never advanceUntilIdle

        assertTrue(store.sessions.value[sid]!!.reconnecting, "expected reconnecting marker")
        assertNull(store.sessions.value[sid]!!.error)
        store.dispose()
    }

    @Test
    fun exhaustedBackfillLatchesAndStopsScrying() = runTest {
        // F5: sessionLog returns a short/still-gapped list. After the retry cap
        // is hit the session is marked degraded AND later facts must NOT trigger
        // further sessionLog scries (no permanent scry-storm/wedge).
        val feed = FakeFeed()
        // Gap at 1..4 but backfill from 1 never returns the missing entries.
        feed.logResponse = { emptyList() }
        val store = newStore(feed)
        store.startSession("~bus", "a1", "/tmp")
        advanceUntilIdle()

        feed.feed.emit(SessionUpdate(sid, 0L, output("zero")))
        feed.feed.emit(SessionUpdate(sid, 5L, output("five"))) // gap -> backfill exhausts
        advanceUntilIdle()

        // Degraded marker set.
        assertTrue(store.sessions.value[sid]!!.error != null, "expected degraded marker")
        val scriesAfterGiveUp = feed.calls.count { it.startsWith("sessionLog") }
        assertTrue(scriesAfterGiveUp > 0, "expected at least one backfill attempt")

        // Further facts must not re-scry.
        feed.feed.emit(SessionUpdate(sid, 6L, output("six")))
        feed.feed.emit(SessionUpdate(sid, 7L, output("seven")))
        advanceUntilIdle()
        assertEquals(
            scriesAfterGiveUp,
            feed.calls.count { it.startsWith("sessionLog") },
            "backfill must stop after giving up: ${feed.calls}",
        )
        store.dispose()
    }

    @Test
    fun refreshDevicesPopulatesDevices() = runTest {
        val feed = FakeFeed()
        feed.deviceResponse = listOf(Device("~bus", true, "claude"))
        val store = newStore(feed)

        store.refreshDevices()
        advanceUntilIdle()
        assertEquals(listOf(Device("~bus", true, "claude")), store.devices.value)
        store.dispose()
    }

    // -- tasks (Task 4) -----------------------------------------------------

    @Test
    fun connectTasksSeedsFromScries() = runTest {
        val feed = FakeFeed()
        feed.tasksResponse = listOf(task("0v1"), task("0v2"))
        feed.taskHostResponse = TaskHost("~tyr", "~m30")
        val store = newStore(feed)

        store.connectTasks()
        advanceUntilIdle()

        assertEquals(setOf("0v1", "0v2"), store.tasks.value.keys)
        assertEquals(TaskHost("~tyr", "~m30"), store.taskHost.value)
        // subscribe precedes the seed scry (subscribe replays the task set).
        assertTrue(feed.calls.indexOf("openTasks") < feed.calls.indexOf("tasks"), feed.calls.toString())
        store.dispose()
    }

    @Test
    fun connectTasksIsIdempotent() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)

        store.connectTasks()
        advanceUntilIdle()
        store.connectTasks()
        advanceUntilIdle()

        assertEquals(1, feed.calls.count { it == "openTasks" }, feed.calls.toString())
        store.dispose()
    }

    @Test
    fun snapshotUpsertsTask() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.connectTasks()
        advanceUntilIdle()

        feed.taskFeed.emit(TaskUpdate.Snapshot(task("0v1", "open")))
        advanceUntilIdle()
        assertEquals("open", store.tasks.value["0v1"]?.status)

        // Re-snapshot same id updates in place (idempotent by id, no duplicate).
        feed.taskFeed.emit(TaskUpdate.Snapshot(task("0v1", "done")))
        advanceUntilIdle()
        assertEquals(1, store.tasks.value.size)
        assertEquals("done", store.tasks.value["0v1"]?.status)
        store.dispose()
    }

    @Test
    fun removedDeletesTask() = runTest {
        val feed = FakeFeed()
        feed.tasksResponse = listOf(task("0v1"))
        val store = newStore(feed)
        store.connectTasks()
        advanceUntilIdle()
        assertEquals(setOf("0v1"), store.tasks.value.keys)

        feed.taskFeed.emit(TaskUpdate.Removed("0v1"))
        advanceUntilIdle()
        assertTrue(store.tasks.value.isEmpty())
        store.dispose()
    }

    @Test
    fun aResultSticksToItsTaskThroughSnapshots() = runTest {
        val feed = FakeFeed()
        feed.tasksResponse = listOf(task("0v1"))
        val store = newStore(feed)
        store.connectTasks()
        advanceUntilIdle()

        val r = io.nisfeb.reins.reins.TaskResult("failed", "it broke", 1_800_000_000, Sid("~tyr", "0v2"))
        feed.taskFeed.emit(TaskUpdate.Result("0v1", r))
        feed.taskFeed.emit(TaskUpdate.Result("0v9", r)) // no such task: dropped
        advanceUntilIdle()
        assertEquals(r, store.tasks.value["0v1"]?.result)
        assertEquals(setOf("0v1"), store.tasks.value.keys)

        // a snapshot carries no result: the one the task had stays
        feed.taskFeed.emit(TaskUpdate.Snapshot(task("0v1", "done")))
        advanceUntilIdle()
        assertEquals("done", store.tasks.value["0v1"]?.status)
        assertEquals(r, store.tasks.value["0v1"]?.result)
        store.dispose()
    }

    @Test
    fun addTaskCallsFeed() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.addTask("reins", "ship it", Assignee("~tyr", "echo", "opus"), "/tmp")
        advanceUntilIdle()
        assertTrue("addTask(reins,ship it,/tmp)" in feed.calls, feed.calls.toString())
        store.dispose()
    }

    @Test
    fun markDoneAndCancelMapToSetStatus() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.markDone("0v1")
        store.cancel("0v2")
        advanceUntilIdle()
        assertTrue("setTaskStatus(0v1,done)" in feed.calls, feed.calls.toString())
        assertTrue("setTaskStatus(0v2,cancelled)" in feed.calls, feed.calls.toString())
        store.dispose()
    }

    @Test
    fun deleteTaskCallsFeed() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.deleteTask("0v1")
        advanceUntilIdle()
        assertTrue("deleteTask(0v1)" in feed.calls, feed.calls.toString())
        store.dispose()
    }

    @Test
    fun setTaskHostOptimisticallyUpdatesAndCallsFeed() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.setTaskHost("~tyr")
        advanceUntilIdle()
        assertEquals("~tyr", store.taskHost.value?.host)
        assertTrue("setTaskHost(~tyr)" in feed.calls, feed.calls.toString())
        store.dispose()
    }

    @Test
    fun connectTasksSurfacesFeedErrorThenAutoReconnects() = runTest {
        // F4: a `/tasks` flow that drops must surface a degraded marker AND
        // re-subscribe on its own after the backoff — no manual reconnect, no
        // silent freeze. First open throws, second yields a live feed.
        var opens = 0
        val taskFeed = MutableSharedFlow<TaskUpdate>(extraBufferCapacity = 64)
        val feed = object : SessionFeed {
            override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = emptyFlow()
            override suspend fun sessionLog(sid: Sid, from: Long) = emptyList<LogEntry>()
            override suspend fun do_(host: String, command: JsonObject) {}
            override suspend fun admin(action: String, ship: String) {}
            override suspend fun devices() = emptyList<Device>()
            override suspend fun openTasks(): Flow<TaskUpdate> {
                opens++
                if (opens == 1) return flow { throw RuntimeException("tasks sse dropped") }
                return taskFeed
            }
        }
        val store = ReinsStore(feed, testDispatcher(), controller)

        // Capture every tasksError transition so the (later-cleared) drop marker
        // is observed even though it's null again once the reconnect succeeds.
        val seen = mutableListOf<String?>()
        backgroundScope.launch(testDispatcher()) { store.tasksError.collect { seen.add(it) } }

        store.connectTasks()
        advanceUntilIdle()

        assertEquals(2, opens, "store should auto-re-subscribe after the feed dropped")
        assertTrue(
            seen.any { it != null && "tasks sse dropped" in it },
            "expected the drop to surface a marker; saw $seen",
        )
        store.dispose()
    }

    @Test
    fun connectTasksKeepsErrorVisibleDuringFailingReconnect() = runTest {
        // Pins the banner timing: tasksError is cleared only AFTER a reconnect
        // attempt succeeds. A loop-top clear would blank the degraded banner at
        // the start of every retry — while the feed is still down. Attempt 1
        // fails; attempt 2 parks forever inside openTasks (dead network): the
        // marker from attempt 1 must still be visible.
        var opens = 0
        val feed = object : SessionFeed {
            override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = emptyFlow()
            override suspend fun sessionLog(sid: Sid, from: Long) = emptyList<LogEntry>()
            override suspend fun do_(host: String, command: JsonObject) {}
            override suspend fun admin(action: String, ship: String) {}
            override suspend fun devices() = emptyList<Device>()
            override suspend fun openTasks(): Flow<TaskUpdate> {
                opens++
                if (opens == 1) throw RuntimeException("tasks sse dropped")
                awaitCancellation() // attempt 2: hangs like a dead network
            }
        }
        val store = ReinsStore(feed, testDispatcher(), controller)

        store.connectTasks()
        advanceUntilIdle() // attempt 1 fails, backoff elapses, attempt 2 parks

        assertEquals(2, opens, "second attempt should be in flight")
        val err = store.tasksError.value
        assertTrue(
            err != null && "tasks sse dropped" in err,
            "banner must stay up while the reconnect attempt is still failing; got $err",
        )
        store.dispose()
    }

    @Test
    fun connectTasksClearsErrorOnSuccessfulReconnect() = runTest {
        // tasksError must be null after the store auto-reconnects, not stale from
        // the previous failed attempt.
        var opens = 0
        val taskFeed = MutableSharedFlow<TaskUpdate>(extraBufferCapacity = 64)
        val feed = object : SessionFeed {
            override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = emptyFlow()
            override suspend fun sessionLog(sid: Sid, from: Long) = emptyList<LogEntry>()
            override suspend fun do_(host: String, command: JsonObject) {}
            override suspend fun admin(action: String, ship: String) {}
            override suspend fun devices() = emptyList<Device>()
            override suspend fun openTasks(): Flow<TaskUpdate> {
                opens++
                if (opens == 1) return flow { throw RuntimeException("tasks sse dropped") }
                return taskFeed
            }
        }
        val store = ReinsStore(feed, testDispatcher(), controller)

        store.connectTasks()
        advanceUntilIdle()

        assertEquals(2, opens, "store should auto-reconnect after the drop")
        assertNull(store.tasksError.value, "tasksError should be null after a successful reconnect")
        store.dispose()
    }

    @Test
    fun setTickOptimisticallyUpdatesAndCallsFeed() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.setTick("~m30")
        advanceUntilIdle()
        assertEquals("~m30", store.taskHost.value?.tick)
        assertTrue("setTick(~m30)" in feed.calls, feed.calls.toString())
        store.dispose()
    }

    @Test
    fun refreshDispatchLoadsFromFeed() = runTest {
        val want = Dispatch(listOf(ProjectChoice("p", emptyList())), emptyList(), emptyList())
        val feed = object : FakeFeed() { override suspend fun dispatch() = want }
        val store = newStore(feed)
        store.refreshDispatch(); advanceUntilIdle()
        assertEquals(want, store.dispatch.value)
    }

    @Test
    fun startSessionPassesOpts() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.startSession("~fus", "claude-code", "/p", """{"account":"work"}"""); advanceUntilIdle()
        assertEquals("""{"account":"work"}""", feed.pokes.last()["opts"]!!.jsonPrimitive.content)
    }

    @Test
    fun aFailedSessionTheHarnessResumesIsFollowedAgainWithoutDuplicates() = runTest {
        var status = "running"
        val feed = object : FakeFeed() {
            override suspend fun sessions(): List<SessionSummary> =
                listOf(SessionSummary(sid, "~tyr", "claude-code", "/w", status, 2))
        }
        val store = newStore(feed)
        store.openExisting(sid)
        advanceUntilIdle()
        feed.feed.emit(SessionUpdate(sid, 0, output("before")))
        feed.feed.emit(SessionUpdate(sid, 1, SessionEvent.Status("failed", "lost on harness restart")))
        advanceUntilIdle()
        assertEquals("failed", store.sessions.value[sid]!!.status)
        assertEquals(0, feed.feed.subscriptionCount.value)
        // the restarted harness resumed it: the list says running again
        status = "running"
        store.refreshSessions()
        advanceUntilIdle()
        assertEquals(1, feed.feed.subscriptionCount.value)
        assertTrue("openSessionFrom(2)" in feed.calls)
        feed.feed.emit(SessionUpdate(sid, 2, SessionEvent.Status("running", "")))
        feed.feed.emit(SessionUpdate(sid, 3, SessionEvent.Output(OutputContent.Note("resumed after harness restart"))))
        advanceUntilIdle()
        val st = store.sessions.value[sid]!!
        assertEquals("running", st.status)
        assertEquals(listOf(0L, 1L, 2L, 3L), st.log.map { it.first })
        store.dispose()
    }

    @Test
    fun harnessLinesLeaveTheOpenPermissionPrompt() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.openExisting(sid)
        advanceUntilIdle()
        feed.feed.emit(SessionUpdate(sid, 0, SessionEvent.PermissionRequest("perm-1", "Edit", "{}")))
        // a quiet turn marked unknown, a board nudge echoed and queued: the
        // agent is still waiting, so the prompt stays (an Antigravity task
        // session lost its card this way)
        feed.feed.emit(SessionUpdate(sid, 1, SessionEvent.Output(OutputContent.Turn(null))))
        feed.feed.emit(SessionUpdate(sid, 2, SessionEvent.Output(OutputContent.User("status check"))))
        feed.feed.emit(SessionUpdate(sid, 3, SessionEvent.Output(OutputContent.Turn(true))))
        feed.feed.emit(SessionUpdate(sid, 4, SessionEvent.Output(OutputContent.Note("queued: sent when the running turn ends"))))
        feed.feed.emit(SessionUpdate(sid, 5, SessionEvent.Output(OutputContent.Mode("auto"))))
        // a peer review's note and card, written into the agent's log
        feed.feed.emit(SessionUpdate(sid, 6, SessionEvent.Output(OutputContent.Note("starting a review"))))
        feed.feed.emit(SessionUpdate(sid, 7, SessionEvent.Output(OutputContent.Review("rv1", "neon", null, 1, 3, "reviewing"))))
        advanceUntilIdle()
        assertEquals("perm-1", store.sessions.value[sid]!!.pendingPermission?.reqId)
        // the agent going on clears it
        feed.feed.emit(SessionUpdate(sid, 8, SessionEvent.Output(OutputContent.Text("done"))))
        advanceUntilIdle()
        assertNull(store.sessions.value[sid]!!.pendingPermission)
        store.dispose()
    }

    @Test
    fun aRestartClearsTheOpenPermissionPrompt() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.openExisting(sid)
        advanceUntilIdle()
        feed.feed.emit(SessionUpdate(sid, 0, SessionEvent.PermissionRequest("perm-1", "Bash", "{}")))
        advanceUntilIdle()
        assertEquals("perm-1", store.sessions.value[sid]!!.pendingPermission?.reqId)
        feed.feed.emit(SessionUpdate(sid, 1, SessionEvent.Status("orphaned", "harness disconnected")))
        advanceUntilIdle()
        assertEquals(null, store.sessions.value[sid]!!.pendingPermission)
        // and a resume note clears one that arrived in between
        feed.feed.emit(SessionUpdate(sid, 2, SessionEvent.PermissionRequest("perm-2", "Bash", "{}")))
        feed.feed.emit(SessionUpdate(sid, 3, SessionEvent.Output(OutputContent.Note("resumed after harness restart"))))
        advanceUntilIdle()
        assertEquals(null, store.sessions.value[sid]!!.pendingPermission)
        store.dispose()
    }

    @Test
    fun forgettingASessionDropsItHereAndAsksItsShip() = runTest {
        val other = Sid(controller, "0v8.yyyyy")
        val forgotten = MutableSharedFlow<List<Sid>>(extraBufferCapacity = 4)
        var finishedAsked: Int? = -1
        val feed = object : FakeFeed() {
            override suspend fun sessions(): List<SessionSummary> = listOf(
                SessionSummary(sid, "~tyr", "claude-code", "/w", "done", 2),
                SessionSummary(other, "~tyr", "claude-code", "/w", "failed", 2),
                SessionSummary(Sid(controller, "0v7.xxxxx"), "~tyr", "claude-code", "/w", "orphaned", 2),
            )
            override suspend fun openForgotten(): Flow<List<Sid>> = forgotten
            override suspend fun forgetFinished(olderThanDays: Int?) { finishedAsked = olderThanDays }
        }
        val store = newStore(feed)
        store.refreshSessions()
        store.connectForgotten()
        advanceUntilIdle()
        store.forget(sid, "~tyr")
        advanceUntilIdle()
        assertEquals(listOf(other, Sid(controller, "0v7.xxxxx")), store.summaries.value.map { it.sid })
        assertEquals(forgetSession(sid), feed.pokes.last())
        // another client cleared one: its fact drops it here too
        forgotten.emit(listOf(other))
        advanceUntilIdle()
        assertEquals(listOf(Sid(controller, "0v7.xxxxx")), store.summaries.value.map { it.sid })
        store.forgetFinished()
        advanceUntilIdle()
        assertEquals(null, finishedAsked)
        // an orphaned session may come back: it stays
        assertEquals(listOf("orphaned"), store.summaries.value.map { it.status })
        store.dispose()
    }

    @Test
    fun aDebouncedRunNowSaysToWait() = runTest {
        val feed = object : FakeFeed() {
            override suspend fun promptNow(id: String) {
                throw io.nisfeb.reins.reins.PokeRefused("[%leaf \"reins: just prompted\"]")
            }
        }
        val store = newStore(feed)
        store.runNow("0v1")
        advanceUntilIdle()
        assertEquals("Run now: just prompted; try again in a moment", store.problem.value)
        store.dispose()
    }

    // -- session handoff (F1) --

    private open class HandoffFeedBase : FakeFeed() {
        val sent = mutableListOf<Pair<String, JsonObject>>()
        override suspend fun do_(host: String, command: JsonObject) { super.do_(host, command); sent.add(host to command) }
        fun started(agent: String): Pair<String, JsonObject>? =
            sent.lastOrNull { it.second["action"]?.toString() == "\"start-session\"" && it.second["agentId"]?.toString() == "\"$agent\"" }
        fun sidOf(cmd: JsonObject): Sid {
            val o = cmd["sid"] as JsonObject
            return Sid(o["controller"].toString().trim('"'), o["key"].toString().trim('"'))
        }
    }
    private class HandoffFeed : HandoffFeedBase()

    private fun opts(cmd: JsonObject): JsonObject = Json.parseToJsonElement(cmd["opts"].toString().let { Json.decodeFromString<String>(it) }) as JsonObject

    @Test
    fun aHandoffBetweenAccountsOnOneMachineCopiesThenResumes() = runTest {
        val feed = HandoffFeed()
        val store = newStore(feed)
        store.handoff(HandoffRequest(sid, "~bus", "/w/p", "claude1", "personal/p", "opus", "plan",
            toHost = "~bus", toCwd = "/w/p", toAccount = "claude2", claudeSession = "cs-1"))
        runCurrent()   // not advanceUntilIdle: that would run out each step's timeout
        val (host, copy) = feed.started("handoff-copy")!!
        assertEquals("~bus", host)
        assertEquals("""{"fromAccount":"claude1","toAccount":"claude2","cwd":"/w/p","claudeSession":"cs-1"}""", opts(copy).toString())
        assertNull(feed.started("handoff-export"))
        feed.feed.emit(SessionUpdate(feed.sidOf(copy), 0, SessionEvent.Status("done", "copied 2 files")))
        runCurrent()   // not advanceUntilIdle: that would run out each step's timeout
        val (h2, start) = feed.started("claude-code")!!
        assertEquals("~bus", h2)
        val o = opts(start)
        assertEquals("\"cs-1\"", o["resume"].toString())
        assertEquals("\"claude2\"", o["account"].toString())
        assertEquals("\"handed off from ~bus/claude1\"", o["note"].toString())
        assertTrue(store.handoffProgress.value is HandoffProgress.Done)
        // the helper session is cleared
        assertTrue(feed.sent.any { it.second["action"]?.toString() == "\"forget-session\"" })
        store.dispose()
    }

    @Test
    fun aHandoffToAnotherMachineSendsTheTranscriptInOrder() = runTest {
        val feed = HandoffFeed()
        val store = newStore(feed)
        store.handoff(HandoffRequest(sid, "~bus", "/w/a/p", "claude1", "personal/p", null, null,
            toHost = "~nec", toCwd = "/home/n/p", toAccount = "claude1", claudeSession = "cs-1"))
        runCurrent()   // not advanceUntilIdle: that would run out each step's timeout
        val (h1, export) = feed.started("handoff-export")!!
        assertEquals("~bus", h1)
        val ex = feed.sidOf(export)
        feed.feed.emit(SessionUpdate(ex, 0, SessionEvent.Output(OutputContent.Raw("""{"handoffChunk":{"i":0,"n":2,"data":"AAA"}}"""))))
        feed.feed.emit(SessionUpdate(ex, 1, SessionEvent.Output(OutputContent.Raw("""{"handoffChunk":{"i":1,"n":2,"data":"BBB"}}"""))))
        feed.feed.emit(SessionUpdate(ex, 2, SessionEvent.Output(OutputContent.Raw("""{"handoffReady":{"n":2,"sha256":"abc","bytes":6}}"""))))
        feed.feed.emit(SessionUpdate(ex, 3, SessionEvent.Status("done", "")))
        runCurrent()   // not advanceUntilIdle: that would run out each step's timeout
        val (h2, import) = feed.started("handoff-import")!!
        assertEquals("~nec", h2)
        assertEquals("""{"account":"claude1","cwd":"/home/n/p","srcCwd":"/w/a/p","claudeSession":"cs-1","n":2,"sha256":"abc"}""", opts(import).toString())
        val im = feed.sidOf(import)
        feed.feed.emit(SessionUpdate(im, 0, SessionEvent.Status("running", "waiting for 2 chunks")))
        runCurrent()   // not advanceUntilIdle: that would run out each step's timeout
        val turns = feed.sent.filter { it.second["action"]?.toString() == "\"send-turn\"" }
        assertEquals(listOf("~nec" to "\"AAA\"", "~nec" to "\"BBB\""), turns.map { it.first to it.second["text"].toString() })
        feed.feed.emit(SessionUpdate(im, 1, SessionEvent.Status("done", "wrote 2 files")))
        runCurrent()   // not advanceUntilIdle: that would run out each step's timeout
        val (h3, start) = feed.started("claude-code")!!
        assertEquals("~nec", h3)
        assertEquals("\"/home/n/p\"", start["cwd"].toString())
        assertEquals("\"handed off from ~bus/claude1\"", opts(start)["note"].toString())
        store.dispose()
    }

    @Test
    fun aFailedStepStopsTheHandoffAndSaysWhy() = runTest {
        val feed = HandoffFeed()
        val store = newStore(feed)
        store.handoff(HandoffRequest(sid, "~bus", "/w/a/p", "claude1", null, null, null,
            toHost = "~nec", toCwd = "/home/n/p", toAccount = "claude1", claudeSession = "cs-1"))
        runCurrent()   // not advanceUntilIdle: that would run out each step's timeout
        val ex = feed.sidOf(feed.started("handoff-export")!!.second)
        feed.feed.emit(SessionUpdate(ex, 0, SessionEvent.Status("failed", "no transcript /x")))
        runCurrent()   // not advanceUntilIdle: that would run out each step's timeout
        assertEquals(HandoffProgress.Failed("reading the transcript on ~bus: no transcript /x", stopped = false), store.handoffProgress.value)
        assertNull(feed.started("handoff-import"))
        assertNull(feed.started("claude-code"))
        // the failed helper is cleared too: its log holds the transcript
        assertTrue(feed.sent.any { it.second["action"]?.toString() == "\"forget-session\"" })
        store.dispose()
    }

    @Test
    fun aFailureAfterStoppingTheSessionSaysSoAndClearsLiveHelpers() = runTest {
        val feed = HandoffFeed()
        val store = newStore(feed)
        // the session runs
        store.openExisting(sid)
        runCurrent()
        feed.feed.emit(SessionUpdate(sid, 0, SessionEvent.Status("running", "")))
        runCurrent()
        store.handoff(HandoffRequest(sid, "~bus", "/w/a/p", "claude1", "personal/p", null, null,
            toHost = "~nec", toCwd = "/home/n/p", toAccount = "claude1", claudeSession = "cs-1"))
        runCurrent()
        assertTrue(feed.sent.any { it.second["action"]?.toString() == "\"end-session\"" })
        feed.feed.emit(SessionUpdate(sid, 1, SessionEvent.Status("killed", "")))
        runCurrent()
        val ex = feed.sidOf(feed.started("handoff-export")!!.second)
        feed.feed.emit(SessionUpdate(ex, 0, SessionEvent.Output(OutputContent.Raw("""{"handoffChunk":{"i":0,"n":1,"data":"AAA"}}"""))))
        feed.feed.emit(SessionUpdate(ex, 1, SessionEvent.Output(OutputContent.Raw("""{"handoffReady":{"n":1,"sha256":"abc","bytes":3}}"""))))
        feed.feed.emit(SessionUpdate(ex, 2, SessionEvent.Status("done", "")))
        runCurrent()
        val im = feed.sidOf(feed.started("handoff-import")!!.second)
        feed.feed.emit(SessionUpdate(im, 0, SessionEvent.Status("failed", "project missing on this machine: /home/n/p")))
        runCurrent()
        val p = store.handoffProgress.value as HandoffProgress.Failed
        assertTrue(p.stopped)
        assertTrue("stopped" in p.text, p.text)
        // both helpers (export done, import failed) are forgotten
        assertEquals(2, feed.sent.count { it.second["action"]?.toString() == "\"forget-session\"" })
        store.dispose()
    }

    @Test
    fun aHelperWhoseStartIsRefusedIsStillCleared() = runTest {
        val feed = object : HandoffFeedBase() {
            override suspend fun do_(host: String, command: JsonObject) {
                super.do_(host, command)
                if (command["agentId"]?.toString() == "\"handoff-export\"") throw io.nisfeb.reins.reins.PokeRefused("no such agent")
            }
        }
        val store = newStore(feed)
        store.handoff(HandoffRequest(sid, "~bus", "/w/a/p", "claude1", null, null, null,
            toHost = "~nec", toCwd = "/home/n/p", toAccount = "claude1", claudeSession = "cs-1"))
        runCurrent()
        val ex = feed.sidOf(feed.started("handoff-export")!!.second)
        advanceTimeBy(131_000)   // past the step timeout and the clean-up wait
        runCurrent()
        assertTrue(store.handoffProgress.value is HandoffProgress.Failed)
        assertTrue(feed.sent.any { it.second["action"]?.toString() == "\"forget-session\"" &&
            (it.second["sid"] as JsonObject)["key"].toString() == "\"${ex.key}\"" })
        store.dispose()
    }

    // -- session move --

    private val moveReq = io.nisfeb.reins.reins.MoveRequest(sid, "~bus", "/w/a/p", "claude1", "personal/p", "opus", "plan",
        toHost = "~nec", toAccount = "claude2", claudeSession = "cs-1")
    private fun raw(s: String) = SessionEvent.Output(OutputContent.Raw(s))
    private val preflightOut = raw("""{"movePreflight":{"cwd":"/w/a/p","claudeSession":"cs-1","account":"claude1","live":true,"fresh":false,"remote":"/r.git","branch":"master","head":"h","dirty":true,"push":false,"ahead":0,"untracked":{"count":1,"first":["notes.txt"]},"transcript":{"bytes":6,"files":1}}}""")
    private val carriedOut = raw("""{"moveCarried":{"work":{"url":"/r.git","branch":"master","head":"h","tree":"t","root":"personal","rel":"p","prefix":"","key":"0v3.abcde.fghij","temp":{"branch":"reins/move/0v3abcdefghij","commit":"c"}},"pushed":false}}""")
    private fun turnsTo(feed: HandoffFeedBase, host: String) =
        feed.sent.filter { it.first == host && it.second["action"]?.toString() == "\"send-turn\"" }.map { it.second["text"].toString().trim('"') }
    private fun actions(feed: HandoffFeedBase, action: String) = feed.sent.filter { it.second["action"]?.toString() == "\"$action\"" }

    /** A move up to the export's transcript header: the look confirmed, the work carried. */
    private suspend fun kotlinx.coroutines.test.TestScope.movedToTranscript(feed: HandoffFeedBase, store: ReinsStore, n: Int, window: Int): Sid {
        store.move(moveReq)
        runCurrent()
        val ex = feed.sidOf(feed.started("handoff-move-export")!!.second)
        feed.feed.emit(SessionUpdate(ex, 0, SessionEvent.Status("running", "ready to move")))
        feed.feed.emit(SessionUpdate(ex, 1, preflightOut))
        runCurrent()
        store.confirmMove(true)
        runCurrent()
        feed.feed.emit(SessionUpdate(ex, 2, carriedOut))
        feed.feed.emit(SessionUpdate(ex, 3, raw("""{"moveTranscript":{"n":$n,"sha256":"abc","bytes":6,"window":$window,"claudeSession":"cs-1","srcCwd":"/w/a/p"}}""")))
        runCurrent()
        return ex
    }

    @Test
    fun aMoveLooksConfirmsCarriesAndEndsTheSourceOnlyOnceTheTargetIsUp() = runTest {
        val feed = HandoffFeed()
        val store = newStore(feed)
        store.move(moveReq)
        runCurrent()
        val (h1, export) = feed.started("handoff-move-export")!!
        assertEquals("~bus", h1)
        assertEquals("""{"of":{"controller":"~zod","key":"0v3.abcde.fghij"},"cwd":"/w/a/p","account":"claude1","claudeSession":"cs-1"}""", opts(export).toString())
        val ex = feed.sidOf(export)
        feed.feed.emit(SessionUpdate(ex, 0, preflightOut))
        runCurrent()
        // the look waits for the user: nothing is pushed yet
        val look = store.moveProgress.value as io.nisfeb.reins.reins.MoveProgress.Confirm
        assertEquals(listOf("notes.txt"), look.preflight.untrackedFirst)
        assertEquals(emptyList(), turnsTo(feed, "~bus"))
        store.confirmMove(true)
        runCurrent()
        assertEquals(listOf("go"), turnsTo(feed, "~bus"))
        feed.feed.emit(SessionUpdate(ex, 1, carriedOut))
        feed.feed.emit(SessionUpdate(ex, 2, raw("""{"moveTranscript":{"n":2,"sha256":"abc","bytes":6,"window":1,"claudeSession":"cs-1","srcCwd":"/w/a/p"}}""")))
        feed.feed.emit(SessionUpdate(ex, 3, raw("""{"handoffChunk":{"i":0,"n":2,"data":"AAA"}}""")))
        runCurrent()
        val (h2, import) = feed.started("handoff-move-import")!!
        assertEquals("~nec", h2)
        assertEquals("claude2", opts(import)["account"].toString().trim('"'))
        assertEquals("""{"url":"/r.git","branch":"master","head":"h","tree":"t","root":"personal","rel":"p","prefix":"","key":"0v3.abcde.fghij","temp":{"branch":"reins/move/0v3abcdefghij","commit":"c"}}""", opts(import)["work"].toString())
        val im = feed.sidOf(import)
        // no chunk goes before the project is ready there
        assertEquals(emptyList(), turnsTo(feed, "~nec"))
        feed.feed.emit(SessionUpdate(im, 0, raw("""{"movePrepared":{"cwd":"/home/n/p-move-3abcdefg","top":"/home/n/p","how":"worktree","branch":"move/3abcdefg","restored":true,"note":"in a new worktree"}}""")))
        runCurrent()
        // the first chunk goes on, is dropped from the log here, and the next window is asked for
        assertEquals(listOf("AAA"), turnsTo(feed, "~nec"))
        assertEquals(listOf("go", "more"), turnsTo(feed, "~bus"))
        assertTrue(store.sessions.value[ex]!!.log.none { (_, e) -> ((e as? SessionEvent.Output)?.content as? OutputContent.Raw)?.json?.contains("AAA") == true })
        feed.feed.emit(SessionUpdate(ex, 4, raw("""{"handoffChunk":{"i":1,"n":2,"data":"BBB"}}""")))
        runCurrent()
        assertEquals(listOf("AAA", "BBB"), turnsTo(feed, "~nec"))
        assertNull(feed.started("claude-code"))
        feed.feed.emit(SessionUpdate(im, 1, SessionEvent.Status("done", "wrote 1 files")))
        runCurrent()
        val (h3, start) = feed.started("claude-code")!!
        assertEquals("~nec", h3)
        assertEquals("\"/home/n/p-move-3abcdefg\"", start["cwd"].toString())
        val o = opts(start)
        assertEquals(listOf("\"cs-1\"", "\"claude2\"", "true"), listOf(o["resume"].toString(), o["account"].toString(), o["sayReady"].toString()))
        assertTrue("moved from ~bus/claude1: in a new worktree" in o["note"].toString())
        assertTrue("/w/a/p is now at /home/n/p-move-3abcdefg" in o["preamble"].toString())
        val new = feed.sidOf(start)
        // started is not up: the source is not told yet
        feed.feed.emit(SessionUpdate(new, 0, SessionEvent.Status("running", "")))
        runCurrent()
        assertEquals(listOf("go", "more"), turnsTo(feed, "~bus"))
        feed.feed.emit(SessionUpdate(new, 1, SessionEvent.Status("running", "ready")))
        runCurrent()
        assertEquals(listOf("go", "more", "done"), turnsTo(feed, "~bus"))
        feed.feed.emit(SessionUpdate(ex, 5, SessionEvent.Status("done", "moved; the session here is closed")))
        runCurrent()
        assertEquals(io.nisfeb.reins.reins.MoveProgress.Done(new, "~nec", "in a new worktree"), store.moveProgress.value)
        // the session that came up is never ended, and both helpers are cleared
        assertEquals(emptyList(), actions(feed, "end-session").filter { feed.sidOf(it.second) == new })
        assertEquals(2, actions(feed, "forget-session").size)
        store.dispose()
    }

    @Test
    fun aMoveTheUserStopsAtTheLookPushesNothing() = runTest {
        val feed = HandoffFeed()
        val store = newStore(feed)
        store.move(moveReq)
        runCurrent()
        val ex = feed.sidOf(feed.started("handoff-move-export")!!.second)
        feed.feed.emit(SessionUpdate(ex, 0, preflightOut))
        runCurrent()
        store.confirmMove(false)
        runCurrent()
        assertEquals(listOf("abort"), turnsTo(feed, "~bus"))
        feed.feed.emit(SessionUpdate(ex, 1, SessionEvent.Status("failed", "the move was stopped; the session here is as it was")))
        runCurrent()
        assertNull(store.moveProgress.value)
        assertNull(feed.started("handoff-move-import"))
        store.dispose()
    }

    @Test
    fun aRefusedMoveSaysWhyAndOffersTheHandoff() = runTest {
        val feed = HandoffFeed()
        val store = newStore(feed)
        store.move(moveReq)
        runCurrent()
        val ex = feed.sidOf(feed.started("handoff-move-export")!!.second)
        feed.feed.emit(SessionUpdate(ex, 0, raw("""{"moveRefused":{"reason":"no-remote"}}""")))
        feed.feed.emit(SessionUpdate(ex, 1, SessionEvent.Status("failed", "the project has no git remote to carry its work through")))
        runCurrent()
        val f = store.moveProgress.value as io.nisfeb.reins.reins.MoveProgress.Failed
        assertEquals(io.nisfeb.reins.reins.MoveOffer.Handoff, f.offer)
        assertTrue("no git remote" in f.text, f.text)
        assertEquals(emptyList(), turnsTo(feed, "~bus"))   // it ended by itself: nothing to stop
        store.dispose()
    }

    @Test
    fun aTargetThatCannotPrepareStopsTheSourceAndKeepsTheBranchOnlyForAMismatch() = runTest {
        for ((out, abort) in listOf("""{"moveFailed":{"reason":"no-root"}}""" to "abort",
            """{"moveFailed":{"reason":"restore-mismatch","cwd":"/x","tempLeft":"reins/move/0v3abcdefghij"}}""" to "abort keep")) {
            val feed = HandoffFeed()
            val store = newStore(feed)
            val ex = movedToTranscript(feed, store, n = 1, window = 8)
            val im = feed.sidOf(feed.started("handoff-move-import")!!.second)
            feed.feed.emit(SessionUpdate(im, 0, raw(out)))
            feed.feed.emit(SessionUpdate(im, 1, SessionEvent.Status("failed", "it could not be made ready")))
            runCurrent()
            assertEquals(listOf("go", abort), turnsTo(feed, "~bus"))
            feed.feed.emit(SessionUpdate(ex, 4, SessionEvent.Status("failed", "the move was stopped")))
            runCurrent()
            val f = store.moveProgress.value as io.nisfeb.reins.reins.MoveProgress.Failed
            assertEquals("getting the project ready on ~nec: it could not be made ready", f.text)
            assertNull(feed.started("claude-code"))
            assertEquals(emptyList(), turnsTo(feed, "~nec"))
            store.dispose()
        }
    }

    @Test
    fun aTargetSessionThatNeverComesUpIsEndedAndTheSourceKept() = runTest {
        val feed = HandoffFeed()
        val store = newStore(feed)
        val ex = movedToTranscript(feed, store, n = 1, window = 8)
        feed.feed.emit(SessionUpdate(ex, 4, raw("""{"handoffChunk":{"i":0,"n":1,"data":"AAA"}}""")))
        val im = feed.sidOf(feed.started("handoff-move-import")!!.second)
        feed.feed.emit(SessionUpdate(im, 0, raw("""{"movePrepared":{"cwd":"/home/n/p","top":"/home/n/p","how":"clone","branch":"master","restored":true,"note":"cloned"}}""")))
        runCurrent()
        feed.feed.emit(SessionUpdate(im, 1, SessionEvent.Status("done", "")))
        runCurrent()
        val new = feed.sidOf(feed.started("claude-code")!!.second)
        feed.feed.emit(SessionUpdate(new, 0, SessionEvent.Status("running", "")))
        feed.feed.emit(SessionUpdate(new, 1, SessionEvent.Status("failed", "No conversation found with session ID: cs-1")))
        runCurrent()
        // never told done: told to stop, so the session there goes on as it was
        assertEquals(listOf("go", "abort"), turnsTo(feed, "~bus"))
        feed.feed.emit(SessionUpdate(ex, 5, SessionEvent.Status("failed", "the move was stopped")))
        runCurrent()
        val f = store.moveProgress.value as io.nisfeb.reins.reins.MoveProgress.Failed
        assertEquals("starting it on ~nec: No conversation found with session ID: cs-1", f.text)
        store.dispose()
    }

    @Test
    fun movesInAListRunOneAfterAnotherAndGoAtOnceWithNothingUntracked() = runTest {
        val feed = HandoffFeed()
        val store = newStore(feed)
        val second = moveReq.copy(sid = Sid(controller, "0v4.second"), title = "second")
        store.moveAll(listOf(moveReq.copy(title = "first"), second))
        runCurrent()
        assertEquals(1, actions(feed, "start-session").size)   // one at a time
        val ex1 = feed.sidOf(feed.started("handoff-move-export")!!.second)
        // nothing untracked: it goes without asking
        feed.feed.emit(SessionUpdate(ex1, 0, raw("""{"movePreflight":{"cwd":"/w/a/p","claudeSession":"cs-1","live":true,"remote":"/r.git","branch":"master","dirty":false,"push":false,"untracked":{"count":0,"first":[]},"transcript":{"bytes":6,"files":1}}}""")))
        runCurrent()
        assertEquals(listOf("go"), turnsTo(feed, "~bus"))
        feed.feed.emit(SessionUpdate(ex1, 1, SessionEvent.Status("failed", "pushing master to origin failed")))
        runCurrent()
        // the first failed and stays as it was; the second starts, and with a file to carry it asks
        val rows = store.moveRows.value
        assertTrue((rows[0].state as io.nisfeb.reins.reins.MoveProgress.Failed).text.endsWith("pushing master to origin failed"))
        val ex2 = feed.sidOf(feed.started("handoff-move-export")!!.second)
        assertTrue(ex2 != ex1)
        assertEquals("0v4.second", ((opts(feed.started("handoff-move-export")!!.second)["of"] as JsonObject)["key"]).toString().trim('"'))
        feed.feed.emit(SessionUpdate(ex2, 0, preflightOut))
        runCurrent()
        assertTrue(store.moveRows.value[1].state is io.nisfeb.reins.reins.MoveProgress.Confirm)
        store.confirmMove(false)
        runCurrent()
        feed.feed.emit(SessionUpdate(ex2, 1, SessionEvent.Status("failed", "the move was stopped")))
        runCurrent()
        assertEquals(io.nisfeb.reins.reins.MoveProgress.Failed("skipped"), store.moveRows.value[1].state)
        assertEquals("0 of 2 moved, 2 failed", io.nisfeb.reins.reins.moveRowsSummary(store.moveRows.value))
        store.dispose()
    }

    @Test
    fun aMachinesInventoryIsRefreshedAtMostOnceAMinute() = runTest {
        var now = 1_000_000L
        val asked = mutableListOf<String?>()
        val feed = object : FakeFeed() {
            override suspend fun inventory(ship: String?): Pair<String, List<io.nisfeb.reins.reins.AgentDesc>> { asked.add(ship); return "up" to emptyList() }
        }
        val store = ReinsStore(feed, testDispatcher(), controller, clock = { now })
        store.refreshInventoryIfStale("~nec"); advanceUntilIdle()
        store.refreshInventoryIfStale("~nec"); advanceUntilIdle()
        store.refreshInventoryIfStale("~bus"); advanceUntilIdle()
        assertEquals(listOf<String?>("~nec", "~bus"), asked)
        now += 61_000
        store.refreshInventoryIfStale("~nec"); advanceUntilIdle()
        assertEquals(listOf<String?>("~nec", "~bus", "~nec"), asked)
        store.dispose()
    }

    @Test
    fun aLogTheShipHasTrimmedStartsAtItsOldestEntry() = runTest {
        val feed = FakeFeed()
        // a shell session: the ship keeps only entries from seq 50 on
        feed.logResponse = { from -> (maxOf(from, 50L)..52L).map { LogEntry(it, output("e$it")) } }
        val store = newStore(feed)
        store.startSession("~bus", "shell", "/tmp")
        advanceUntilIdle()
        feed.feed.emit(SessionUpdate(sid, 53L, output("e53")))
        advanceUntilIdle()
        val st = store.sessions.value[sid]!!
        assertEquals((50L..53L).toList(), st.log.map { it.first })
        assertNull(st.error)
        store.dispose()
    }

    @Test
    fun aRefusedRemoteDesignationIsShownAfterTheSet() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.setTaskHost("~dux")
        runCurrent()
        // the remote's answer comes later; the ship then reports it
        feed.taskHostResponse = TaskHost("~dux", "~m30", problems = listOf("~dux refused to be the task host (an older desk?): no mark"),
            unmoved = listOf("ship it → ~dux: the new host refused to host"))
        advanceTimeBy(6_000); runCurrent()
        assertEquals("~dux", store.taskHost.value?.host)          // the set stands
        assertEquals(1, store.taskHost.value?.unmoved?.size)
        assertTrue(store.problem.value.orEmpty().contains("refused to be the task host"), store.problem.value)
        store.dispose()
    }

    @Test
    fun aRefusedAnswerBringsThePromptBack() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val feed = object : FakeFeed() {
            override suspend fun do_(host: String, command: JsonObject) {
                gate.await()
                throw io.nisfeb.reins.reins.PokeRefused("nope")
            }
        }
        val store = newStore(feed)
        store.openExisting(sid)
        advanceUntilIdle()
        val ask = SessionEvent.PermissionRequest("r1", "Bash", "{}")
        feed.feed.emit(SessionUpdate(sid, 0, ask))
        advanceUntilIdle()
        store.answerPermission(sid, "r1", "~bus", true)
        assertNull(store.sessions.value[sid]!!.pendingPermission, "cleared at once")
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(ask, store.sessions.value[sid]!!.pendingPermission, "back to be answered again")
        assertTrue(store.sessions.value[sid]!!.error != null)
        store.dispose()
    }

    @Test
    fun aRefusedAnswerStaysClearedOnceTheSessionMovedOn() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val feed = object : FakeFeed() {
            override suspend fun do_(host: String, command: JsonObject) {
                gate.await()
                throw io.nisfeb.reins.reins.PokeRefused("nope")
            }
        }
        val store = newStore(feed)
        store.openExisting(sid)
        advanceUntilIdle()
        feed.feed.emit(SessionUpdate(sid, 0, SessionEvent.PermissionRequest("r1", "Bash", "{}")))
        advanceUntilIdle()
        store.answerPermission(sid, "r1", "~bus", true)
        // answered elsewhere: the agent went on
        feed.feed.emit(SessionUpdate(sid, 1, output("went on")))
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()
        assertNull(store.sessions.value[sid]!!.pendingPermission)
        store.dispose()
    }

    /** A session [sid] waiting on prompt r1 whose answer goes unacked; the ship's log holds [logged]. */
    private suspend fun TestScope.unackedAnswer(logged: List<LogEntry>): ReinsStore {
        val feed = object : FakeFeed() {
            override suspend fun do_(host: String, command: JsonObject) {
                throw io.nisfeb.reins.reins.PokeUnconfirmed("no ack")
            }
        }
        val store = ReinsStore(feed, testDispatcher(), controller, confirmDelaysMs = listOf(1, 1))
        store.openExisting(sid)
        advanceUntilIdle()
        feed.feed.emit(SessionUpdate(sid, 0, SessionEvent.PermissionRequest("r1", "Bash", "{}")))
        advanceUntilIdle()
        feed.logResponse = { from -> logged.filter { it.seq >= from } }
        store.answerPermission(sid, "r1", "~bus", true)
        advanceUntilIdle()
        return store
    }

    @Test
    fun anUnackedAnswerTheLogShowsLandedStaysCleared() = runTest {
        val store = unackedAnswer(listOf(LogEntry(0, SessionEvent.PermissionRequest("r1", "Bash", "{}")), LogEntry(1, output("ran"))))
        assertNull(store.sessions.value[sid]!!.pendingPermission, "not asked again")
        assertNull(store.sessions.value[sid]!!.error)
        store.dispose()
    }

    @Test
    fun anUnackedAnswerTheLogShowsPendingComesBack() = runTest {
        val store = unackedAnswer(listOf(LogEntry(0, SessionEvent.PermissionRequest("r1", "Bash", "{}"))))
        assertEquals("r1", store.sessions.value[sid]!!.pendingPermission?.reqId)
        assertTrue(store.sessions.value[sid]!!.error.orEmpty().contains("unconfirmed"))
        store.dispose()
    }

    @Test
    fun anUnackedAnswerFollowedOnlyByAnotherPromptIsUnconfirmed() = runTest {
        // a parallel tool call asks next: that settles nothing about r1
        val store = unackedAnswer(listOf(
            LogEntry(0, SessionEvent.PermissionRequest("r1", "Bash", "{}")),
            LogEntry(1, SessionEvent.PermissionRequest("r2", "Edit", "{}")),
        ))
        assertTrue(store.sessions.value[sid]!!.error.orEmpty().contains("unconfirmed"), "${store.sessions.value[sid]}")
        store.dispose()
    }

    @Test
    fun anUnconfirmedStartIsRetriedOnceHoweverOftenItIsTapped() = runTest {
        var starts = 0
        val feed = object : FakeFeed() {
            override suspend fun do_(host: String, command: JsonObject) {
                starts++
                throw io.nisfeb.reins.reins.PokeUnconfirmed("no ack")
            }
        }
        val store = ReinsStore(feed, testDispatcher(), controller, confirmDelaysMs = listOf(1))
        val s = store.startSession("~bus", "claude-code", "/tmp")
        advanceUntilIdle()
        assertTrue(store.sessions.value[s]!!.startUnconfirmed)
        assertEquals(1, starts)
        store.retryStart(s)
        store.retryStart(s)
        advanceUntilIdle()
        assertEquals(2, starts, "one retry, not two")
        store.dispose()
    }

    @Test
    fun forgettingAFollowedSessionUnsubscribesAndStartsItAfresh() = runTest {
        val feed = FakeFeed()
        val store = newStore(feed)
        store.openExisting(sid)
        advanceUntilIdle()
        feed.feed.emit(SessionUpdate(sid, 0, output("a")))
        feed.feed.emit(SessionUpdate(sid, 1, output("b")))
        advanceUntilIdle()
        store.forget(sid, "~tyr")
        advanceUntilIdle()
        assertTrue("closeSession" in feed.calls, "the cancelled follow still unsubscribes")
        assertEquals(0, feed.feed.subscriptionCount.value)
        // nothing of it is kept: opened again, it starts from the top (scry before subscribe)
        feed.calls.clear()
        store.openExisting(sid)
        advanceUntilIdle()
        assertEquals(listOf("sessionLog(0)", "openSession"), feed.calls.filter { it.startsWith("open") || it.startsWith("sessionLog") })
        store.dispose()
    }

    @Test
    fun aRefusedFeedIsNotFollowedAgainWhileListed() = runTest {
        var opens = 0
        var listed = true
        val feed = object : FakeFeed() {
            override suspend fun openSession(sid: Sid): Flow<SessionUpdate> {
                opens++
                return flow { throw SubscribeRefused("no such session") }
            }
            override suspend fun openSessionFrom(sid: Sid, from: Long): Flow<SessionUpdate> =
                flow { throw SubscribeRefused("no /from path") }
            override suspend fun sessions(): List<SessionSummary> =
                if (listed) listOf(SessionSummary(sid, "~tyr", "echo", "/w", "running", 2)) else emptyList()
        }
        val store = newStore(feed)
        repeat(3) { store.refreshSessions(); advanceUntilIdle() }
        assertEquals(1, opens, "refused once, not asked again on each refresh")
        // gone from the list and back: asked afresh
        listed = false
        store.refreshSessions(); advanceUntilIdle()
        listed = true
        store.refreshSessions(); advanceUntilIdle()
        assertEquals(2, opens)
        store.dispose()
    }

    @Test
    fun aRefusedBasePathStopsTheFollowAndSaysSo() = runTest {
        var opens = 0
        val feed = object : FakeFeed() {
            override suspend fun openSession(sid: Sid): Flow<SessionUpdate> {
                opens++
                return flow { throw SubscribeRefused("no such session") }
            }
        }
        val store = newStore(feed)
        store.openExisting(sid)
        advanceTimeBy(300_000); runCurrent()
        assertEquals(1, opens, "no retry loop on a refusal")
        val st = store.sessions.value[sid]!!
        assertTrue(st.error.orEmpty().contains("refused"), st.error)
        assertEquals(false, st.reconnecting)
        store.dispose()
    }

    @Test
    fun aLongSessionKeepsOnlyItsNewestEventsAndItsClaudeSession() = runTest {
        val feed = FakeFeed()
        val store = ReinsStore(feed, testDispatcher(), controller, maxLog = 10)
        store.openExisting(sid)
        advanceUntilIdle()
        val init = SessionEvent.Output(OutputContent.Raw("""{"claudeSession":"c-1"}"""))
        feed.feed.emit(SessionUpdate(sid, 0, init))
        for (i in 1L..40L) feed.feed.emit(SessionUpdate(sid, i, output("e$i")))
        advanceUntilIdle()
        val log = store.sessions.value[sid]!!.log
        assertTrue(log.size <= 11 + 1, "bounded: ${log.size}")
        assertEquals(40L, log.last().first)
        assertEquals(0L, log.first().first, "the Claude session id is kept")
        assertEquals("c-1", io.nisfeb.reins.reins.claudeSessionId(log))
        // seq bookkeeping is untouched: the next fact still lands, a replay does not
        feed.feed.emit(SessionUpdate(sid, 5, output("old")))
        feed.feed.emit(SessionUpdate(sid, 41, output("e41")))
        advanceUntilIdle()
        assertEquals(41L, store.sessions.value[sid]!!.log.last().first)
        assertTrue(feed.calls.none { it.startsWith("sessionLog(") && it != "sessionLog(0)" }, "${feed.calls}")
        store.dispose()
    }

    @Test
    fun aLongAcpSessionKeepsTheIdItsRestartResumes() = runTest {
        val feed = FakeFeed()
        val store = ReinsStore(feed, testDispatcher(), controller, maxLog = 10)
        store.openExisting(sid)
        advanceUntilIdle()
        feed.feed.emit(SessionUpdate(sid, 0, SessionEvent.Output(OutputContent.Raw("""{"acpSession":"a-1"}"""))))
        for (i in 1L..40L) feed.feed.emit(SessionUpdate(sid, i, output("e$i")))
        advanceUntilIdle()
        val log = store.sessions.value[sid]!!.log
        assertEquals("a-1", io.nisfeb.reins.reins.loggedSessionId(log, "acpSession"))
        assertEquals("a-1", store.resumeIdOf(sid, "antigravity"))
        assertEquals(null, store.resumeIdOf(sid, "shell"))
        store.dispose()
    }

    @Test
    fun aTrimKeepsTheSlashCommandsUsageTurnAndStatus() = runTest {
        val feed = FakeFeed()
        val store = ReinsStore(feed, testDispatcher(), controller, maxLog = 10)
        store.openExisting(sid)
        advanceUntilIdle()
        fun out(c: OutputContent) = SessionEvent.Output(c)
        feed.feed.emit(SessionUpdate(sid, 0, SessionEvent.Status("running", "started")))
        feed.feed.emit(SessionUpdate(sid, 1, out(OutputContent.Commands(listOf(
            io.nisfeb.reins.reins.SessionCommand("review", "review a PR"),
            io.nisfeb.reins.reins.SessionCommand("init", "write CLAUDE.md"))))))
        feed.feed.emit(SessionUpdate(sid, 2, out(OutputContent.Commands(listOf(
            io.nisfeb.reins.reins.SessionCommand("review"), io.nisfeb.reins.reins.SessionCommand("new"))))))
        feed.feed.emit(SessionUpdate(sid, 3, out(OutputContent.Turn(true))))
        var seq = 4L
        repeat(30) { i ->
            feed.feed.emit(SessionUpdate(sid, seq++, out(OutputContent.Usage(100, 10, 1, 0.25))))
            feed.feed.emit(SessionUpdate(sid, seq++, output("e$i")))
        }
        advanceUntilIdle()
        val log = store.sessions.value[sid]!!.log
        assertTrue(log.size <= 11 + 5, "bounded: ${log.size}")
        assertEquals(io.nisfeb.reins.reins.UsageTotals(30 * 111L, 7.5), io.nisfeb.reins.reins.sessionUsage(log))
        assertEquals(listOf("review" to "review a PR", "new" to ""),
            io.nisfeb.reins.ui.sessionCommands(log).map { it.name to it.description })
        assertEquals(io.nisfeb.reins.reins.TurnState.Working, io.nisfeb.reins.reins.turnState(log))
        assertEquals("started", log.lastOrNull { it.second is SessionEvent.Status }
            ?.let { (it.second as SessionEvent.Status).detail })
        // another round of trims folds the carried totals in again
        repeat(30) { feed.feed.emit(SessionUpdate(sid, seq++, out(OutputContent.Usage(1, 0, 0, null)))) }
        advanceUntilIdle()
        assertEquals(30 * 111L + 30, io.nisfeb.reins.reins.sessionUsage(store.sessions.value[sid]!!.log)!!.tokens)
        store.dispose()
    }

    @Test
    fun aBackfillThatGivesUpGoesToTheErrorLog() = runTest {
        val feed = FakeFeed() // the log never has the hole
        val errors = mutableListOf<Throwable>()
        val store = ReinsStore(feed, testDispatcher(), controller, onError = { errors += it })
        store.openExisting(sid)
        advanceUntilIdle()
        feed.feed.emit(SessionUpdate(sid, 5, output("after a gap")))
        advanceUntilIdle()
        assertTrue(store.sessions.value[sid]!!.error.orEmpty().contains("backfill gave up"))
        assertTrue(errors.any { "stalled" in it.message.orEmpty() }, "$errors")
        store.dispose()
    }

    @Test
    fun openingALongSessionScriesHistoryBeforeSubscribingAndStaysQuiet() = runTest {
        val feed = FakeFeed()
        // trimmed long-running session: oldest kept entry is seq 1000
        feed.logResponse = { from ->
            listOf(
                LogEntry(1000, SessionEvent.Status("running", "")),
                LogEntry(1001, SessionEvent.Output(OutputContent.Text("earlier reply"))),
                LogEntry(1002, SessionEvent.PermissionRequest("old-perm", "Bash", "{}")),
                LogEntry(1003, SessionEvent.Output(OutputContent.Text("already resumed"))),
                LogEntry(1004, SessionEvent.Status("running", "turn done")),
            ).filter { it.seq >= from }
        }
        val store = newStore(feed)
        val notices = mutableListOf<Notice>()
        val collector = launch { store.notices.collect { notices += it } }
        store.openExisting(sid, quietLoaded = true)
        advanceUntilIdle()
        val st = store.sessions.value[sid]!!
        assertEquals(listOf(1000L, 1001L, 1002L, 1003L, 1004L), st.log.map { it.first })
        assertEquals("running", st.status)
        // scried before subscribing, and subscribed from the end (never the base path)
        val scryIdx = feed.calls.indexOf("sessionLog(0)")
        val subIdx = feed.calls.indexOf("openSessionFrom(1005)")
        assertTrue(scryIdx >= 0 && subIdx > scryIdx, "expected scry before /from subscribe: ${feed.calls}")
        assertTrue("openSession" !in feed.calls, "must not replay whole log via base path: ${feed.calls}")
        assertTrue(notices.isEmpty(), "historical entries must not fire notifications: $notices")
        // a new live event after opening still lands and notifies
        feed.feed.emit(SessionUpdate(sid, 1005, SessionEvent.PermissionRequest("new-perm", "Edit", "{}")))
        advanceUntilIdle()
        assertEquals(1, notices.size)
        collector.cancel()
        store.dispose()
    }

    @Test
    fun openingAFinishedSessionLoadsHistoryWithoutSubscribing() = runTest {
        val feed = FakeFeed()
        feed.logResponse = { from ->
            listOf(
                LogEntry(0, SessionEvent.Status("running", "")),
                LogEntry(1, output("finished text")),
                LogEntry(2, SessionEvent.Status("done", "")),
            ).filter { it.seq >= from }
        }
        val store = newStore(feed)
        store.openExisting(sid, quietLoaded = true)
        advanceUntilIdle()
        val st = store.sessions.value[sid]!!
        assertEquals(listOf(0L, 1L, 2L), st.log.map { it.first })
        assertEquals("done", st.status)
        assertTrue(feed.calls.none { it.startsWith("open") }, "finished session needs no subscription: ${feed.calls}")
        store.dispose()
    }

    @Test
    fun fillHeadPopulatesStatusModelModeAndPendingPermission() = runTest {
        val feed = object : FakeFeed() {
            override suspend fun sessions(): List<SessionSummary> =
                listOf(SessionSummary(sid, "~tyr", "claude-code", "/w", "running", 4))
        }
        feed.logResponse = { from ->
            listOf(
                LogEntry(0, SessionEvent.Status("running", "")),
                LogEntry(1, SessionEvent.Output(OutputContent.Model("claude-opus-4-6"))),
                LogEntry(2, SessionEvent.Output(OutputContent.Mode("plan"))),
                LogEntry(3, SessionEvent.PermissionRequest("perm-1", "Bash", "{}")),
            ).filter { it.seq >= from }
        }
        val store = newStore(feed)
        store.refreshSessions()
        advanceUntilIdle()
        // live follow alone has no history yet
        assertTrue(store.sessions.value[sid]!!.log.isEmpty())
        store.openExisting(sid)
        advanceUntilIdle()
        val st = store.sessions.value[sid]!!
        assertEquals(listOf(0L, 1L, 2L, 3L), st.log.map { it.first })
        assertEquals("running", st.status)
        assertEquals("claude-opus-4-6", st.model)
        assertEquals("plan", st.mode)
        assertEquals("perm-1", st.pendingPermission?.reqId)
        store.dispose()
    }

    @Test
    fun fillHeadRetriesOnTransientFailureInsteadOfLeavingSessionBlank() = runTest {
        var attempts = 0
        val feed = object : FakeFeed() {
            override suspend fun sessions(): List<SessionSummary> =
                listOf(SessionSummary(sid, "~tyr", "claude-code", "/w", "running", 2))
            override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> {
                calls.add("sessionLog($from)")
                if (++attempts == 1) throw java.io.IOException("scry timeout")
                return listOf(LogEntry(0, output("h0")), LogEntry(1, output("h1")))
            }
        }
        val store = newStore(feed)
        store.refreshSessions()
        runCurrent()
        attempts = 0   // the list's own look at the last entries
        store.openExisting(sid)
        runCurrent()
        assertEquals(1, attempts)
        assertTrue(store.sessions.value[sid]!!.reconnecting)
        assertTrue(store.sessions.value[sid]!!.log.isEmpty())
        // after the 1s backoff, fillHead retries and populates the history
        advanceTimeBy(1_001)
        runCurrent()
        val st = store.sessions.value[sid]!!
        assertEquals(listOf(0L, 1L), st.log.map { it.first })
        assertEquals(false, st.reconnecting)
        store.dispose()
    }

    @Test
    fun openExistingRetriesWhenInitialLogScryFails() = runTest {
        var attempts = 0
        val feed = object : FakeFeed() {
            override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> {
                calls.add("sessionLog($from)")
                if (++attempts == 1) throw java.io.IOException("ship busy")
                return listOf(LogEntry(0, SessionEvent.Status("running", "")), LogEntry(1, output("back")))
            }
        }
        val errors = mutableListOf<Throwable>()
        val store = ReinsStore(feed, testDispatcher(), controller, onError = { errors += it })
        store.openExisting(sid, quietLoaded = true)
        runCurrent()
        assertEquals(1, attempts)
        assertTrue(errors.isEmpty(), "transient scry failure must retry instead of crashing: $errors")
        assertTrue(store.sessions.value[sid]!!.reconnecting)
        advanceTimeBy(1_001)
        runCurrent()
        val st = store.sessions.value[sid]!!
        assertEquals(listOf(0L, 1L), st.log.map { it.first })
        assertEquals(false, st.reconnecting)
        assertTrue("openSessionFrom(2)" in feed.calls, "${feed.calls}")
        store.dispose()
    }

    @Test
    fun quietRestoredLoadLeavesLiveTimesUntouched() = runTest {
        val feed = FakeFeed()
        feed.logResponse = { from ->
            listOf(
                LogEntry(0, SessionEvent.Output(OutputContent.User("old prompt"))),
                LogEntry(1, output("old reply")),
            ).filter { it.seq >= from }
        }
        val store = ReinsStore(feed, testDispatcher(), controller, clock = { 50_000L })
        store.openExisting(sid, quietLoaded = true)
        advanceUntilIdle()
        assertNull(store.eventSeenAt(sid, 0), "historical user turn must not be stamped as just arrived")
        assertNull(store.eventSeenAt(sid, 1), "historical output must not be stamped as just arrived")
        feed.feed.emit(SessionUpdate(sid, 2, SessionEvent.Output(OutputContent.User("new prompt"))))
        advanceUntilIdle()
        assertEquals(50_000L, store.eventSeenAt(sid, 2))
        store.dispose()
    }

    @Test
    fun liveUpdateDoesNotClearReconnectingWhileHistoryLoadIsStillRetrying() = runTest {
        var attempts = 0
        val feed = object : FakeFeed() {
            override suspend fun sessions(): List<SessionSummary> =
                listOf(SessionSummary(sid, "~tyr", "claude-code", "/w", "running", 2))
            override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> {
                calls.add("sessionLog($from)")
                if (++attempts == 1) throw java.io.IOException("scry timeout")
                return listOf(
                    LogEntry(0, SessionEvent.Status("running", "")),
                    LogEntry(1, SessionEvent.PermissionRequest("old-perm", "Bash", "{}")),
                )
            }
        }
        val store = newStore(feed)
        store.refreshSessions()
        runCurrent()
        attempts = 0   // the list's own look at the last entries
        store.openExisting(sid)
        runCurrent()
        assertTrue(store.sessions.value[sid]!!.reconnecting)
        // A live output arrives while history is still backing off: reconnecting stays true,
        // and once history loads, the live output resolves the historical permission prompt.
        feed.feed.emit(SessionUpdate(sid, 2, output("already continued")))
        runCurrent()
        assertTrue(store.sessions.value[sid]!!.reconnecting, "history load is still retrying")
        advanceTimeBy(1_001)
        runCurrent()
        val st = store.sessions.value[sid]!!
        assertEquals(false, st.reconnecting)
        assertEquals(listOf(0L, 1L, 2L), st.log.map { it.first })
        assertNull(st.pendingPermission, "live output after upTo resolved the historical prompt")
        store.dispose()
    }

    @Test
    fun seenFactOnSessionsFeedUpdatesSummaryInRealTime() = runTest {
        val facts = kotlinx.coroutines.flow.MutableSharedFlow<kotlinx.serialization.json.JsonElement>()
        val feed = object : FakeFeed() {
            override suspend fun sessions(): List<SessionSummary> =
                listOf(SessionSummary(sid, "~tyr", "claude-code", "/w", "running", 2, active = 500, seen = null))
            override suspend fun openSessionFacts(): kotlinx.coroutines.flow.Flow<kotlinx.serialization.json.JsonElement> = facts
        }
        val store = newStore(feed)
        store.refreshSessions()
        store.connectForgotten()
        runCurrent()
        assertNull(store.summaries.value.single().seen)
        facts.emit(kotlinx.serialization.json.Json.parseToJsonElement(
            """{"seen":{"sid":{"controller":"${sid.controller}","key":"${sid.key}"},"active":500}}"""
        ))
        runCurrent()
        assertEquals(500L, store.summaries.value.single().seen)
        // An older seen fact never rolls back a newer mark
        facts.emit(kotlinx.serialization.json.Json.parseToJsonElement(
            """{"seen":{"sid":{"controller":"${sid.controller}","key":"${sid.key}"},"active":400}}"""
        ))
        runCurrent()
        assertEquals(500L, store.summaries.value.single().seen)
        store.dispose()
    }
}
