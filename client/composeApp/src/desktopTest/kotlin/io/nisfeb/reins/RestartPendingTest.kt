package io.nisfeb.reins

import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.HarnessCheckout
import io.nisfeb.reins.reins.HarnessVersion
import io.nisfeb.reins.reins.behindRelease
import io.nisfeb.reins.reins.harnessCheckout
import io.nisfeb.reins.reins.harnessNotes
import io.nisfeb.reins.reins.restartPending
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RestartPendingTest {
    private fun changes(meta: String) = listOf(
        AgentDesc("claude-code", "claude-code", "Claude Code", "{}"),
        AgentDesc("changes", "changes", "Session changes", meta),
    )

    @Test
    fun theChangesMetaCarriesTheHarnessCheckout() {
        assertEquals(HarnessCheckout("3678efb", "d78c7f3"),
            harnessCheckout(changes("""{"harness":{"running":"3678efb","checkout":"d78c7f3"}}""")))
        // an older harness, no inventory, or meta that is not JSON
        assertNull(harnessCheckout(changes("{}")))
        assertNull(harnessCheckout(null))
        assertNull(harnessCheckout(changes("nope")))
        assertNull(harnessCheckout(changes("""{"harness":{"running":"","checkout":"d78c7f3"}}""")))
    }

    @Test
    fun aCheckoutAheadOfItsRunningCodeIsARestartPending() {
        assertEquals("Restart pending: running 3678efb, checkout d78c7f3",
            restartPending(changes("""{"harness":{"running":"3678efb","checkout":"d78c7f3"}}""")))
        assertNull(restartPending(changes("""{"harness":{"running":"d78c7f3","checkout":"d78c7f3"}}""")))
        // a short and a long form of one commit agree
        assertNull(restartPending(changes("""{"harness":{"running":"d78c7f3","checkout":"d78c7f3aa"}}""")))
    }

    @Test
    fun aHarnessOlderThanTheNewestKnownReleaseIsBehind() {
        assertEquals("Behind release: running 0.2.50, newest 0.2.57",
            behindRelease(HarnessVersion("0.2.50", "abc1234", 14), "v0.2.57"))
        assertNull(behindRelease(HarnessVersion("0.2.57", "abc1234", 14), "0.2.57"))
        assertNull(behindRelease(HarnessVersion("0.2.58", "abc1234", 14), "0.2.57"))
        assertNull(behindRelease(HarnessVersion("", "abc1234", 14), "0.2.57"))
        assertNull(behindRelease(null, "0.2.57"))
    }

    @Test
    fun notesListARestartPendingFirst() {
        val agents = changes("""{"harness":{"running":"3678efb","checkout":"d78c7f3"}}""")
        assertEquals(
            listOf("Restart pending: running 3678efb, checkout d78c7f3", "Behind release: running 0.2.50, newest 0.2.57"),
            harnessNotes(agents, HarnessVersion("0.2.50", "3678efb", 14), "0.2.57"),
        )
        assertEquals(emptyList(), harnessNotes(changes("{}"), HarnessVersion("0.2.57", "d78c7f3", 14), "0.2.57"))
    }
}
