package my.dreamora.settings.sections

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FindReplace
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import my.dreamora.settings.R
import my.dreamora.settings.RegexCleanupSettingsScreen
import my.dreamora.settings.RegexCleanupSettingsViewModel
import my.dreamora.settings.ui.PremiumSectionHeader
import my.dreamora.settings.ui.SettingsNavItem

@Composable
fun SettingsRegexCleanup(
    onNavigateToRegexCleanup: () -> Unit
) {
    Column {
        PremiumSectionHeader(
            icon = Icons.Outlined.FindReplace,
            title = stringResource(id = R.string.regex_cleanup),
            summary = stringResource(id = R.string.regex_cleanup_summary),
        )
        SettingsNavItem(
            icon = Icons.Outlined.FindReplace,
            title = stringResource(id = R.string.regex_cleanup_manage_rules),
            subtitle = stringResource(id = R.string.regex_cleanup_manage_description),
            onClick = onNavigateToRegexCleanup,
        )
    }
}
