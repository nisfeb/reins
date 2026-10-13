package io.nisfeb.reins.ui

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.isSpecified
import io.nisfeb.reins.urbit.Prefs
import kotlin.math.roundToInt

/** The session's text size: 80%–180% in 10% steps, kept in [Prefs]. */
object TextScale {
    private const val KEY = "textScale"
    private const val MIN = 8
    private const val MAX = 18

    private fun tenths(s: Float) = (s * 10).roundToInt().coerceIn(MIN, MAX)

    /** One step up (+1), down (-1), or back to 100% (0). */
    fun step(current: Float, dir: Int): Float =
        if (dir == 0) 1.0f else (tenths(current) + dir).coerceIn(MIN, MAX) / 10f

    fun label(s: Float): String = "text ${tenths(s) * 10}%"

    fun load(prefs: Prefs): Float = prefs.get(KEY)?.toFloatOrNull()?.let { tenths(it) / 10f } ?: 1.0f

    fun save(prefs: Prefs, s: Float) = prefs.put(KEY, (tenths(s) / 10f).toString())
}

private fun TextStyle.scaled(s: Float) = copy(
    fontSize = if (fontSize.isSpecified) fontSize * s else fontSize,
    lineHeight = if (lineHeight.isSpecified) lineHeight * s else lineHeight,
)

/** [t] with every style's size and line height times [s]. */
fun Typography.scaled(s: Float): Typography = if (s == 1f) this else Typography(
    displayLarge = displayLarge.scaled(s), displayMedium = displayMedium.scaled(s), displaySmall = displaySmall.scaled(s),
    headlineLarge = headlineLarge.scaled(s), headlineMedium = headlineMedium.scaled(s), headlineSmall = headlineSmall.scaled(s),
    titleLarge = titleLarge.scaled(s), titleMedium = titleMedium.scaled(s), titleSmall = titleSmall.scaled(s),
    bodyLarge = bodyLarge.scaled(s), bodyMedium = bodyMedium.scaled(s), bodySmall = bodySmall.scaled(s),
    labelLarge = labelLarge.scaled(s), labelMedium = labelMedium.scaled(s), labelSmall = labelSmall.scaled(s),
)
