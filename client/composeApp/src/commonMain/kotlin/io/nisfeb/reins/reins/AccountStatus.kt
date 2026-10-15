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
