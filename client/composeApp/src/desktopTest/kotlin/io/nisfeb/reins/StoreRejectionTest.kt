package io.nisfeb.reins

import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.PokeRefused
import io.nisfeb.reins.reins.PokeUnconfirmed
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A ship that nacks every poke: nothing the store does may crash on it. */
class StoreRejectionTest {
    private class Nacking(val err: Exception) : SessionFeed {
        override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = kotlinx.coroutines.flow.flow { kotlinx.coroutines.awaitCancellation() }
        override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> = emptyList()
        override suspend fun do_(host: String, command: JsonObject) { throw err }
        override suspend fun admin(action: String, ship: String) { throw err }
        override suspend fun devices(): List<Device> = emptyList()
        override suspend fun deleteTask(id: String) { throw err }
        override suspend fun setTaskStatus(id: String, status: String) { throw err }
        override suspend fun addTask(project: String, item: String, assignee: io.nisfeb.reins.reins.Assignee, cwd: String) { throw err }
    }

    private val sid = Sid("~zod", "0v3.abcde.fghij")

    @Test
    fun nacksAreShownNeverThrown() = runTest {
        val store = ReinsStore(Nacking(PokeRefused("crash")), StandardTestDispatcher(testScheduler), "~zod")
        store.endSession(sid, "~bus") // an ended session
        store.deleteTask("nope") // an unknown task
        store.markDone("nope")
        store.addDevice("~bus")
        val dup = store.startSession("~bus", "claude-code", "/tmp") // the host refuses a duplicate
        advanceUntilIdle()
        assertNotNull(store.problem.value)
        assertTrue("rejected" in store.problem.value!!, store.problem.value)
        assertNotNull(store.sessions.value[dup]?.error)
        store.dispose()
    }

    @Test
    fun unconfirmedPokesAreShownNeverThrown() = runTest {
        val store = ReinsStore(Nacking(PokeUnconfirmed("no ack")), StandardTestDispatcher(testScheduler), "~zod",
            confirmDelaysMs = listOf(1))
        store.endSession(sid, "~bus")
        store.setMode(sid, "~bus", "plan")
        store.answerPermission(sid, "r1", "~bus", true)
        advanceUntilIdle()
        assertTrue("unconfirmed" in (store.problem.value ?: "") || store.sessions.value[sid]?.error != null)
        store.dispose()
    }
}
