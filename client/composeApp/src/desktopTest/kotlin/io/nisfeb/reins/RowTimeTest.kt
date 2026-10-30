package io.nisfeb.reins

import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.ui.dayOf
import io.nisfeb.reins.ui.queuedAtLabel
import io.nisfeb.reins.ui.rowTime
import io.nisfeb.reins.ui.sessionMarkdown
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How a transcript row's time reads, on a fixed day and zone. */
class RowTimeTest {

    private fun out(t: String) = SessionEvent.Output(OutputContent.Text(t))

    private val zone = ZoneId.of("America/New_York")

    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int) = ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun todayIsTheTimeAloneAndAnotherDayHasTheDate() {
        val today = LocalDate.of(2026, 10, 30)
        assertEquals("14:03", rowTime(ms(2026, 10, 30, 14, 3), today, zone, Locale.ENGLISH))
        assertEquals("00:00", rowTime(ms(2026, 10, 30, 0, 0), today, zone, Locale.ENGLISH))
        assertEquals("Oct 29 23:59", rowTime(ms(2026, 10, 29, 23, 59), today, zone, Locale.ENGLISH))
        assertEquals("Jan 2 09:05", rowTime(ms(2025, 1, 2, 9, 5), today, zone, Locale.ENGLISH))
        // the day is the device's: the same instant reads otherwise elsewhere
        val utcDay = dayOf(ms(2026, 10, 30, 22, 0), ZoneId.of("UTC"))
        assertEquals(LocalDate.of(2026, 10, 31), utcDay)
    }

    @Test
    fun aQueuedMessageSaysQueued() {
        val today = LocalDate.of(2026, 10, 30)
        val at = ms(2026, 10, 30, 14, 3)
        assertEquals("queued 14:03", queuedAtLabel(at / 1000, today, zone, Locale.ENGLISH))
        assertEquals("queued 14:03", queuedAtLabel(at, today, zone, Locale.ENGLISH))
        assertNull(queuedAtLabel(0, today, zone, Locale.ENGLISH))
    }

    @Test
    fun theExportTimesTheUsersTurns() {
        val log = listOf(0L to SessionEvent.Output(OutputContent.User("go")), 1L to out("ok"),
            2L to SessionEvent.Output(OutputContent.User("more")))
        val md = sessionMarkdown("t", emptyList(), log, mapOf(0L to ms(2026, 10, 30, 14, 3), 1L to 1L), zone)
        assertTrue("## You · 2026-10-30 14:03\n\n> go" in md, md)
        assertTrue("## You\n\n> more" in md, md)
    }
}
