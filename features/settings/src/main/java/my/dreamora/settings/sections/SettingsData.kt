package my.dreamora.settings.sections

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DataArray
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material.icons.automirrored.outlined.TextSnippet
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import my.dreamora.settings.R
import my.dreamora.settings.ui.PremiumSectionHeader

@Composable
internal fun SettingsData(
    databaseSize: String,
    imagesFolderSize: String,
    novelCacheSize: String,
    mangaCacheSize: String,
    offlineVideoSize: String,
    isCleaningDatabase: Boolean,
    isCleaningImages: Boolean,
    isCleaningNovelCache: Boolean,
    isCleaningMangaCache: Boolean,
    isCleaningOfflineVideo: Boolean,
    onRequestCleanDatabase: () -> Unit,
    onRequestCleanImageFolder: () -> Unit,
    onRequestCleanNovelCache: () -> Unit,
    onRequestCleanMangaCache: () -> Unit,
    onRequestCleanOfflineVideo: () -> Unit,
) {
    Column {
        PremiumSectionHeader(Icons.Outlined.Storage, stringResource(R.string.settings_storage_title))
        CleanRow(
            title = stringResource(R.string.clean_database),
            size = databaseSize,
            isCleaning = isCleaningDatabase,
            icon = Icons.Outlined.DataArray,
            onClick = onRequestCleanDatabase,
            enabled = !isCleaningDatabase,
        )
        CleanRow(
            title = stringResource(R.string.clean_images_folder),
            size = imagesFolderSize,
            isCleaning = isCleaningImages,
            icon = Icons.Outlined.Image,
            onClick = onRequestCleanImageFolder,
            enabled = !isCleaningImages,
        )
        CleanRow(
            title = stringResource(R.string.clean_novel_cache),
            size = novelCacheSize,
            isCleaning = isCleaningNovelCache,
            icon = Icons.AutoMirrored.Outlined.TextSnippet,
            onClick = onRequestCleanNovelCache,
            enabled = !isCleaningNovelCache,
        )
        CleanRow(
            title = stringResource(R.string.clean_manga_cache),
            size = mangaCacheSize,
            isCleaning = isCleaningMangaCache,
            icon = Icons.Outlined.Image,
            onClick = onRequestCleanMangaCache,
            enabled = !isCleaningMangaCache,
        )
        CleanRow(
            title = stringResource(R.string.clean_offline_video),
            size = offlineVideoSize,
            isCleaning = isCleaningOfflineVideo,
            icon = Icons.Outlined.VideoFile,
            onClick = onRequestCleanOfflineVideo,
            enabled = !isCleaningOfflineVideo,
        )
    }
}

/**
 * A cleanup action row: 24dp glyph (or the cleaning spinner), title with the
 * current size as a muted second line, long-press haptic on tap.
 */
@Composable
private fun CleanRow(
    title: String,
    size: String,
    isCleaning: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    enabled: Boolean,
) {
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            }
            .heightIn(min = 56.dp)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
    ) {
        if (isCleaning) {
            CircularProgressIndicator(
                modifier = Modifier.size(24.dp),
                strokeWidth = 2.dp,
            )
        } else {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = size,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
