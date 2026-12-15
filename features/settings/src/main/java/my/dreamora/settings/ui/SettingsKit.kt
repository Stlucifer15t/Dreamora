package my.dreamora.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import my.dreamora.coreui.theme.DreamoraRadius
import my.dreamora.coreui.theme.DreamoraSpacing
import my.dreamora.strings.R

/**
 * Settings design vocabulary — the "native console" look.
 *
 * Design principles (deliberately plain, so the screen reads like a shipped
 * Android settings page rather than a themed concept board):
 *   • Section headers are a small rounded-square icon tile in `primaryContainer`
 *     plus a semibold title. No accent bars, no underlines, no summaries-as-decoration.
 *   • Cards are borderless `surfaceContainer` surfaces; rows inside carry their own
 *     [my.dreamora.coreui.theme.textPadding] and are separated by full-width
 *     hairline dividers at half opacity.
 *   • Icons are plain 24dp glyphs; they never sit in tinted chips.
 *   • Selection is colour-only: chips fill with `primaryContainer`, switches use the
 *     standard M3 track, dropdown values render in `primary`.
 *   • Every interaction answers with a long-press haptic, matching the system console.
 */

enum class SettingsGroup {
    Appearance,
    Reading,
    Narration,
    Layout,
    Stats,
    Library,
    Sources,
    Storage,
    Backup,
    Translation,
    Network,
    Support,
    ;

    companion object {
        fun fromKey(key: String?): SettingsGroup? = entries.firstOrNull {
            it.name.equals(key?.trim().orEmpty(), ignoreCase = true)
        }
    }
}

data class SettingsGroupSpec(
    val group: SettingsGroup,
    val title: String,
    val summary: String,
    val icon: ImageVector,
    val keywords: List<String>,
    val content: @Composable () -> Unit,
)

/** Card corner radius — the one shape the settings vocabulary uses everywhere. */
private val SettingsCardShape = RoundedCornerShape(DreamoraRadius.xl)

/** Tile + chip corner radius. */
private val SettingsTileShape = RoundedCornerShape(DreamoraRadius.md)

/**
 * Kept for call-site compatibility; the console look no longer rotates a hue per
 * group, so this simply resolves to the theme primary.
 */
@Composable
fun SettingsGroup.accent(): Color = MaterialTheme.colorScheme.primary

/**
 * Section header: a 36dp rounded-square `primaryContainer` tile with the section
 * icon, then the title. [summary] renders as one muted line under the title when
 * given. [accent] is accepted for call-site compatibility and ignored.
 */
@Composable
fun PremiumSectionHeader(
    icon: ImageVector,
    title: String,
    summary: String? = null,
    accent: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = DreamoraSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DreamoraSpacing.md),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, SettingsTileShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(DreamoraSpacing.xxs)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            if (!summary.isNullOrBlank()) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun SettingsPanel(
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = SettingsCardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(Dp.Hairline, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(DreamoraSpacing.lg), content = content)
    }
}

/** Trailing chevron for rows that navigate. */
@Composable
fun PremiumCaret(isPressed: Boolean = false) {
    Icon(
        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
        contentDescription = null,
        tint = if (isPressed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(22.dp),
    )
}

/**
 * Settings row: plain 24dp leading glyph, medium-weight headline, muted supporting
 * line, trailing content. Rows are at least 48dp tall and answer taps with a haptic.
 */
@Composable
fun PremiumSettingsRow(
    modifier: Modifier = Modifier,
    headlineContent: @Composable () -> Unit,
    supportingContent: (@Composable () -> Unit)? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    accent: Color = MaterialTheme.colorScheme.primary,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val haptics = LocalHapticFeedback.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .then(
                if (onClick != null)
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onClick()
                        },
                    )
                else Modifier,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DreamoraSpacing.md),
    ) {
        if (leadingContent != null) {
            Box(contentAlignment = Alignment.Center) { leadingContent() }
        }

        Column(Modifier.weight(1f)) {
            headlineContent()
            if (supportingContent != null) {
                Spacer(Modifier.height(2.dp))
                supportingContent()
            }
        }

        if (trailingContent != null) {
            Box(Modifier.padding(start = DreamoraSpacing.sm)) { trailingContent() }
        }
    }
}

