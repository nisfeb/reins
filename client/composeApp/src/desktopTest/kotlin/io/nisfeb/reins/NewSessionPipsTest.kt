package io.nisfeb.reins

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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

    private val labels = listOf(
        "~fus: mem 50% free", "~dux: dirty, 2 unpushed, low disk, busy",
        "Claude Code", "Hermes (OpenRouter, \$1.20 today)",
        "work: 10% used", "personal: 70% used",
        "Manual", "Auto", "Accept edits", "Plan",
    )

    @Test
    fun theFirstRunModeIsAuto() = runComposeUiTest {
        assertEquals("auto", DEFAULT_PERMISSION_MODE)
        var opts: String? = null
        setContent { NewSessionScreen(dispatch, {}, { _, _, _, o -> opts = o }, {}) }
        onNodeWithText("personal/reins").performClick()
        onNodeWithText("Start").performClick()
        assertTrue("\"permissionMode\":\"auto\"" in opts!!, opts)
    }

    private fun pipsLineUp(fontScale: Float) = androidx.compose.ui.test.runDesktopComposeUiTest(width = 360, height = 1600) {
        setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
                Box(Modifier.size(360.dp, 1600.dp)) { NewSessionScreen(dispatch, {}, { _, _, _, _ -> }, {}) }
            }
        }
        onNodeWithText("personal/reins").performClick()
        // layout positions, unclipped
        fun midAndRight(tag: String): Pair<Float, Float> {
            val n = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            val px = density.density
            return (n.positionInRoot.y + n.size.height / 2f) / px to (n.positionInRoot.x + n.size.width) / px
        }
        for (l in labels) {
            val (pipMid, _) = midAndRight("pip:$l")
            val (textMid, textRight) = midAndRight("label:$l")
            assertTrue(abs(pipMid - textMid) <= 2f, "$l at ${fontScale}x: pip ${pipMid}dp, label ${textMid}dp")
            assertTrue(textRight <= 360f, "$l runs off the screen")
        }
    }

    @Test fun eachPipSitsLevelWithItsLabel() = pipsLineUp(1f)

    @Test fun andSoAtTheLargestText() = pipsLineUp(1.8f)
}
