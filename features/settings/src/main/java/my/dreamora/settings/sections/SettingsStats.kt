package my.dreamora.settings.sections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import my.dreamora.coreui.theme.DreamoraSpacing
import my.dreamora.coreui.theme.DreamoraType
import my.dreamora.settings.ReadingStats
import my.dreamora.settings.R
import my.dreamora.settings.displayCount
import my.dreamora.settings.watchMinutes
import my.dreamora.settings.ui.PremiumSectionHeader
import my.dreamora.settings.ui.SettingsChipSelectorRow
import my.dreamora.settings.ui.SettingsDivider
import my.dreamora.settings.ui.SettingsInfoItem
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

@Composable
internal fun SettingsStats(stats: ReadingStats) {
    var showMovies by rememberSaveable { mutableStateOf(false) }

    Column {
        PremiumSectionHeader(
            icon = Icons.Outlined.Insights,
            title = stringResource(R.string.settings_group_stats),
            summary = stringResource(R.string.settings_group_stats_hint),
        )

        SettingsChipSelectorRow(
            options = listOf(
                Pair(stringResource(R.string.stats_books), null),
                Pair(stringResource(R.string.stats_movies), null),
            ),
            selected = showMovies,
            isSelected = { selected, index -> if (index == 1) selected else !selected },
            onSelect = { _, index -> showMovies = index == 1 },
        )

        SettingsDivider()

        if (!showMovies) {
            ReadingStatsPanel(stats = stats)
            Spacer(Modifier.height(DreamoraSpacing.sm))
            SettingsInfoItem(
                icon = Icons.Outlined.MenuBook,
                title = stringResource(R.string.stats_library_books),
                value = stats.libraryBooks.displayCount(),
            )
            SettingsInfoItem(
                icon = Icons.Outlined.MenuBook,
                title = stringResource(R.string.stats_books_finished),
                value = stats.booksFinished.displayCount(),
            )
            SettingsInfoItem(
                icon = Icons.Outlined.MenuBook,
                title = stringResource(R.string.stats_streak),
                value = stats.streakDays.displayCount(),
            )
        } else {
            SettingsInfoItem(
                icon = Icons.Outlined.PlayCircle,
                title = stringResource(R.string.stats_movies_in_library),
                value = stats.moviesInLibrary.displayCount(),
            )
            SettingsInfoItem(
                icon = Icons.Outlined.PlayCircle,
                title = stringResource(R.string.stats_episodes_watched),
                value = stats.episodesWatched.displayCount(),
            )
            SettingsInfoItem(
                icon = Icons.Outlined.PlayCircle,
                title = stringResource(R.string.stats_watch_time),
                value = watchTimeLabel(stats.watchMinutes()),
            )
            if (stats.moviesInLibrary <= 0 && stats.episodesWatched <= 0) {
                Text(
                    text = stringResource(R.string.stats_no_movies),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .padding(top = DreamoraSpacing.xs),
                )
            }
        }

        Text(
            text = stringResource(
                if (showMovies) R.string.stats_note_movies else R.string.stats_note_books
            ),
            style = DreamoraType.bookMeta,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(horizontal = 4.dp)
                .padding(top = DreamoraSpacing.sm),
        )
    }
}

@Composable
internal fun watchTimeLabel(minutes: Long): String = when {
    minutes < 0L -> "…"
    minutes < 60L -> stringResource(R.string.stats_minute, minutes.toInt())
    else -> stringResource(R.string.stats_hour, (minutes / 60).toInt(), (minutes % 60).toInt())
}
