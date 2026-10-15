package io.nisfeb.reins.reins

/**
 * An account's current standing, derived from the client's own reports (no
 * wire change): [OK] means usable; [RateLimited] means a usage window is at or
 * over its limit (the provider is rejecting), with [resetsAt] unix seconds when
 * known; [LoggedOut] means a session on the account last failed with an
 * auth/login error (its status detail began with `logged-out:`).
 */
sealed interface AccountState {
    data object OK : AccountState
    data class RateLimited(val resetsAt: Long?) : AccountState
    data object LoggedOut : AccountState
}

/** A session whose latest status detail starts with this is an auth/login failure. */
const val LOGGED_OUT_PREFIX = "logged-out:"

/**
 * The status of the account [id] on one machine, from its [usage] windows and
 * whether any session on it last failed logged-out ([loggedOut]). LoggedOut
 * wins (nothing runs until re-auth), then RateLimited (a rejected window),
 * else OK. [usage] holds every account's windows for the machine; only [id]'s
 * are read. When a rejected window is found, its reset time rides along.
 */
fun accountStatus(id: String, usage: DeviceUsage?, loggedOut: Boolean): AccountState {
    if (loggedOut) return AccountState.LoggedOut
    val windows = usage?.accounts.orEmpty().firstOrNull { it.account == id }?.windows.orEmpty()
    val rejected = windows.firstOrNull { it.status == "rejected" }
    return if (rejected != null) AccountState.RateLimited(rejected.resets.takeIf { it > 0 }) else AccountState.OK
}

/**
 * Whether any session in [summaries] on the account [id] (at machine [host])
 * last failed with an auth/login error: its latest status detail (from its
 * [sessions] log) starts with [LOGGED_OUT_PREFIX]. A session whose latest
 * status is anything else does not count (a re-auth and restart clears it).
 */
fun accountLoggedOut(
    id: String, host: String,
    summaries: List<SessionSummary>,
    sessions: Map<Sid, SessionUiState>,
): Boolean = summaries.any { s ->
    s.host == host && s.account == id && latestStatusDetail(sessions[s.sid]).let {
        it != null && it.startsWith(LOGGED_OUT_PREFIX)
    }
}

/** The detail of the latest Status event in a session's log; null when none. */
fun latestStatusDetail(state: SessionUiState?): String? =
    state?.log?.lastOrNull { it.second is SessionEvent.Status }
        ?.let { (it.second as SessionEvent.Status).detail }

/** One machine that advertises an account, and whether it is logged out there. */
data class AccountMachine(val host: String, val loggedOut: Boolean)

/**
 * One Claude account the cluster knows, collapsed across the machines that run
 * it. A Claude account's rate limits are account-global (the same whichever
 * machine hit them), so [windows] holds that one set and [rateState] the chip
 * derived from it (never LoggedOut: login is per-machine, not global). Only
 * login state differs per box, so [machines] lists every machine advertising
 * the account with its own logged-out flag, sorted by host.
 */
data class AccountEntry(
    val id: String,
    val windows: List<UsageWindow>,
    val rateState: AccountState,
    val machines: List<AccountMachine>,
)

/**
 * Collapse per-machine data into one [AccountEntry] per account id. [hosts] is
 * every machine the client knows; [accountsOf] its advertised account ids;
 * [usage] each host's reported windows; [loggedOutOn] whether an account is
 * logged out on a host. For each account id (first-seen order across hosts),
 * the global [AccountEntry.windows] come from the machine whose [AccountUsage.at]
 * for that account is latest (ties keep the first seen), [AccountEntry.rateState]
 * is [accountStatus] over those windows with loggedOut=false, and
 * [AccountEntry.machines] is every advertising host with its own logged-out flag.
 */
fun accountEntries(
    hosts: List<String>,
    accountsOf: (String) -> List<String>,
    usage: Map<String, DeviceUsage>,
    loggedOutOn: (host: String, account: String) -> Boolean,
): List<AccountEntry> {
    // account id -> the hosts advertising it, in first-seen order
    val byId = LinkedHashMap<String, MutableList<String>>()
    hosts.forEach { host ->
        accountsOf(host).forEach { id -> byId.getOrPut(id) { mutableListOf() }.add(host) }
    }
    return byId.map { (id, advertisers) ->
        // the account's global windows: from the host whose report is newest
        var best: AccountUsage? = null
        advertisers.forEach { host ->
            val au = usage[host]?.accounts?.firstOrNull { it.account == id }
            if (au != null && (best == null || au.at > best!!.at)) best = au
        }
        val windows = best?.windows.orEmpty()
        val rejected = windows.firstOrNull { it.status == "rejected" }
        val rateState = if (rejected != null) {
            AccountState.RateLimited(rejected.resets.takeIf { it > 0 })
        } else AccountState.OK
        val machines = advertisers.map { host -> AccountMachine(host, loggedOutOn(host, id)) }
            .sortedBy { it.host }
        AccountEntry(id, windows, rateState, machines)
    }
}
