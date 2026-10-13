package io.nisfeb.reins.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.ui.TasksScreen
import io.nisfeb.reins.ui.ThemeScreen
import io.nisfeb.reins.ui.theme.AccentSettings
import io.nisfeb.reins.ui.theme.CustomTheme
import io.nisfeb.reins.ui.theme.ReinsTheme
import io.nisfeb.reins.ui.theme.ThemePreference
import io.nisfeb.reins.ui.theme.ThemeSettings
import io.nisfeb.reins.ui.theme.talonColors
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ThemeUiTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val ocean = CustomTheme("a1", "Ocean", dark = true, primary = "#38BDF8", secondary = "#A78BFA",
        tertiary = "#34D399", background = "#0B1120", surface = "#111827")

    @Test
    fun pickingAThemeRecoloursTheTerminalScreens() = runComposeUiTest {
        var themes by mutableStateOf(ThemeSettings(listOf(ocean)))
        var mode by mutableStateOf(ThemePreference.Mode.Light)
        setContent {
            ReinsTheme(darkTheme = mode == ThemePreference.Mode.Dark, customTheme = themes.active) {
                Row(Modifier.size(1400.dp, 900.dp)) {
                    Box(Modifier.weight(1f)) {
                        ThemeScreen(
                            mode = mode, onMode = { mode = it },
                            themes = themes, onThemes = { themes = it },
                            accent = AccentSettings(), onAccent = {},
                            multiShip = false, profileAccentPreview = null,
                            onBack = {},
                        )
                    }
                    Box(Modifier.weight(1f).testTag("tasks")) {
                        TasksScreen(
                            tasks = emptyMap(), devices = emptyList(), inventoryByShip = emptyMap(),
                            taskHost = null, tasksError = null, ourPatp = "~zod",
                            onAdd = { _, _, _, _ -> }, onMarkDone = {}, onCancel = {}, onDelete = {},
                            onSetTaskHost = {}, onSetTick = {}, onBack = {},
                        )
                    }
                }
            }
        }
        fun tasksCorner(): Color {
            val px = onNodeWithTag("tasks").captureToImage().toPixelMap()
            return px[px.width / 2, px.height - 4]
        }
        // talon's built-in light palette
        assertEquals(talonColors(false).background, tasksCorner())
        // per-device mode: dark switches to talon's built-in dark
        onNodeWithText("Dark").performClick()
        waitForIdle()
        assertEquals(talonColors(true).background, tasksCorner())
        // picking the synced talon theme recolours the tasks screen
        onNodeWithText("Ocean").performClick()
        waitForIdle()
        assertEquals("a1", themes.activeId)
        assertEquals(Color(0xFF0B1120), tasksCorner())
        onNodeWithText("Built-in").performClick()
        waitForIdle()
        assertEquals(talonColors(true).background, tasksCorner())
    }

    @Test
    fun editsWaitForTheShipsThemes() = runComposeUiTest {
        var themes by mutableStateOf(ThemeSettings(listOf(ocean)))
        var accent by mutableStateOf(AccentSettings())
        var mode by mutableStateOf(ThemePreference.Mode.Light)
        setContent {
            ReinsTheme {
                ThemeScreen(
                    mode = mode, onMode = { mode = it },
                    themes = themes, onThemes = { themes = it },
                    accent = accent, onAccent = { accent = it },
                    multiShip = false, profileAccentPreview = null,
                    onBack = {},
                    themesKnown = false, accentKnown = false,
                )
            }
        }
        onNodeWithText("Loading your talon theme…").assertExists()
        onNodeWithText("Ocean").performClick()
        onNodeWithText("New theme").performClick()
        onNode(isToggleable()).assertIsNotEnabled()
        waitForIdle()
        assertEquals(null, themes.activeId)
        assertEquals(AccentSettings(), accent)
        onNodeWithText("Theme name").assertDoesNotExist()
        // the mode is this device's own, so it stays live
        onNodeWithText("Dark").performClick()
        waitForIdle()
        assertEquals(ThemePreference.Mode.Dark, mode)
    }
}
