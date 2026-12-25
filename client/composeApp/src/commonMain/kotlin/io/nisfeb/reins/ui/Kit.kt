package io.nisfeb.reins.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.nisfeb.reins.reins.StatusTone
import io.nisfeb.reins.ui.theme.Radii
import io.nisfeb.reins.ui.theme.RowDensity
import io.nisfeb.reins.ui.theme.LocalDesign
import io.nisfeb.reins.ui.theme.selectedLook
import io.nisfeb.reins.ui.theme.tint
import io.nisfeb.reins.ui.theme.toneColor
import io.nisfeb.reins.ui.theme.toneFill

// The shared pieces every screen is built from, in the redesign's look: a
// slim screen bar, amber choice chips, rounded panels under small-caps
// section headers, and tone pills. The sidebar and panes use the same
// radii, tints and status marks, so a screen built from these matches them.

/**
 * A screen's top bar: the back control, a semibold title and the actions, on
 * the page's own background rather than a tall tinted band. Takes the same
 * slots as Material's TopAppBar so a screen swaps one for the other.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReinsTopBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
) {
    val compact = LocalDesign.current.density == RowDensity.Compact
    Column(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
        Row(
            Modifier.fillMaxWidth().windowInsetsPadding(TopAppBarDefaults.windowInsets)
                .height(if (compact) 46.dp else 54.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            navigationIcon()
            Box(Modifier.weight(1f).padding(start = 8.dp, end = 4.dp)) {
                ProvideTextStyle(MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)) { title() }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp), content = actions)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    }
}

/**
 * A choice among a few: Material's FilterChip as a pill, selected in a thin
 * wash of the accent rather than the scheme's secondary container.
 */
@Composable
fun ChoiceChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    FilterChip(
        selected = selected, onClick = onClick, label = label, modifier = modifier, enabled = enabled,
        leadingIcon = leadingIcon, trailingIcon = trailingIcon,
        shape = Radii.pill,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = colors.surface,
            labelColor = colors.onSurfaceVariant,
            selectedContainerColor = tint(colors.primaryFixed, 0.16f),
            selectedLabelColor = colors.primary,
            selectedLeadingIconColor = colors.primary,
            selectedTrailingIconColor = colors.primary,
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = enabled, selected = selected,
            borderColor = colors.outlineVariant,
            selectedBorderColor = colors.primaryFixed.copy(alpha = 0.45f),
            selectedBorderWidth = 1.dp,
        ),
    )
}

/** A panel's fill: one tonal step up from the page, in light and dark alike. */
@Composable
fun panelColor(): androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.surfaceContainer

/** A card standing on a panel: white on the grey panel in light mode, a step lighter in dark. */
@Composable
fun cardColor(): androidx.compose.ui.graphics.Color = with(MaterialTheme.colorScheme) {
    if (background.luminance() > 0.5f) surface else surfaceContainerHigh
}

/**
 * A rounded card with a hairline outline. One that needs the user ([tone]
 * Attention or Error) has a thick left edge in that tone. Clickable when
 * [onClick] is given.
 */
@Composable
fun Panel(
    modifier: Modifier = Modifier,
    tone: StatusTone? = null,
    onClick: (() -> Unit)? = null,
    padding: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val edge = if (tone == StatusTone.Attention || tone == StatusTone.Error) toneFill(tone) else null
    Column(
        modifier.fillMaxWidth().clip(Radii.lg).background(cardColor())
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), Radii.lg)
            .drawWithContent {
                drawContent()
                if (edge != null) drawRect(edge, size = androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height))
            }
            .then(if (padding) Modifier.padding(horizontal = 14.dp, vertical = 12.dp) else Modifier),
        content = content,
    )
}

/** A [SectionHeader] over a [Panel] holding the group's rows: a settings group or a list of one kind. */
@Composable
fun PanelGroup(
    title: String,
    modifier: Modifier = Modifier,
    count: Int? = null,
    tone: StatusTone? = null,
    trailing: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        GroupHeader(title, count, tone, trailing)
        Panel(padding = false, content = content)
    }
}

/** A group's heading, with its count when it has one. */
@Composable
fun GroupHeader(title: String, count: Int? = null, tone: StatusTone? = null, trailing: @Composable () -> Unit = {}) {
    if (count != null) SectionHeader(title, count, Modifier, tone, trailing = trailing)
    else Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
            color = tone?.let { toneColor(it) } ?: MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        trailing()
    }
}

/**
 * One row in a panel: a [title] with an optional [subtitle] under it, a
 * [leading] mark and [trailing] controls. Clickable when [onClick] is given;
 * [selected] washes it in the accent.
 */
