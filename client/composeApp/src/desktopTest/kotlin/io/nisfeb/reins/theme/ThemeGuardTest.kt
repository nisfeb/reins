package io.nisfeb.reins.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import io.nisfeb.reins.ui.theme.CustomTheme
import io.nisfeb.reins.ui.theme.contrast
import io.nisfeb.reins.ui.theme.customScheme
import io.nisfeb.reins.ui.theme.readableScheme
import io.nisfeb.reins.ui.theme.talonColors
import io.nisfeb.reins.ui.theme.withAccent
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Whatever the theme, words read; and screens take every colour from it. */
class ThemeGuardTest {
    private val schemes: Map<String, ColorScheme> = mapOf(
        "light" to talonColors(false),
        "dark" to talonColors(true),
        "custom light" to customScheme(CustomTheme.blank(dark = false, id = "l").copy(primary = "#7DD3FC", background = "#FDF6E3", surface = "#EEE8D5")),
        "custom dark" to customScheme(CustomTheme.blank(dark = true, id = "d").copy(primary = "#268BD2", background = "#002B36", surface = "#073642")),
        "pale accent on light" to withAccent(talonColors(false), Color(0xFFFFFDE7)),
        "dark accent on dark" to withAccent(talonColors(true), Color(0xFF14101F)),
    )

    @Test
    fun wordsReadOnEverySurface() {
        for ((name, raw) in schemes) {
            val s = readableScheme(raw)
            assertEquals(raw.primary, s.primaryFixed, "$name keeps the accent as picked")
            val words = mapOf("accent" to s.primary, "link" to s.secondary, "error" to s.error, "working" to s.tertiary,
                "text" to s.onSurface, "dim" to s.onSurfaceVariant)
            for ((page, on) in mapOf("page" to s.background, "surface" to s.surface, "panel" to s.surfaceContainer, "raised" to s.surfaceContainerHigh))
                for ((word, c) in words) assertTrue(contrast(c, on) >= 4.5f, "$name: $word on $page is ${contrast(c, on)}")
            val selected = s.primaryFixed.copy(alpha = 0.14f).compositeOver(s.surface)
            assertTrue(contrast(s.primary, selected) >= 4.5f, "$name: accent words on a selected row")
            assertTrue(contrast(s.onPrimaryFixed, s.primaryFixed) >= 4.5f, "$name: the main button's label")
        }
    }

    @Test
    fun screensHoldNoColoursOfTheirOwn() {
        val ui = File("src/commonMain/kotlin/io/nisfeb/reins/ui")
        assertTrue(ui.isDirectory, "run from the composeApp module")
        val files = ui.listFiles { f -> f.extension == "kt" }!!
        val literals = files.filter { "Color(0x" in it.readText() }.map { it.name }
        assertEquals(emptyList(), literals, "colours belong in ui/theme, derived from the theme")
        val material = Regex("""import androidx\.compose\.material3\.(Button|OutlinedButton|Switch|DropdownMenu|AlertDialog)\n""")
        assertEquals(emptyList(), files.filter { material.containsMatchIn(it.readText()) }.map { it.name },
            "use Kit.kt's, which follow the theme")
    }
}
