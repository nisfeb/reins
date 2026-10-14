package io.nisfeb.reins

import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.JsonObject
import org.junit.Test
import kotlin.test.assertEquals

/**
 * The per-session composer draft store: typed-but-unsent text survives the
 * composition being disposed (a full-screen overlay opening, a pane switch).
 */
class DraftStoreTest {

    private val controller = "~zod"
    private val a = Sid(controller, "0v3.aaaaa.aaaaa")
    private val b = Sid(controller, "0v3.bbbbb.bbbbb")

    private object NoFeed : SessionFeed {
        override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = emptyFlow()
        override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> = emptyList()
        override suspend fun do_(host: String, command: JsonObject) {}
        override suspend fun admin(action: String, ship: String) {}
        override suspend fun devices(): List<Device> = emptyList()
    }

    private fun store() = ReinsStore(NoFeed, kotlinx.coroutines.Dispatchers.Unconfined, controller)

    @Test fun `draftOf defaults to empty`() {
        assertEquals("", store().draftOf(a))
    }

    @Test fun `setDraft then draftOf round-trips`() {
        val s = store()
        s.setDraft(a, "half a thought")
        assertEquals("half a thought", s.draftOf(a))
    }

    @Test fun `setDraft overwrites`() {
        val s = store()
        s.setDraft(a, "first")
        s.setDraft(a, "second")
        assertEquals("second", s.draftOf(a))
    }

    @Test fun `empty string clears the draft`() {
        val s = store()
        s.setDraft(a, "typed")
        s.setDraft(a, "")
        assertEquals("", s.draftOf(a))
    }

    @Test fun `drafts are independent per sid`() {
        val s = store()
        s.setDraft(a, "for a")
        s.setDraft(b, "for b")
        assertEquals("for a", s.draftOf(a))
        assertEquals("for b", s.draftOf(b))
    }
}
