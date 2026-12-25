package io.nisfeb.reins.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.StatusTone
import io.nisfeb.reins.ui.theme.Radii
import io.nisfeb.reins.ui.theme.selectedLook
import io.nisfeb.reins.ui.theme.toneFill
import kotlinx.coroutines.delay

/** The app's places: the sidebar lists them on the desktop, the bottom bar on a phone. */
enum class NavDest(val label: String, val glyph: ImageVector) {
    Sessions("Sessions", ChatGlyph),
    Board("Board", BoardGlyph),
    Schedules("Schedules", ScheduleGlyph),
    Machines("Machines", MachinesGlyph),
    /** Desktop only, at the sidebar's foot. */
    Settings("Settings", SettingsGlyph),
    /** Phone only: settings and the rest. */
    More("More", MoreHorizGlyph),
}

/** What waits in each place: sessions asking, tasks to look at, a machine to update. */
data class NavBadges(val needsYou: Int = 0, val review: Int = 0, val update: Boolean = false)

/** On a page the sidebar or the bottom bar opened there is nowhere to go back to, so [BackIcon] hides. */
val LocalRootPage = staticCompositionLocalOf { false }

/** The sidebar's width when shrunk to its icons. */
val SIDEBAR_SLIM = 56.dp

private fun NavBadges.count(d: NavDest): Int = when (d) {
    NavDest.Sessions -> needsYou
    NavDest.Board -> review
    else -> 0
}

private fun NavBadges.spoken(d: NavDest): String = when {
    d == NavDest.Sessions && needsYou > 0 -> ", $needsYou need you"
    d == NavDest.Board && review > 0 -> ", $review to look at"
    d == NavDest.Machines && update -> ", update available"
    else -> ""
}

/** A count that wants you (amber) or only informs (quiet). */
@Composable
private fun CountBadge(n: Int, urgent: Boolean, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Text(
        if (n > 99) "99+" else "$n",
        style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, maxLines = 1,
        color = if (urgent) scheme.onPrimaryFixed else scheme.onSurfaceVariant,
        modifier = modifier.clip(Radii.pill).background(if (urgent) scheme.primaryFixed else scheme.surfaceContainerHighest)
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

@Composable
private fun UpdateDot(modifier: Modifier = Modifier) =
    Box(modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryFixed))

/**
 * The desktop's one sidebar: every place, the session list and the
 * connection. [wide] shows labels and [list]; shrunk it is a strip of icons.
 */
@Composable
fun Sidebar(
    wide: Boolean,
    onToggle: () -> Unit,
    dest: NavDest,
    onDest: (NavDest) -> Unit,
    badges: NavBadges,
    onNewSession: () -> Unit,
    /** Our ship and how the connection to it is doing; null leaves the foot out. */
    ship: String? = null,
    connection: (() -> Pip)? = null,
    list: @Composable () -> Unit,
) {
    val places = listOf(NavDest.Sessions, NavDest.Board, NavDest.Schedules, NavDest.Machines)
    if (!wide) {
        Surface(color = panelColor()) {
            Column(
                Modifier.fillMaxHeight().width(SIDEBAR_SLIM).padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                BarIcon(SidebarGlyph, "Toggle sidebar", onToggle)
                IconTooltip("New session") {
                    IconButton(onClick = onNewSession, Modifier.semantics { contentDescription = "New session" }) {
                        Box(Modifier.size(36.dp).clip(Radii.sm).background(MaterialTheme.colorScheme.primaryFixed), Alignment.Center) {
                            Icon(PlusGlyph, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onPrimaryFixed)
                        }
                    }
                }
                places.forEach { SlimItem(it, it == dest, badges, onDest) }
                Spacer(Modifier.weight(1f))
                SlimItem(NavDest.Settings, dest == NavDest.Settings, badges, onDest)
                if (connection != null) ConnectionPip(connection)
            }
        }
        return
    }
    Column(Modifier.fillMaxHeight().background(panelColor())) {
        Column(Modifier.padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("reins", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f).padding(start = 8.dp))
                BarIcon(SidebarGlyph, "Toggle sidebar", onToggle)
            }
            Button(onClick = onNewSession, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                Icon(PlusGlyph, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("New session")
            }
            places.forEach { WideItem(it, it == dest, badges, onDest) }
        }
        HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Box(Modifier.weight(1f).fillMaxWidth()) { list() }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            WideItem(NavDest.Settings, dest == NavDest.Settings, badges, onDest)
            if (connection != null) ConnectionLine(ship, connection)
        }
    }
}

