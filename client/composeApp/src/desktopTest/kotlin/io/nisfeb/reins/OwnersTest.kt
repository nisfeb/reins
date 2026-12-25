package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.AccountEntry
import io.nisfeb.reins.reins.AccountMachine
import io.nisfeb.reins.reins.AccountState
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.OWNER_ONLY_REASON
import io.nisfeb.reins.reins.Ownership
import io.nisfeb.reins.reins.adminCopy
import io.nisfeb.reins.reins.adminOwner
import io.nisfeb.reins.reins.canAddOwner
import io.nisfeb.reins.reins.idempotentPoke
import io.nisfeb.reins.reins.ownerOnlyReason
import io.nisfeb.reins.reins.ownerReasonFor
import io.nisfeb.reins.reins.parseDeviceInfo
import io.nisfeb.reins.reins.parseOwnership
import io.nisfeb.reins.reins.removableOwners
import io.nisfeb.reins.reins.weOwn
import io.nisfeb.reins.ui.AccountsScreen
import io.nisfeb.reins.ui.ConnectionsScreen
import io.nisfeb.reins.ui.DevicesScreen
import io.nisfeb.reins.ui.OwnersUi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Owners and members (protocol 21): what the ship reports, what the app lets each kind do. */
@OptIn(ExperimentalTestApi::class)
class OwnersTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val devices = """{"protocol":21,"devices":[
        {"ship":"~nec","online":true,"harness":"up","health":null,"owners":{"owners":["~nec","~zod"],"members":["~bus"]}},
        {"ship":"~bus","online":true,"harness":"up","health":null}],
        "self":{"ship":"~zod","owners":{"owners":["~zod"],"members":[]}}}"""

    @Test
    fun theDevicesScryCarriesWhoOwnsEachMachine() {
        val info = parseDeviceInfo(Json.parseToJsonElement(devices))
        assertEquals(Ownership(listOf("~nec", "~zod"), listOf("~bus")), info.devices[0].owners)
        // an older desk says nothing: unknown, not "nobody"
        assertNull(info.devices[1].owners)
        assertEquals(Ownership(listOf("~zod"), emptyList()), info.selfOwners)
        assertNull(parseOwnership(null))
        assertNull(parseOwnership(Json.parseToJsonElement("""{"members":[]}""")))
    }

    @Test
    fun aMemberIsToldWhyAndAnOwnerIsNot() {
        val info = parseDeviceInfo(Json.parseToJsonElement(devices))
        // ~zod owns ~nec and itself
        assertNull(info.ownerReasonFor("~zod", "~nec"))
        assertNull(info.ownerReasonFor("~zod", "~zod"))
        // ~bus is only a member of ~nec
        assertEquals(OWNER_ONLY_REASON, info.ownerReasonFor("~bus", "~nec"))
        // a machine that has not said, or an older desk, is not locked
        assertNull(info.ownerReasonFor("~zod", "~bus"))
        assertNull(null.ownerReasonFor("~zod", "~nec"))
        assertTrue(weOwn("~zod", "~zod", null))
        assertEquals(OWNER_ONLY_REASON, ownerOnlyReason("~bus", "~nec", Ownership(listOf("~nec"), listOf("~bus"))))
    }

    @Test
    fun theMachinesOwnShipIsNeverRemovedAndAnOwnerIsNotAddedTwice() {
        val o = Ownership(listOf("~nec", "~zod"), listOf("~bus"))
        assertEquals(listOf("~zod"), removableOwners("~nec", o))
        assertTrue(canAddOwner(" ~bus ", o))
        assertFalse(canAddOwner("~zod", o))
        assertFalse(canAddOwner("zod", o))
        assertFalse(canAddOwner("~", o))
    }

    @Test
    fun theAdminPokesHaveTheShapeTheDeskReads() {
        assertEquals("""{"action":"own","ship":"~bus"}""", adminOwner("own", "~bus").toString())
        assertEquals("""{"action":"disown","ship":"~bus","host":"~nec"}""", adminOwner("disown", "~bus", "~nec").toString())
        assertEquals("""{"action":"accept-copy","ship":"~nec"}""", adminCopy("accept-copy", "~nec").toString())
        assertEquals("""{"action":"copy-to","ship":"~nec"}""", adminCopy("copy-to", "~nec").toString())
        // adding or removing an owner twice is the same as once, so it is safe to resend
        assertTrue(idempotentPoke("reins", "reins-admin", adminOwner("own", "~bus")))
        assertTrue(idempotentPoke("reins", "reins-admin", adminOwner("disown", "~bus")))
        assertFalse(idempotentPoke("reins", "reins-admin", adminCopy("copy-to", "~nec")))
    }

    private fun androidx.compose.ui.test.ComposeUiTest.machines(
        ours: String, devices: List<Device>, selfOwners: Ownership?, set: MutableList<Triple<String?, String, Boolean>>,
        armed: MutableList<String> = mutableListOf(), sent: MutableList<String> = mutableListOf(),
    ) {
        mainClock.autoAdvance = false   // DevicesScreen polls forever
        setContent {
            DevicesScreen(ours, devices, null, {}, onHarnessSettings = {},
                owners = OwnersUi(selfOwners, { h, s, on -> set += Triple(h, s, on) }, { armed += it }, { sent += it }))
        }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.details(ship: String) {
        onNodeWithTag("details:$ship").performClick()
        mainClock.advanceTimeBy(500)
    }

    @Test
    fun anOwnerSeesOwnersAndMembersAndChangesThem() = runComposeUiTest {
        val set = mutableListOf<Triple<String?, String, Boolean>>()
        machines("~zod", listOf(Device("~nec", true, "up", owners = Ownership(listOf("~nec", "~zod"), listOf("~bus")))),
            Ownership(listOf("~zod"), listOf("~nec")), set)
        details("~nec")
        onNodeWithTag("ownersLine:~nec", useUnmergedTree = true).assertExists()
        onNodeWithText("Owners ~nec, ~zod", useUnmergedTree = true).assertExists()
        onNodeWithText("Members ~bus", useUnmergedTree = true).assertExists()
        // ~nec's own ship cannot be removed, another owner can
        onNodeWithTag("disown:~nec:~nec").assertDoesNotExist()
        onNodeWithTag("disown:~nec:~zod").assertIsEnabled().performClick()
        mainClock.advanceTimeBy(500)
        assertEquals(listOf(Triple<String?, String, Boolean>("~nec", "~zod", false)), set)
        // adding one asks for the ship
        onNodeWithTag("addOwner:~nec").assertIsEnabled().performClick()
        mainClock.advanceTimeBy(500)
        onNodeWithTag("addOwnerDialog:confirm").assertIsNotEnabled()
        onNodeWithTag("addOwnerDialog:field").performTextInput("~bus")
        mainClock.advanceTimeBy(500)
        onNodeWithTag("addOwnerDialog:confirm").assertIsEnabled().performClick()
        mainClock.advanceTimeBy(500)
        assertEquals(Triple<String?, String, Boolean>("~nec", "~bus", true), set.last())
        // this ship's own machine: the host is null
        details("~nec")
        details("~zod")
        onNodeWithTag("addOwner:~zod").performClick()
        mainClock.advanceTimeBy(500)
        onNodeWithTag("addOwnerDialog:field").performTextInput("~nec")
        mainClock.advanceTimeBy(500)
        onNodeWithTag("addOwnerDialog:confirm").performClick()
        mainClock.advanceTimeBy(500)
        assertEquals(Triple<String?, String, Boolean>(null, "~nec", true), set.last())
    }

    @Test
    fun aMemberSeesTheSameLinesButCannotChangeThem() = runComposeUiTest {
        val set = mutableListOf<Triple<String?, String, Boolean>>()
        machines("~bus", listOf(Device("~nec", true, "up", owners = Ownership(listOf("~nec", "~zod"), listOf("~bus")))),
            Ownership(listOf("~bus"), emptyList()), set)
        details("~nec")
        onNodeWithText("Owners ~nec, ~zod", useUnmergedTree = true).assertExists()
        onNodeWithText("Members ~bus", useUnmergedTree = true).assertExists()
        onNodeWithTag("addOwner:~nec").assertIsNotEnabled()
        onNodeWithTag("disown:~nec:~zod").assertIsNotEnabled()
        onNodeWithTag("ownerOnly:~nec", useUnmergedTree = true).assertExists()
        onNodeWithText(OWNER_ONLY_REASON, useUnmergedTree = true).assertExists()
        // its own machine is its own to change
        details("~nec")
        details("~bus")
        onNodeWithTag("addOwner:~bus").assertIsEnabled()
        assertTrue(set.isEmpty())
    }

    @Test
    fun copyFromArmsHereAndCopyToSends() = runComposeUiTest {
        val armed = mutableListOf<String>()
        val sent = mutableListOf<String>()
        machines("~zod", emptyList(), Ownership(listOf("~zod"), emptyList()), mutableListOf(), armed, sent)
        onNodeWithContentDescription("More for ~zod").performClick()
        mainClock.advanceTimeBy(500)
        onNodeWithTag("copyFrom").performClick()
        mainClock.advanceTimeBy(500)
        onNodeWithTag("copyFromDialog:confirm").assertIsNotEnabled()
        onNodeWithTag("copyFromDialog:field").performTextInput("~nec")
        mainClock.advanceTimeBy(500)
        onNodeWithTag("copyFromDialog:confirm").performClick()
        mainClock.advanceTimeBy(500)
        assertEquals(listOf("~nec"), armed)
        assertTrue(sent.isEmpty())
        onNodeWithContentDescription("More for ~zod").performClick()
        mainClock.advanceTimeBy(500)
        onNodeWithTag("copyTo").performClick()
        mainClock.advanceTimeBy(500)
        onNodeWithTag("copyToDialog:field").performTextInput("~nec")
        mainClock.advanceTimeBy(500)
        onNodeWithTag("copyToDialog:confirm").performClick()
        mainClock.advanceTimeBy(500)
        assertEquals(listOf("~nec"), sent)
    }

    @Test
    fun aMemberCannotLogInAnAccountAndAnOwnerCan() = runComposeUiTest {
        var seen: Triple<String, String, String>? = null
        setContent {
            AccountsScreen(
                accounts = listOf(AccountEntry("work", emptyList(), AccountState.OK, listOf(
                    AccountMachine("~nec", loggedOut = true, account = "work"),
                    AccountMachine("~bus", loggedOut = true, account = "work"),
                ))),
                nowSec = 0,
                onLogin = { h, a, t -> seen = Triple(h, a, t) },
                ownerReasonOf = { if (it == "~nec") OWNER_ONLY_REASON else null },
            )
        }
        onNodeWithTag("login:~nec").assertIsNotEnabled()
        onNodeWithTag("ownerOnly:~nec", useUnmergedTree = true).assertExists()
        onNodeWithTag("login:~bus").assertIsEnabled()
        assertNull(seen)
    }

    @Test
    fun aMemberOfEveryMachineCannotAddAConnection() = runComposeUiTest {
        setContent {
            ConnectionsScreen(emptyList(), emptyList(), emptyList(), io.nisfeb.reins.ui.ConnectionActions(
                put = {}, grant = { _, _, _ -> }, confirm = { _, _ -> }, allow = { _, _ -> }, rename = { _, _ -> },
                check = {}, remove = {}, putSecret = {}, log = { emptyList() },
            ), {}, embedded = true, lockedReason = OWNER_ONLY_REASON)
        }
        onNodeWithTag("ownerOnly").assertExists()
        onNodeWithText("Add mail account").assertIsNotEnabled()
        onNodeWithText("Add secret").assertIsNotEnabled()
    }
}
