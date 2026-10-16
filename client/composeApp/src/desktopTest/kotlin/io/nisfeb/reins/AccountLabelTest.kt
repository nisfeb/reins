package io.nisfeb.reins

import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.ui.accountLabel
import io.nisfeb.reins.ui.sessionDetails
import org.junit.Test
import kotlin.test.assertEquals

/** Accounts are named by the login their machine reports, not their config id. */
class AccountLabelTest {
    private val logins = mapOf("claude1" to "a@x.io", "claude2" to "b@x.io")

    @Test
    fun anAccountIsItsLogin() {
        assertEquals("a@x.io", accountLabel(logins, "claude1"))
        assertEquals("b@x.io", accountLabel(logins, "claude2"))
    }

    @Test
    fun anIdTheMachineFoundLoggedOutSaysSo() {
        assertEquals("claude3 (logged out)", accountLabel(logins, "claude3"))
        assertEquals("default (logged out)", accountLabel(emptyMap(), ""))
    }

    @Test
    fun aTokenLoginWithNoEmailIsInAndNamedByItsId() {
        val tok = mapOf("claude1" to "", "claude2" to "")
        assertEquals("claude1", accountLabel(tok, "claude1"))
        // two unnamed logins are not "the same login"
        assertEquals("claude2", accountLabel(tok, "claude2"))
    }

    @Test
    fun aMachineThatDoesNotReportLoginsKeepsTheId() {
        assertEquals("claude1", accountLabel(null, "claude1"))
        assertEquals("default", accountLabel(null, ""))
    }

    @Test
    fun twoIdsOnOneLoginKeepTheirIdsApart() {
        val same = mapOf("claude1" to "a@x.io", "claude2" to "a@x.io")
        assertEquals("a@x.io (claude1)", accountLabel(same, "claude1"))
        assertEquals("a@x.io (claude2)", accountLabel(same, "claude2"))
    }

    @Test
    fun theSessionListLineNamesTheAccountOnItsMachine() {
        val s = SessionSummary(io.nisfeb.reins.reins.Sid("~zod", "0v1"), host = "~beast", agentId = "claude-code",
            cwd = "/p", status = "running", events = 0, project = "talon", account = "claude2")
        val line = sessionDetails(s) { h, a -> if (h == "~beast" && a == "claude2") "b@x.io" else a }
        assertEquals(true, "b@x.io" in line, line)
        assertEquals(false, "claude2" in line, line)
    }
}
