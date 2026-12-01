package io.nisfeb.reins.ui

import androidx.compose.material3.Typography
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.isSpecified
import io.nisfeb.reins.urbit.Prefs
import kotlin.math.roundToInt

/** A text size: 80%–180% in 10% steps, kept in [Prefs]. */
object TextScale {
    /** The conversation's size (a session's log and composer). */
    const val KEY = "textScale"
    /** Everything else: lists, menus, settings, top bars. */
    const val UI_KEY = "uiTextScale"
    private const val MIN = 8
    private const val MAX = 18

    private fun tenths(s: Float) = (s * 10).roundToInt().coerceIn(MIN, MAX)

    /** One step up (+1), down (-1), or back to 100% (0). */
    fun step(current: Float, dir: Int): Float =
        if (dir == 0) 1.0f else (tenths(current) + dir).coerceIn(MIN, MAX) / 10f

    fun label(s: Float): String = "text ${tenths(s) * 10}%"

    /** The size as a percentage, e.g. "120%". */
    fun percent(s: Float): String = "${tenths(s) * 10}%"

    fun load(prefs: Prefs, key: String = KEY): Float = prefs.get(key)?.toFloatOrNull()?.let { tenths(it) / 10f } ?: 1.0f

    fun save(prefs: Prefs, s: Float, key: String = KEY) = prefs.put(key, (tenths(s) / 10f).toString())
}

/**
 * This device's text sizes, kept apart from the theme: a theme (synced to
 * the ship) brings colors only, and these stay as set whichever is chosen.
 * [ui] sizes the app around the conversation; [conversation] a session's
 * own text, on its own, so one can grow without the other.
 */
class TextSizes(private val prefs: Prefs) {
    var ui by mutableStateOf(TextScale.load(prefs, TextScale.UI_KEY))
        private set
    var conversation by mutableStateOf(TextScale.load(prefs, TextScale.KEY))
        private set

    /** One step of the interface's size: up (+1), down (-1), or back to 100% (0). */
    fun stepUi(dir: Int) { ui = TextScale.step(ui, dir); TextScale.save(prefs, ui, TextScale.UI_KEY) }

    /** One step of the conversation's size, as [stepUi]. */
    fun stepConversation(dir: Int) { conversation = TextScale.step(conversation, dir); TextScale.save(prefs, conversation) }
}

/** The app's text sizes; null (a bare screen in a test) leaves both at 100%. */
val LocalTextSizes = staticCompositionLocalOf<TextSizes?> { null }

/** [this] with its size and line height times [s]. */
fun TextStyle.scaled(s: Float) = copy(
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