/** Small in-card label, e.g. above a chip group. */
@Composable
fun PremiumSectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(
            start = DreamoraSpacing.lg,
            end = DreamoraSpacing.lg,
            top = DreamoraSpacing.sm,
            bottom = DreamoraSpacing.xxs,
        ),
    )
}

/** Standard M3 switch — state reads from the track colour alone. */
@Composable
fun PremiumSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val haptics = LocalHapticFeedback.current
    val callback = onCheckedChange
    Switch(
        checked = checked,
        onCheckedChange = if (callback != null) {
            { value ->
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                callback(value)
            }
        } else null,
        enabled = enabled,
        modifier = modifier,
        colors = SwitchDefaults.colors(
            checkedTrackColor = MaterialTheme.colorScheme.primary,
            uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    )
}

/** Backwards-compatible alias for [PremiumSwitch]. */
@Composable
fun ExpressiveSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    PremiumSwitch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
    )
}

/**
 * Selection chip: fills with `primaryContainer` when selected, `surfaceVariant`
 * when not. No borders, no gradients.
 */
@Composable
fun PremiumChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    accent: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .clip(SettingsTileShape)
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onClick()
                },
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        label()
    }
}

/** Label + chips arranged horizontally. */
@Composable
fun PremiumFilterRow(
    title: String,
    selected: Any,
    choices: List<Pair<String, Any>>,
    onSelect: (Any) -> Unit,
    accent: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DreamoraSpacing.md),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
            modifier = Modifier.weight(1f),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            choices.forEach { (label, value) ->
                PremiumChip(
                    selected = value == selected,
                    onClick = { onSelect(value) },
                    accent = accent,
                    label = { Text(text = label, style = MaterialTheme.typography.labelSmall) },
                )
            }
        }
    }
}

@Composable
internal fun SettingsTitleBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    searching: Boolean = false,
    onToggleSearch: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(
            start = if (onBack == null) DreamoraSpacing.screenH else DreamoraSpacing.xs,
            end = DreamoraSpacing.sm,
            top = DreamoraSpacing.sm,
            bottom = DreamoraSpacing.xs,
        ).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DreamoraSpacing.sm),
    ) {
        if (onBack != null) IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back))
        }
        Text(
            title,
            modifier = Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (onToggleSearch != null) IconButton(onClick = onToggleSearch) {
            Icon(
                if (searching) Icons.Filled.Close else Icons.Outlined.Search,
                stringResource(if (searching) R.string.close else R.string.action_search_settings),
            )
        }
    }
}

/** A compact category index with every tab reachable at phone widths. */
@Composable
internal fun SettingsTabRow(
    tabs: List<Pair<String, ImageVector>>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val scheme = MaterialTheme.colorScheme
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = DreamoraSpacing.screenH)
            .clip(SettingsCardShape)
            .background(scheme.surfaceContainer)
            .padding(DreamoraSpacing.xs),
    ) {
        val columns = if (maxWidth >= 620.dp && LocalDensity.current.fontScale <= 1.3f) 6 else 3
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(DreamoraSpacing.xs)) {
            tabs.withIndex().chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(DreamoraSpacing.xs)) {
                    row.forEach { (index, tab) ->
                        val (label, icon) = tab
                        val selected = index == selectedIndex
                        val contentColor = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant
                        Column(
                            modifier = Modifier.weight(1f)
                                .clip(RoundedCornerShape(DreamoraRadius.lg))
                                .background(if (selected) scheme.primaryContainer else Color.Transparent)
                                .selectable(selected = selected, role = Role.Tab, onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onSelect(index)
                                })
                                .heightIn(min = 52.dp)
                                .padding(horizontal = DreamoraSpacing.xs, vertical = DreamoraSpacing.xs),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = contentColor)
                            Spacer(Modifier.height(DreamoraSpacing.xxs))
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                textAlign = TextAlign.Center,
                                color = contentColor,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Full-width hairline between rows inside a card, at half opacity. */
@Composable
fun SettingsDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier.padding(vertical = DreamoraSpacing.md),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    )
}

// ═══════════════════════════════════════════════════════════════════════════
// Console row types — ported from Novery's settings screen so the two apps'
// settings read identically: 24dp icon, medium-weight title, muted subtitle,
// long-press haptic on every interaction.
// ═══════════════════════════════════════════════════════════════════════════

