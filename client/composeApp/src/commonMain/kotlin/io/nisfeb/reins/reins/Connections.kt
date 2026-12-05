package io.nisfeb.reins.reins

import io.nisfeb.reins.urbit.asLong
import io.nisfeb.reins.urbit.asStr
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Service connections (protocol 20): a mail account, or a plain secret
 * (an API key, a token), a session may use.
 * The secret lives on one machine (its host), in its harness's
 * connections.json; the ship keeps what the app shows here: the name,
 * grants by project, which scopes ask first, and who a send may reach.
 * The client lists them (`/x/connections`) and edits them
 * (`reins-connection`). A put's fields go once, to the host, and are never
 * kept on the ship or here.
 */

enum class ConnKind(val wire: String, val label: String) {
    Imap("imap", "Mail (IMAP)"), Gmail("gmail", "Gmail"), Secret("secret", "Secret");
    val mail: Boolean get() = this != Secret
    companion object { fun of(s: String?): ConnKind? = entries.firstOrNull { it.wire == s } }
}

/** What a grant lets a session do, least first. */
enum class ConnScope(val wire: String, val label: String, val blurb: String) {
    Read("read", "Read", "search and read mail"),
    Organize("organize", "Organize", "mark, move and label"),
    Draft("draft", "Draft", "write drafts"),
    Send("send", "Send", "send mail, to the allowlist only"),
    /** A plain secret's only scope: set in the session's environment, where it can read it. */
    Use("use", "Use", "read it as an environment variable");
    companion object { fun of(s: String?): ConnScope? = entries.firstOrNull { it.wire == s } }
}

/** The scopes a kind may be granted, as the desk checks them (+scopes-fit). */
fun scopesFor(kind: ConnKind): List<ConnScope> =
    if (kind.mail) ConnScope.entries.filter { it != ConnScope.Use } else listOf(ConnScope.Use)

enum class ConnStatus(val wire: String) {
    Ok("ok"), Failing("failing"), Reauth("reauth"), Unknown("unknown"), Gone("gone");
    companion object { fun of(s: String?): ConnStatus = entries.firstOrNull { it.wire == s } ?: Unknown }
}

/** The grant key for chats without a project. */
const val GENERAL_GRANT = ""

data class Connection(
    val id: String,
    val name: String,
    val kind: ConnKind,
    val host: String,
    val address: String,
    val status: ConnStatus,
    val detail: String,
    /** When it was last checked, unix seconds; null for never. */
    val checked: Long?,
    /** Project name ([GENERAL_GRANT] for chats without one) to its scopes. */
    val grants: Map<String, Set<ConnScope>>,
    val confirm: Set<ConnScope>,
    val allow: List<String>,
)

private fun scopesOf(e: JsonElement?): Set<ConnScope> =
    (e as? JsonArray).orEmpty().mapNotNull { ConnScope.of(it.asStr()) }.toSet()

/** `/x/connections`; a malformed row is dropped. */
fun parseConnections(json: JsonElement): List<Connection> = (json as? JsonArray).orEmpty().mapNotNull { e ->
    val o = e as? JsonObject ?: return@mapNotNull null
    Connection(
        id = o["id"].asStr() ?: return@mapNotNull null,
        name = o["name"].asStr().orEmpty(),
        kind = ConnKind.of(o["kind"].asStr()) ?: return@mapNotNull null,
        host = o["host"].asStr() ?: return@mapNotNull null,
        address = o["address"].asStr().orEmpty(),
        status = ConnStatus.of(o["status"].asStr()),
        detail = o["detail"].asStr().orEmpty(),
        checked = o["checked"].asLong(),
        grants = (o["grants"] as? JsonArray).orEmpty().mapNotNull { g ->
            val go = g as? JsonObject ?: return@mapNotNull null
            val p = go["project"].asStr() ?: return@mapNotNull null
            p to scopesOf(go["scopes"])
        }.toMap(),
        confirm = scopesOf(o["confirm"]),
        allow = (o["allow"] as? JsonArray).orEmpty().mapNotNull { it.asStr() },
    )
}

private fun scopesJson(s: Set<ConnScope>) = buildJsonArray {
    ConnScope.entries.filter { it in s }.forEach { add(JsonPrimitive(it.wire)) }
}

