package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.ANTIGRAVITY_ACCOUNT
import io.nisfeb.reins.reins.AccountState
import io.nisfeb.reins.reins.antigravityEntry
import io.nisfeb.reins.reins.antigravityWindowLabel
import io.nisfeb.reins.ui.AccountsScreen
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Antigravity card in Accounts: built from each machine's antigravity
 * agent meta, its quota from the newest report, sign-in per machine.
 */
@OptIn(ExperimentalTestApi::class)
class AntigravityAccountTest {
    private fun meta(at: Long, util: Int, signedIn: Boolean = true, resets: Long = 9_000) =
        """{"signedIn":$signedIn,"usage":{"at":$at,"windows":[""" +
            """{"window":"gemini-5h","group":"Gemini Models","kind":"5h","util":$util,"resets":$resets,"status":"${if (util >= 100) "rejected" else "allowed"}"},""" +
            """{"window":"3p-weekly","group":"Claude and GPT models","kind":"weekly","util":0,"resets":0,"status":"allowed"}]}}"""

    @Test
    fun labelsReadLikeClaudes() {
        assertEquals("Gemini · Session (5h)", antigravityWindowLabel("Gemini Models", "5h"))
        assertEquals("Claude and GPT · Weekly (7d)", antigravityWindowLabel("Claude and GPT models", "weekly"))
        assertEquals("monthly", antigravityWindowLabel("", "monthly"))
    }

    @Test
    fun noMachineRunsItNoCard() {
        assertNull(antigravityEntry(listOf("~a", "~b"), { null }, nowSec = 0))
    }

    @Test
    fun newestReportWinsAndEachMachineKeepsItsSignIn() {
        val metas = mapOf("~foundation" to meta(at = 100, util = 10), "~beast" to meta(at = 200, util = 40, signedIn = false))
        val e = antigravityEntry(listOf("~foundation", "~beast", "~nec"), { metas[it] }, nowSec = 0)!!
        assertEquals(ANTIGRAVITY_ACCOUNT, e.id)
        assertEquals(200, e.at)
        assertEquals(listOf("Gemini · Session (5h)" to 40L, "Claude and GPT · Weekly (7d)" to 0L), e.windows.map { it.window to it.util })
        assertEquals(listOf("~beast" to true, "~foundation" to false), e.machines.map { it.host to it.loggedOut })
        assertEquals(AccountState.OK, e.rateState)
        assertTrue(e.signInHint!!.contains("agy acp --login"))
    }

    @Test
    fun aNewerReportWithNoWindowsDoesNotHideOneWithSome() {
        val metas = mapOf("~a" to meta(at = 100, util = 30), "~b" to """{"signedIn":true,"usage":{"at":200,"windows":[]}}""")
        val e = antigravityEntry(listOf("~b", "~a"), { metas[it] }, nowSec = 0)!!
        assertEquals(100, e.at)
        assertEquals(30L, e.windows.first().util)
    }

    @Test
    fun aSpentWindowRateLimitsTheCardUntilItResets() {
        val e = antigravityEntry(listOf("~a"), { meta(at = 1, util = 100, resets = 500) }, nowSec = 100)!!
        assertEquals(AccountState.RateLimited(500), e.rateState)
        // past its reset the window is fresh again
        assertEquals(AccountState.OK, antigravityEntry(listOf("~a"), { meta(at = 1, util = 100, resets = 500) }, nowSec = 600)!!.rateState)
    }

    @Test
    fun aMachineWithBareMetaIsListedWithNoLimitsYet() {
        val e = antigravityEntry(listOf("~a"), { "{}" }, nowSec = 0)!!
        assertTrue(e.windows.isEmpty())
        assertEquals(false, e.machines.single().loggedOut)
    }

    @Test
    fun theCardShowsQuotaAndHowToSignIn() = runComposeUiTest {
        val e = antigravityEntry(listOf("~beast"), { meta(at = 1, util = 40, signedIn = false) }, nowSec = 0)!!
        setContent { AccountsScreen(accounts = listOf(e), nowSec = 0, embedded = true, onBack = {}) }
        onNodeWithText(ANTIGRAVITY_ACCOUNT).assertExists()
        onNodeWithText("Gemini · Session (5h)").assertExists()
        onNodeWithText("40%").assertExists()
        onNodeWithText("not started").assertExists()
        onNodeWithText("Signed out").assertExists()
        onNodeWithText("To sign in, run  agy acp --login  on it once").assertExists()
        // no setup-token action: reins can't sign agy in
        onNodeWithText("Log in…").assertDoesNotExist()
    }
}
