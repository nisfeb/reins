package io.nisfeb.reins.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import io.nisfeb.reins.ui.theme.contrast
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The logo's colour: the theme's [primary], or [ink] when primary would
 * stand under 3:1 against the [bar] it sits on.
 */
fun logoColor(primary: Color, bar: Color, ink: Color): Color =
    if (contrast(primary, bar) < 3f) ink else primary

/**
 * The reins mark from branding/icon-src.svg (its 512 viewBox), without the
 * navy background, drawn in the theme's primary (talon's amber by default),
 * or onSurface where primary would not read on the surface.
 */
@Composable
fun ReinsLogo(
    size: Dp = 32.dp,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.let { logoColor(it.primaryFixed, it.surface, it.onSurface) },
) {
    Canvas(modifier.size(size).semantics { contentDescription = "reins" }) {
        val k = this.size.minDimension / 332f // the mark spans x 106..406, y 90..422
        fun p(x: Float, y: Float) = Offset((x - 106f + 16f) * k, (y - 90f) * k)
        val stroke = Stroke(width = 22f * k, cap = StrokeCap.Round)
        val reins = Path().apply {
            moveTo(p(256f, 380f).x, p(256f, 380f).y); quadraticTo(p(170f, 300f).x, p(170f, 300f).y, p(146f, 176f).x, p(146f, 176f).y)
            moveTo(p(256f, 380f).x, p(256f, 380f).y); lineTo(p(256f, 160f).x, p(256f, 160f).y)
            moveTo(p(256f, 380f).x, p(256f, 380f).y); quadraticTo(p(342f, 300f).x, p(342f, 300f).y, p(366f, 176f).x, p(366f, 176f).y)
        }
        drawPath(reins, color, style = stroke)
        drawCircle(color, 34f * k, p(140f, 142f), style = stroke)
        drawCircle(color, 34f * k, p(256f, 124f), style = stroke)
        drawCircle(color, 34f * k, p(372f, 142f), style = stroke)
        drawCircle(color, 34f * k, p(256f, 388f))
    }
}
