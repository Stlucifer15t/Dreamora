package my.dreamora.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import my.dreamora.coreui.theme.DreamoraRadius
import my.dreamora.coreui.theme.DreamoraSpacing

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
private val SettingsCardShape = RoundedCornerShape(16.dp)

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
    summary: String?,
    accent: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = DreamoraSpacing.lg, vertical = DreamoraSpacing.sm),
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
        Column {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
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

/**
 * Settings card: a borderless `surfaceContainer` surface with a 16dp radius.
 * Content is placed directly inside — section rows bring their own
 * [my.dreamora.coreui.theme.textPadding], so the card must not add more.
 *
 * [title]/[icon]/[accent]/[summary]/[showHeader]/[compact] are accepted for
 * call-site compatibility; the console look renders content only.
 */
@Composable
fun PremiumSettingsCard(
    title: String,
    icon: ImageVector,
    accent: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier,
    summary: String? = null,
    visible: Boolean = true,
    expanded: Boolean = true,
    showHeader: Boolean = true,
    compact: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!visible) return
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = SettingsCardShape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(content = content)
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

/**
 * The settings tab strip: a horizontally scrollable row of chips under the app bar.
 * The selected tab fills with `primaryContainer`; the rest stay `surfaceVariant`.
 */
@Composable
fun SettingsTabRow(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = DreamoraSpacing.lg, vertical = DreamoraSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(DreamoraSpacing.sm),
    ) {
        tabs.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val container = if (selected) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant
            val content = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant
            Box(
                modifier = Modifier
                    .clip(SettingsTileShape)
                    .background(container)
                    .clickable {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onSelect(index)
                    }
                    .padding(horizontal = DreamoraSpacing.lg, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = content,
                    maxLines = 1,
                )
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

/** Search field: a quiet filled pill, no double border. */
@Composable
fun PremiumSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
) {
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
                    .padding(horizontal = DreamoraSpacing.sm, vertical = 14.dp),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                text = placeholder ?: "Search settings",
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
                        contentDescription = "Clear",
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
