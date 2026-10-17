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
    fun theDesktopOverlayHasABackHeaderAndTrimmedMenu() = runComposeUiTest {
        mainClock.autoAdvance = false
        val hits = mutableListOf<String>()
        setContent {
            ReinsTheme(darkTheme = false) {
                Box(Modifier.size(360.dp, 720.dp)) {
                    DevicesScreen(
                        ourPatp = "~zod", devices = emptyList(), localAgents = null,
                        onRefresh = { hits += "refresh" }, onBack = { hits += "back" },
                        onAddDevice = {}, onSelectDevice = {},
                        onOpenTasks = { hits += "tasks" }, onNewSession = { hits += "new" },
                        onLogout = { hits += "logout" },
                        onOpenAlerts = { hits += "alerts" }, onOpenTheme = { hits += "theme" },
                        onRefreshSessions = { hits += "sessions" },
                    )
                }
            }
        }
        fun settle() = repeat(60) { mainClock.advanceTimeByFrame() }
        // Desktop overlay (isDesktopWorkspace=true here): a Back arrow leaves to the
        // workspace, the title reads "Machines", and the rail-duplicate actions are gone.
        onNodeWithText("Machines").assertIsDisplayed()
        onNodeWithContentDescription("Back").assertIsDisplayed()
        onNodeWithContentDescription("Settings").assertIsDisplayed()
        onNodeWithContentDescription("reins").assertDoesNotExist()
        for (d in listOf("New session", "Tasks", "Refresh")) {
            onNodeWithContentDescription(d).assertDoesNotExist()
        }
        val bar = onNodeWithTag("homeTopBar").getBoundsInRoot()
        assertTrue(bar.bottom - bar.top <= 64.dp, "bar is ${bar.bottom - bar.top} tall")

        hits.clear()   // the 10 s refresh poll fires once on composition
        onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("back"), hits)
        hits.clear()
        // The overflow keeps only the desktop-unique Alerts; Theme/Logout are rail buttons.
        onNodeWithContentDescription("Settings").performClick()
        settle()
        onNodeWithText("Alerts").assertIsDisplayed()
        for (t in listOf("Theme", "Log out")) onNodeWithText(t).assertDoesNotExist()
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
