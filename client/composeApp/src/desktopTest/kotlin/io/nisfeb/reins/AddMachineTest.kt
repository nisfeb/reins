package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.Health
import io.nisfeb.reins.reins.NewMachineState
import io.nisfeb.reins.reins.addMachineCommand
import io.nisfeb.reins.reins.addMachineError
import io.nisfeb.reins.reins.addMachineNameError
import io.nisfeb.reins.reins.addMachinePortError
import io.nisfeb.reins.reins.addMachineTargetError
import io.nisfeb.reins.reins.newMachinesSince
import io.nisfeb.reins.reins.shellQuote
import io.nisfeb.reins.ui.AddMachineDialog
import io.nisfeb.reins.ui.MachinesPage
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Add machine: the command shown for scripts/add-machine.sh and the machines new since the dialog opened. */
@OptIn(ExperimentalTestApi::class)
class AddMachineTest {
    private val now = 1_800_000_000L
    private fun health(disk: Long = 100_000, at: Long = now) =
        Health(diskFreeMb = disk, load1 = 40, memFreeMb = 8_000, memTotalMb = 16_000, pierMb = 500, uptimeS = 60, comet = "active", at = at)

    @Test
    fun theCommandIsFilledIn() {
        assertEquals("scripts/add-machine.sh user@host", addMachineCommand("", ""))
        assertEquals("scripts/add-machine.sh me@mini.example --name mini", addMachineCommand(" me@mini.example ", " mini "))
        assertEquals("scripts/add-machine.sh mini", addMachineCommand("mini", ""))
        assertEquals("scripts/add-machine.sh user@host --name mini", addMachineCommand("", "mini"))
    }

    @Test
    fun thePortIsGivenOnlyWhenItIsNot22() {
        assertEquals("scripts/add-machine.sh me@mini --name mini --port 4141", addMachineCommand("me@mini", "mini", "4141"))
        assertEquals("scripts/add-machine.sh me@mini", addMachineCommand("me@mini", "", "22"))
        assertEquals("scripts/add-machine.sh me@mini --port 2222", addMachineCommand("me@mini", "", " 02222 "))
        assertEquals("scripts/add-machine.sh me@mini", addMachineCommand("me@mini", "", "0"))
        assertEquals("scripts/add-machine.sh me@mini", addMachineCommand("me@mini", "", "22; rm -rf ~"))
    }

    @Test
    fun unsafeValuesAreSingleQuoted() {
        assertEquals("me@mini.example", shellQuote("me@mini.example"))
        assertEquals("[::1]".let { "'$it'" }, shellQuote("[::1]"))
        assertEquals("''", shellQuote(""))
        assertEquals("'a b'", shellQuote("a b"))
        assertEquals("'it'\\''s'", shellQuote("it's"))
        assertEquals("'\$(reboot)'", shellQuote("\$(reboot)"))
        assertEquals("'a;b'", shellQuote("a;b"))
        assertEquals("'café'", shellQuote("café"))
        assertEquals(
            "scripts/add-machine.sh 'me@h;reboot' --name 'x'\\''y'",
            addMachineCommand("me@h;reboot", "x'y"),
        )
        assertEquals("scripts/add-machine.sh 'me@host \$(id)'", addMachineCommand("me@host \$(id)", ""))
    }

    @Test
    fun aLeadingDashIsNeverEmittedAsAnOption() {
        assertEquals("scripts/add-machine.sh user@host", addMachineCommand("-oProxyCommand=x", ""))
        assertEquals("scripts/add-machine.sh me@mini --name NAME", addMachineCommand("me@mini", "--purge"))
        assertNotNull(addMachineTargetError("-oProxyCommand=x"))
        assertNotNull(addMachineNameError("--purge"))
    }

    @Test
    fun theFieldsAreValidated() {
        assertNotNull(addMachineTargetError(""))
        assertNotNull(addMachineTargetError("me@mini host"))
        assertNotNull(addMachineTargetError("me@mini\u0007"))
        assertNotNull(addMachineTargetError("local"))
        assertNull(addMachineTargetError("me@mini.example"))
        assertNull(addMachineTargetError(" beast "))
        assertNull(addMachineNameError(""))
        assertNull(addMachineNameError("mini-2"))
        for (bad in listOf("Mini", "2mini", "mi ni", "mini_2", "-mini", "all", "fus", "controller")) {
            assertNotNull(addMachineNameError(bad), bad)
        }
        assertNull(addMachinePortError(""))
        assertNull(addMachinePortError("1"))
        assertNull(addMachinePortError("65535"))
        for (bad in listOf("0", "65536", "-1", "22a", "999999999999", "2 2")) assertNotNull(addMachinePortError(bad), bad)
        assertNull(addMachineError("me@mini", "mini", "4141"))
        assertEquals(addMachineTargetError(""), addMachineError("", "Mini", "0"))
        assertEquals(addMachineNameError("Mini"), addMachineError("me@mini", "Mini", "0"))
        assertEquals(addMachinePortError("0"), addMachineError("me@mini", "mini", "0"))
    }

