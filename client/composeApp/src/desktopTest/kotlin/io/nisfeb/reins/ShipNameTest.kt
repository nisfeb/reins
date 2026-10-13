package io.nisfeb.reins

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.shortShip
import io.nisfeb.reins.ui.AgentsScreen
import io.nisfeb.reins.ui.DevicesScreen
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

/** Long comet names get a short form wherever a ship is a title or row label. */
@OptIn(ExperimentalTestApi::class)
class ShipNameTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val comet = "~lodnyd-bonrev-ramhex-simsup--mintuc-malrev-nomfer-daplyd"

    @Test
    fun cometsShortenOthersStay() {
        assertEquals("~lodnyd--daplyd", shortShip(comet))
        for (p in listOf("~zod", "~marzod", "~sampel-palnet", "~doznec-dozzod-sampel-palnet", "", "zod")) {
            assertEquals(p, shortShip(p), p)
        }
    }

    @Test
    fun aCometDeviceRowShowsTheShortNameAndTheFullOne() = runComposeUiTest {
        mainClock.autoAdvance = false   // DevicesScreen polls forever
        setContent {
            DevicesScreen("~zod", listOf(Device(comet, true, "up")), null, {}, {}, {}, {}, {}, {})
        }
        onNodeWithText("Devices (1)").performClick()   // Sessions is the default tab
        onNodeWithContentDescription("reins").assertExists() // the logo replaces the title text
        onNodeWithText("~lodnyd--daplyd", useUnmergedTree = true).assertExists()
        // the full name stays reachable, as a single-line details line
        val full = onNodeWithText(comet, useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(comet, full.config.getOrNull(SemanticsProperties.Text)?.joinToString())
    }

    @Test
    fun theAgentsTitleIsShort() = runComposeUiTest {
        setContent { AgentsScreen(comet, emptyList(), {}, { _, _ -> }, {}) }
        onNodeWithText("~lodnyd--daplyd").assertExists()
    }
}
