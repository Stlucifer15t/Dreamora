package my.dreamora.settings.sections

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import my.dreamora.settings.ui.PremiumSectionHeader
import my.dreamora.settings.ui.SettingsToggleItem

@Composable
fun SettingsSources(showAdult: MutableState<Boolean>) {
    Column {
        PremiumSectionHeader(
            icon = Icons.Outlined.Extension,
            title = stringResource(my.dreamora.strings.R.string.settings_sources_adult_title),
            summary = stringResource(my.dreamora.strings.R.string.settings_sources_adult_hint),
        )

        SettingsToggleItem(
            icon = Icons.Outlined.Extension,
            title = stringResource(my.dreamora.strings.R.string.settings_sources_adult_title),
            subtitle = stringResource(my.dreamora.strings.R.string.settings_sources_adult_hint),
            checked = showAdult.value,
            onCheckedChange = { showAdult.value = it },
        )
    }
}
