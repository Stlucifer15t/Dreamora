package my.dreamora.settings.sections

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import my.dreamora.coreui.theme.DreamoraSpacing
import my.dreamora.settings.R
import my.dreamora.settings.ui.SettingsNavItem

@Composable
internal fun SettingsSupport(
    onExportLogs: () -> Unit,
) {
    Column {
        Text(
            text = stringResource(R.string.support),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier
                .padding(horizontal = 4.dp)
                .padding(bottom = DreamoraSpacing.sm),
            color = MaterialTheme.colorScheme.onSurface,
        )
        SettingsNavItem(
            icon = Icons.Outlined.BugReport,
            title = stringResource(R.string.export_logs),
            subtitle = stringResource(R.string.export_logs_description),
            onClick = onExportLogs,
        )
    }
}
