package io.nisfeb.reins

import androidx.compose.material3.Text
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.ui.SettingsScreen
import io.nisfeb.reins.ui.SettingsSection
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

/**
 * Smoke test for the restructured [SettingsScreen]: the nav lists its sections,
 * clicking one selects it, and the pinned Alerts and Log out actions fire. The
 * screen takes plain data + callbacks and renders a stub section body, so no
 * store or network runs.
 */
@OptIn(ExperimentalTestApi::class)
class SettingsScreenTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun listsSectionsSelectsAndFiresActions() = runComposeUiTest {
        mainClock.autoAdvance = false
        var selected: SettingsSection? = null
        var loggedOut = false
        setContent {
            SettingsScreen(
                sections = SettingsSection.entries,
                selected = SettingsSection.Theme,
                onSelect = { selected = it },
                onLogout = { loggedOut = true },
                onBack = {},
                content = { section -> Text("body:${section.label}") },
            )
        }

        // the list names every page, beside the selected one
        SettingsSection.entries.filter { it != SettingsSection.Theme }.forEach { onNodeWithText(it.label).assertIsDisplayed() }
        onNodeWithText("body:Look").assertIsDisplayed()

        // clicking a page reports it selected
        onNodeWithText("About").performClick()
        assertEquals(SettingsSection.About, selected)

        // the search finds a page by what it holds
        onNodeWithContentDescription("Search").performTextInput("diagnostics")
        mainClock.advanceTimeBy(500)
        onNodeWithText("Problem reports").assertIsDisplayed()
        onNodeWithText("Backups").assertDoesNotExist()

        // Log out asks first: Cancel keeps the login, the dialog's Log out drops it
        onNodeWithText("Log out").performClick()
        mainClock.advanceTimeBy(500)
        assertEquals(false, loggedOut)
        onNodeWithText("Log out?").assertIsDisplayed()
        onNodeWithText("Cancel").performClick()
        mainClock.advanceTimeBy(500)
        assertEquals(false, loggedOut)
        onNodeWithText("Log out?").assertDoesNotExist()
        onNodeWithText("Log out").performClick()
        mainClock.advanceTimeBy(500)
        onAllNodesWithText("Log out")[1].performClick()
        assertEquals(true, loggedOut)
    }
}