/** Small muted label with an optional 18dp glyph, e.g. above a chip group. */
@Composable
fun SettingsLabel(title: String, icon: ImageVector? = null, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.padding(vertical = DreamoraSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DreamoraSpacing.sm),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Toggle row: the icon tints primary while the switch is on. */
@Composable
fun SettingsToggleItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    highlight: Boolean = false,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(SettingsTileShape)
            .then(
                if (highlight) Modifier.background(
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                    SettingsTileShape,
                ) else Modifier,
            )
            .toggleable(value = checked, enabled = enabled, role = Role.Switch) { value ->
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onCheckedChange(value)
            }
            .heightIn(min = 56.dp)
            .padding(vertical = 8.dp, horizontal = 4.dp)
            .alpha(if (enabled) 1f else 0.5f),
        horizontalArrangement = Arrangement.spacedBy(DreamoraSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = if (checked && enabled) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
        )
    }
}

/** Dropdown row: the current value sits under the title in the primary colour. */
@Composable
fun SettingsDropdownItem(
    icon: ImageVector,
    title: String,
    selectedValue: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(SettingsTileShape)
            .clickable {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                expanded = true
            }
            .heightIn(min = 56.dp)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(DreamoraSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = selectedValue,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEachIndexed { index, option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = option,
                            fontWeight = if (index == selectedIndex) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (index == selectedIndex) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface,
                        )
                    },
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onSelect(index)
                        expanded = false
                    },
                    leadingIcon = if (index == selectedIndex) {
                        {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    } else null,
                )
            }
        }
    }
}

/** Slider row: title + subtitle with a value badge, slider indented under the text. */
@Composable
fun SettingsSliderItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    valueLabel: String,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(DreamoraSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(8.dp),
            ) {
                Text(
                    text = valueLabel,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.padding(start = 36.dp),
            valueRange = valueRange,
            steps = steps,
        )
    }
}

/** Read-only fact row: icon, title, muted value on the right. */
@Composable
fun SettingsInfoItem(
    icon: ImageVector,
    title: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(DreamoraSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = value,
            modifier = Modifier.weight(0.65f, fill = false),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Tinted action row, e.g. the red "Reset to defaults". */
@Composable
fun SettingsClickableItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(SettingsTileShape)
            .clickable {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            }
            .heightIn(min = 48.dp)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(DreamoraSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = tint)
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = tint,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = tint.copy(alpha = 0.7f),
                )
            }
        }
    }
}

