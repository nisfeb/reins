package io.nisfeb.reins

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.AccountRank
import io.nisfeb.reins.reins.DEFAULT_PERMISSION_MODE
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.HermesSpend
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.ui.NewSessionScreen
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

@OptIn(ExperimentalTestApi::class)
class NewSessionPipsTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val dispatch = Dispatch(
        projects = listOf(ProjectChoice("personal/reins", listOf(
            MachineRank("~fus", "/a/reins", "master", false, 0, 0, listOf("mem 50% free")),
            MachineRank("~dux", "/b/reins", "master", true, 2, 0, listOf("dirty", "2 unpushed", "low disk", "busy"))))),
        accounts = listOf(AccountRank("work", 10, false, listOf("10% used")), AccountRank("personal", 70, false, listOf("70% used"))),
        hermes = listOf(HermesSpend("~fus", 120, 500, null)),
    )

    @Test
    fun theFirstRunModeIsAuto() = runComposeUiTest {
        assertEquals("auto", DEFAULT_PERMISSION_MODE)
        var opts: String? = null
        setContent { NewSessionScreen(dispatch, {}, { _, _, _, o, _ -> opts = o }, {}) }
        onNodeWithText("reins").performClick()
        onNodeWithText("Start").performClick()
        assertTrue("\"permissionMode\":\"auto\"" in opts!!, opts)
    }

    /** Every field of the form keeps inside a phone's width, at any text size. */
    private fun fieldsFit(fontScale: Float) = androidx.compose.ui.test.runDesktopComposeUiTest(width = 360, height = 1600) {
        setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
                Box(Modifier.size(360.dp, 1600.dp)) { NewSessionScreen(dispatch, {}, { _, _, _, _, _ -> }, {}) }
            }
        }
        onNodeWithText("Change").performClick()
        for (l in listOf("Machine", "Agent", "Model", "Permissions", "Account", "Effort")) {
            val n = onNodeWithContentDescription(l).assertIsDisplayed().fetchSemanticsNode()
            assertTrue(n.size.height >= 40 * density.density, "$l is too low to press: ${n.size}")
            assertTrue(n.positionInRoot.x + n.size.width <= 360 * density.density, "$l runs off the screen")
        }
    }

    @Test fun theFieldsFitAPhone() = fieldsFit(1f)

    @Test fun andSoAtTheLargestText() = fieldsFit(1.8f)
}
