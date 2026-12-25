package io.nisfeb.reins

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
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
import io.nisfeb.reins.ui.SessionsPage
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
    fun thePhonesSessionsPageLeadsWithItsNameAndStartsASession() = runComposeUiTest {
        val hits = mutableListOf<String>()
        setContent {
            ReinsTheme(darkTheme = false) {
                Box(Modifier.size(360.dp, 720.dp)) {
                    SessionsPage({ hits += "new" }, banner = "Pick a session for this image") { header ->
                        Column { header({ m -> Text("field", m) }, { Text("filter") }); Text("rows") }
                    }
                }
            }
        }
        onNodeWithText("Sessions").assertIsDisplayed()
        onNodeWithText("Pick a session for this image").assertIsDisplayed()
        onNodeWithText("rows").assertIsDisplayed()
        onNodeWithContentDescription("New session").performClick()
        assertEquals(listOf("new"), hits)
        // the search field opens from its button
        onNodeWithText("field").assertDoesNotExist()
        onNodeWithContentDescription("Find a session").performClick()
        onNodeWithText("field").assertIsDisplayed()
        val bar = onNodeWithTag("homeTopBar").getBoundsInRoot()
        assertTrue(bar.bottom - bar.top <= 64.dp, "bar is ${bar.bottom - bar.top} tall")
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
