package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.ui.ShipDialog
import org.junit.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ShipDialogTest {
    @Test
    fun oneTapSendsShipWithItsNotes() = runComposeUiTest {
        val sent = mutableListOf<String>()
        setContent { ShipDialog(onShip = { sent += it }, onDismiss = {}) }
        onNodeWithTag("shipGo").performClick()
        onNodeWithTag("shipNotes").performTextInput("no release yet")
        onNodeWithTag("shipGo").performClick()
        assertEquals(listOf("/ship", "/ship no release yet"), sent)
    }
}
