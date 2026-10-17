package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.nisfeb.reins.reins.ChangesList
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.Look
import io.nisfeb.reins.ui.AgentsScreen
import io.nisfeb.reins.ui.ChangesScreen
import io.nisfeb.reins.ui.NewProjectScreen
import io.nisfeb.reins.ui.NewSessionScreen
import org.junit.Test
import kotlin.test.assertEquals

/** On a phone-width screen a top bar's text actions become icons, so the title keeps the room. */
@OptIn(ExperimentalTestApi::class)
class NarrowBarTest {
    private val dispatch = Dispatch(projects = emptyList(), accounts = emptyList(), hermes = emptyList())

    @Test
    fun aPhoneShowsNewSessionActionsAsIcons() = runDesktopComposeUiTest(width = 400, height = 800) {
        val hits = mutableListOf<String>()
        setContent { NewSessionScreen(dispatch, { hits += "refresh" }, { _, _, _, _ -> }, {}, onNewProject = { hits += "new" }) }
        assertEquals(0, onAllNodes(hasText("Refresh")).fetchSemanticsNodes().size)
        assertEquals(0, onAllNodes(hasText("New project")).fetchSemanticsNodes().size)
        hits.clear()   // the screen refreshes once on opening
        onNodeWithContentDescription("New project").performClick()
        onNodeWithContentDescription("Refresh").performClick()
        assertEquals(listOf("new", "refresh"), hits)
    }

    @Test
    fun aWideScreenKeepsTheLabels() = runDesktopComposeUiTest(width = 1000, height = 800) {
        setContent { NewSessionScreen(dispatch, {}, { _, _, _, _ -> }, {}, onNewProject = {}) }
        onNodeWithText("New project").assertIsDisplayed()
        onNodeWithText("Refresh").assertIsDisplayed()
    }

    @Test
    fun newProjectAndChangesFoldRefreshOnAPhone() = runDesktopComposeUiTest(width = 400, height = 800) {
        val screenState = androidx.compose.runtime.mutableStateOf(0)
        var screen by screenState
        setContent {
            if (screen == 0) NewProjectScreen(dispatch, {}, { _, _, _, _, _ -> }, {})
            else ChangesScreen("t", Look.Ready(ChangesList(emptyList(), true, emptyList())), null, null, {}, {}, {}, 0L)
        }
        assertEquals(0, onAllNodes(hasText("Refresh")).fetchSemanticsNodes().size)
        onNodeWithContentDescription("Refresh").assertIsDisplayed()
        screen = 1
        waitForIdle()
        assertEquals(0, onAllNodes(hasText("Refresh")).fetchSemanticsNodes().size)
        onNodeWithContentDescription("Refresh").assertIsDisplayed()
    }

    @Test
    fun aMachineShowsItsHarnessActionsAsIconsOnAPhone() = runDesktopComposeUiTest(width = 400, height = 800) {
        val hits = mutableListOf<String>()
        setContent {
            AgentsScreen("~nec", emptyList(), {}, { _, _ -> }, {},
                onUpdateHarness = { hits += "update" }, onOpenSettings = { hits += "settings" })
        }
        assertEquals(0, onAllNodes(hasText("Harness settings")).fetchSemanticsNodes().size)
        assertEquals(0, onAllNodes(hasText("Update harness")).fetchSemanticsNodes().size)
        onNodeWithText("~nec").assertIsDisplayed()
        onNodeWithContentDescription("Harness settings").performClick()
        onNodeWithContentDescription("Update harness").performClick()
        onNodeWithText("Update harness on ~nec?").assertIsDisplayed()
        assertEquals(listOf("settings"), hits)
    }

    @Test
    fun aWideMachineScreenKeepsItsHarnessLabels() = runDesktopComposeUiTest(width = 1000, height = 800) {
        setContent { AgentsScreen("~nec", emptyList(), {}, { _, _ -> }, {}, onUpdateHarness = {}, onOpenSettings = {}) }
        onNodeWithText("Harness settings").assertIsDisplayed()
        onNodeWithText("Update harness").assertIsDisplayed()
    }
}
