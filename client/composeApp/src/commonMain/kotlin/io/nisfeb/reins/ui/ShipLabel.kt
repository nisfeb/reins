package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import io.nisfeb.reins.reins.shortShip

/** One line of text that ends in an ellipsis rather than wrapping. */
@Composable
fun OneLine(text: String, modifier: Modifier = Modifier, fontWeight: FontWeight? = null,
            style: androidx.compose.ui.text.TextStyle = androidx.compose.material3.LocalTextStyle.current,
            color: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified) {
    Text(text, modifier = modifier, fontWeight = fontWeight, style = style, color = color,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** A ship as a row label: the short form, and under it the full name when that differs. */
@Composable
fun ShipLabel(ship: String, modifier: Modifier = Modifier, detail: String? = null) {
    val short = shortShip(ship)
    Column(modifier) {
        OneLine(short, fontWeight = FontWeight.SemiBold)
        if (short != ship) OneLine(ship, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        detail?.let { OneLine(it, style = MaterialTheme.typography.bodySmall) }
    }
}
