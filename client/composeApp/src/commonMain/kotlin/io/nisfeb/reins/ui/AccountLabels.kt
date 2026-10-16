package io.nisfeb.reins.ui

import androidx.compose.runtime.compositionLocalOf

/**
 * How the app names a Claude account on a machine: by the login (email) the
 * machine reports for it. An id (claude1, claude2) is only that machine's
 * config key and says nothing about which account it is; the same id can be a
 * different account on another machine. [logins] is the machine's checked
 * logins ([claudeLogins]): an id missing from it is logged out there; null
 * means the machine doesn't report them (an older harness), so the id is all
 * there is. A blank login is logged in with nobody to name (a setup-token with no
email configured): the id again. Two ids on one login on the same machine keep
their id beside it.
 */
fun accountLabel(logins: Map<String, String>?, account: String): String {
    val id = account.ifBlank { "default" }
    if (logins == null) return id
    val email = logins[account] ?: return "$id (logged out)"
    if (email.isBlank()) return id
    return if (logins.count { it.value == email } > 1) "$email ($id)" else email
}

/** [accountLabel] for (machine, account id), from the client's inventory; the bare id until provided. */
val LocalAccountLabel = compositionLocalOf<(host: String, account: String) -> String> {
    { _, account -> account.ifBlank { "default" } }
}
