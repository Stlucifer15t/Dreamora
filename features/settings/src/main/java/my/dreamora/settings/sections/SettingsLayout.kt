package my.dreamora.settings.sections

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.ViewModule
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import my.dreamora.core.appPreferences.ListLayoutMode
import my.dreamora.settings.LayoutPreferences
import my.dreamora.settings.R
import my.dreamora.settings.ui.PremiumSectionHeader
import my.dreamora.settings.ui.SettingsDivider
import my.dreamora.settings.ui.SettingsLabel
import my.dreamora.settings.ui.SettingsLabeledChipRow
import my.dreamora.settings.ui.SettingsToggleItem

/**
 * How the shelves are laid out.
 *
 * This screen writes the same preferences the tabs read: `FOR_YOU_*` for the For You tab and
 * `BOOKS_*` for the library, the plugin catalog and the source search.
 */
@Composable
internal fun SettingsLayout(layout: LayoutPreferences) {
    val displayModeOptions = listOf(
        stringResource(R.string.layout_display_mode_list),
        stringResource(R.string.layout_display_mode_grid),
    )

    Column {
        PremiumSectionHeader(
            icon = Icons.Outlined.ViewModule,
            title = stringResource(R.string.settings_group_layout),
            summary = stringResource(R.string.settings_group_layout_hint),
        )

        SettingsLabel(title = stringResource(R.string.layout_display_mode))

        SettingsLabeledChipRow(
            label = stringResource(R.string.layout_for_you),
            options = displayModeOptions,
            selected = layout.forYouLayoutMode.value,
            isSelected = { selected, index ->
                val mode = if (index == 1) ListLayoutMode.VerticalGrid else ListLayoutMode.VerticalList
                mode == selected
            },
            onSelect = { _, index ->
                layout.forYouLayoutMode.value =
                    if (index == 1) ListLayoutMode.VerticalGrid else ListLayoutMode.VerticalList
            },
        )
        SettingsLabeledChipRow(
            label = stringResource(R.string.layout_browse_search),
            options = displayModeOptions,
            selected = layout.booksLayoutMode.value,
            isSelected = { selected, index ->
                val mode = if (index == 1) ListLayoutMode.VerticalGrid else ListLayoutMode.VerticalList
                mode == selected
            },
            onSelect = { _, index ->
                layout.booksLayoutMode.value =
                    if (index == 1) ListLayoutMode.VerticalGrid else ListLayoutMode.VerticalList
            },
        )

        SettingsDivider()

        SettingsLabel(title = stringResource(R.string.layout_grid_columns))

        SettingsLabeledChipRow(
            label = stringResource(R.string.layout_for_you),
            options = choicesForYou.map { columns ->
                if (columns == LayoutPreferences.AUTO_COLUMNS) {
                    stringResource(R.string.layout_columns_auto)
                } else {
                    columns.toString()
                }
            },
            selected = layout.forYouGridColumns.value,
            isSelected = { selected, index -> choicesForYou[index] == selected },
            onSelect = { _, index -> layout.setForYouGridColumns(choicesForYou[index]) },
        )
        SettingsLabeledChipRow(
            label = stringResource(R.string.layout_library_shared),
            options = (LayoutPreferences.MIN_GRID_COLUMNS..LayoutPreferences.MAX_GRID_COLUMNS)
                .toList()
                .map { it.toString() },
            selected = layout.booksGridColumns.value,
            isSelected = { selected, index ->
                index + LayoutPreferences.MIN_GRID_COLUMNS == selected
            },
            onSelect = { _, index ->
                layout.setBooksGridColumns(index + LayoutPreferences.MIN_GRID_COLUMNS)
            },
        )

        SettingsDivider()

        SettingsToggleItem(
            icon = Icons.Outlined.GridView,
            title = stringResource(R.string.layout_grey_read),
            subtitle = stringResource(R.string.layout_grey_read_summary),
            checked = layout.greyOutReadChapters.value,
            onCheckedChange = { layout.greyOutReadChapters.value = it },
        )
    }
}

private val choicesForYou = listOf(LayoutPreferences.Companion.AUTO_COLUMNS, 2, 3, 4, 5, 6)
