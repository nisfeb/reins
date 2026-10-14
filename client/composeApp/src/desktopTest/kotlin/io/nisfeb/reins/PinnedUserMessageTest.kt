package io.nisfeb.reins

import io.nisfeb.reins.ui.pinnedUserLine
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test

/**
 * The transcript pins the user's most-recent message to the top once it
 * scrolls off, and walks backward through older messages as the user
 * scrolls up. [pinnedUserLine] is the pure rule behind that bar.
 */
class PinnedUserMessageTest {

    // user messages at lines 3, 8 and 14 in a 20-line transcript
    private val users = listOf(3, 8, 14)

    @Test
    fun theLatestFullyVisibleAtTheBottomPinsNothing() {
        // a short transcript whose single user line is on screen at the top:
        // the whole thing fits, so nothing has scrolled off and nothing pins
        assertNull(pinnedUserLine(listOf(1), firstVisibleIndex = 0, firstVisibleOffset = 0))
        // the lone user line is itself the first visible item, header on screen
        assertNull(pinnedUserLine(listOf(1), firstVisibleIndex = 1, firstVisibleOffset = 0))
    }

    @Test
    fun theLatestScrolledOffPinsIt() {
        // scrolled past line 14: first visible is 16, so 14 is above the fold
        assertEquals(14, pinnedUserLine(users, firstVisibleIndex = 16, firstVisibleOffset = 0))
    }

    @Test
    fun aClippedHeaderAtTheTopCountsAsScrolledOff() {
        // line 14 is the first visible item but its top is clipped above the viewport
        assertEquals(14, pinnedUserLine(users, firstVisibleIndex = 14, firstVisibleOffset = 20))
        // its header is flush with the top: in view, nothing from it pins
        assertEquals(8, pinnedUserLine(users, firstVisibleIndex = 14, firstVisibleOffset = 0))
    }

    @Test
    fun scrollingUpToItsPositionUnpinsItAndTheOlderOnePins() {
        // first visible has moved above 14 to between 8 and 14: the newest above the fold is 8
        assertEquals(8, pinnedUserLine(users, firstVisibleIndex = 10, firstVisibleOffset = 0))
        // and further up, between 3 and 8: now 3 pins
        assertEquals(3, pinnedUserLine(users, firstVisibleIndex = 5, firstVisibleOffset = 0))
    }

    @Test
    fun scrolledToTheVeryTopPinsNothing() {
        // first visible is line 0: no user message is above the fold
        assertNull(pinnedUserLine(users, firstVisibleIndex = 0, firstVisibleOffset = 0))
        // first visible is 3 (the oldest user line) with its header on screen: still nothing
        assertNull(pinnedUserLine(users, firstVisibleIndex = 3, firstVisibleOffset = 0))
    }

    @Test
    fun aTranscriptWithNoUserMessagesPinsNothing() {
        assertNull(pinnedUserLine(emptyList(), firstVisibleIndex = 30, firstVisibleOffset = 0))
    }
}
