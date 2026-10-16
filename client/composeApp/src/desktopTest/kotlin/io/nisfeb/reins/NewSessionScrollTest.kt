package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.nisfeb.reins.reins.AccountRank
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.HermesSpend
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.ui.NewSessionScreen
import kotlin.test.Test
import kotlin.test.assertTrue

/** A window too short for the whole form can still reach every choice, and Start. */
@OptIn(ExperimentalTestApi::class)
class NewSessionScrollTest {
    private val dispatch = Dispatch(
        projects = listOf(ProjectChoice("personal/reins", listOf(
            MachineRank("~fus", "/a/reins", "master", false, 0, 0, listOf("mem 50% free")),
            MachineRank("~dux", "/b/reins", "master", true, 2, 0, listOf("dirty", "2 unpushed"))))),
        accounts = listOf(AccountRank("work", 10, false, listOf("10% used")), AccountRank("personal", 70, false, listOf("70% used"))),
        hermes = listOf(HermesSpend("~fus", 120, 500, null)),
    )

    @Test
    fun aShortWindowKeepsStartInViewAndScrollsTheRest() = runDesktopComposeUiTest(width = 360, height = 320) {
        var started = false
        setContent { NewSessionScreen(dispatch, {}, { _, _, _, _ -> started = true }, {}) }
        onNodeWithText("personal/reins").performClick()
        // Start is pinned below the choices, on screen without any scrolling
        onNodeWithText("Start").assertIsDisplayed()
        // the last choice is off the bottom of a 320px window, but scrolls into view
        onNodeWithText("Permission mode").performScrollTo().assertIsDisplayed()
        onNodeWithText("Start").assertIsDisplayed().performClick()
        assertTrue(started)
    }
}
