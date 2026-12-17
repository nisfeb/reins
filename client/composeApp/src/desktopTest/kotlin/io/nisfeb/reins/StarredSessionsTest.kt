package io.nisfeb.reins

import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.PokeRefused
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.SidebarGrouping
import io.nisfeb.reins.reins.StarredSessions
import io.nisfeb.reins.reins.TurnState
import io.nisfeb.reins.reins.adminSetStarred
import io.nisfeb.reins.reins.parseSessions
import io.nisfeb.reins.reins.parseStarredFact
import io.nisfeb.reins.reins.rowStatus
import io.nisfeb.reins.reins.sidebarSections
import io.nisfeb.reins.urbit.MemoryPrefs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Test
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class StarredSessionsTest {

    private fun s(
        k: String,
        active: Long,
        status: String = "running",
        turn: TurnState? = TurnState.Idle,
        project: String = "reins",
        needs: String? = null,
        starred: Boolean = false,
    ) = SessionSummary(
        Sid("~zod", k), "~zod", "claude-code", "/w", status, 5,
        project = project, active = active, turn = turn, needsAttention = needs, starred = starred,
    )

    @Test
    fun wireShapesEncodeAndParseStarred() {
        val sid = Sid("~zod", "0v1")
        assertEquals(
            """{"action":"set-starred","sid":{"controller":"~zod","key":"0v1"},"starred":true}""",
            adminSetStarred(sid, true).toString(),
        )
        assertEquals(
            sid to true,
            parseStarredFact(Json.parseToJsonElement("""{"starred":{"sid":{"controller":"~zod","key":"0v1"},"starred":true}}""")),
        )
        assertNull(parseStarredFact(Json.parseToJsonElement("""{"forgotten":[]}""")))
        val rows = parseSessions(Json.parseToJsonElement(
            """[{"sid":{"controller":"~zod","key":"0v1"},"host":"~zod","agentId":"claude-code","cwd":"/w","status":"running","events":1,"starred":true}]"""
        ))
        assertTrue(rows.single().starred)
    }

    @Test
    fun sidebarPinsStarredAfterNeedsYouAcrossGroupings() {
        val needs = s("needs", active = 100, needs = "pick branch")
        val starredOld = s("star-old", active = 10, project = "alpha", starred = true)
        val starredDone = s("star-done", active = 5, status = "done", project = "beta", starred = true)
        val idleNew = s("idle-new", active = 500, project = "reins")
        val working = s("work", active = 300, turn = TurnState.Working, project = "reins")
        val statusOf = { x: SessionSummary -> rowStatus(x, waiting = false) }

        val byStatus = sidebarSections(listOf(needs, starredOld, idleNew, working), SidebarGrouping.Status, statusOf, listOf(starredDone))
        assertEquals(listOf("Needs you", "Starred", "Working", "Idle"), byStatus.map { it.first })
        assertEquals(listOf("star-old", "star-done"), byStatus[1].second.map { it.sid.key })

        val byProject = sidebarSections(listOf(starredOld, idleNew), SidebarGrouping.Project, statusOf, listOf(starredDone))
        assertEquals(listOf("Starred", "reins"), byProject.map { it.first })
        assertEquals(listOf("star-old", "star-done"), byProject[0].second.map { it.sid.key })
    }

    @Test
    fun starredSessionNeedingAttentionStaysInNeedsYou() {
        val starredNeeds = s("sn", active = 100, needs = "waiting", starred = true)
        val idle = s("i", active = 200)
        val sections = sidebarSections(listOf(starredNeeds, idle), SidebarGrouping.Status, { rowStatus(it, waiting = false) })
        assertEquals(listOf("Needs you", "Idle"), sections.map { it.first })
        assertEquals(listOf("sn"), sections[0].second.map { it.sid.key })
    }

    @Test
    fun starredSessionsFallsBackLocallyOnOlderDesk() {
        val prefs = MemoryPrefs()
        var refused = false
        val mgr = StarredSessions(prefs) { _, _, onRefused ->
            refused = true
            onRefused()
        }
        val row = s("a", active = 100, starred = false)
        assertFalse(mgr.isStarred(row))
        mgr.toggle(row.sid, row)
        assertTrue(refused)
        assertTrue(mgr.isStarred(row))
        // Persisted in prefs and toggles off cleanly
        val reloaded = StarredSessions(prefs) { _, _, onRefused -> onRefused() }
        reloaded.toggle(s("b", active = 100).sid, s("b", active = 100))
        assertTrue(reloaded.isStarred(row))
        reloaded.toggle(row.sid, row)
        assertFalse(reloaded.isStarred(row))
    }

    private open class BaseFeed : SessionFeed {
        override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = emptyFlow()
        override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> = emptyList()
        override suspend fun do_(host: String, command: JsonObject) {}
        override suspend fun admin(action: String, ship: String) {}
        override suspend fun devices(): List<Device> = emptyList()
    }

    private fun TestScope.testDispatcher(): CoroutineDispatcher =
        coroutineContext[ContinuationInterceptor] as CoroutineDispatcher

    @Test
    fun storeUpdatesStarOptimisticallyAndSyncsLiveFacts() = runTest {
        val sid = Sid("~zod", "0v1")
        val facts = MutableSharedFlow<JsonElement>()
        val sent = mutableListOf<Pair<Sid, Boolean>>()
        val feed = object : BaseFeed() {
            override suspend fun sessions(): List<SessionSummary> = listOf(s("0v1", active = 100, starred = false))
            override suspend fun openSessionFacts(): Flow<JsonElement> = facts
            override suspend fun setStarred(sid: Sid, starred: Boolean) { sent += sid to starred }
        }
        val store = ReinsStore(feed, testDispatcher(), "~zod")
        store.refreshSessions()
        store.connectForgotten()
        runCurrent()
        assertFalse(store.summaries.value.single().starred)
        store.setStarred(sid, true)
        assertTrue(store.summaries.value.single().starred, "optimistically updated right away")
        runCurrent()
        assertEquals(listOf(sid to true), sent)
        // Another device unstars it: live /sessions fact updates this device immediately
        facts.emit(Json.parseToJsonElement("""{"starred":{"sid":{"controller":"~zod","key":"0v1"},"starred":false}}"""))
        runCurrent()
        assertFalse(store.summaries.value.single().starred)
        store.dispose()
    }

    @Test
    fun storeCallsOnRefusedForOlderDeskWithoutError() = runTest {
        val sid = Sid("~zod", "0v1")
        var refusedCalled = false
        val feed = object : BaseFeed() {
            override suspend fun sessions(): List<SessionSummary> = listOf(s("0v1", active = 100, starred = false))
            override suspend fun setStarred(sid: Sid, starred: Boolean) { throw PokeRefused("reins: bad admin json") }
        }
        val store = ReinsStore(feed, testDispatcher(), "~zod")
        store.refreshSessions()
        runCurrent()
        store.setStarred(sid, true, onRefused = { refusedCalled = true })
        runCurrent()
        assertTrue(refusedCalled)
        assertFalse(store.summaries.value.single().starred, "reverts summary field on refusal")
        assertNull(store.problem.value)
        store.dispose()
    }

    @Test
    fun forgetFinishedSkipsStarredSessionsLocally() = runTest {
        val feed = object : BaseFeed() {
            override suspend fun sessions(): List<SessionSummary> = listOf(
                s("keep", active = 100, status = "done", starred = true),
                s("drop", active = 100, status = "done", starred = false),
                s("live", active = 100, status = "running", starred = false),
            )
        }
        val store = ReinsStore(feed, testDispatcher(), "~zod")
        store.refreshSessions()
        runCurrent()
        store.forgetFinished()
        runCurrent()
        assertEquals(listOf("keep", "live"), store.summaries.value.map { it.sid.key })
        store.dispose()
    }

    @Test
    fun staleRefreshDoesNotOverwriteOptimisticStar() = runTest {
        val sid = Sid("~zod", "0v1")
        val firstScry = CompletableDeferred<List<SessionSummary>>()
        var calls = 0
        val feed = object : BaseFeed() {
            override suspend fun sessions(): List<SessionSummary> {
                calls++
                return if (calls == 1) listOf(s("0v1", active = 100, starred = false)) else firstScry.await()
            }
            override suspend fun setStarred(sid: Sid, starred: Boolean) {}
        }
        val store = ReinsStore(feed, testDispatcher(), "~zod")
        store.refreshSessions()
        runCurrent()
        // Start a second scry that is still in flight when the user stars the session
        store.refreshSessions()
        runCurrent()
        store.setStarred(sid, true)
        runCurrent()
        assertTrue(store.summaries.value.single().starred)
        // Now the stale scry returns starred=false: must NOT overwrite the newer star
        firstScry.complete(listOf(s("0v1", active = 100, starred = false)))
        runCurrent()
        assertTrue(store.summaries.value.single().starred, "stale scry must not clobber optimistic star")
        store.dispose()
    }

    @Test
    fun localFallbackStarsMigrateToUpgradedShipOnReconnect() {
        val prefs = MemoryPrefs()
        val uploaded = mutableListOf<Pair<Sid, Boolean>>()
        var shipSupports = false
        val mgr = StarredSessions(prefs) { sid, starred, onRefused ->
            if (!shipSupports) onRefused() else uploaded += sid to starred
        }
        val row = s("a", active = 100, starred = false)
        mgr.toggle(row.sid, row)
        assertTrue(mgr.isStarred(row))
        // Ship upgrades to state-25 and client reconnects
        shipSupports = true
        mgr.onReconnect()
        mgr.reconcile(listOf(row))
        assertEquals(listOf(row.sid to true), uploaded)
        // Once ship confirms starred=true, local cache clears and does not re-upload
        mgr.reconcile(listOf(row.copy(starred = true)))
        mgr.onReconnect()
        mgr.reconcile(listOf(row.copy(starred = false)))
        assertEquals(listOf(row.sid to true), uploaded)
    }
}
