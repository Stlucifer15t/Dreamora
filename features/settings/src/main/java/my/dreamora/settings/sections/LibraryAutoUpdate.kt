package my.dreamora.settings.sections

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoMode
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import my.dreamora.coreui.theme.InternalTheme
import my.dreamora.core.domain.AppVersion
import my.dreamora.core.domain.RemoteAppVersion
import my.dreamora.settings.R
import my.dreamora.strings.R as StringsR
import androidx.compose.material.icons.outlined.NotificationsActive
import my.dreamora.settings.SettingsScreenState
import my.dreamora.settings.views.NewAppUpdateDialog
import my.dreamora.settings.ui.PremiumSectionHeader
import my.dreamora.settings.ui.SettingsChipSelectorRow
import my.dreamora.settings.ui.SettingsDivider
import my.dreamora.settings.ui.SettingsLabel
import my.dreamora.settings.ui.SettingsNavItem
import my.dreamora.settings.ui.SettingsToggleItem

@Composable
fun LibraryAutoUpdate(
    state: SettingsScreenState.LibraryAutoUpdate,
) {
    Column {
        PremiumSectionHeader(
            icon = Icons.Outlined.AutoMode,
            title = stringResource(StringsR.string.settings_library_updates),
            summary = stringResource(StringsR.string.settings_library_updates_summary),
        )

        SettingsToggleItem(
            icon = Icons.Outlined.AutoMode,
            title = stringResource(R.string.automatically_check_for_library_updates),
            subtitle = stringResource(R.string.automatically_check_for_library_updates_summary),
            checked = state.autoUpdateEnabled.value,
            onCheckedChange = { state.autoUpdateEnabled.value = it },
        )

        SettingsDivider()

        SettingsLabel(
            title = stringResource(R.string.library_update_interval),
            icon = Icons.Outlined.Timer,
        )
        SettingsChipSelectorRow(
            options = libraryUpdateTimes.map { Pair(stringResource(id = it.nameRes), null) },
            selected = state.autoUpdateIntervalHours.value,
            isSelected = { selected, index -> libraryUpdateTimes[index].intervalHours == selected },
            onSelect = { _, index -> state.autoUpdateIntervalHours.value = libraryUpdateTimes[index].intervalHours },
        )

        SettingsDivider()

        SettingsNavItem(
            icon = Icons.Outlined.NotificationsActive,
            title = stringResource(StringsR.string.library_test_notification),
            subtitle = "",
            onClick = state.onSendTestNotification,
        )
    }
}

internal val libraryUpdateTimes = listOf(
    UpdateIntervalTimes(intervalHours = 6, nameRes = R.string.library_update_interval_6_h),
    UpdateIntervalTimes(intervalHours = 12, nameRes = R.string.library_update_interval_12_h),
    UpdateIntervalTimes(intervalHours = 24, nameRes = R.string.library_update_interval_1_day),
    UpdateIntervalTimes(intervalHours = 24 * 2, nameRes = R.string.library_update_interval_2_days),
)

internal data class UpdateIntervalTimes(
    val intervalHours: Int,
    @StringRes val nameRes: Int
)

@Preview
@Composable
private fun PreviewView() {
    InternalTheme {
        NewAppUpdateDialog(
            updateApp = SettingsScreenState.UpdateApp(
                currentAppVersion = "1.2.3",
                appUpdateCheckerEnabled = remember { mutableStateOf(true) },
                showNewVersionDialog = remember {
                    mutableStateOf(
                        RemoteAppVersion(
                            sourceUrl = "url",
                            version = AppVersion(1, 4, 5)
                        )
                    )
                },
                checkingForNewVersion = remember { mutableStateOf(true) }
            )
        )
    }
}
