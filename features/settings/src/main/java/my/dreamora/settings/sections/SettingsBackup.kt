package my.dreamora.settings.sections

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.SettingsBackupRestore
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import my.dreamora.settings.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import my.dreamora.settings.ui.PremiumSectionHeader
import my.dreamora.settings.ui.SettingsDivider
import my.dreamora.settings.ui.SettingsInfoItem
import my.dreamora.settings.ui.SettingsLabel
import my.dreamora.settings.ui.SettingsNavItem
import my.dreamora.settings.ui.SettingsToggleItem

@Composable
internal fun SettingsBackup(
    onBackupData: () -> Unit = {},
    onRestoreData: () -> Unit = {},
    autoBackupEnabled: Boolean = false,
    onAutoBackupEnabledChange: (Boolean) -> Unit = {},
    autoBackupDirectoryUri: String = "",
    autoBackupDirectoryDisplayName: String = "",
    onAutoBackupSelectDirectory: () -> Unit = {},
    autoBackupMaxCount: Int = 5,
    onAutoBackupMaxCountChange: (Int) -> Unit = {},
    autoBackupIntervalMinutes: Long = 60L,
    onAutoBackupIntervalMinutesChange: (Long) -> Unit = {},
    autoBackupIncludeImages: Boolean = false,
    onAutoBackupIncludeImagesChange: (Boolean) -> Unit = {},
    autoBackupIncludeSettings: Boolean = true,
    onAutoBackupIncludeSettingsChange: (Boolean) -> Unit = {},
    autoBackupIncludePlugins: Boolean = true,
    onAutoBackupIncludePluginsChange: (Boolean) -> Unit = {},
    autoBackupLastTimestamp: Long = 0L,
) {
    Column {
        PremiumSectionHeader(
            icon = Icons.Outlined.SettingsBackupRestore,
            title = stringResource(id = R.string.backup),
        )

        SettingsNavItem(
            icon = Icons.Outlined.Save,
            title = stringResource(R.string.backup_data),
            subtitle = stringResource(id = R.string.opens_the_file_explorer_to_select_the_backup_saving_location),
            onClick = onBackupData,
        )
        SettingsNavItem(
            icon = Icons.Outlined.SettingsBackupRestore,
            title = stringResource(R.string.restore_data),
            subtitle = stringResource(id = R.string.opens_the_file_explorer_to_select_the_backup_file),
            onClick = onRestoreData,
        )

        SettingsDivider()

        SettingsLabel(title = stringResource(id = R.string.auto_backup))

        SettingsToggleItem(
            icon = Icons.Outlined.Backup,
            title = stringResource(R.string.auto_backup_switch),
            subtitle = stringResource(id = R.string.auto_backup_description),
            checked = autoBackupEnabled,
            onCheckedChange = onAutoBackupEnabledChange,
        )

        BackupRow(
            title = stringResource(R.string.auto_backup_directory),
            value = if (autoBackupDirectoryUri.isNotEmpty() && autoBackupDirectoryDisplayName.isNotEmpty())
                autoBackupDirectoryDisplayName
            else if (autoBackupDirectoryUri.isNotEmpty())
                stringResource(R.string.auto_backup_directory_selected)
            else
                stringResource(R.string.auto_backup_select_directory),
            icon = Icons.Outlined.Storage,
            onClick = onAutoBackupSelectDirectory,
        )

        BackupRow(
            title = stringResource(R.string.auto_backup_max_count),
            value = stringResource(R.string.auto_backup_max_count_value, autoBackupMaxCount),
            icon = Icons.Outlined.Schedule,
            onClick = {
                val options = listOf(1, 3, 5, 10, 20, 50)
                val nextIndex = (options.indexOf(autoBackupMaxCount) + 1) % options.size
                onAutoBackupMaxCountChange(options[nextIndex])
            },
        )

        BackupRow(
            title = stringResource(R.string.auto_backup_interval),
            value = formatIntervalMinutes(autoBackupIntervalMinutes),
            icon = Icons.Outlined.Schedule,
            onClick = {
                val options = listOf(60L, 120L, 360L, 720L, 1440L, 4320L, 10080L)
                val nextIndex = (options.indexOf(autoBackupIntervalMinutes) + 1) % options.size
                onAutoBackupIntervalMinutesChange(options[nextIndex])
            },
        )

        SettingsInfoItem(
            icon = Icons.Outlined.Schedule,
            title = stringResource(R.string.auto_backup_last_time),
            value = if (autoBackupLastTimestamp > 0) {
                val sdf = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
                sdf.format(Date(autoBackupLastTimestamp))
            } else {
                stringResource(R.string.auto_backup_never)
            },
        )

        SettingsDivider()

        SettingsToggleItem(
            icon = Icons.Outlined.Image,
            title = stringResource(R.string.auto_backup_include_images),
            subtitle = stringResource(id = R.string.auto_backup_include_images_description),
            checked = autoBackupIncludeImages,
            onCheckedChange = onAutoBackupIncludeImagesChange,
        )
        SettingsToggleItem(
            icon = Icons.Outlined.Settings,
            title = stringResource(R.string.auto_backup_include_settings),
            subtitle = stringResource(id = R.string.auto_backup_include_settings_description),
            checked = autoBackupIncludeSettings,
            onCheckedChange = onAutoBackupIncludeSettingsChange,
        )
        SettingsToggleItem(
            icon = Icons.Outlined.Extension,
            title = stringResource(R.string.auto_backup_include_plugins),
            subtitle = stringResource(id = R.string.auto_backup_include_plugins_description),
            checked = autoBackupIncludePlugins,
            onCheckedChange = onAutoBackupIncludePluginsChange,
        )
    }
}

/** Value row that cycles through options on tap; the current value sits on the right. */
@Composable
private fun BackupRow(
    title: String,
    value: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: (() -> Unit)? = null,
) {
    if (onClick != null) {
        SettingsNavItem(
            icon = icon,
            title = title,
            subtitle = "",
            onClick = onClick,
            trailing = {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
        )
    } else {
        SettingsInfoItem(
            icon = icon,
            title = title,
            value = value,
        )
    }
}

/** Format interval in minutes to human-readable string. */
private fun formatIntervalMinutes(minutes: Long): String {
    return when {
        minutes < 60 -> "${minutes} min"
        minutes < 1440 -> "${minutes / 60} h"
        minutes < 10080 -> "${minutes / 1440} days"
        else -> {
            val weeks = minutes / 10080
            if (weeks == 1L) "1 week"
            else "$weeks weeks"
        }
    }
}
