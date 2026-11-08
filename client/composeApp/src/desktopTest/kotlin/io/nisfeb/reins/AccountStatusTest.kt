package io.nisfeb.reins

import io.nisfeb.reins.reins.AccountState
import io.nisfeb.reins.reins.AccountUsage
import io.nisfeb.reins.reins.DeviceUsage
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.UsageWindow
import io.nisfeb.reins.reins.accountLoggedOut
import io.nisfeb.reins.reins.accountStatus
import io.nisfeb.reins.ui.usageWindowLabel
import org.junit.Test
import kotlin.test.assertEquals

// windows here reset at fixed past times; nowSec = 0 reads them as current
class AccountStatusTest {
    private fun usage(account: String, vararg windows: UsageWindow) =
        DeviceUsage(listOf(AccountUsage(account, windows.toList(), 0)), null)

    @Test
    fun okWhenNoLimitAndNoLoggedOut() {
        val u = usage("work", UsageWindow("five-hour", 30, 100, "allowed"))
        assertEquals(AccountState.OK, accountStatus("work", u, loggedOut = false, nowSec = 0))
        assertEquals(AccountState.OK, accountStatus("work", null, loggedOut = false, nowSec = 0))
    }

    @Test
    fun rejectedWindowIsRateLimitedWithResetTime() {
        val u = usage("work",
            UsageWindow("five-hour", 100, 1_700_000_000, "rejected"),
            UsageWindow("seven-day", 40, 1_700_009_999, "allowed"))
        assertEquals(AccountState.RateLimited(1_700_000_000), accountStatus("work", u, loggedOut = false, nowSec = 0))
    }

    @Test
    fun aRejectedOverageWindowIsRateLimited() {
        for (name in listOf("seven-day-overage-included", "seven_day_overage_included")) {
            val u = usage("work",
                UsageWindow("five-hour", 20, 1_700_000_000, "allowed"),
                UsageWindow(name, 100, 1_700_500_000, "rejected"))
            assertEquals(AccountState.RateLimited(1_700_500_000), accountStatus("work", u, loggedOut = false, nowSec = 0))
        }
    }

    @Test
    fun windowLabelsReadHyphenatedOrUnderscored() {
        assertEquals("Weekly · Extra usage", usageWindowLabel("seven-day-overage-included"))
        assertEquals("Weekly · Extra usage", usageWindowLabel("seven_day_overage_included"))
        assertEquals("Session (5h)", usageWindowLabel("five_hour"))
        assertEquals("Weekly · Opus", usageWindowLabel("seven-day-opus"))
        assertEquals("some_new_window", usageWindowLabel("some_new_window"))
    }

    @Test
    fun rejectedWithNoResetTimeOmitsIt() {
        val u = usage("work", UsageWindow("five-hour", 100, 0, "rejected"))
        assertEquals(AccountState.RateLimited(null), accountStatus("work", u, loggedOut = false, nowSec = 0))
    }

    @Test
    fun loggedOutWinsOverEverything() {
        val u = usage("work", UsageWindow("five-hour", 100, 1_700_000_000, "rejected"))
        assertEquals(AccountState.LoggedOut, accountStatus("work", u, loggedOut = true, nowSec = 0))
        assertEquals(AccountState.LoggedOut, accountStatus("work", null, loggedOut = true, nowSec = 0))
    }

    @Test
    fun onlyTheNamedAccountIsRead() {
        val u = DeviceUsage(listOf(
            AccountUsage("work", listOf(UsageWindow("five-hour", 100, 5, "rejected")), 0),
            AccountUsage("personal", listOf(UsageWindow("five-hour", 10, 5, "allowed")), 0),
        ), null)
        assertEquals(AccountState.OK, accountStatus("personal", u, loggedOut = false, nowSec = 0))
        assertEquals(AccountState.RateLimited(5), accountStatus("work", u, loggedOut = false, nowSec = 0))
    }

    @Test
    fun accountLoggedOutReadsLatestStatusDetail() {
        val a = Sid("~zod", "0v1")
        val b = Sid("~zod", "0v2")
        val summaries = listOf(
            SessionSummary(a, "~nec", "claude-code", "/", "failed", 0, account = "work"),
            SessionSummary(b, "~nec", "claude-code", "/", "failed", 0, account = "personal"),
        )
        val sessions = mapOf(
            a to SessionUiState(log = listOf(
                1L to SessionEvent.Status("running", ""),
                2L to SessionEvent.Status("failed", "logged-out: Not logged in"),
            )),
            b to SessionUiState(log = listOf(
                1L to SessionEvent.Status("failed", "disk full"),
            )),
        )
        assertEquals(true, accountLoggedOut("work", "~nec", summaries, sessions))
        assertEquals(false, accountLoggedOut("personal", "~nec", summaries, sessions))
        // a later non-auth status clears it
        val cleared = sessions + (a to SessionUiState(log = listOf(
            2L to SessionEvent.Status("failed", "logged-out: x"),
            3L to SessionEvent.Status("running", ""),
        )))
        assertEquals(false, accountLoggedOut("work", "~nec", summaries, cleared))
        // host must match
        assertEquals(false, accountLoggedOut("work", "~bus", summaries, sessions))
    }
}
