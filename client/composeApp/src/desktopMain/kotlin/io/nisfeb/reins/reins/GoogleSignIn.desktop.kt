package io.nisfeb.reins.reins

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

actual fun googleSignIn(): GoogleSignIn? = LoopbackSignIn()

/** How long a sign-in waits for the browser. */
private const val SIGN_IN_WAIT_MS = 5 * 60_000L

/**
 * One sign-in per call: a listener on 127.0.0.1 at a free port, taken down
 * once Google's redirect arrives (or the wait runs out); the code is then
 * traded for tokens with the PKCE verifier.
 */
class LoopbackSignIn(
    private val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build(),
    private val tokenUrl: String = GOOGLE_TOKEN,
) : GoogleSignIn {
    override suspend fun signIn(clientId: String, clientSecret: String, scopes: Set<ConnScope>, open: (String) -> Unit): Result<String> {
        val verifier = pkceVerifier()
        val state = oauthState()
        val got = CompletableDeferred<Result<String>>()
        val server = withContext(Dispatchers.IO) { HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0) }
        server.createContext("/") { ex ->
            val r = redirectCode(ex.requestURI.rawQuery, state)
            // a stray request (a favicon, say) that is neither a code nor an error is ignored
            val settles = r.isSuccess || (ex.requestURI.rawQuery ?: "").let { "error=" in it || "state=" in it }
            val page = if (r.isSuccess) "Signed in. You can close this tab and go back to reins."
                else "Not signed in: ${r.exceptionOrNull()?.message}. You can close this tab."
            val bytes = "<!doctype html><meta charset=utf-8><title>reins</title><p>${page.replace("<", "&lt;")}</p>".toByteArray()
            ex.responseHeaders.add("content-type", "text/html; charset=utf-8")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
            if (settles) got.complete(r)
        }
        server.start()
        try {
            val redirect = "http://127.0.0.1:${server.address.port}"
            open(googleAuthUrl(clientId.trim(), redirect, gmailScopes(scopes), pkceChallenge(verifier), state))
            val code = withTimeoutOrNull(SIGN_IN_WAIT_MS) { got.await() }
                ?: return Result.failure(IllegalStateException("no answer from the browser in 5 minutes"))
            val c = code.getOrElse { return Result.failure(it) }
            val body = googleTokenForm(clientId.trim(), clientSecret.trim(), c, verifier, redirect)
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    http.send(
                        HttpRequest.newBuilder(URI(tokenUrl)).timeout(Duration.ofSeconds(30))
                            .header("content-type", "application/x-www-form-urlencoded")
                            .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                        HttpResponse.BodyHandlers.ofString(),
                    )
                }
            }.getOrElse { return Result.failure(IllegalStateException("could not reach Google: ${it.message}")) }
            return refreshTokenOf(res.body())
        } finally {
            server.stop(0)
        }
    }
}
