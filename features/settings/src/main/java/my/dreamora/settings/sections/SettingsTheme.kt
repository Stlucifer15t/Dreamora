package my.dreamora.settings.sections

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.BrightnessMedium
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Nightlight
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import my.dreamora.coreui.theme.AppTheme
import my.dreamora.coreui.theme.DreamoraRadius
import my.dreamora.coreui.theme.DreamoraSpacing
import my.dreamora.coreui.theme.DarkMode
import my.dreamora.coreui.theme.HighlightDark
import my.dreamora.settings.R
import my.dreamora.settings.ui.PremiumSectionHeader
import my.dreamora.settings.ui.SettingsChipSelectorRow
import my.dreamora.settings.ui.SettingsDivider
import my.dreamora.settings.ui.SettingsLabel

/**
 * Theme settings, in the console language: a full-width chip selector for dark
 * mode (never chips crammed beside a title — they get the whole row so nothing
 * truncates), then the colour-scheme rail.
 */
@Composable
internal fun SettingsTheme(
    currentAppTheme: AppTheme,
    currentDarkMode: DarkMode,
    onAppThemeChange: (AppTheme) -> Unit,
    onDarkModeChange: (DarkMode) -> Unit,
) {
    Column {
        PremiumSectionHeader(
            icon = Icons.Outlined.Palette,
            title = stringResource(id = R.string.theme),
            summary = stringResource(id = R.string.theme_summary),
        )

        SettingsLabel(
            title = stringResource(id = R.string.dark_mode),
            icon = Icons.Outlined.DarkMode,
        )
        Text(
            text = stringResource(id = R.string.dark_mode_summary),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = DreamoraSpacing.sm),
        )
        SettingsChipSelectorRow(
            options = DarkMode.entries.map { mode ->
                Pair(stringResource(id = mode.titleRes), mode.icon())
            },
            selected = currentDarkMode,
            isSelected = { selected, index -> DarkMode.entries[index] == selected },
            onSelect = { _, index -> onDarkModeChange(DarkMode.entries[index]) },
        )

        SettingsDivider()

        SettingsLabel(
            title = stringResource(id = R.string.color_scheme),
            icon = Icons.Outlined.Palette,
        )
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            state = rememberLazyListState(initialFirstVisibleItemIndex = AppTheme.entries.indexOf(currentAppTheme)),
            contentPadding = PaddingValues(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(DreamoraSpacing.sm),
        ) {
            items(AppTheme.entries) { theme ->
                PremiumThemeChip(
                    theme = theme,
                    isSelected = theme == currentAppTheme,
                    onClick = { onAppThemeChange(theme) },
                )
            }
        }
        Spacer(Modifier.height(DreamoraSpacing.sm))
    }
}

private fun DarkMode.icon(): ImageVector = when (this) {
    DarkMode.SYSTEM -> Icons.Outlined.BrightnessMedium
    DarkMode.LIGHT -> Icons.Outlined.LightMode
    DarkMode.DARK -> Icons.Outlined.DarkMode
    DarkMode.BLACK -> Icons.Outlined.Nightlight
}

@Composable
private fun PremiumThemeChip(
    theme: AppTheme,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val accentColor = when (theme) {
        AppTheme.DEFAULT -> MaterialTheme.colorScheme.primary
        AppTheme.TACHIYOMI -> HighlightDark
        AppTheme.GREEN_APPLE -> Color(0xFF188140)
        AppTheme.LAVENDER -> Color(0xFFA177FF)
        AppTheme.MIDNIGHT_DUSK -> Color(0xFFF02475)
        AppTheme.STRAWBERRY_DAIQUIRI -> Color(0xFFED4A65)
        AppTheme.TAKO -> Color(0xFFF3B375)
        AppTheme.TEALTURQUOISE -> Color(0xFF40E0D0)
        AppTheme.TIDAL_WAVE -> Color(0xFF5ed4fc)
        AppTheme.YOTSUBA -> Color(0xFFAE3200)
        AppTheme.MONOCHROME -> Color(0xFF000000)
        AppTheme.CATPPUCCIN -> Color(0xFFCBA6F7)
        AppTheme.NORD -> Color(0xFF88C0D0)
        AppTheme.YINYANG -> Color(0xFF000000)
        AppTheme.CLOUDFLARE -> Color(0xFFF38020)
        AppTheme.COTTONCANDY -> Color(0xFFFFCBCB)
        AppTheme.DOOM -> Color(0xFFFF0000)
        AppTheme.MATRIX -> Color(0xFF00FF00)
        AppTheme.MOCHA -> Color(0xFFBF9270)
        AppTheme.SAPPHIRE -> Color(0xFF1E88E5)
    }

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(DreamoraRadius.lg))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true),
                onClick = onClick,
            )
            .width(92.dp)
            .background(if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
            .padding(vertical = DreamoraSpacing.xs),
    ) {
        Box(
            modifier = Modifier
                .size(width = 76.dp, height = 36.dp)
                .clip(RoundedCornerShape(DreamoraRadius.md))
                .background(accentColor)
                .border(
                    width = if (isSelected || isPressed) 2.dp else 0.dp,
                    color = if (isSelected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                    shape = RoundedCornerShape(DreamoraRadius.md),
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (isSelected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = if (accentColor.luminance() > 0.4f) Color.Black else Color.White,
                )
            }
        }

        Spacer(Modifier.height(DreamoraSpacing.xs))

        Text(
            text = stringResource(id = theme.titleRes),
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = DreamoraSpacing.xs),
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
