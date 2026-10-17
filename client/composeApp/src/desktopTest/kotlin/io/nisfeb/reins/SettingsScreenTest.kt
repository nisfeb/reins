package io.nisfeb.reins

import androidx.compose.material3.Text
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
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
        var alerts = false
        var loggedOut = false
        setContent {
            SettingsScreen(
                sections = listOf(SettingsSection.Machines, SettingsSection.About),
                selected = SettingsSection.Machines,
                onSelect = { selected = it },
                onAlerts = { alerts = true },
                onLogout = { loggedOut = true },
                onBack = {},
                content = { section -> Text("body:${section.label}") },
            )
        }

        // the nav shows each section label and the selected section's body
        onNodeWithText("Machines").assertIsDisplayed()
        onNodeWithText("About").assertIsDisplayed()
        onNodeWithText("body:Machines").assertIsDisplayed()

        // clicking a section reports it selected
        onNodeWithText("About").performClick()
        assertEquals(SettingsSection.About, selected)

        // the pinned actions fire
        onNodeWithText("Alerts").performClick()
        assertEquals(true, alerts)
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
