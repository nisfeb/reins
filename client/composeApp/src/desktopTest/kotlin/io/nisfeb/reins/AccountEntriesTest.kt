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
 * [accountEntries] collapses per-machine data into one entry per Claude account
 * (by its reported login, else its id): a Claude account's limits are
 * account-global, only login state is per-machine.
 */
class AccountEntriesTest {

    // foundation + beast both advertise the same two accounts (claude1, claude2)
    private val hosts = listOf("~foundation", "~beast")
    private val accountsOf: (String) -> List<String> = { listOf("claude1", "claude2") }

    @Test
    fun twoMachinesSameTwoAccountsMakeExactlyTwoEntries() {
        val usage = emptyMap<String, DeviceUsage>()
        val entries = accountEntries(hosts, accountsOf, usage, loggedOutOn = { _, _ -> false }, nowSec = 0)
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
        val entries = accountEntries(hosts, { listOf("claude1") }, usage, loggedOutOn = { _, _ -> false }, nowSec = 0)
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
        assertEquals(AccountMachine("~beast", loggedOut = true, account = "claude1"), machines.first { it.host == "~beast" })
        assertEquals(AccountMachine("~foundation", loggedOut = false, account = "claude1"), machines.first { it.host == "~foundation" })
    }

    @Test
    fun rateStateReflectsARejectedGlobalWindow() {
        val usage = mapOf(
            "~foundation" to DeviceUsage(listOf(
                AccountUsage("claude1", listOf(UsageWindow("five-hour", 100, 1_700_000_000, "rejected")), at = 50),
            ), null),
        )
        val entries = accountEntries(hosts, { listOf("claude1") }, usage, loggedOutOn = { _, _ -> false }, nowSec = 0)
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

    @Test
    fun anIdMappedToDifferentLoginsOnTwoMachinesStaysTwoAccounts() {
        // foundation: claude1 = a, claude2 = b; beast has them swapped
        val login = mapOf(
            ("~foundation" to "claude1") to "a@x.io", ("~foundation" to "claude2") to "b@x.io",
            ("~beast" to "claude1") to "b@x.io", ("~beast" to "claude2") to "a@x.io",
        )
        val w = { u: Long -> listOf(UsageWindow("five-hour", u, 9, "allowed")) }
        // beast's claude2 (= a) is the newest report of a; foundation's claude2 (= b) of b
        val usage = mapOf(
            "~foundation" to DeviceUsage(listOf(
                AccountUsage("claude1", w(10), at = 100), AccountUsage("claude2", w(70), at = 300),
            ), null),
            "~beast" to DeviceUsage(listOf(
                AccountUsage("claude1", w(60), at = 200), AccountUsage("claude2", w(20), at = 400),
            ), null),
        )
        val entries = accountEntries(hosts, accountsOf, usage, loggedOutOn = { _, _ -> false }, nowSec = 0,
            loginOf = { h, a -> login[h to a] })
        assertEquals(listOf("a@x.io", "b@x.io"), entries.map { it.id })
        // each login's limits come only from the ids that really are it
        assertEquals(w(20), entries[0].windows)
        assertEquals(w(70), entries[1].windows)
        assertEquals(listOf("~beast" to "claude2", "~foundation" to "claude1"),
            entries[0].machines.map { it.host to it.account })
    }

    @Test
    fun twoIdsOnOneLoginAreOneAccount() {
        val entries = accountEntries(listOf("~foundation"), accountsOf, emptyMap(), loggedOutOn = { _, _ -> false }, nowSec = 0,
            loginOf = { _, _ -> "a@x.io" })
        assertEquals(listOf("a@x.io"), entries.map { it.id })
        assertEquals(listOf("claude1", "claude2"), entries.single().machines.map { it.account })
    }

    @Test
    fun aMachineThatReportsNoLoginKeepsItsIds() {
        // ~beast runs an older harness: its ids stand alone, ~foundation's group by login
        val entries = accountEntries(hosts, { listOf("claude1") }, emptyMap(), loggedOutOn = { _, _ -> false }, nowSec = 0,
            loginOf = { h, _ -> if (h == "~foundation") "a@x.io" else null })
        assertEquals(listOf("a@x.io", "claude1"), entries.map { it.id })
    }
}