@Composable
fun PanelRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().heightIn(min = 44.dp)
            .selectedLook(selected)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                color = if (selected) colors.primary else colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            subtitle?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing?.invoke(this)
    }
}

/** The hairline between rows inside a panel, inset from its edges. */
@Composable
fun PanelDivider(modifier: Modifier = Modifier) = HorizontalDivider(
    modifier.padding(horizontal = 14.dp),
    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
)

/** A short status word in a pill of its tone: "needs you", "working", "paused". */
@Composable
fun TonePill(text: String, tone: StatusTone, modifier: Modifier = Modifier) {
    val c = toneColor(tone)
    Text(
        text, maxLines = 1, color = c, style = MaterialTheme.typography.labelSmall,
        modifier = modifier.background(tint(toneFill(tone), 0.14f), Radii.pill).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/**
 * Material's Card in the redesign's fill and radius: a [panelColor] panel
 * with the large corner. Screens swap Card for this one; a card passing its
 * own [colors] (an error card) keeps them.
 */
@Composable
fun ReinsCard(
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = Radii.lg,
    colors: androidx.compose.material3.CardColors? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = colors ?: androidx.compose.material3.CardDefaults.cardColors(containerColor = panelColor(), contentColor = MaterialTheme.colorScheme.onSurface)
    if (onClick != null) androidx.compose.material3.Card(onClick = onClick, modifier = modifier, shape = shape, colors = c, content = content)
    else androidx.compose.material3.Card(modifier = modifier, shape = shape, colors = c, content = content)
}

/** A field's or a settings block's small-caps heading, flush with the content under it. */
@Composable
fun FieldHeader(title: String, modifier: Modifier = Modifier) {
    Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 4.dp, top = 6.dp, bottom = 4.dp))
}

/**
 * A full screen's content column: as wide as the screen up to [max], and
 * centred past it, so a list or form on a wide window keeps a readable measure.
 * Goes after the modifier that sizes it (fillMaxSize).
 */
fun Modifier.readable(max: androidx.compose.ui.unit.Dp = 880.dp): Modifier =
    wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = max).fillMaxWidth()

// Material's own button, switch, menu and dialog, in the app's look. They
// carry Material's names so a screen in this package gets them without an
// import; ThemeGuardTest refuses an import of Material's.

/** The main action: solid in the accent as the user picked it. Everything else is a text or outlined button. */
@Composable
fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: androidx.compose.ui.graphics.Shape = Radii.md,
    colors: androidx.compose.material3.ButtonColors = with(MaterialTheme.colorScheme) {
        ButtonDefaults.buttonColors(containerColor = primaryFixed, contentColor = onPrimaryFixed)
    },
    contentPadding: androidx.compose.foundation.layout.PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) = androidx.compose.material3.Button(onClick, modifier, enabled, shape, colors, contentPadding = contentPadding, content = content)

/** A lesser action: outlined, its words in the text colour, with an edge that shows on a card in every theme. */
@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: androidx.compose.ui.graphics.Shape = Radii.md,
    colors: androidx.compose.material3.ButtonColors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
    border: androidx.compose.foundation.BorderStroke? = androidx.compose.foundation.BorderStroke(1.dp,
        with(MaterialTheme.colorScheme) { if (enabled) outline else outlineVariant }),
    contentPadding: androidx.compose.foundation.layout.PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) = androidx.compose.material3.OutlinedButton(onClick, modifier, enabled, shape, colors, border = border, contentPadding = contentPadding, content = content)

/** A switch whose track is the accent when on. */
@Composable
fun Switch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) =
    androidx.compose.material3.Switch(checked, onCheckedChange, modifier, enabled = enabled, colors = with(MaterialTheme.colorScheme) {
        androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = primaryFixed, checkedThumbColor = onPrimaryFixed)
    })

/** A menu on the surface colour, edged, with the panels' corner. */
@Composable
fun DropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    properties: androidx.compose.ui.window.PopupProperties = androidx.compose.ui.window.PopupProperties(focusable = true),
    content: @Composable ColumnScope.() -> Unit,
) = androidx.compose.material3.DropdownMenu(
    expanded, onDismissRequest, modifier, properties = properties, shape = Radii.md,
    containerColor = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    content = content,
)

/** A dialog on the surface colour. Cancel sits left of the action. */
@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    properties: androidx.compose.ui.window.DialogProperties = androidx.compose.ui.window.DialogProperties(),
) = DisableSelection {
    // opened from selectable text (the talk), its words must not join that
    // selection: Compose throws, as they are in another window
    androidx.compose.material3.AlertDialog(
        onDismissRequest, confirmButton, modifier, dismissButton, title = title, text = text, shape = Radii.lg,
        containerColor = MaterialTheme.colorScheme.surface, properties = properties,
    )
}