/** Add or replace a connection's secret: [fields] is the JSON its host's harness reads. */
fun connectionPut(id: String, host: String, kind: ConnKind, name: String, fields: String): JsonObject = buildJsonObject {
    put("action", "put"); put("id", id); put("host", host); put("kind", kind.wire); put("name", name); put("fields", fields)
}
/** Grant [scopes] to [project] ([GENERAL_GRANT] for chats without one); none takes the grant away. */
fun connectionGrant(id: String, project: String, scopes: Set<ConnScope>): JsonObject = buildJsonObject {
    put("action", "grant"); put("id", id); put("project", project); put("scopes", scopesJson(scopes))
}
fun connectionConfirm(id: String, scopes: Set<ConnScope>): JsonObject = buildJsonObject {
    put("action", "confirm"); put("id", id); put("scopes", scopesJson(scopes))
}
fun connectionAllow(id: String, allow: List<String>): JsonObject = buildJsonObject {
    put("action", "allow"); put("id", id); put("allow", buildJsonArray { allow.forEach { add(JsonPrimitive(it)) } })
}
fun connectionRename(id: String, name: String): JsonObject = buildJsonObject {
    put("action", "rename"); put("id", id); put("name", name)
}
fun connectionCheck(id: String): JsonObject = buildJsonObject { put("action", "check"); put("id", id) }
fun connectionRemove(id: String): JsonObject = buildJsonObject { put("action", "remove"); put("id", id) }

/** The desk's limits (lib/reins +conn-name-ok, +de-allow). */
const val CONN_NAME_MAX_BYTES = 60
const val CONN_ALLOW_MAX = 200

/**
 * One allowlist entry as the desk takes it: an address, `@domain` for a
 * whole domain, or `*` for anyone; lowercased and trimmed. Null when it is
 * none of those.
 */
fun allowEntry(raw: String): String? {
    val s = raw.trim().lowercase()
    if (s == "*") return s
    if (s.isEmpty() || s.any { it.isWhitespace() } || '@' !in s || utf8Bytes(s) >= 255) return null
    val at = s.lastIndexOf('@')
    val domain = s.substring(at + 1)
    if (domain.isEmpty() || '.' !in domain || s.indexOf('@') != at) return null
    return s
}

/** An allowlist typed one per line or comma separated: the good entries, and the first bad one. */
fun parseAllowlist(text: String): Pair<List<String>, String?> {
    val parts = text.split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }
    val bad = parts.firstOrNull { allowEntry(it) == null }
    return parts.mapNotNull(::allowEntry).distinct() to bad
}

/** The Fastmail preset: its servers, the address as the login. */
const val FASTMAIL_IMAP = "imap.fastmail.com"
const val FASTMAIL_SMTP = "smtp.fastmail.com"

/**
 * The add form for an IMAP account. The password is held only while the
 * form is open and goes to the host in [fields]; [problem] says what is
 * missing, null when it can be sent.
 */
data class ImapDraft(
    val id: String? = null,
    val name: String = "Fastmail",
    val host: String = "",
    val address: String = "",
    val password: String = "",
    val imapHost: String = FASTMAIL_IMAP,
    val imapPort: Int = 993,
    val smtpHost: String = FASTMAIL_SMTP,
    val smtpPort: Int = 465,
    /** A different login name than the address (rare). */
    val user: String = "",
) {
    val problem: String?
        get() = when {
            name.isBlank() -> "Give it a name"
            utf8Bytes(name.trim()) > CONN_NAME_MAX_BYTES -> "The name is too long"
            host.isBlank() -> "Pick the machine that keeps it"
            allowEntry(address) == null || address.trim() == "*" -> "Enter its email address"
            password.isEmpty() -> "Enter its app password"
            imapHost.isBlank() || smtpHost.isBlank() -> "Enter its mail servers"
            imapPort !in 1..65535 || smtpPort !in 1..65535 -> "A port is out of range"
            else -> null
        }

    fun fields(): String = buildJsonObject {
        put("address", address.trim())
        put("password", password)
        if (user.isNotBlank()) put("user", user.trim())
        put("imapHost", imapHost.trim()); put("imapPort", imapPort)
        put("smtpHost", smtpHost.trim()); put("smtpPort", smtpPort)
    }.toString()

    fun toPut(newId: () -> String = UvKey::random): JsonObject =
        connectionPut(id ?: newId(), host, ConnKind.Imap, name.trim(), fields())
}

