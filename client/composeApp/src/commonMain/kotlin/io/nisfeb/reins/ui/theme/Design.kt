package io.nisfeb.reins.ui.theme

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.StatusTone

/** The corner radii every surface picks from: controls, rows and cards, panels and overlays. */
object Radii {
    val sm = RoundedCornerShape(6.dp)
    val md = RoundedCornerShape(10.dp)
    val lg = RoundedCornerShape(12.dp)
    val pill = RoundedCornerShape(50)
}

/** How things move: Snappy (short springs), Natural (softer), or Off (no motion at all). */
enum class Motion(val label: String) {
    Snappy("Snappy"), Natural("Natural"), Off("Off");

    /** The spring a value of type [T] moves by; Off jumps. */
    fun <T> spec(): FiniteAnimationSpec<T> = when (this) {
        Snappy -> spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
        Natural -> spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessLow)
        Off -> snap()
    }

    /** A small bounce, for a mark that has just started asking for attention. */
    fun <T> bounce(): FiniteAnimationSpec<T> = when (this) {
        Off -> snap()
        else -> spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
    }
}

/** Row and header density. */
enum class RowDensity(val label: String) { Comfortable("Comfortable"), Compact("Compact") }

/** The design settings the whole UI reads. */
data class Design(val motion: Motion = Motion.Snappy, val density: RowDensity = RowDensity.Comfortable)

val LocalDesign = staticCompositionLocalOf { Design() }

/** The colour a status [tone]'s words take: attention is the accent's ink, error is error, quiet and done are muted. */
@Composable
@ReadOnlyComposable
fun toneColor(tone: StatusTone): Color = with(MaterialTheme.colorScheme) {
    when (tone) {
        StatusTone.Attention -> primary
        StatusTone.Error -> error
        StatusTone.Working -> tertiary
        StatusTone.Quiet -> onSurfaceVariant
        StatusTone.Done -> onSurfaceVariant
    }
}

/** The colour a status [tone]'s dot, wash or edge takes: the accent itself for attention, else [toneColor]. */
@Composable
@ReadOnlyComposable
fun toneFill(tone: StatusTone): Color =
    if (tone == StatusTone.Attention) MaterialTheme.colorScheme.primaryFixed else toneColor(tone)

/** How a selected row, chip or card looks everywhere: a light wash of the accent with an outline of it. */
@Composable
fun Modifier.selectedLook(selected: Boolean, shape: Shape = Radii.sm): Modifier =
    if (!selected) this else with(MaterialTheme.colorScheme) {
        background(tint(primaryFixed, 0.14f), shape).border(1.dp, primaryFixed.copy(alpha = 0.5f), shape)
    }

/** [color] laid thinly over the surface, for a tinted row or chip. */
@Composable
@ReadOnlyComposable
fun tint(color: Color, alpha: Float = 0.10f): Color = color.copy(alpha = alpha).compositeOver(MaterialTheme.colorScheme.surface)

/** The design settings, kept per device in [prefs]. An unknown stored value falls back to the default. */
class DesignPrefs(private val prefs: io.nisfeb.reins.urbit.Prefs) {
    private val _design = kotlinx.coroutines.flow.MutableStateFlow(
        Design(
            motion = prefs.get(MOTION)?.let { n -> Motion.entries.firstOrNull { it.name == n } } ?: Motion.Snappy,
            density = prefs.get(DENSITY)?.let { n -> RowDensity.entries.firstOrNull { it.name == n } } ?: RowDensity.Comfortable,
        ),
    )
    val design: kotlinx.coroutines.flow.StateFlow<Design> = _design

    fun set(d: Design) {
        prefs.put(MOTION, d.motion.name)
        prefs.put(DENSITY, d.density.name)
        _design.value = d
    }

    private companion object {
        const val MOTION = "designMotion"
        const val DENSITY = "designDensity"
    }
}
