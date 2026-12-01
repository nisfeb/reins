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
fun accountStatus(id: String, usage: DeviceUsage?, loggedOut: Boolean, nowSec: Long = nowSeconds()): AccountState {
    if (loggedOut) return AccountState.LoggedOut
    val windows = usage?.accounts.orEmpty().firstOrNull { it.account == id }?.windows.orEmpty().map { it.asOf(nowSec) }
    // any window counts, whatever its name (seven-day-overage-included too)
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

/** The detail of the latest (non-signal) Status event in a session's log; null when none. */
fun latestStatusDetail(state: SessionUiState?): String? =
    state?.log?.let { latestStatus(it)?.detail }

/**
 * One machine that advertises an account: the [account] id it uses there (ids
 * are per machine, so one login may go by different ids) and whether it is
 * logged out there.
 */
data class AccountMachine(val host: String, val loggedOut: Boolean, val account: String)

/**
 * One Claude account the cluster knows, collapsed across the machines that run
 * it. [id] is the login (email) the machines report for it, or the account id
 * where none is reported. A Claude account's rate limits are account-global (the same whichever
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
    /** When [windows] were reported (unix seconds), 0 when none were. */
    val at: Long = 0,
    /**
     * How to sign a machine in, for an agent reins can't log in itself (its
     * CLI keeps its own login): shown in place of the setup-token action.
     * null for a Claude account.
     */
    val signInHint: String? = null,
)

/**
 * Collapse per-machine data into one [AccountEntry] per Claude account. [hosts]
 * is every machine the client knows; [accountsOf] its advertised account ids;
 * [loginOf] the login (email) a host reports for one of its ids, when it does;
 * [usage] each host's reported windows; [loggedOutOn] whether an account is
 * logged out on a host. Entries group by login where known, else by id, so two
 * machines that map an id to different logins (or two ids to one login) still
 * show each real account once. Per entry (first-seen order across hosts), the
 * global [AccountEntry.windows] come from the (host, id) whose [AccountUsage.at]
 * is latest (ties keep the first seen), [AccountEntry.rateState] is derived from
 * those windows, and [AccountEntry.machines] is every (host, id) in the group
 * with its own logged-out flag, sorted by host then id.
 */
fun accountEntries(
    hosts: List<String>,
    accountsOf: (String) -> List<String>,
    usage: Map<String, DeviceUsage>,
    loggedOutOn: (host: String, account: String) -> Boolean,
    loginOf: (host: String, account: String) -> String? = { _, _ -> null },
    nowSec: Long = nowSeconds(),
): List<AccountEntry> {
    // login (or id) -> the (host, id) pairs under it, in first-seen order
    val groups = LinkedHashMap<String, MutableList<Pair<String, String>>>()
    hosts.forEach { host ->
        accountsOf(host).forEach { id -> groups.getOrPut(loginOf(host, id) ?: id) { mutableListOf() }.add(host to id) }
    }
    return groups.map { (key, members) ->
        // the account's global windows: from the (host, id) whose report is newest
        var best: AccountUsage? = null
        members.forEach { (host, id) ->
            val au = usage[host]?.accounts?.firstOrNull { it.account == id }
            if (au != null && (best == null || au.at > best!!.at)) best = au
        }
        // a window whose reset passed since the report is a fresh one
        val windows = best?.windows.orEmpty().map { it.asOf(nowSec) }
        val rejected = windows.firstOrNull { it.status == "rejected" }
        val rateState = if (rejected != null) {
            AccountState.RateLimited(rejected.resets.takeIf { it > 0 })
        } else AccountState.OK
        val machines = members.map { (host, id) -> AccountMachine(host, loggedOutOn(host, id), id) }
            .sortedWith(compareBy({ it.host }, { it.account }))
        AccountEntry(key, windows, rateState, machines, best?.at ?: 0)
    }
}

/** The Antigravity card's title: its CLI can't say which Google login it holds. */
const val ANTIGRAVITY_ACCOUNT = "Antigravity (Gemini)"

/**
 * One Antigravity quota window's label: agy's model group without its
 * " Models" tail ("Gemini", "Claude and GPT"), then the window's length in
 * the words the Claude cards use.
 */
fun antigravityWindowLabel(group: String, kind: String): String {
    val g = group.replace(Regex("\\s+models$", RegexOption.IGNORE_CASE), "").trim()
    val k = when (kind) {
        "5h" -> "Session (5h)"
        "weekly" -> "Weekly (7d)"
        else -> kind
    }
    return listOf(g, k).filter { it.isNotBlank() }.joinToString(" · ")
}

/**
 * The cluster's one Antigravity card, from each machine's antigravity agent
 * meta (`{"signedIn":bool,"usage":{"at":s,"windows":[...]}}`, the harness
 * asks agy's own /usage). [metaOf] gives a host's meta, null where the
 * machine lists no Antigravity agent. Its quota belongs to the Google login,
 * so the newest report with windows stands for all (the machines are
 * assumed signed in to one login: agy can't say which); each machine keeps its own sign-in.
 * null when no machine runs Antigravity.
 */
fun antigravityEntry(hosts: List<String>, metaOf: (String) -> String?, nowSec: Long = nowSeconds()): AccountEntry? {
    val machines = mutableListOf<AccountMachine>()
    var best: AccountUsage? = null
    hosts.distinct().forEach { host ->
        val meta = metaOf(host) ?: return@forEach
        val o = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(meta) as? kotlinx.serialization.json.JsonObject }.getOrNull()
        val signedIn = (o?.get("signedIn") as? kotlinx.serialization.json.JsonPrimitive)?.content
        machines += AccountMachine(host, signedIn == "false", "antigravity")
        val u = o?.get("usage") as? kotlinx.serialization.json.JsonObject ?: return@forEach
        fun kotlinx.serialization.json.JsonObject.str(k: String) = (get(k) as? kotlinx.serialization.json.JsonPrimitive)?.content
        val at = u.str("at")?.toLongOrNull() ?: 0
        val windows = (u["windows"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { w ->
            val wo = w as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            UsageWindow(
                window = antigravityWindowLabel(wo.str("group").orEmpty(), wo.str("kind").orEmpty()),
                util = wo.str("util")?.toDoubleOrNull()?.toLong() ?: return@mapNotNull null,
                resets = wo.str("resets")?.toLongOrNull() ?: 0,
                status = wo.str("status") ?: "allowed",
            )
        }
        // a report with no windows never hides one with some
        val b = best
        if (b == null || (windows.isNotEmpty() && (b.windows.isEmpty() || at > b.at)) || (b.windows.isEmpty() && at > b.at))
            best = AccountUsage("antigravity", windows, at)
    }
    if (machines.isEmpty()) return null
    val windows = best?.windows.orEmpty().map { it.asOf(nowSec) }
    val rejected = windows.firstOrNull { it.status == "rejected" }
    return AccountEntry(
        id = ANTIGRAVITY_ACCOUNT,
        windows = windows,
        rateState = if (rejected != null) AccountState.RateLimited(rejected.resets.takeIf { it > 0 }) else AccountState.OK,
        machines = machines.sortedBy { it.host },
        at = best?.at ?: 0,
        signInHint = "run  agy acp --login  on it once",
    )
}
