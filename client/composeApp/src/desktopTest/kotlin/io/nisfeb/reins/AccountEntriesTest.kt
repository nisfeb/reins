package io.nisfeb.reins

import io.nisfeb.reins.reins.AccountMachine
import io.nisfeb.reins.reins.AccountState
import io.nisfeb.reins.reins.AccountUsage
import io.nisfeb.reins.reins.DeviceUsage
import io.nisfeb.reins.reins.UsageWindow
import io.nisfeb.reins.reins.accountEntries
import org.junit.Test
import kotlin.test.assertEquals

/**
 * [accountEntries] collapses per-machine data into one entry per account id: a
 * Claude account's limits are account-global, only login state is per-machine.
 */
class AccountEntriesTest {

    // foundation + beast both advertise the same two accounts (claude1, claude2)
    private val hosts = listOf("~foundation", "~beast")
    private val accountsOf: (String) -> List<String> = { listOf("claude1", "claude2") }

    @Test
    fun twoMachinesSameTwoAccountsMakeExactlyTwoEntries() {
        val usage = emptyMap<String, DeviceUsage>()
        val entries = accountEntries(hosts, accountsOf, usage, loggedOutOn = { _, _ -> false })
        assertEquals(listOf("claude1", "claude2"), entries.map { it.id })
        // each account lists both machines, sorted by host
        entries.forEach { e ->
            assertEquals(listOf("~beast", "~foundation"), e.machines.map { it.host })
        }
    }

    @Test
    fun windowsComeFromTheMachineWithTheNewerReport() {
        // foundation reported claude1 at t=100, beast at t=200 (newer): beast's windows win
        val usage = mapOf(
            "~foundation" to DeviceUsage(listOf(
                AccountUsage("claude1", listOf(UsageWindow("five-hour", 10, 5, "allowed")), at = 100),
            ), null),
            "~beast" to DeviceUsage(listOf(
                AccountUsage("claude1", listOf(UsageWindow("five-hour", 80, 9, "allowed-warning")), at = 200),
            ), null),
        )
        val entries = accountEntries(hosts, { listOf("claude1") }, usage, loggedOutOn = { _, _ -> false })
        val c1 = entries.single()
        assertEquals(listOf(UsageWindow("five-hour", 80, 9, "allowed-warning")), c1.windows)
    }

    @Test
    fun aLoggedOutMachineShowsInMachinesWithTheFlag() {
        val entries = accountEntries(
            hosts, { listOf("claude1") }, emptyMap(),
            loggedOutOn = { host, _ -> host == "~beast" },
        )
        val machines = entries.single().machines
        assertEquals(AccountMachine("~beast", loggedOut = true), machines.first { it.host == "~beast" })
        assertEquals(AccountMachine("~foundation", loggedOut = false), machines.first { it.host == "~foundation" })
    }

    @Test
    fun rateStateReflectsARejectedGlobalWindow() {
        val usage = mapOf(
            "~foundation" to DeviceUsage(listOf(
                AccountUsage("claude1", listOf(UsageWindow("five-hour", 100, 1_700_000_000, "rejected")), at = 50),
            ), null),
        )
        val entries = accountEntries(hosts, { listOf("claude1") }, usage, loggedOutOn = { _, _ -> false })
        // the global chip is rate-limited (never logged-out: login is per-machine)
        assertEquals(AccountState.RateLimited(1_700_000_000), entries.single().rateState)
    }

    @Test
    fun loggedOutOnAMachineDoesNotMakeTheGlobalChipLoggedOut() {
        val entries = accountEntries(
            hosts, { listOf("claude1") }, emptyMap(),
            loggedOutOn = { _, _ -> true },
        )
        assertEquals(AccountState.OK, entries.single().rateState)
    }
}
