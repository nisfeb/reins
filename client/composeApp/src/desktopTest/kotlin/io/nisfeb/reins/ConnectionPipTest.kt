package io.nisfeb.reins

import io.nisfeb.reins.ui.PipLevel
import io.nisfeb.reins.ui.connectionPip
import org.junit.Test
import kotlin.test.assertEquals

class ConnectionPipTest {
    private fun pip(
        streamOpen: Boolean = true, lastActivityAt: Long = 100_000, now: Long = 110_000,
        reconnecting: Boolean = false, slowSend: Boolean = false,
        host: String? = null, hostOnline: Boolean? = null, hostHarness: String? = null,
        everOpen: Boolean = true, replacing: Boolean = false, createdAt: Long? = null,
    ) = connectionPip("~ricsul-bilwyt", streamOpen, lastActivityAt, now, reconnecting, slowSend, host, hostOnline, hostHarness,
        everOpen = everOpen, replacing = replacing, channelCreatedAt = createdAt)

    @Test
    fun greenWhenFlowing() {
        assertEquals(PipLevel.Green, pip().level)
        assertEquals("connected to ~ricsul-bilwyt", pip().text)
        val withHost = pip(host = "~lodnyd--daplyd", hostOnline = true, hostHarness = "up")
        assertEquals(PipLevel.Green, withHost.level)
        assertEquals("connected to ~ricsul-bilwyt · harness on ~lodnyd--daplyd up", withHost.text)
    }

    @Test
    fun amberWhenReconnectingSlowOrStale() {
        assertEquals(PipLevel.Amber, pip(reconnecting = true).level)
        assertEquals("reconnecting…", pip(reconnecting = true).text)
        assertEquals(PipLevel.Amber, pip(slowSend = true).level)
        val stale = pip(lastActivityAt = 0, now = 45_000)
        assertEquals(PipLevel.Amber, stale.level)
        assertEquals("no word from ~ricsul-bilwyt for 45s", stale.text)
    }

    @Test
    fun redWhenDisconnectedOrTheHarnessIsDown() {
        assertEquals(PipLevel.Red, pip(streamOpen = false).level)
        assertEquals("disconnected from ~ricsul-bilwyt", pip(streamOpen = false).text)
        val down = pip(host = "~talreg--daplyd", hostOnline = true, hostHarness = "down")
        assertEquals(PipLevel.Red, down.level)
        assertEquals("harness down on ~talreg--daplyd", down.text)
        val off = pip(host = "~talreg--daplyd", hostOnline = false, hostHarness = "up")
        assertEquals("~talreg--daplyd is offline", off.text)
        // a dead host outranks a reconnect
        assertEquals(PipLevel.Red, pip(reconnecting = true, host = "~t", hostOnline = false).level)
    }

    @Test
    fun amberWhileConnecting() {
        // no channel yet, or a fresh one not yet open: connecting, not red
        val first = pip(streamOpen = false, everOpen = false)
        assertEquals(PipLevel.Amber, first.level)
        assertEquals("connecting…", first.text)
        val replacing = pip(streamOpen = false, replacing = true)
        assertEquals(PipLevel.Amber, replacing.level)
        assertEquals("connecting…", replacing.text)
        // red only once a stream that was open has closed, with no replacement coming
        assertEquals(PipLevel.Red, pip(streamOpen = false, everOpen = true, replacing = false).level)
        // a dead host is red even while connecting
        assertEquals(PipLevel.Red, pip(streamOpen = false, everOpen = false, host = "~t", hostOnline = false).level)
    }

    @Test
    fun aChannelThatNeverOpensTurnsRed() {
        // created 10 s ago and not open yet: still connecting
        assertEquals(PipLevel.Amber, pip(streamOpen = false, everOpen = false, createdAt = 100_000, now = 110_000).level)
        // 20 s and still nothing: the ship cannot be reached
        val stuck = pip(streamOpen = false, everOpen = false, createdAt = 100_000, now = 121_000)
        assertEquals(PipLevel.Red, stuck.level)
        assertEquals("can't reach ~ricsul-bilwyt", stuck.text)
    }
}