    @Test
    fun newMachinesAreThoseNotThereBefore() {
        val before = setOf("~nec", "~bud")
        val devices = listOf(
            Device("~nec", online = true, harness = "up", health = health()),
            Device("~wes", online = true, harness = "up", health = health()),
            Device("~bud", online = false, harness = "unknown"),
            Device("~sev", online = false, harness = "unknown"),
            Device("~wes", online = true, harness = "up", health = health()),
        )
        assertEquals(listOf("~wes", "~sev"), newMachinesSince(before, devices, now).map { it.ship })
        assertEquals(emptyList(), newMachinesSince(before, devices.filter { it.ship in before }, now))
        assertEquals(emptyList(), newMachinesSince(emptySet(), emptyList(), now))
    }

    @Test
    fun aNewMachinesStateFollowsItsHealth() {
        fun one(d: Device) = newMachinesSince(emptySet(), listOf(d), now).single()
        assertEquals(NewMachineState.Offline, one(Device("~wes", online = false, harness = "unknown")).state)
        assertEquals("not answering yet", one(Device("~wes", online = false, harness = "up", health = health())).label)
        assertEquals(NewMachineState.WaitingForHarness, one(Device("~wes", online = true, harness = "unknown")).state)
        assertEquals(NewMachineState.WaitingForHarness, one(Device("~wes", online = true, harness = "down", health = health())).state)
        assertEquals("waiting for its harness", one(Device("~wes", online = true, harness = "up")).label)
        val ok = one(Device("~wes", online = true, harness = "up", health = health()))
        assertEquals(NewMachineState.Healthy, ok.state)
        assertEquals("healthy", ok.label)
        val full = one(Device("~wes", online = true, harness = "up", health = health(disk = 100)))
        assertEquals(NewMachineState.Unhealthy, full.state)
        assertEquals(true, full.label.startsWith("disk "))
        assertEquals(NewMachineState.Unhealthy, one(Device("~wes", online = true, harness = "up", health = health(at = now - 86_400))).state)
    }

    @Test
    fun theDialogFillsTheCommandAndListsNewMachines() = runComposeUiTest {
        val added = mutableListOf<String>()
        var devices by mutableStateOf(listOf(Device("~nec", online = true, harness = "up")))
        setContent {
            var adding by androidx.compose.runtime.remember { mutableStateOf(false) }
            MachinesPage(false, {}, {}, onAdd = { adding = true }) {}
            if (adding) AddMachineDialog(devices, onAddShip = { added += it }) { adding = false }
        }
        onNodeWithTag("addMachineDialog").assertDoesNotExist()
        onNodeWithTag("addMachine").performClick()
        onNodeWithTag("addMachineCommand", useUnmergedTree = true).assertTextEquals("scripts/add-machine.sh user@host")
        onNodeWithTag("addMachineCopy").assertIsNotEnabled()
        onNodeWithTag("addMachineWaiting", useUnmergedTree = true).assertExists()
        onNodeWithTag("addMachineTarget").performTextInput("me@mini")
        onNodeWithTag("addMachineName").performTextInput("mini")
        onNodeWithTag("addMachineCommand", useUnmergedTree = true).assertTextEquals("scripts/add-machine.sh me@mini --name mini")
        onNodeWithTag("addMachineCopy").assertIsEnabled()
        onNodeWithTag("addMachinePort").performTextInput("0")
        onNodeWithTag("addMachineCopy").assertIsNotEnabled()
        // a ship that runs reins already is added by its name
        onNodeWithTag("addShipConfirm").assertIsNotEnabled()
        onNodeWithTag("addShip").performTextInput("~bus")
        onNodeWithTag("addShipConfirm").performScrollTo().performClick()
        assertEquals(listOf("~bus"), added)
        // the machine appears, then its harness reports
        devices = devices + Device("~wes", online = true, harness = "unknown")
        waitForIdle()
        onNodeWithTag("addMachineNew:~nec").assertDoesNotExist()
        onNodeWithTag("addMachineNew:~wes").assertExists()
        onNodeWithTag("addMachineWaiting", useUnmergedTree = true).assertDoesNotExist()
        onNodeWithText("waiting for its harness").assertExists()
        devices = listOf(devices[0], Device("~wes", online = true, harness = "up", health = health(at = System.currentTimeMillis() / 1000)))
        waitForIdle()
        onNodeWithText("healthy").assertExists()
    }
}