@Composable
private fun WideItem(d: NavDest, selected: Boolean, badges: NavBadges, onDest: (NavDest) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 34.dp).selectedLook(selected).clip(Radii.sm)
            .clickable(role = Role.Tab) { onDest(d) }
            .semantics(mergeDescendants = true) { this.selected = selected; contentDescription = d.label + badges.spoken(d) }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(d.glyph, null, Modifier.size(18.dp), tint = if (selected) scheme.primary else scheme.onSurfaceVariant)
        Text(d.label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (selected) scheme.primary else scheme.onSurface, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        val n = badges.count(d)
        if (n > 0) CountBadge(n, urgent = d == NavDest.Sessions)
        if (d == NavDest.Machines && badges.update) UpdateDot()
    }
}

@Composable
private fun SlimItem(d: NavDest, selected: Boolean, badges: NavBadges, onDest: (NavDest) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    IconTooltip(d.label) {
        Box(
            Modifier.size(40.dp).selectedLook(selected).clip(Radii.sm).clickable(role = Role.Tab) { onDest(d) }
                .semantics(mergeDescendants = true) { this.selected = selected; contentDescription = d.label + badges.spoken(d) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(d.glyph, null, Modifier.size(20.dp), tint = if (selected) scheme.primary else scheme.onSurfaceVariant)
            BadgeCorner(d, badges, Modifier.align(Alignment.TopEnd))
        }
    }
}

@Composable
private fun BadgeCorner(d: NavDest, badges: NavBadges, modifier: Modifier) {
    val n = badges.count(d)
    if (n > 0) CountBadge(n, urgent = d == NavDest.Sessions, modifier = modifier)
    else if (d == NavDest.Machines && badges.update) UpdateDot(modifier.padding(4.dp))
}

/** [pip], read again every 2 s. */
@Composable
fun rememberPip(pip: () -> Pip): Pip {
    val read by rememberUpdatedState(pip)
    var shown by remember { mutableStateOf(read()) }
    LaunchedEffect(Unit) {
        while (true) {
            shown = read()
            delay(2_000)
        }
    }
    return shown
}

/** "~zod is connected", or what is wrong, with its dot. */
@Composable
fun ConnectionLine(ship: String?, connection: () -> Pip, modifier: Modifier = Modifier) {
    val pip = rememberPip(connection)
    Row(modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(18.dp), Alignment.Center) { Box(Modifier.size(8.dp).clip(CircleShape).background(pipColor(pip.level))) }
        Text(if (pip.level == PipLevel.Green && ship != null) "$ship is connected" else pip.text.replaceFirstChar { it.uppercase() },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** The phone's bottom bar: the five places, never shown inside a session. */
@Composable
fun BottomBar(dest: NavDest, onDest: (NavDest) -> Unit, badges: NavBadges) {
    val scheme = MaterialTheme.colorScheme
    Surface(color = panelColor()) {
        Column(Modifier.navigationBarsPadding()) {
            HorizontalDivider(color = scheme.outlineVariant)
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 5.dp)) {
                NavDest.entries.filter { it != NavDest.Settings }.forEach { d ->
                    val on = d == dest
                    Column(
                        Modifier.weight(1f).padding(horizontal = 2.dp).selectedLook(on, Radii.md).clip(Radii.md)
                            .clickable(role = Role.Tab) { onDest(d) }
                            .semantics(mergeDescendants = true) { selected = on; contentDescription = d.label + badges.spoken(d) }
                            .heightIn(min = 48.dp).padding(vertical = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) {
                        Box {
                            Icon(d.glyph, null, Modifier.size(22.dp), tint = if (on) scheme.primary else scheme.onSurfaceVariant)
                            BadgeCorner(d, badges, Modifier.align(Alignment.TopEnd).offset(x = 12.dp, y = (-4).dp))
                        }
                        Text(d.label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (on) scheme.primary else scheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
