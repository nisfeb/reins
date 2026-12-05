package io.nisfeb.reins.reins

import io.nisfeb.reins.urbit.asStr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Signing a Gmail connection in: Google's OAuth for installed apps, with
 * PKCE and a loopback redirect. The user brings their own OAuth client
 * (a "Desktop app" client in their Google Cloud project), so no Google
 * client ships with reins. The flow ends in a refresh token, which goes
 * with the client's id and secret to the connection's host, the same way
 * an IMAP password does, and is not kept here.
 */

const val GOOGLE_AUTH = "https://accounts.google.com/o/oauth2/v2/auth"
const val GOOGLE_TOKEN = "https://oauth2.googleapis.com/token"

/** The Gmail scope each reins scope needs. */
fun gmailScope(s: ConnScope): String = "https://www.googleapis.com/auth/" + when (s) {
    ConnScope.Read -> "gmail.readonly"
    ConnScope.Organize -> "gmail.modify"
    ConnScope.Draft -> "gmail.compose"
    ConnScope.Send -> "gmail.send"
    // a plain secret's scope: never asked of Google (+gmailScopes skips it)
    ConnScope.Use -> "gmail.readonly"
}

/** The Gmail scopes to ask for: each picked one, in order. */
fun gmailScopes(picked: Set<ConnScope>): List<String> = ConnScope.entries.filter { it in picked && it != ConnScope.Use }.map(::gmailScope)

private val rng = SecureRandom()
private fun b64url(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

/** A PKCE code verifier: 32 random bytes, 43 characters. */
fun pkceVerifier(): String = ByteArray(32).also(rng::nextBytes).let(::b64url)
/** Its S256 challenge. */
fun pkceChallenge(verifier: String): String = b64url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
/** A state value, to match the redirect to this sign-in. */
fun oauthState(): String = ByteArray(16).also(rng::nextBytes).let(::b64url)

private fun enc(s: String) = URLEncoder.encode(s, Charsets.UTF_8)

/** The page the browser opens. offline and consent: so Google returns a refresh token every time. */
fun googleAuthUrl(clientId: String, redirect: String, scopes: List<String>, challenge: String, state: String): String =
    GOOGLE_AUTH + "?" + listOf(
        "client_id" to clientId, "redirect_uri" to redirect, "response_type" to "code",
        "scope" to scopes.joinToString(" "), "code_challenge" to challenge, "code_challenge_method" to "S256",
        "state" to state, "access_type" to "offline", "prompt" to "consent",
    ).joinToString("&") { (k, v) -> "$k=${enc(v)}" }

/** The token request's form body. */
fun googleTokenForm(clientId: String, clientSecret: String, code: String, verifier: String, redirect: String): String =
    listOf(
        "client_id" to clientId, "client_secret" to clientSecret, "code" to code,
        "code_verifier" to verifier, "redirect_uri" to redirect, "grant_type" to "authorization_code",
    ).joinToString("&") { (k, v) -> "$k=${enc(v)}" }

/** The refresh token from Google's answer, or why there is none. Never quotes a token. */
fun refreshTokenOf(body: String): Result<String> {
    val o = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
        ?: return Result.failure(IllegalStateException("Google sent an answer that is not JSON"))
    o["refresh_token"].asStr()?.takeIf { it.isNotBlank() }?.let { return Result.success(it) }
    val why = o["error_description"].asStr() ?: o["error"].asStr() ?: "no refresh token came back"
    return Result.failure(IllegalStateException("Google refused: $why"))
}

/**
 * What the loopback redirect brought: the code, when its state matches.
 * [query] is the redirect's raw query string.
 */
fun redirectCode(query: String?, state: String): Result<String> {
    val q = (query ?: "").split('&').filter { '=' in it }.associate {
        val (k, v) = it.split('=', limit = 2); k to java.net.URLDecoder.decode(v, Charsets.UTF_8)
    }
    q["error"]?.let { return Result.failure(IllegalStateException(if (it == "access_denied") "you said no at Google" else "Google said $it")) }
    if (q["state"] != state) return Result.failure(IllegalStateException("that answer was not for this sign-in"))
    return q["code"]?.takeIf { it.isNotBlank() }?.let { Result.success(it) }
        ?: Result.failure(IllegalStateException("Google sent no code"))
}

/** The fields a Gmail connection's host keeps (the harness's parseSecret). */
fun gmailFields(clientId: String, clientSecret: String, refreshToken: String): String = buildJsonObject {
    put("clientId", clientId.trim()); put("clientSecret", clientSecret.trim()); put("refreshToken", refreshToken)
}.toString()

/**
 * The browser half of a sign-in: on the desktop, a one-shot listener on
 * 127.0.0.1 that takes Google's redirect and trades the code for tokens.
 */
interface GoogleSignIn {
    /** Sign in, opening [open] on the consent page; the refresh token, or the failure. */
    suspend fun signIn(clientId: String, clientSecret: String, scopes: Set<ConnScope>, open: (String) -> Unit): Result<String>
}

/** The Gmail form: the user's OAuth client, where to keep it, and what to ask Google for. */
data class GmailDraft(
    val id: String? = null,
    val name: String = "Gmail",
    val host: String = "",
    val clientId: String = "",
    val clientSecret: String = "",
    val scopes: Set<ConnScope> = ConnScope.entries.toSet(),
) {
    val problem: String?
        get() = when {
            name.isBlank() -> "Give it a name"
            utf8Bytes(name.trim()) > CONN_NAME_MAX_BYTES -> "The name is too long"
            host.isBlank() -> "Pick the machine that keeps it"
            !clientId.trim().endsWith(".apps.googleusercontent.com") -> "Enter your OAuth client's id (it ends .apps.googleusercontent.com)"
            clientSecret.isBlank() -> "Enter your OAuth client's secret"
            scopes.isEmpty() -> "Ask for at least one"
            else -> null
        }

    fun toPut(refreshToken: String, newId: () -> String = UvKey::random): JsonObject =
        connectionPut(id ?: newId(), host, ConnKind.Gmail, name.trim(), gmailFields(clientId, clientSecret, refreshToken))
}

/** This platform's sign-in; null where there is none (Android, for now). */
expect fun googleSignIn(): GoogleSignIn?
