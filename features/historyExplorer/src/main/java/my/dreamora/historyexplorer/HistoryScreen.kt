package my.dreamora.historyexplorer

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import my.dreamora.core.rememberResolvedBookImagePath
import my.dreamora.core.utils.refererFor
import my.dreamora.coreui.components.DreamoraEmptyState
import my.dreamora.coreui.components.DreamoraScreenHeader
import my.dreamora.coreui.theme.DreamoraRadius
import my.dreamora.coreui.theme.DreamoraSpacing
import my.dreamora.coreui.theme.DreamoraType
import my.dreamora.feature.local_database.BookMetadata
import my.dreamora.navigation.NavigationRouteViewModel
import my.dreamora.strings.R as StringsR
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    navigationRouteViewModel: NavigationRouteViewModel = viewModel(),
    historyViewModel: HistoryViewModel = viewModel(),
) {
    val uiState by historyViewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showMenu by remember { mutableStateOf(false) }
    val lastClickTime = remember { mutableStateOf(0L) }

    Scaffold(
        topBar = {
            DreamoraScreenHeader(
                title = stringResource(id = StringsR.string.title_history),
                actions = {
                    if (uiState is HistoryUiState.Content) {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(
                                Icons.Filled.DeleteSweep,
                                stringResource(StringsR.string.options_panel)
                            )
                        }
                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false }
                        ) {
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(Icons.Filled.DeleteSweep, stringResource(StringsR.string.delete))
                                },
                                text = { Text(stringResource(StringsR.string.clear_all_history)) },
                                onClick = {
                                    showMenu = false
                                    historyViewModel.deleteAll()
                                }
                            )
                        }
                    }
                }
            )
        },
        content = { innerPadding ->
            when (val state = uiState) {
                is HistoryUiState.Loading -> Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(StringsR.string.loading),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                is HistoryUiState.Empty -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    DreamoraEmptyState(
                        icon = Icons.Filled.History,
                        title = stringResource(StringsR.string.no_history_yet),
                        message = "",
                    )
                }

                is HistoryUiState.Content -> LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentPadding = PaddingValues(
                        start = DreamoraSpacing.screenH,
                        end = DreamoraSpacing.screenH,
                        top = DreamoraSpacing.xs,
                        bottom = DreamoraSpacing.navBarClearance,
                    ),
                    verticalArrangement = Arrangement.spacedBy(DreamoraSpacing.sm),
                ) {
                    items(state.items, key = { it.bookUrl }) { item ->
                        HistoryItemCard(
                            item = item,
                            onClick = {
                                val now = System.currentTimeMillis()
                                if (now - lastClickTime.value >= 200L) {
                                    lastClickTime.value = now
                                    navigationRouteViewModel.chapters(
                                        context = context,
                                        bookMetadata = BookMetadata(
                                            title = item.bookTitle,
                                            url = item.bookUrl,
                                            coverImageUrl = item.bookCoverUrl,
                                        )
                                    ).let(context::startActivity)
                                }
                            },
                            onLongClick = { historyViewModel.delete(item.bookUrl) }
                        )
                    }
                }
            }
        }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryItemCard(
    item: HistoryItem,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(DreamoraRadius.cardShape),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Row(
            modifier = Modifier.padding(DreamoraSpacing.md),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(DreamoraSpacing.md),
        ) {
            val coverImageModel = rememberResolvedBookImagePath(item.bookUrl, item.bookCoverUrl)
            val referer = (coverImageModel as? String)?.takeIf { it.startsWith("http://") || it.startsWith("https://") }?.let(::refererFor)
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(coverImageModel)
                    .apply {
                        if (!referer.isNullOrEmpty()) {
                            httpHeaders(
                                NetworkHeaders.Builder()
                                    .set("Referer", referer)
                                    .build()
                            )
                        }
                    }
                    .build(),
                contentDescription = item.bookTitle,
                modifier = Modifier
                    .size(width = 48.dp, height = 72.dp)
                    .clip(RoundedCornerShape(DreamoraRadius.cover)),
                contentScale = ContentScale.Crop,
            )

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DreamoraSpacing.sm),
                ) {
                    Text(
                        text = item.bookTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = relativeTime(item.lastReadEpochTimeMilli),
                        style = DreamoraType.bookMeta,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    )
                }

                if (!item.sourceName.isNullOrBlank()) {
                    Text(
                        text = item.sourceName,
                        style = DreamoraType.bookMeta,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (!item.lastReadChapterTitle.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = item.lastReadChapterTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (item.totalChapters > 0) {
                    Spacer(Modifier.height(DreamoraSpacing.sm))
                    LinearProgressIndicator(
                        progress = { item.readChapters.toFloat() / item.totalChapters.toFloat() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp)),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                        gapSize = 0.dp,
                        drawStopIndicator = {},
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${item.readChapters}/${item.totalChapters} · ${item.readChapters * 100 / item.totalChapters}%",
                        style = DreamoraType.bookMeta,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun relativeTime(epochMillis: Long): String {
    val now = System.currentTimeMillis()
    val diff = now - epochMillis
    val minutes = TimeUnit.MILLISECONDS.toMinutes(diff)
    val hours = TimeUnit.MILLISECONDS.toHours(diff)
    val days = TimeUnit.MILLISECONDS.toDays(diff)

    return when {
        minutes < 1 -> stringResource(StringsR.string.time_just_now)
        minutes < 60 -> stringResource(StringsR.string.time_minutes_ago, minutes)
        hours < 24 -> stringResource(StringsR.string.time_hours_ago, hours)
        days < 7 -> stringResource(StringsR.string.time_days_ago, days)
        days < 30 -> stringResource(StringsR.string.time_weeks_ago, days / 7)
        days < 365 -> stringResource(StringsR.string.time_months_ago, days / 30)
        else -> stringResource(StringsR.string.time_years_ago, days / 365)
    }
}


