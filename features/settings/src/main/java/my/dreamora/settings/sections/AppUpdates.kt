package my.dreamora.settings.sections

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoMode
import androidx.compose.material.icons.outlined.DoubleArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import my.dreamora.settings.R
import my.dreamora.settings.SettingsScreenState
import my.dreamora.settings.views.NewAppUpdateDialog
import my.dreamora.settings.ui.PremiumSectionHeader
import my.dreamora.settings.ui.SettingsDivider
import my.dreamora.settings.ui.SettingsNavItem
import my.dreamora.settings.ui.SettingsToggleItem

@Composable
internal fun AppUpdates(
    state: SettingsScreenState.UpdateApp,
    onCheckForUpdatesManual: () -> Unit
) {
    Column {
        PremiumSectionHeader(
            icon = Icons.Outlined.AutoMode,
            title = stringResource(R.string.app_updates),
            summary = stringResource(R.string.app_updates_summary),
        )

        SettingsToggleItem(
            icon = Icons.Outlined.AutoMode,
            title = stringResource(R.string.automatically_check_for_app_updates),
            subtitle = stringResource(R.string.automatically_check_for_app_updates_summary),
            checked = state.appUpdateCheckerEnabled.value,
            onCheckedChange = { state.appUpdateCheckerEnabled.value = it },
        )

        SettingsDivider()

        SettingsNavItem(
            icon = Icons.Outlined.DoubleArrow,
            title = stringResource(R.string.check_for_app_updates_now),
            subtitle = "",
            onClick = onCheckForUpdatesManual,
            trailing = {
                AnimatedVisibility(visible = state.checkingForNewVersion.value) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
        )

        NewAppUpdateDialog(
            updateApp = state
        )
    }
}
