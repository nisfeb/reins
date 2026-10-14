package io.nisfeb.reins

import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.SessionSearchHit
import io.nisfeb.reins.ui.transcriptOnlyHits
import org.junit.Test
import kotlin.test.assertEquals

/**
 * One search box drives both sources: the name filter (live/finished) and, on
 * desktop, the transcripts. A transcript hit is shown only when its session
 * isn't already surfaced by name, so nothing appears twice.
 */
class SidePaneSearchTest {

    private fun sid(k: String) = Sid("c", k)
    private fun hit(k: String) = SessionSearchHit(sid(k), "title $k", "snippet $k")

    @Test
    fun hitsForSessionsAlreadyShownByNameAreDropped() {
        val hits = listOf(hit("a"), hit("b"), hit("c"))
        val shown = setOf(sid("a"), sid("c"))
        assertEquals(listOf(hit("b")), transcriptOnlyHits(hits, shown))
    }

    @Test
    fun withNoNameMatchesEveryTranscriptHitShows() {
        val hits = listOf(hit("a"), hit("b"))
        assertEquals(hits, transcriptOnlyHits(hits, emptySet()))
    }

    @Test
    fun emptyHitsStayEmpty() {
        assertEquals(emptyList(), transcriptOnlyHits(emptyList(), setOf(sid("a"))))
    }
}