/** Row that opens another screen: chevron on the right. */
@Composable
fun SettingsNavItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(SettingsTileShape)
            .clickable {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            }
            .heightIn(min = 48.dp)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(DreamoraSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (trailing != null) {
            trailing()
        } else {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * One equal-width selection chip: icon above label, `primaryContainer` fill when
 * selected, `surfaceVariant` otherwise. Used inside [SettingsChipSelectorRow].
 */
@Composable
fun SettingsSelectableChip(
    selected: Boolean,
    label: String,
    icon: ImageVector?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val container = if (selected) MaterialTheme.colorScheme.primaryContainer
    else MaterialTheme.colorScheme.surfaceVariant
    val content = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
    else MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        modifier = modifier
            .clip(SettingsTileShape)
            .selectable(selected = selected, role = Role.RadioButton) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            },
        color = container,
        shape = SettingsTileShape,
    ) {
        Column(
            modifier = Modifier.heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        ) {
            if (icon != null) {
                Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = content)
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = content,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * A full-width row of equal-width selection chips — the theme-mode / density
 * pattern. Never cram these into a row's trailing slot; they always get the
 * whole width so labels cannot truncate.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> SettingsChipSelectorRow(
    options: List<Pair<String, ImageVector?>>,
    selected: T,
    isSelected: (T, Int) -> Boolean,
    onSelect: (T, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 360.dp && LocalDensity.current.fontScale <= 1.3f) 4 else 2
        FlowRow(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            maxItemsInEachRow = columns,
            horizontalArrangement = Arrangement.spacedBy(DreamoraSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(DreamoraSpacing.sm),
        ) {
            options.forEachIndexed { index, (label, icon) ->
                SettingsSelectableChip(
                    selected = isSelected(selected, index),
                    label = label,
                    icon = icon,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelect(selected, index) },
                )
            }
        }
    }
}

/** Place the label above choices so the title and numeric options get the full width. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> SettingsLabeledChipRow(
    label: String,
    options: List<String>,
    selected: T,
    isSelected: (T, Int) -> Boolean,
    onSelect: (T, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = DreamoraSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(DreamoraSpacing.xs),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(DreamoraSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(DreamoraSpacing.xs),
        ) {
            options.forEachIndexed { index, optionLabel ->
                SettingsSelectableChip(
                    selected = isSelected(selected, index),
                    label = optionLabel,
                    icon = null,
                    modifier = Modifier.widthIn(min = 44.dp),
                    onClick = { onSelect(selected, index) },
                )
            }
        }
    }
}

/** Search field: a quiet filled pill, no double border. */
@Composable
fun PremiumSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = DreamoraSpacing.lg, vertical = DreamoraSpacing.xs),
        shape = RoundedCornerShape(DreamoraRadius.pill),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = DreamoraSpacing.md, end = DreamoraSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focus)
                    .padding(horizontal = DreamoraSpacing.sm, vertical = 14.dp),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                text = stringResource(R.string.action_search_settings),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        inner()
                    }
                },
            )
            if (query.isNotEmpty()) {
                IconButton(onClick = onClear, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.clear),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Padding used by section composables that draw their own rows inside a card. */
val PremiumRowPadding = PaddingValues(
    start = DreamoraSpacing.md,
    end = DreamoraSpacing.lg,
    top = DreamoraSpacing.xs,
    bottom = DreamoraSpacing.xs,
)

/** The group's own title, for its screen header. */
@Composable
fun SettingsGroup.label(): String = stringResource(
    when (this) {
        SettingsGroup.Appearance -> my.dreamora.strings.R.string.settings_group_appearance
        SettingsGroup.Reading -> my.dreamora.strings.R.string.settings_group_reading
        SettingsGroup.Narration -> my.dreamora.strings.R.string.narration_title
        SettingsGroup.Layout -> my.dreamora.strings.R.string.settings_group_layout
        SettingsGroup.Stats -> my.dreamora.strings.R.string.settings_group_stats
        SettingsGroup.Library -> my.dreamora.strings.R.string.settings_group_library
        SettingsGroup.Sources -> my.dreamora.strings.R.string.settings_group_sources
        SettingsGroup.Storage -> my.dreamora.strings.R.string.settings_group_data
        SettingsGroup.Backup -> my.dreamora.strings.R.string.settings_group_backup
        SettingsGroup.Translation -> my.dreamora.strings.R.string.settings_group_translation
        SettingsGroup.Network -> my.dreamora.strings.R.string.settings_group_network
        SettingsGroup.Support -> my.dreamora.strings.R.string.settings_group_about
    },
)

/** One line under the title: what to expect inside. */
@Composable
fun SettingsGroup.hint(): String = stringResource(
    when (this) {
        SettingsGroup.Appearance -> my.dreamora.strings.R.string.settings_group_appearance_hint
        SettingsGroup.Reading -> my.dreamora.strings.R.string.settings_group_reading_hint
        SettingsGroup.Narration -> my.dreamora.strings.R.string.narration_summary
        SettingsGroup.Layout -> my.dreamora.strings.R.string.settings_group_layout_hint
        SettingsGroup.Stats -> my.dreamora.strings.R.string.settings_group_stats_hint
        SettingsGroup.Library -> my.dreamora.strings.R.string.settings_group_library_hint
        SettingsGroup.Sources -> my.dreamora.strings.R.string.settings_group_sources_hint
        SettingsGroup.Storage -> my.dreamora.strings.R.string.settings_group_data_hint
        SettingsGroup.Backup -> my.dreamora.strings.R.string.settings_group_backup_hint
        SettingsGroup.Translation -> my.dreamora.strings.R.string.settings_group_translation_hint
        SettingsGroup.Network -> my.dreamora.strings.R.string.settings_group_network_hint
        SettingsGroup.Support -> my.dreamora.strings.R.string.settings_group_about_hint
    },
)
