package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.PENDING_END_GRACE_MS
import io.nisfeb.reins.reins.PokeRefused
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.TurnState
import io.nisfeb.reins.reins.endIdleConfirmText
import io.nisfeb.reins.reins.endableIdleSessions
import io.nisfeb.reins.reins.fleetRows
import io.nisfeb.reins.reins.isEndableIdle
import io.nisfeb.reins.reins.isSystemSession
import io.nisfeb.reins.ui.DevicesScreen
import io.nisfeb.reins.ui.FleetScreen
import io.nisfeb.reins.ui.SessionsList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class BulkEndIdleTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val now = 1_790_000_000L

    private fun s(
        key: String,
        host: String = "~zod",
        status: String = "running",
        agent: String = "claude-code",
        turn: TurnState? = TurnState.Idle,
        project: String = "personal/reins",
        title: String = "t-$key",
        needsAttention: String? = null,
        starred: Boolean = false,
        active: Long = now,
    ) = SessionSummary(
        sid = Sid("~zod", key),
        host = host,
        agentId = agent,
        cwd = "/w",
        status = status,
        events = 3,
        title = title,
        project = project,
        active = active,
        turn = turn,
        needsAttention = needsAttention,
        starred = starred,
    )

    @Test
    fun endableIdleFiltersWorkingUnknownNullStarredNeedsYouOutOfReachStartingAndSystemAgents() {
        val waitingSid = Sid("~zod", "wait")
        val localStarSid = Sid("~zod", "lstar")
        val all = listOf(
            s("idle-a", turn = TurnState.Idle),
            s("idle-shell", agent = "shell", turn = TurnState.Idle),
            // null and Unknown turns are treated as busy (silent long-running turn or older harness)
            s("turn-null", turn = null),
            s("turn-unknown", turn = TurnState.Unknown),
            s("shell-null", agent = "shell", turn = null),
            s("working", turn = TurnState.Working),
            s("wait", turn = TurnState.Idle),
            s("attention", needsAttention = "turn failed"),
            s("starred", starred = true),
            s("lstar", starred = false),
            s("starting", status = "starting", turn = TurnState.Idle),
            s("orphaned", status = "orphaned"),
            s("unreachable", status = "unreachable"),
            s("lost", status = "lost"),
            s("done", status = "done"),
            s("failed", status = "failed"),
            s("killed", status = "killed"),
            s("upd", agent = "update-harness", turn = TurnState.Idle),
            s("newp", agent = "new-project", turn = TurnState.Idle),
            s("handoff", agent = "handoff-export", turn = TurnState.Idle),
            s("drain", agent = "drain-scan", turn = TurnState.Idle),
            s("reclaim", agent = "reclaim", turn = TurnState.Idle),
            s("cfg", agent = "harness-config", turn = TurnState.Idle),
            s("chg", agent = "changes", turn = TurnState.Idle),
            s("bak", agent = "backups", turn = TurnState.Idle),
        )
        val picked = endableIdleSessions(
            all,
            waiting = { it == waitingSid },
            starred = { it.starred || it.sid == localStarSid },
        )
        assertEquals(listOf("idle-a", "idle-shell"), picked.map { it.sid.key })
        assertTrue(isEndableIdle(s("ok"), waiting = false))
        assertFalse(isEndableIdle(s("ok", turn = null), waiting = false))
        assertFalse(isEndableIdle(s("ok", turn = TurnState.Unknown), waiting = false))
        assertFalse(isEndableIdle(s("ok"), waiting = true))
        assertFalse(isEndableIdle(s("ok"), waiting = false, starred = true))
        assertTrue(isSystemSession("update-harness"))
        assertTrue(isSystemSession("new-project"))
        assertTrue(isSystemSession("backups"))
        assertFalse(isSystemSession("claude-code"))
    }

    @Test
    fun confirmTextFormatsCountsUnreadAndScope() {
        assertEquals(
            "End 1 idle session? Their transcripts stay in Finished.",
            endIdleConfirmText(1, 0),
        )
        assertEquals(
            "End 4 idle sessions? 1 has an unread reply. Their transcripts stay in Finished.",
            endIdleConfirmText(4, 1),
        )
        assertEquals(
            "End 5 idle sessions in reins? 2 have unread replies. Their transcripts stay in Finished.",
            endIdleConfirmText(5, 2, "in reins"),
        )
        assertEquals(
            "End 2 idle sessions on ~dux? Their transcripts stay in Finished.",
            endIdleConfirmText(2, 0, "on ~dux"),
        )
    }

    @Test
    fun storeEndSessionsMarksAckedKilledOptimisticallyAcrossImmediateRefreshAndToleratesPartialFailures() = runTest {
        val ended = mutableListOf<Pair<String, String>>()
        var nowMs = 1_000L
        var serverRows = listOf(
            s("a", host = "~fus"),
            s("b", host = "~bus"),
            s("bad1", host = "~dux"),
            s("bad2", host = "~dux"),
        )
        var refreshes = 0
        val feed = object : SessionFeed {
            override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = emptyFlow()
            override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> = emptyList()
            override suspend fun admin(action: String, ship: String) {}
            override suspend fun devices(): List<Device> = emptyList()
            override suspend fun sessions(): List<SessionSummary> {
                refreshes++
                return serverRows
            }
            override suspend fun do_(host: String, command: JsonObject) {
                val action = (command["action"] as? JsonPrimitive)?.content
                assertEquals("end-session", action)
                val key = ((command["sid"] as JsonObject)["key"] as JsonPrimitive).content
                if (key == "bad1" || key == "bad2") throw PokeRefused("harness-down")
                ended.add(host to key)
            }
        }
        val dispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
        val store = ReinsStore(feed, dispatcher, "~zod", clock = { nowMs })
        try {
            store.refreshSessions()
            runCurrent()
            assertEquals(1, refreshes)

            // Empty list does nothing
            store.endSessions(emptyList())
            runCurrent()
            assertEquals(1, refreshes)
            assertNull(store.problem.value)

            // Deduplicates duplicate sids, ends valid targets even when others fail, reports once,
            // and keeps acked targets shown as killed even while the ship still reports running.
            val job = store.endSessions(
                listOf(
                    Sid("~zod", "a") to "~fus",
                    Sid("~zod", "a") to "~fus",
                    Sid("~zod", "bad1") to "~dux",
                    Sid("~zod", "b") to "~bus",
                    Sid("~zod", "bad2") to "~dux",
                )
            )
            runCurrent()
            job.join()
            assertEquals(setOf("~fus" to "a", "~bus" to "b"), ended.toSet())
            assertEquals(2, ended.size)
            assertEquals(2, refreshes)
            val byKey = store.summaries.value.associateBy { it.sid.key }
            assertEquals("killed", byKey["a"]?.status)
            assertEquals("killed", byKey["b"]?.status)
            assertEquals("running", byKey["bad1"]?.status)
            assertEquals("running", byKey["bad2"]?.status)
            val prob = store.problem.value
            assertNotNull(prob)
            assertTrue(prob.contains("2 of 4"), "unexpected problem: $prob")

            // After the pending-end grace window elapses, a refresh falls back to the ship's true status.
            nowMs += PENDING_END_GRACE_MS + 1
            store.refreshSessions()
            runCurrent()
            assertEquals("running", store.summaries.value.first { it.sid.key == "a" }.status)
        } finally {
            store.dispose()
        }
    }

    @Test
    fun storeLiveTerminalStatusUpdatesSummariesInPlaceAndSurvivesStaleRefresh() = runTest {
        val updates = MutableSharedFlow<SessionUpdate>()
        val sidA = Sid("~zod", "a")
        val sidB = Sid("~zod", "b")
        val sidC = Sid("~zod", "c")
        val feed = object : SessionFeed {
            override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = updates
            override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> = emptyList()
            override suspend fun admin(action: String, ship: String) {}
            override suspend fun devices(): List<Device> = emptyList()
            override suspend fun sessions(): List<SessionSummary> =
                listOf(s("a", host = "~fus"), s("b", host = "~fus"), s("c", host = "~fus"))
            override suspend fun do_(host: String, command: JsonObject) {}
        }
        val dispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
        val store = ReinsStore(feed, dispatcher, "~zod", clock = { 1_000L })
        try {
            store.refreshSessions()
            runCurrent()
            assertEquals("running", store.summaries.value.first { it.sid == sidA }.status)
            assertEquals("running", store.summaries.value.first { it.sid == sidB }.status)
            assertEquals("running", store.summaries.value.first { it.sid == sidC }.status)

            // Ending "a" + receiving live done + an immediate stale refresh still returning "running" keeps "a" done
            store.endSession(sidA, "~fus")
            runCurrent()
            assertEquals("killed", store.summaries.value.first { it.sid == sidA }.status)
            updates.emit(SessionUpdate(sidA, 3, SessionEvent.Status("done", "")))
            runCurrent()
            assertEquals("done", store.summaries.value.first { it.sid == sidA }.status)
            store.refreshSessions()
            runCurrent()
            assertEquals("done", store.summaries.value.first { it.sid == sidA }.status)

            // Live "failed" does not overwrite summary in place (desk +revived can restore it); live "done" does
            updates.emit(SessionUpdate(sidB, 3, SessionEvent.Status("failed", "transient")))
            runCurrent()
            assertEquals("running", store.summaries.value.first { it.sid == sidB }.status)
            updates.emit(SessionUpdate(sidC, 3, SessionEvent.Status("done", "")))
            runCurrent()
            assertEquals("done", store.summaries.value.first { it.sid == sidC }.status)
        } finally {
            store.dispose()
        }
    }

    @Test
    fun storeReplayedHistoryTerminalStatusDoesNotOverwriteSummaryInPlace() = runTest {
        val sid = Sid("~zod", "h1")
        val feed = object : SessionFeed {
            override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = emptyFlow()
            override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> =
                if (from == 0L) listOf(LogEntry(0L, SessionEvent.Status("killed", ""))) else emptyList()
            override suspend fun admin(action: String, ship: String) {}
            override suspend fun devices(): List<Device> = emptyList()
            override suspend fun sessions(): List<SessionSummary> = listOf(s("h1", host = "~fus"))
            override suspend fun do_(host: String, command: JsonObject) {}
        }
        val dispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
        val store = ReinsStore(feed, dispatcher, "~zod")
        try {
            store.refreshSessions()
            runCurrent()
            store.openExisting(sid)
            runCurrent()
            // Replayed history (live = false) updates session state, not the summary list
            assertEquals("running", store.summaries.value.single().status)
        } finally {
            store.dispose()
        }
    }

    @Test
    fun sessionsListStatusGroupingAsksAndEndsOnlyUnstarredIdle() = runComposeUiTest {
        val ended = mutableListOf<String>()
        val rows = listOf(
            s("idle1", active = now),
            s("idle2", active = now - 10),
            s("star", starred = true, active = now - 20),
            s("work", turn = TurnState.Working, active = now - 30),
            s("unk", turn = TurnState.Unknown, active = now - 35),
            s("attn", needsAttention = "check PR", active = now - 40),
            s("orph", status = "orphaned", active = now - 50),
            s("upd", agent = "update-harness", turn = TurnState.Idle, active = now - 60),
        )
        setContent {
            SessionsList(
                sessions = rows,
                onOpen = {},
                onEndIdle = { targets -> ended.addAll(targets.map { it.sid.key }) },
                unread = { it.sid.key == "idle1" },
                clock = { now },
            )
        }
        onNodeWithText("End idle").performClick()
        assertEquals(emptyList(), ended)
        onNodeWithText("End 2 idle sessions? 1 has an unread reply.", substring = true).assertIsDisplayed()
        onNodeWithText("Cancel").performClick()
        assertEquals(emptyList(), ended)

        onNodeWithText("End idle").performClick()
        onNodeWithText("End all").performClick()
        assertEquals(listOf("idle1", "idle2"), ended)
    }

    @Test
    fun sessionsListHidesEndIdleWhenOnlyNonEndableRowsSitInIdle() = runComposeUiTest {
        val rows = listOf(
            s("orph", status = "orphaned"),
            s("upd", agent = "update-harness", turn = TurnState.Idle),
            s("start", status = "starting", turn = TurnState.Idle),
            s("unk", turn = TurnState.Unknown),
            s("nullturn", turn = null),
        )
        setContent {
            SessionsList(sessions = rows, onOpen = {}, onEndIdle = {}, clock = { now })
        }
        assertEquals(0, onAllNodesWithText("End idle").fetchSemanticsNodes().size)
    }

    @Test
    fun sessionsListProjectAndMachineGroupingOfferSectionAndBulkEndIdle() = runComposeUiTest {
        val ended = mutableListOf<List<String>>()
        val rows = listOf(
            s("r1", host = "~fus", project = "personal/reins", active = now),
            s("r2", host = "~fus", project = "personal/reins", active = now - 10),
            s("l1", host = "~dux", project = "personal/lattice", active = now - 20),
        )
        setContent {
            SessionsList(
                sessions = rows,
                onOpen = {},
                onEndIdle = { targets -> ended.add(targets.map { it.sid.key }) },
                clock = { now },
            )
        }
        // Project grouping: End all idle (3) at top + per-project End idle
        onNodeWithText("Project").performClick()
        onNodeWithText("End all idle (3)").assertIsDisplayed()
        assertEquals(2, onAllNodesWithText("End idle").fetchSemanticsNodes().size)

        // End idle on first project (personal/reins)
        onNodeWithContentDescription("End idle in personal/reins").performClick()
        onNodeWithText("End 2 idle sessions in personal/reins?", substring = true).assertIsDisplayed()
        onNodeWithText("End all").performClick()
        assertEquals(listOf(listOf("r1", "r2")), ended)

        // Machine grouping: End all idle (3) at top + per-machine End idle
        onNodeWithText("Machine").performClick()
        onNodeWithText("End all idle (3)").performClick()
        onNodeWithText("End 3 idle sessions?", substring = true).assertIsDisplayed()
        onNodeWithText("End all").performClick()
        assertEquals(listOf("r1", "r2", "l1"), ended.last())
    }

    @Test
    fun sessionsListRechecksIdleStateWhileConfirmDialogIsOpen() = runComposeUiTest {
        val ended = mutableListOf<String>()
        var rows by mutableStateOf(listOf(s("a", active = now), s("b", active = now - 10)))
        setContent {
            SessionsList(
                sessions = rows,
                onOpen = {},
                onEndIdle = { targets -> ended.addAll(targets.map { it.sid.key }) },
                clock = { now },
            )
        }
        onNodeWithText("End idle").performClick()
        onNodeWithText("End 2 idle sessions?", substring = true).assertIsDisplayed()
        // Session "a" starts working before the user confirms
        rows = listOf(s("a", turn = TurnState.Working, active = now), s("b", active = now - 10))
        waitForIdle()
        onNodeWithText("End 1 idle session?", substring = true).assertIsDisplayed()
        onNodeWithText("End").performClick()
        assertEquals(listOf("b"), ended)
    }

    @Test
    fun sessionsListRowMenuEndsIdleDirectlyConfirmsActiveAndExcludesSystemAgents() = runComposeUiTest {
        val ended = mutableListOf<String>()
        val rows = listOf(
            s("work", turn = TurnState.Working, active = now),
            s("idle", turn = TurnState.Idle, active = now - 10),
            s("upd", agent = "update-harness", turn = TurnState.Idle, active = now - 20),
        )
        setContent {
            SessionsList(
                sessions = rows,
                onOpen = {},
                onEndSession = { ended.add(it.sid.key) },
                clock = { now },
            )
        }
        // Only "work" and "idle" get an actions menu; the system agent ("upd") does not
        assertEquals(2, onAllNodesWithContentDescription("Session actions").fetchSemanticsNodes().size)

        // Working row (first in Status grouping): End asks confirmation first
        onAllNodesWithContentDescription("Session actions")[0].performClick()
        onNodeWithText("End").performClick()
        assertEquals(emptyList(), ended)
        onNodeWithText("It is currently working.", substring = true).assertIsDisplayed()
        onNodeWithText("Cancel").performClick()
        assertEquals(emptyList(), ended)

        // Confirm ending the working row
        onAllNodesWithContentDescription("Session actions")[0].performClick()
        onNodeWithText("End").performClick()
        onNodeWithText("End").performClick()
        assertEquals(listOf("work"), ended)

        // Unstarred idle row (second): End runs immediately without extra prompt
        onAllNodesWithContentDescription("Session actions")[1].performClick()
        onNodeWithText("End").performClick()
        assertEquals(listOf("work", "idle"), ended)
    }

    @Test
    fun devicesScreenTracksReactiveWaitingSessionState() = runDesktopComposeUiTest(width = 420, height = 800) {
        val ended = mutableListOf<List<String>>()
        val rows = listOf(
            s("wait", active = now),
            s("idle", active = now - 10),
        )
        // Drive waiting from a Compose state delegate without changing `rows`
        var waitingKey by mutableStateOf<String?>(null)
        setContent {
            DevicesScreen(
                ourPatp = "~zod",
                devices = emptyList(),
                localAgents = null,
                onRefresh = {},
                onBack = {},
                onAddDevice = {},
                onSelectDevice = {},
                onNewSession = {},
                onOpenTasks = {},
                sessions = rows,
                waitingSession = { it.sid.key == waitingKey },
                onEndIdle = { targets -> ended.add(targets.map { it.sid.key }) },
                showSessionsTab = true,
            )
        }
        // Initially neither is waiting -> both are endable idle
        onNodeWithText("End idle").performClick()
        onNodeWithText("End 2 idle sessions?", substring = true).assertIsDisplayed()
        onNodeWithText("Cancel").performClick()

        // Flip waiting state without changing `rows` -> "wait" must drop out of End idle right away
        waitingKey = "wait"
        waitForIdle()
        onNodeWithText("End idle").performClick()
        onNodeWithText("End 1 idle session?", substring = true).assertIsDisplayed()
        onNodeWithText("End").performClick()
        assertEquals(listOf(listOf("idle")), ended)
    }

    @Test
    fun fleetRowsAndFleetScreenEndIdlePerMachineAndGlobally() = runDesktopComposeUiTest(width = 700, height = 800) {
        val summaries = listOf(
            s("f1", host = "~fus", active = now),
            s("f2", host = "~fus", turn = TurnState.Working, active = now - 5),
            s("f3", host = "~fus", starred = true, active = now - 10),
            s("d1", host = "~dux", active = now - 15),
        )
        val groups = fleetRows(
            summaries = summaries,
            unread = { it.sid.key == "f1" },
        )
        val fusRows = groups.first { it.host == "~fus" }.rows
        assertTrue(fusRows.first { it.sid.key == "f1" }.endableIdle)
        assertTrue(fusRows.first { it.sid.key == "f1" }.unread)
        assertFalse(fusRows.first { it.sid.key == "f2" }.endableIdle)
        assertFalse(fusRows.first { it.sid.key == "f3" }.endableIdle)

        val ended = mutableListOf<List<String>>()
        setContent {
            FleetScreen(
                groups = groups,
                onOpen = { _, _ -> },
                onStop = { _, _ -> },
                onBack = {},
                onEndIdle = { rows -> ended.add(rows.map { it.sid.key }) },
            )
        }
        // Global top-bar End all idle (2)
        onNodeWithText("End all idle (2)").performClick()
        onNodeWithText("End 2 idle sessions? 1 has an unread reply.", substring = true).assertIsDisplayed()
        onNodeWithText("End all").performClick()
        assertEquals(listOf("f1", "d1"), ended.single())

        // Per-machine End idle on ~dux
        onNodeWithContentDescription("End idle on ~dux").performClick()
        onNodeWithText("End 1 idle session on ~dux?", substring = true).assertIsDisplayed()
        onNodeWithText("End").performClick()
        assertEquals(listOf("d1"), ended.last())

        // Per-machine End idle on ~fus notes unread reply
        onNodeWithContentDescription("End idle on ~fus").performClick()
        onNodeWithText("End 1 idle session on ~fus? 1 has an unread reply.", substring = true).assertIsDisplayed()
        onNodeWithText("End").performClick()
        assertEquals(listOf("f1"), ended.last())
    }

    @Test
    fun fleetScreenRechecksIdleStateWhileConfirmDialogIsOpen() = runDesktopComposeUiTest(width = 700, height = 800) {
        val ended = mutableListOf<String>()
        var summaries by mutableStateOf(
            listOf(
                s("f1", host = "~fus", active = now),
                s("d1", host = "~dux", active = now - 10),
            )
        )
        setContent {
            FleetScreen(
                groups = fleetRows(summaries),
                onOpen = { _, _ -> },
                onStop = { _, _ -> },
                onBack = {},
                onEndIdle = { rows -> ended.addAll(rows.map { it.sid.key }) },
            )
        }
        onNodeWithText("End all idle (2)").performClick()
        onNodeWithText("End 2 idle sessions?", substring = true).assertIsDisplayed()
        // f1 becomes working before the user confirms
        summaries = listOf(
            s("f1", host = "~fus", turn = TurnState.Working, active = now),
            s("d1", host = "~dux", active = now - 10),
        )
        waitForIdle()
        onNodeWithText("End 1 idle session?", substring = true).assertIsDisplayed()
        onNodeWithText("End").performClick()
        assertEquals(listOf("d1"), ended)
    }

    @Test
    fun embeddedFleetScreenShowsEndAllIdleAcrossMultipleMachines() = runDesktopComposeUiTest(width = 700, height = 800) {
        val groups = fleetRows(
            listOf(
                s("f1", host = "~fus", active = now),
                s("d1", host = "~dux", active = now - 10),
            )
        )
        val ended = mutableListOf<String>()
        setContent {
            FleetScreen(
                groups = groups,
                onOpen = { _, _ -> },
                onStop = { _, _ -> },
                onBack = {},
                onEndIdle = { rows -> ended.addAll(rows.map { it.sid.key }) },
                embedded = true,
            )
        }
        onNodeWithText("End all idle (2)").performClick()
        onNodeWithText("End 2 idle sessions?", substring = true).assertIsDisplayed()
        onNodeWithText("End all").performClick()
        assertEquals(listOf("f1", "d1"), ended)
    }
}
