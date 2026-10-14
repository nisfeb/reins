package io.nisfeb.reins

import io.nisfeb.reins.ui.SessionSearchHit
import io.nisfeb.reins.ui.showTranscriptHits
import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The session pane shows transcript hits only when transcript search is wired
 * (desktop) and the query has real text; otherwise the session list stays.
 */
class SidePaneSearchTest {

    private val search: (String) -> List<SessionSearchHit> = { emptyList() }

    @Test
    fun blankQueryKeepsTheList() {
        assertFalse(showTranscriptHits(search, ""))
        assertFalse(showTranscriptHits(search, "   "))
    }

    @Test
    fun textSwitchesToHits() {
        assertTrue(showTranscriptHits(search, "needle"))
    }

    @Test
    fun phoneWithoutSearchNeverShowsHits() {
        assertFalse(showTranscriptHits(null, "needle"))
    }
}
