package io.nisfeb.reins

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.ui.BottomBar
import io.nisfeb.reins.ui.NavBadges
import io.nisfeb.reins.ui.NavDest
import io.nisfeb.reins.ui.Pip
import io.nisfeb.reins.ui.PipLevel
import io.nisfeb.reins.ui.Screen
import io.nisfeb.reins.ui.SettingsSection
import io.nisfeb.reins.ui.Sidebar
import io.nisfeb.reins.ui.atRootPage
import io.nisfeb.reins.ui.navDest
import org.junit.Rule
import org.junit.rules.Timeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ShellTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun theSidebarLeadsEverywhereWideOrSlim() = runComposeUiTest {
        mainClock.autoAdvance = false
        val hits = mutableListOf<Any>()
        var wide by mutableStateOf(true)
        setContent {
            Sidebar(wide, { wide = !wide }, NavDest.Board, { hits += it }, NavBadges(needsYou = 2, review = 1, update = true),
                onNewSession = { hits += "new" }, ship = "~zod", connection = { Pip(PipLevel.Green, "connected to ~zod") }) { Text("rows") }
        }
        fun press(label: String) { onNodeWithContentDescription(label).performClick(); mainClock.advanceTimeBy(100) }
        onNodeWithText("rows").assertIsDisplayed()
        onNodeWithText("~zod is connected").assertIsDisplayed()
        press("Sessions, 2 need you")
        press("Board, 1 to look at")
        press("Toggle sidebar")
        // the icons say the same, without the list
        onNodeWithText("rows").assertDoesNotExist()
        press("Machines, update available")
        press("Settings")
        press("New session")
        assertEquals(listOf<Any>(NavDest.Sessions, NavDest.Board, NavDest.Machines, NavDest.Settings, "new"), hits)
    }

    @Test
    fun theBottomBarHasFivePlacesAndTheBadge() = runComposeUiTest {
        mainClock.autoAdvance = false
        val hits = mutableListOf<NavDest>()
        setContent { BottomBar(NavDest.Sessions, { hits += it }, NavBadges(needsYou = 3)) }
        onNodeWithContentDescription("Sessions, 3 need you").assertIsDisplayed()
        listOf("Board", "Schedules", "Machines", "More").forEach { onNodeWithContentDescription(it).performClick() }
        assertEquals(listOf(NavDest.Board, NavDest.Schedules, NavDest.Machines, NavDest.More), hits)
    }

    @Test
    fun aPlaceHasNoWayBackAndAPageOnItDoes() {
        assertTrue(atRootPage(listOf(Screen.Devices)))
        assertTrue(atRootPage(listOf(Screen.Devices, Screen.Tasks)))
        assertFalse(atRootPage(listOf(Screen.Devices, Screen.NewSession())))
        assertFalse(atRootPage(listOf(Screen.Devices, Screen.More, Screen.Settings(SettingsSection.About))))
        assertEquals(NavDest.Machines, navDest(listOf(Screen.Workspace, Screen.Machines(), Screen.HarnessSettings("~zod")), phone = false))
        assertEquals(NavDest.Sessions, navDest(listOf(Screen.Workspace), phone = false))
        assertEquals(NavDest.More, navDest(listOf(Screen.Devices, Screen.More, Screen.Settings()), phone = true))
    }
}
