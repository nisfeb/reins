package io.nisfeb.reins

import io.nisfeb.reins.reins.AccountState
import io.nisfeb.reins.reins.AccountUsage
import io.nisfeb.reins.reins.DeviceUsage
import io.nisfeb.reins.reins.UsageWindow
import io.nisfeb.reins.reins.accountEntries
import io.nisfeb.reins.reins.accountStatus
import io.nisfeb.reins.reins.usageLimited
import org.junit.Test
import kotlin.test.assertEquals

/**
 * A usage report only comes with an account's turns, so a quiet account's
 * last one can outlive its window. Seen 2026-11-08: foundation's claude1
 * still read "seven-day 99% rejected, resets Nov 1" a week after the reset,
 * and Machines kept saying "Claude usage limited".
 */
class UsageExpiryTest {
    private val nov1 = 1793516400L          // the window's reset
    private val oct31 = nov1 - 8 * 3600     // when it was reported
    private val nov8 = nov1 + 7 * 86_400    // now, a week later

    private val stale = DeviceUsage(listOf(AccountUsage("claude1",
        listOf(UsageWindow("seven-day", 99, nov1, "rejected")), oct31)), null)

    @Test fun aRejectedWindowPastItsResetIsNotLimited() {
        assertEquals(true, usageLimited(stale, nowSec = oct31 + 60))
        assertEquals(false, usageLimited(stale, nowSec = nov8))
    }

    @Test fun theAccountIsOkOnceItsWindowReset() {
        assertEquals(AccountState.RateLimited(nov1), accountStatus("claude1", stale, loggedOut = false, nowSec = oct31 + 60))
        assertEquals(AccountState.OK, accountStatus("claude1", stale, loggedOut = false, nowSec = nov8))
    }

    @Test fun theAccountsScreenShowsAFreshWindowAndWhenItWasReported() {
        val e = accountEntries(listOf("~lodnyd"), { listOf("claude1") }, mapOf("~lodnyd" to stale),
            { _, _ -> false }, nowSec = nov8).single()
        assertEquals(AccountState.OK, e.rateState)
        assertEquals(listOf(UsageWindow("seven-day", 0, nov1, "allowed")), e.windows)
        assertEquals(oct31, e.at)
        // a window not yet reset is shown as reported
        val live = accountEntries(listOf("~lodnyd"), { listOf("claude1") }, mapOf("~lodnyd" to stale),
            { _, _ -> false }, nowSec = oct31 + 60).single()
        assertEquals(99, live.windows.single().util)
    }
}
