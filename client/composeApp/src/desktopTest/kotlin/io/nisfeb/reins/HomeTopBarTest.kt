package io.nisfeb.reins

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.ui.DevicesScreen
import io.nisfeb.reins.ui.logoColor
import io.nisfeb.reins.ui.theme.ReinsTheme
import io.nisfeb.reins.ui.theme.talonColors
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class HomeTopBarTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun theBarFitsAPhoneWithTheLogoAndIcons() = runComposeUiTest {
        mainClock.autoAdvance = false
        val hits = mutableListOf<String>()
        setContent {
            ReinsTheme(darkTheme = false) {
                Box(Modifier.size(360.dp, 720.dp)) {
                    DevicesScreen(
                        ourPatp = "~zod", devices = emptyList(), localAgents = null,
                        onRefresh = { hits += "refresh" }, onAddDevice = {}, onSelectDevice = {},
                        onOpenTasks = { hits += "tasks" }, onNewSession = { hits += "new" },
                        onLogout = { hits += "logout" },
                        onOpenAlerts = { hits += "alerts" }, onOpenTheme = { hits += "theme" },
                        onRefreshSessions = { hits += "sessions" },
                    )
                }
            }
        }
        fun settle() = repeat(60) { mainClock.advanceTimeByFrame() }
        onNodeWithContentDescription("reins").assertIsDisplayed()
        for (d in listOf("New session", "Tasks", "Refresh", "Settings")) {
            val b = onNodeWithContentDescription(d).assertIsDisplayed().getBoundsInRoot()
            assertTrue(b.right <= 360.dp, "$d at ${b.right}")
        }
        // one row: no text buttons, nothing wraps the bar taller
        for (t in listOf("Logout", "Theme", "Alerts", "Tasks", "Refresh", "New session")) {
            onNodeWithText(t).assertDoesNotExist()
        }
        val bar = onNodeWithTag("homeTopBar").getBoundsInRoot()
        assertTrue(bar.bottom - bar.top <= 64.dp, "bar is ${bar.bottom - bar.top} tall")

        onNodeWithContentDescription("New session").performClick()
        onNodeWithContentDescription("Tasks").performClick()
        hits.clear()
        onNodeWithContentDescription("Refresh").performClick()
        assertEquals(listOf("refresh", "sessions"), hits)
        // Desktop workspace (isDesktopWorkspace=true here): Theme and Logout are
        // rail buttons, so the menu drops them and keeps only Alerts.
        onNodeWithContentDescription("Settings").performClick()
        settle()
        onNodeWithText("Alerts").assertIsDisplayed()
        for (t in listOf("Theme", "Logout")) onNodeWithText(t).assertDoesNotExist()
        onNodeWithText("Alerts").performClick()
        settle()
        assertTrue("alerts" in hits, "alerts: $hits")
    }

    @Test
    fun theLogoTakesTheThemeUnlessItCannotBeSeen() {
        val light = talonColors(false)
        // talon's light amber is under 3:1 on white
        assertEquals(light.onSurface, logoColor(light.primary, light.surface, light.onSurface))
        val dark = talonColors(true)
        assertEquals(dark.primary, logoColor(dark.primary, dark.surface, dark.onSurface))
        // a deep accent on a light bar is kept
        assertEquals(Color(0xFF4338CA), logoColor(Color(0xFF4338CA), light.surface, light.onSurface))
    }
}
