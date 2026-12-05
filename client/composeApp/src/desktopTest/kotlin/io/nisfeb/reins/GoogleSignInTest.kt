package io.nisfeb.reins

import com.sun.net.httpserver.HttpServer
import io.nisfeb.reins.reins.ConnScope
import io.nisfeb.reins.reins.GmailDraft
import io.nisfeb.reins.reins.LoopbackSignIn
import io.nisfeb.reins.reins.gmailScopes
import io.nisfeb.reins.reins.googleAuthUrl
import io.nisfeb.reins.reins.pkceChallenge
import io.nisfeb.reins.reins.pkceVerifier
import io.nisfeb.reins.reins.redirectCode
import io.nisfeb.reins.reins.refreshTokenOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GoogleSignInTest {
    @Test fun `scopes map to Gmail's, in order`() {
        assertEquals(
            listOf("https://www.googleapis.com/auth/gmail.readonly", "https://www.googleapis.com/auth/gmail.send"),
            gmailScopes(setOf(ConnScope.Send, ConnScope.Read)),
        )
    }

    @Test fun `PKCE matches the RFC 7636 example`() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", pkceChallenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        assertEquals(43, pkceVerifier().length)
    }

    @Test fun `the auth URL asks for offline access with consent`() {
        val u = googleAuthUrl("id.apps.googleusercontent.com", "http://127.0.0.1:5", listOf("a b"), "ch", "st")
        val q = URI(u).rawQuery.split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8) }
        assertEquals("offline", q["access_type"]); assertEquals("consent", q["prompt"]); assertEquals("S256", q["code_challenge_method"])
        assertEquals("a b", q["scope"]); assertEquals("http://127.0.0.1:5", q["redirect_uri"])
    }

    @Test fun `the redirect needs its state, and a no is said plainly`() {
        assertEquals("c 1", redirectCode("code=c%201&state=s", "s").getOrNull())
        assertTrue(redirectCode("code=c&state=x", "s").isFailure)
        assertEquals("you said no at Google", redirectCode("error=access_denied&state=s", "s").exceptionOrNull()?.message)
        assertTrue(redirectCode(null, "s").isFailure)
    }

    @Test fun `the token answer gives the refresh token, or why not, never a token`() {
        assertEquals("rt", refreshTokenOf("""{"access_token":"at","refresh_token":"rt"}""").getOrNull())
        val no = refreshTokenOf("""{"access_token":"secret-at"}""").exceptionOrNull()!!.message!!
        assertFalse("secret-at" in no)
        assertEquals("Google refused: Bad Request", refreshTokenOf("""{"error":"invalid_grant","error_description":"Bad Request"}""").exceptionOrNull()?.message)
    }

    @Test fun `the Gmail form wants a Desktop client and a scope`() {
        val d = GmailDraft(host = "~zod")
        assertTrue(d.problem!!.startsWith("Enter your OAuth client's id"))
        val ok = d.copy(clientId = "1-x.apps.googleusercontent.com", clientSecret = "s")
        assertNull(ok.problem)
        assertEquals("Ask for at least one", ok.copy(scopes = emptySet()).problem)
        val put = ok.toPut("rt") { "0v7" }
        assertEquals("gmail", put["kind"]!!.jsonPrimitive.content)
        val f = Json.parseToJsonElement(put["fields"]!!.jsonPrimitive.content).jsonObject
        assertEquals(setOf("clientId", "clientSecret", "refreshToken"), f.keys)
    }

    @Test fun `a loopback sign-in trades the code with its verifier`() = runBlocking {
        // a fake token endpoint that checks the verifier against the challenge the browser saw
        var challenge = ""
        var form = ""
        val google = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        google.createContext("/token") { ex ->
            form = ex.requestBody.readAllBytes().decodeToString()
            val f = form.split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8) }
            val ok = f["code"] == "the-code" && pkceChallenge(f["code_verifier"].orEmpty()) == challenge && f["grant_type"] == "authorization_code"
            val body = (if (ok) """{"access_token":"a","refresh_token":"the-refresh"}""" else """{"error":"invalid_grant"}""").toByteArray()
            ex.sendResponseHeaders(if (ok) 200 else 400, body.size.toLong()); ex.responseBody.use { it.write(body) }
        }
        google.start()
        try {
            val http = HttpClient.newHttpClient()
            val s = LoopbackSignIn(http, "http://127.0.0.1:${google.address.port}/token")
            val r = s.signIn("id.apps.googleusercontent.com", "sec", setOf(ConnScope.Read)) { url ->
                val q = URI(url).rawQuery.split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8) }
                challenge = q["code_challenge"]!!
                // the browser: a stray favicon first, then Google's redirect
                thread {
                    val base = q["redirect_uri"]!!
                    http.send(HttpRequest.newBuilder(URI("$base/favicon.ico")).build(), HttpResponse.BodyHandlers.discarding())
                    http.send(HttpRequest.newBuilder(URI("$base/?state=${q["state"]}&code=the-code")).build(), HttpResponse.BodyHandlers.ofString())
                }
            }
            assertEquals("the-refresh", r.getOrNull())
            assertTrue("client_secret=sec" in form)
        } finally {
            google.stop(0)
        }
    }
}
