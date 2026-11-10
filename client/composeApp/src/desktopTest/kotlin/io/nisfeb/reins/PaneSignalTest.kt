package io.nisfeb.reins

import io.nisfeb.reins.ui.PaneSignal
import io.nisfeb.reins.ui.paneSignal
import io.nisfeb.reins.ui.paneSignalLabel
import kotlin.test.Test
import kotlin.test.assertEquals

class PaneSignalTest {
    @Test
    fun theMostPressingStateWins() {
        assertEquals(PaneSignal.Quiet, paneSignal(dropTarget = false, waiting = false, working = false))
        assertEquals(PaneSignal.Working, paneSignal(dropTarget = false, waiting = false, working = true))
        // a session waiting on a permission still has its turn in flight: waiting shows
        assertEquals(PaneSignal.Waiting, paneSignal(dropTarget = false, waiting = true, working = true))
        assertEquals(PaneSignal.Drop, paneSignal(dropTarget = true, waiting = true, working = true))
    }

    @Test
    fun onlyWaitingAndWorkingAreSaidInWords() {
        assertEquals("waiting on you", paneSignalLabel(PaneSignal.Waiting))
        assertEquals("working", paneSignalLabel(PaneSignal.Working))
        assertEquals("", paneSignalLabel(PaneSignal.Quiet))
        assertEquals("", paneSignalLabel(PaneSignal.Drop))
    }
}
