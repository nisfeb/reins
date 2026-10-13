package io.nisfeb.reins

import io.nisfeb.reins.ui.clockTime
import io.nisfeb.reins.ui.relativeTime
import kotlin.test.Test
import kotlin.test.assertEquals

class RelativeTimeTest {
    private val now = 1_800_000_000L

    @Test
    fun pastTimesRead() {
        assertEquals("just now", relativeTime(now, now))
        assertEquals("just now", relativeTime(now, now - 59))
        assertEquals("1 min ago", relativeTime(now, now - 60))
        assertEquals("59 min ago", relativeTime(now, now - 59 * 60 - 59))
        assertEquals("1 h ago", relativeTime(now, now - 3_600))
        assertEquals("23 h ago", relativeTime(now, now - 23 * 3_600 - 3_599))
        assertEquals("yesterday", relativeTime(now, now - 86_400))
        assertEquals("yesterday", relativeTime(now, now - 2 * 86_400 + 1))
        assertEquals("2 days ago", relativeTime(now, now - 2 * 86_400))
    }

    @Test
    fun futureTimesRead() {
        assertEquals("in under a minute", relativeTime(now, now + 1))
        assertEquals("in under a minute", relativeTime(now, now + 59))
        assertEquals("in 1 min", relativeTime(now, now + 60))
        assertEquals("in 12 min", relativeTime(now, now + 12 * 60 + 30))
        assertEquals("in 59 min", relativeTime(now, now + 59 * 60 + 59))
        assertEquals("in 1 h", relativeTime(now, now + 3_600))
        assertEquals("in 2 h", relativeTime(now, now + 2 * 3_600 + 10))
        assertEquals("in 23 h", relativeTime(now, now + 23 * 3_600 + 3_599))
        assertEquals("tomorrow", relativeTime(now, now + 86_400))
        assertEquals("in 3 days", relativeTime(now, now + 3 * 86_400))
    }

    @Test
    fun theClockTimeIsLocalAndAbsolute() {
        val zone = java.time.ZoneId.of("UTC")
        assertEquals("2027-01-15 08:00", clockTime(1_800_000_000L, zone))
    }
}
