package io.nisfeb.reins

import io.nisfeb.reins.reins.ConnKind
import io.nisfeb.reins.reins.ConnScope
import io.nisfeb.reins.reins.ConnStatus
import io.nisfeb.reins.reins.GENERAL_GRANT
import io.nisfeb.reins.reins.ImapDraft
import io.nisfeb.reins.reins.allowEntry
import io.nisfeb.reins.reins.connectionAllow
import io.nisfeb.reins.reins.connectionGrant
import io.nisfeb.reins.reins.grantsFor
import io.nisfeb.reins.reins.parseAllowlist
import io.nisfeb.reins.reins.parseConnections
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class ConnectionsTest {
    // as lib/reins +en-connections writes them
    private val wire = """
        [{"id":"0v1a","name":"Fastmail","kind":"imap","host":"~zod","address":"me@f.com","status":"ok",
          "detail":"connected as me@f.com","checked":1764800000,"confirm":["send"],"allow":["@corp.com","bob@x.com"],
          "grants":[{"project":"","scopes":["read"]},{"project":"personal/reins","scopes":["read","send"]}]},
         {"id":"0v2","name":"Gmail","kind":"gmail","host":"~nec","address":"","status":"reauth","detail":"sign in again",
          "checked":null,"confirm":[],"allow":[],"grants":[]},
         {"id":"0v3","name":"Odd","kind":"pop3","host":"~zod"},
         {"name":"no id","kind":"imap","host":"~zod"}]
    """.trimIndent()

    @Test fun `parses the list and drops a malformed row`() {
        val cs = parseConnections(Json.parseToJsonElement(wire))
        assertEquals(listOf("0v1a", "0v2"), cs.map { it.id })
        val f = cs[0]
        assertEquals(ConnKind.Imap, f.kind)
        assertEquals(ConnStatus.Ok, f.status)
        assertEquals(1764800000L, f.checked)
        assertEquals(setOf(ConnScope.Read), f.grants[GENERAL_GRANT])
        assertEquals(setOf(ConnScope.Read, ConnScope.Send), f.grants["personal/reins"])
        assertEquals(setOf(ConnScope.Send), f.confirm)
        assertNull(cs[1].checked)
        assertEquals(ConnStatus.Reauth, cs[1].status)
        assertEquals(listOf("0v1a" to setOf(ConnScope.Read, ConnScope.Send)), grantsFor(cs, "personal/reins").map { it.first.id to it.second })
        assertEquals(1, grantsFor(cs, GENERAL_GRANT).size)
        assertEquals(0, grantsFor(cs, "other").size)
    }

    @Test fun `a grant names its scopes in order, and none takes it away`() {
        val g = connectionGrant("0v1a", "", setOf(ConnScope.Send, ConnScope.Read))
        assertEquals("grant", g["action"]!!.jsonPrimitive.content)
        assertEquals("", g["project"]!!.jsonPrimitive.content)
        assertEquals(listOf("read", "send"), g["scopes"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(0, connectionGrant("0v1a", "p", emptySet())["scopes"]!!.jsonArray.size)
    }

    @Test fun `the allowlist takes addresses, domains and star, and names the first bad entry`() {
        assertEquals("bob@x.com", allowEntry(" Bob@X.com "))
        assertEquals("@corp.com", allowEntry("@corp.com"))
        assertEquals("*", allowEntry("*"))
        assertNull(allowEntry("bob"))
        assertNull(allowEntry("a b@x.com"))
        assertNull(allowEntry("a@b@x.com"))
        assertNull(allowEntry("a@"))
        val (ok, bad) = parseAllowlist("bob@x.com, @corp.com\n\nBOB@x.com\nnope")
        assertEquals(listOf("bob@x.com", "@corp.com"), ok)
        assertEquals("nope", bad)
        assertEquals(2, connectionAllow("0v1", ok)["allow"]!!.jsonArray.size)
    }

    @Test fun `the IMAP form says what is missing and sends Fastmail's servers`() {
        val d = ImapDraft(host = "~zod")
        assertEquals("Enter its email address", d.problem)
        assertEquals("Enter its app password", d.copy(address = "me@f.com").problem)
        assertEquals("Pick the machine that keeps it", d.copy(host = "", address = "me@f.com", password = "p").problem)
        assertEquals("A port is out of range", d.copy(address = "me@f.com", password = "p", smtpPort = 0).problem)
        val ok = d.copy(address = " me@f.com ", password = "app pass")
        assertNull(ok.problem)
        val put = ok.toPut { "0v9" }
        assertEquals("put", put["action"]!!.jsonPrimitive.content)
        assertEquals("0v9", put["id"]!!.jsonPrimitive.content)
        assertEquals("imap", put["kind"]!!.jsonPrimitive.content)
        assertEquals("~zod", put["host"]!!.jsonPrimitive.content)
        // the fields are a JSON string, as the harness's parseSecret reads them
        val f = Json.parseToJsonElement(put["fields"]!!.jsonPrimitive.content).jsonObject
        assertEquals("me@f.com", f["address"]!!.jsonPrimitive.content)
        assertEquals("app pass", f["password"]!!.jsonPrimitive.content)
        assertEquals("imap.fastmail.com", f["imapHost"]!!.jsonPrimitive.content)
        assertEquals(465, f["smtpPort"]!!.jsonPrimitive.content.toInt())
        assertFalse("user" in f)
        // a new password keeps the connection's id
        assertEquals("0v1a", ok.copy(id = "0v1a").toPut { error("not minted") }["id"]!!.jsonPrimitive.content)
    }
}
