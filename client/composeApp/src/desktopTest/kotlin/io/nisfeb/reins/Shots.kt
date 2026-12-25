package io.nisfeb.reins

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.ui.theme.CustomTheme
import io.nisfeb.reins.ui.theme.ReinsTheme
import java.io.File
import javax.imageio.ImageIO

/** [body] with the phone's layout. */
fun asPhone(body: () -> Unit) {
    System.setProperty("reins.layout", "phone")
    try { body() } finally { System.clearProperty("reins.layout") }
}

private val forest = CustomTheme("t1", "Forest", dark = true, primary = "#7BC47F", secondary = "#A3B18A", tertiary = "#E9C46A",
    background = "#10201A", surface = "#172B23")

/**
 * [content] as pictures in REINS_SHOTS: the light and dark schemes, a custom
 * theme and an accent of one's own. A phone-wide one gets the phone's layout.
 */
@OptIn(ExperimentalTestApi::class)
fun takeShots(name: String, w: Int, h: Int, content: @Composable () -> Unit) = takeShots(name, w, h, null, content)

/** As above, after [act] on the screen, whose clock then moves by hand (a running turn never goes idle). */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
fun takeShots(name: String, w: Int, h: Int, act: (androidx.compose.ui.test.ComposeUiTest.() -> Unit)?, content: @Composable () -> Unit) {
    val dir = System.getenv("REINS_SHOTS")?.takeIf { it.isNotBlank() }?.let(::File) ?: return
    dir.mkdirs()
    val looks: List<Pair<String, @Composable (@Composable () -> Unit) -> Unit>> = listOf(
        "light" to { c -> ReinsTheme(darkTheme = false, content = c) },
        "dark" to { c -> ReinsTheme(darkTheme = true, content = c) },
        "custom" to { c -> ReinsTheme(darkTheme = false, customTheme = forest, content = c) },
        "accent" to { c -> ReinsTheme(darkTheme = false, accentOverride = Color(0xFF4338CA), content = c) },
    )
    fun all() = looks.forEach { (look, theme) ->
        runDesktopComposeUiTest(w, h) {
            if (act != null) mainClock.autoAdvance = false
            setContent { theme { Surface(Modifier.size(w.dp, h.dp).testTag("shot")) { content() } } }
            if (act != null) { mainClock.advanceTimeBy(600); act(); mainClock.advanceTimeBy(600) } else waitForIdle()
            ImageIO.write(onNodeWithTag("shot").captureToImage().toAwtImage(), "png", File(dir, "$name-$look.png"))
        }
    }
    if (w < 600) asPhone(::all) else all()
}

/** Pick [option] in the form's [field], a dropdown named for a screen reader. */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
fun androidx.compose.ui.test.ComposeUiTest.pickIn(field: String, option: String) {
    onNodeWithContentDescription(field).performClick()
    // the last one: the field itself may already say it
    onAllNodesWithText(option).let { it[it.fetchSemanticsNodes().size - 1] }.performClick()
}
