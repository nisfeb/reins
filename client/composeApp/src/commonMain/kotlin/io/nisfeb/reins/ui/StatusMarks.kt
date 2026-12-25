package io.nisfeb.reins.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.nisfeb.reins.reins.StatusTone
import io.nisfeb.reins.reins.agentMark
import io.nisfeb.reins.ui.theme.LocalDesign
import io.nisfeb.reins.ui.theme.Motion
import io.nisfeb.reins.ui.theme.Radii
import io.nisfeb.reins.ui.theme.tint
import io.nisfeb.reins.ui.theme.toneColor
import io.nisfeb.reins.ui.theme.toneFill

/** A small rounded mark naming a session's agent: CC for Claude Code, He for Hermes, >_ for a shell. */
@Composable
fun AgentCapsule(agentId: String, modifier: Modifier = Modifier, height: Dp = 20.dp) {
    val mark = agentMark(agentId)
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier.height(height).widthIn(min = height + 6.dp)
            .background(tint(ink, 0.10f), Radii.sm)
            .border(0.5.dp, ink.copy(alpha = 0.18f), Radii.sm)
            .padding(horizontal = 5.dp)
            .semantics { contentDescription = agentId },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            mark, color = ink, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center, maxLines = 1,
        )
    }
}

/**
 * A session's status at a glance: a spinner while it works, a solid dot when it
 * needs you (it bounces once as it appears) or has failed, a faint ring when
 * idle, and nothing once it is over.
 */
@Composable
fun StatusDot(tone: StatusTone, modifier: Modifier = Modifier, size: Dp = 8.dp) {
    val color = toneFill(tone)
    when (tone) {
        StatusTone.Working -> CircularProgressIndicator(
            modifier = modifier.size(size + 4.dp), color = color, strokeWidth = 2.dp,
            trackColor = color.copy(alpha = 0.15f),
        )
        StatusTone.Attention, StatusTone.Error -> {
            val motion = LocalDesign.current.motion
            val scale = remember(tone) { Animatable(if (motion == Motion.Off) 1f else 0.3f) }
            LaunchedEffect(tone) { scale.animateTo(1f, motion.bounce()) }
            Box(modifier.size(size).scale(scale.value).background(color, CircleShape))
        }
        StatusTone.Quiet -> Box(modifier.size(size).border(1.dp, color.copy(alpha = 0.5f), CircleShape))
        StatusTone.Done -> Box(modifier.size(size))
    }
}

/** A section's heading: its name and how many it holds, with a chevron when it folds ([open]). */
@Composable
fun SectionHeader(title: String, count: Int, modifier: Modifier = Modifier, tone: StatusTone? = null, open: Boolean? = null,
                  trailing: @Composable () -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().padding(start = if (open == null) 16.dp else 12.dp, end = 8.dp, top = 14.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (open != null) androidx.compose.material3.Icon(if (open) ChevronDownGlyph else ChevronRightGlyph, null,
                Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = tone?.let { toneColor(it) } ?: MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text("$count", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}
