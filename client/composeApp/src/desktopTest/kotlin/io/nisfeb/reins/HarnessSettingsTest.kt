package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.BackupSettings
import io.nisfeb.reins.reins.CapsSettings
import io.nisfeb.reins.reins.HarnessSettings
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.SettingsAvailability
import io.nisfeb.reins.reins.harnessSettingsView
import io.nisfeb.reins.reins.isCanonicalPatp
import io.nisfeb.reins.reins.parseSettingsForm
import io.nisfeb.reins.reins.removals
import io.nisfeb.reins.reins.settingsAvailability
import io.nisfeb.reins.reins.settingsForm
import io.nisfeb.reins.reins.settingsSetOpts
import io.nisfeb.reins.ui.HarnessSettingsScreen
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class HarnessSettingsTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private fun raw(s: String) = SessionEvent.Output(OutputContent.Raw(s))
    private val off = HarnessSettings(null, null, false, emptyList())
    private val full = HarnessSettings(
        CapsSettings(perSessionUsd = 2.0, perDayUsd = 5.0, perDayTokens = 1000, warnPct = 70),
        BackupSettings("neagan@foundation", 22, keep = 5), true, listOf("~zod"),
    )
    private val fullJson = """{"harnessConfig":{"claudeCaps":{"perSessionUsd":2,"perDayUsd":5,"perDayTokens":1000,"warnPct":70},""" +
        """"backups":{"sshTarget":"neagan@foundation","sshPort":22,"glob":"~/reins-bak-*","keep":5},"shell":true,"shellControllers":["~zod"]},""" +
        """"applied":["claudeCaps"],"restart":["shell"]}"""
    private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test
    fun aHarnessOffersSettingsOnlyWhenItListsThem() {
        assertEquals(SettingsAvailability.Unknown, settingsAvailability(null))
        assertEquals(SettingsAvailability.UpdateFirst, settingsAvailability(listOf(AgentDesc("echo", "echo", "Echo", "{}"))))
        assertEquals(SettingsAvailability.Available,
            settingsAvailability(listOf(AgentDesc("harness-config", "harness-config", "Harness settings", "{}"))))
    }

    @Test
    fun theSessionsBlockIsTheSettings() {
        assertTrue(harnessSettingsView(SessionUiState()).loading)
        val v = harnessSettingsView(SessionUiState(status = "done", log = listOf(0L to raw(fullJson))))
        assertFalse(v.loading)
        assertEquals(full, v.settings)
        assertEquals(listOf("claudeCaps"), v.applied)
        assertEquals(listOf("shell"), v.restart)
        assertNull(v.error)
    }

    @Test
    fun refusalsSayWhy() {
        // a non-owner's start is nacked by the host; the mirror says so
        val nacked = harnessSettingsView(SessionUiState(status = "unreachable",
            log = listOf(0L to SessionEvent.Status("unreachable", "command rejected by host"))))
        assertTrue(nacked.readOnly)
        // an older desk never vouches for the owner
        val oldDesk = harnessSettingsView(SessionUiState(status = "failed", log = listOf(0L to SessionEvent.Status("failed",
            "harness settings refused: only the machine's owner may (the desk here does not say so; update it)"))))
        assertTrue(oldDesk.error!!.contains("update"))
        assertFalse(oldDesk.readOnly)
        val oldHarness = harnessSettingsView(SessionUiState(status = "failed", error = "unknown agent harness-config"))
        assertTrue(oldHarness.updateFirst)
        val bad = harnessSettingsView(SessionUiState(status = "failed",
            log = listOf(0L to SessionEvent.Status("failed", "harness settings refused: backups.sshPort must be a port from 1 to 65535"))))
        assertEquals("harness settings refused: backups.sshPort must be a port from 1 to 65535", bad.error)
    }

    @Test
    fun aSaveSendsOnlyWhatChanged() {
        assertNull(settingsSetOpts(full, full))
        val caps = obj(settingsSetOpts(full, full.copy(claudeCaps = full.claudeCaps!!.copy(perDayUsd = 9.5)))!!)
        assertEquals(obj("""{"action":"set","claudeCaps":{"perSessionUsd":2.0,"perDayUsd":9.5,"perDayTokens":1000,"warnPct":70}}"""), caps)
        val removed = obj(settingsSetOpts(full, full.copy(claudeCaps = null, backups = null))!!)
        assertEquals(obj("""{"action":"set","claudeCaps":null,"backups":null}"""), removed)
        // turning the shell on confirms, and sends its controllers with it
        val on = obj(settingsSetOpts(off, off.copy(shell = true, shellControllers = listOf("~nec")))!!)
        assertEquals(obj("""{"action":"set","shell":true,"shellControllers":["~nec"],"confirmShell":true}"""), on)
        val offAgain = obj(settingsSetOpts(full, full.copy(shell = false))!!)
        assertEquals(obj("""{"action":"set","shell":false}"""), offAgain)
    }

    @Test
    fun theFormIsCheckedAsTheHarnessWill() {
        val f = settingsForm(full)
        assertEquals(full to emptyList<String>(), parseSettingsForm(f, full))
        assertTrue(parseSettingsForm(f.copy(perDayUsd = "-1"), full).second.any { "per day" in it })
        assertTrue(parseSettingsForm(f.copy(perDayUsd = "20000"), full).second.any { "per day" in it })
        assertTrue(parseSettingsForm(f.copy(warnPct = "100"), full).second.any { "Warn" in it })
        assertTrue(parseSettingsForm(f.copy(sshPort = "70000"), full).second.any { "port" in it })
        assertTrue(parseSettingsForm(f.copy(sshTarget = "-oProxy@x"), full).second.any { "target" in it })
        assertTrue(parseSettingsForm(f.copy(keep = "0"), full).second.any { "Keep" in it })
        assertTrue(parseSettingsForm(f.copy(controllers = "~zod ~doznec"), full).second.any { "~doznec" in it })
        assertTrue(parseSettingsForm(f.copy(controllers = ""), full).second.any { "controller" in it })
        // both USD caps blank with caps on is no cap at all
        assertTrue(parseSettingsForm(f.copy(perSessionUsd = "", perDayUsd = ""), full.copy(claudeCaps = CapsSettings(perDayUsd = 1.0))).second.isNotEmpty())
        // token caps, which the screen does not edit, are kept
        val (s, _) = parseSettingsForm(f.copy(perDayUsd = "7"), full)
        assertEquals(1000L, s!!.claudeCaps!!.perDayTokens)
        assertEquals(listOf("the cost caps", "the backups"), removals(full, full.copy(claudeCaps = null, backups = null)))
        assertEquals(emptyList(), removals(off, full))
    }

    @Test
    fun canonicalShipNames() {
        for (p in listOf("~zod", "~marzod", "~sampel-palnet", "~mister-botter-dozzod-nisfeb",
                "~dasres-ragnep-lislyt-ribpyl--mosnyx-bisdem-nidful-marzod")) assertTrue(isCanonicalPatp(p), p)
        for (p in listOf("zod", "~doznec", "~dozzod-sampel", "~sampel--palnet", "~Sampel-palnet", "~sampel-palxet", "~zod "))
            assertFalse(isCanonicalPatp(p), p)
    }

    @Test
    fun turningTheShellOnNamesTheMachine() = runComposeUiTest {
        val sent = mutableListOf<String>()
        setContent {
            HarnessSettingsScreen("~bus", harnessSettingsView(SessionUiState(status = "done",
                log = listOf(0L to raw("""{"harnessConfig":{"claudeCaps":null,"backups":null,"shell":false,"shellControllers":[]},"applied":[],"restart":[]}""")))),
                onSave = { sent += it }, onReload = {}, onBack = {})
        }
        onNodeWithTag("shellToggle").performClick()
        onNodeWithTag("shellControllers").performTextInput("~zod")
        onNodeWithText("Save").performScrollTo().performClick()
        onNodeWithText("Turn on the shell on ~bus", substring = true).assertExists()
        assertTrue(sent.isEmpty())
        onNodeWithText("Confirm").performClick()
        assertEquals(obj("""{"action":"set","shell":true,"shellControllers":["~zod"],"confirmShell":true}"""), obj(sent.single()))
    }

    @Test
    fun autoAllowReadsSendsAndIsPickedOnTheScreen() = runComposeUiTest {
        // read from the block; absent (an older harness) is off
        val withWait = fullJson.replace("\"shellControllers\":[\"~zod\"]}", "\"shellControllers\":[\"~zod\"],\"autoAllowSeconds\":120}")
        assertEquals(120, harnessSettingsView(SessionUiState(status = "done", log = listOf(0L to raw(withWait)))).settings?.autoAllowSeconds)
        assertNull(full.autoAllowSeconds)
        // sent only when it changes, so an older harness never sees the key otherwise
        assertEquals(obj("""{"action":"set","autoAllowSeconds":60}"""), obj(settingsSetOpts(full, full.copy(autoAllowSeconds = 60))!!))
        assertEquals(obj("""{"action":"set","autoAllowSeconds":null}"""),
            obj(settingsSetOpts(full.copy(autoAllowSeconds = 60), full)!!))
        assertEquals(60, parseSettingsForm(settingsForm(full).copy(autoAllowSeconds = 60), full).first?.autoAllowSeconds)
        val sent = mutableListOf<String>()
        setContent {
            HarnessSettingsScreen("~bus", harnessSettingsView(SessionUiState(status = "done", log = listOf(0L to raw(fullJson)))),
                onSave = { sent += it }, onReload = {}, onBack = {})
        }
        onNodeWithText("Auto-allow").assertExists()
        onNodeWithTag("autoAllow-120").performScrollTo().performClick()
        onNodeWithText("Save").performScrollTo().performClick()
        assertEquals(obj("""{"action":"set","autoAllowSeconds":120}"""), obj(sent.single()))
    }

    @Test
    fun removingCapsAsksFirst() = runComposeUiTest {
        val sent = mutableListOf<String>()
        setContent {
            HarnessSettingsScreen("~bus", harnessSettingsView(SessionUiState(status = "done", log = listOf(0L to raw(fullJson)))),
                onSave = { sent += it }, onReload = {}, onBack = {})
        }
        onNodeWithText("Restart the harness on ~bus", substring = true).assertExists()
        onNodeWithTag("capsToggle").performClick()
        onNodeWithText("Save").performScrollTo().performClick()
        onNodeWithText("Remove the cost caps", substring = true).assertExists()
        onNodeWithText("Confirm").performClick()
        assertEquals(obj("""{"action":"set","claudeCaps":null}"""), obj(sent.single()))
    }

    @Test
    fun aNonOwnerSeesWhyItIsReadOnly() = runComposeUiTest {
        setContent {
            HarnessSettingsScreen("~bus", harnessSettingsView(SessionUiState(status = "unreachable",
                log = listOf(0L to SessionEvent.Status("unreachable", "command rejected by host")))),
                onSave = {}, onReload = {}, onBack = {})
        }
        onNodeWithText("two or more allowed ships", substring = true).assertExists()
        onNodeWithText("the comet itself", substring = true).assertExists()
    }

    @Test
    fun anOldHarnessSaysUpdateFirst() = runComposeUiTest {
        setContent {
            HarnessSettingsScreen("~bus", harnessSettingsView(SessionUiState(status = "failed", error = "unknown agent harness-config")),
                onSave = {}, onReload = {}, onBack = {})
        }
        onNodeWithText("Update this harness first", substring = true).assertExists()
    }
}
