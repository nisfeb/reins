package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.ui.DevicesScreen
import org.junit.Test

/** The Machines list with no other devices says so, and how to add one. */
@OptIn(ExperimentalTestApi::class)
class MachinesEmptyTest {
    private fun screen(devices: List<Device>) = @androidx.compose.runtime.Composable {
        DevicesScreen(
            ourPatp = "~zod", devices = devices, localAgents = null,
            onRefresh = {}, onBack = {}, onAddDevice = {}, onSelectDevice = {},
            onOpenTasks = {}, onNewSession = {}, embedded = true,
        )
    }

    @Test
    fun noDevicesShowsTheEmptyState() = runComposeUiTest {
        setContent { screen(emptyList())() }
        onNodeWithText("No other machines yet").assertIsDisplayed()
    }

    @Test
    fun aDeviceHidesIt() = runComposeUiTest {
        setContent { screen(listOf(Device("~nec", online = true, harness = "up")))() }
        onNodeWithText("No other machines yet").assertDoesNotExist()
    }
}