/** A connection's state in a few words, for its card. A secret's address is its variable's name. */
fun connStatusLabel(c: Connection): String = when (c.status) {
    ConnStatus.Ok -> if (c.kind == ConnKind.Secret) (if (c.address.isNotBlank()) "Stored as \$${c.address}" else "Stored")
        else if (c.address.isNotBlank()) "Connected as ${c.address}" else "Connected"
    ConnStatus.Failing -> "Failing"
    ConnStatus.Reauth -> "Sign in again"
    ConnStatus.Unknown -> "Not checked yet"
    ConnStatus.Gone -> "Not on its machine"
}

/** The connections a project's sessions get, and what each lets them do. */
fun grantsFor(cs: List<Connection>, project: String): List<Pair<Connection, Set<ConnScope>>> =
    cs.mapNotNull { c -> c.grants[project]?.takeIf { it.isNotEmpty() }?.let { c to it } }

/** "Read, Send" */
fun scopesLabel(s: Set<ConnScope>): String = ConnScope.entries.filter { it in s }.joinToString(", ") { it.label }

/** The desk's and harness's limits on a plain secret. */
const val SECRET_VALUE_MAX = 16_384
private val ENV_NAME = Regex("^[A-Z][A-Z0-9_]{0,63}$")
private val ENV_KEPT = setOf("PATH", "HOME", "USER", "LOGNAME", "SHELL", "TERM", "TMPDIR", "LANG", "PWD", "HOSTNAME", "DISPLAY", "EDITOR", "VISUAL", "PAGER")
private val ENV_KEPT_PREFIX = listOf("LD_", "DYLD_", "NODE_", "NPM_", "CLAUDE_", "ANTHROPIC_", "REINS_", "GIT_", "SSH_", "XDG_", "LC_")

/** A variable a secret may set, as the harness takes it: capitals, digits and _, and none a session runs on. */
fun envNameOk(n: String): Boolean =
    ENV_NAME.matches(n) && n !in ENV_KEPT && ENV_KEPT_PREFIX.none { n.startsWith(it) }

/**
 * The add form for a plain secret: its value, held only while the form is
 * open, goes to the host in [fields], set there as [env] in the sessions
 * granted Use.
 */
data class SecretDraft(
    val id: String? = null,
    val name: String = "",
    val host: String = "",
    val env: String = "",
    val value: String = "",
) {
    val problem: String?
        get() = when {
            name.isBlank() -> "Give it a name"
            utf8Bytes(name.trim()) > CONN_NAME_MAX_BYTES -> "The name is too long"
            host.isBlank() -> "Pick the machine that keeps it"
            !envNameOk(env.trim()) -> "The variable name must be capitals, digits and _, and not one a session runs on"
            value.isBlank() -> "Enter its value"
            value.trim().length > SECRET_VALUE_MAX -> "The value is too long"
            else -> null
        }

    fun fields(): String = buildJsonObject { put("value", value.trim()); put("env", env.trim()) }.toString()

    fun toPut(newId: () -> String = UvKey::random): JsonObject =
        connectionPut(id ?: newId(), host, ConnKind.Secret, name.trim(), fields())
}

/** How a call on a connection went. */
enum class ConnOutcome(val wire: String, val label: String) {
    Ok("ok", "done"), Refused("refused", "refused"), Denied("denied", "you said no"), Failed("failed", "failed");
    companion object { fun of(s: String?): ConnOutcome? = entries.firstOrNull { it.wire == s } }
}

/** One call a session made on a connection: when ([at], unix s), its session, who ran it, the tool and how it went. */
data class ConnEvent(val at: Long, val sid: Sid?, val who: String, val tool: String, val outcome: ConnOutcome, val note: String)

/** `/x/connection-log/<id>`, newest first; a malformed entry is dropped. */
fun parseConnLog(json: JsonElement): List<ConnEvent> = (json as? JsonArray).orEmpty().mapNotNull { e ->
    val o = e as? JsonObject ?: return@mapNotNull null
    val sid = (o["sid"] as? JsonObject)?.let { s ->
        val c = s["controller"].asStr(); val k = s["key"].asStr()
        if (c != null && k != null) Sid(c, k) else null
    }
    ConnEvent(
        at = o["at"].asLong() ?: return@mapNotNull null,
        sid = sid,
        who = o["who"].asStr().orEmpty(),
        tool = o["tool"].asStr().orEmpty(),
        outcome = ConnOutcome.of(o["outcome"].asStr()) ?: return@mapNotNull null,
        note = o["note"].asStr().orEmpty(),
    )
}
