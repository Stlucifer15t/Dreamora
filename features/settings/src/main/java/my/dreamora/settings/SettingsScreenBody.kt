package my.dreamora.settings

import androidx.compose.material.icons.outlined.MenuBook
import my.dreamora.settings.sections.SettingsLayout
import my.dreamora.settings.sections.SettingsReading
import my.dreamora.settings.sections.SettingsStats
import my.dreamora.settings.sections.SettingsNarration
import my.dreamora.settings.sections.narrationModeName
import my.dreamora.settings.ui.PremiumSearchField
import my.dreamora.settings.ui.SettingsNavItem
import my.dreamora.settings.ui.SettingsPanel
import my.dreamora.settings.ui.SettingsDivider
import my.dreamora.settings.ui.SettingsTabRow
import my.dreamora.settings.ui.SettingsTitleBar
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SettingsBackupRestore
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.ViewModule
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material.icons.outlined.Public
import androidx.compose.runtime.saveable.rememberSaveable
import my.dreamora.coreui.components.DreamoraEmptyState
import my.dreamora.coreui.theme.DreamoraSpacing
import my.dreamora.settings.ui.SettingsGroup
import my.dreamora.settings.ui.SettingsGroupSpec
import my.dreamora.settings.ui.hint
import my.dreamora.settings.ui.label
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.Icons

import my.dreamora.coreui.theme.AppTheme
import my.dreamora.coreui.theme.DarkMode
import my.dreamora.coreui.theme.InternalTheme
import my.dreamora.coreui.theme.PreviewThemes
import my.dreamora.core.appPreferences.AppLanguage
import my.dreamora.core.appPreferences.AppLanguageProvider
import my.dreamora.core.appPreferences.NovelPromptData
import my.dreamora.settings.sections.AppUpdates
import my.dreamora.settings.sections.LibraryAutoUpdate
import my.dreamora.settings.sections.SettingsBackup
import my.dreamora.settings.sections.SettingsData
import my.dreamora.settings.sections.SettingsGeminiTranslation
import my.dreamora.settings.sections.SettingsLanguage
import my.dreamora.settings.sections.SettingsNovelPromptsDialog
import my.dreamora.settings.sections.SettingsNetwork
import my.dreamora.settings.sections.SettingsTheme
import my.dreamora.settings.sections.SettingsRegexCleanup
import my.dreamora.settings.sections.SettingsSources
import my.dreamora.settings.sections.SettingsSupport
import my.dreamora.settings.sections.SettingsAbout
import my.dreamora.text_to_speech.engine.NarrationRuntime

/**
 * One tab of the settings screen. Tabs keep the groups NoveLA has always had —
 * they only decide which sections are visible at once, so no setting moves and
 * the group screens (opened from deep links) keep working unchanged.
 */
private data class SettingsTab(
    val labelRes: Int,
    val icon: ImageVector,
    val groups: Set<SettingsGroup>,
)

private val settingsTabs = listOf(
    SettingsTab(
        labelRes = my.dreamora.strings.R.string.settings_group_general,
        icon = Icons.Outlined.Palette,
        groups = setOf(SettingsGroup.Appearance, SettingsGroup.Stats),
    ),
    SettingsTab(
        labelRes = my.dreamora.strings.R.string.settings_group_reading,
        icon = Icons.Outlined.MenuBook,
        groups = setOf(SettingsGroup.Narration, SettingsGroup.Reading, SettingsGroup.Layout),
    ),
    SettingsTab(
        labelRes = my.dreamora.strings.R.string.settings_group_library,
        icon = Icons.Outlined.ViewModule,
        groups = setOf(SettingsGroup.Library, SettingsGroup.Sources),
    ),
    SettingsTab(
        labelRes = my.dreamora.strings.R.string.settings_group_data,
        icon = Icons.Outlined.Storage,
        groups = setOf(SettingsGroup.Storage, SettingsGroup.Backup),
    ),
    SettingsTab(
        labelRes = my.dreamora.strings.R.string.settings_group_translation,
        icon = Icons.Outlined.Translate,
        groups = setOf(SettingsGroup.Translation, SettingsGroup.Network),
    ),
    SettingsTab(
        labelRes = my.dreamora.strings.R.string.settings_group_about,
        icon = Icons.Outlined.Info,
        groups = setOf(SettingsGroup.Support),
    ),
)

@Composable
internal fun SettingsScreenBody(
    state: SettingsScreenState,
    modifier: Modifier = Modifier,
    onRefreshSizes: () -> Unit,
    onAppThemeSelected: (AppTheme) -> Unit,
    onDarkModeSelected: (DarkMode) -> Unit,
    onRequestCleanDatabase: () -> Unit,
    onRequestCleanImageFolder: () -> Unit,
    onRequestCleanNovelCache: () -> Unit,
    onRequestCleanMangaCache: () -> Unit,
    onRequestCleanOfflineVideo: () -> Unit,
    onConfirmClean: () -> Unit,
    onDismissClean: () -> Unit,
    onMassAddDelayChange: (Long) -> Unit,
    onDownloadDelayChange: (Long) -> Unit,
    onBackupData: () -> Unit,
    onRestoreData: () -> Unit,
    onCheckForUpdatesManual: () -> Unit,
    onGeminiApiKeyChange: (String) -> Unit,
    onGeminiModelChange: (String) -> Unit,
    onTranslationProviderChange: (String) -> Unit,
    onTranslationGlobalModeChange: (Boolean) -> Unit,
    onGooglePaApiKeysChange: (String) -> Unit,
    onOpenAiBaseUrlChange: (String) -> Unit,
    onOpenAiApiKeysChange: (String) -> Unit,
    onOpenAiModelChange: (String) -> Unit,
    onActiveSystemPromptChange: (String) -> Unit,
    onPromptUseEnglishLocaleChange: (Boolean) -> Unit,
    onSavePreset: (name: String, prompt: String) -> Unit,
    onDeletePreset: (String) -> Unit,
    onLlmBatchSizeChange: (Int) -> Unit,
    onLlmMaxOutputTokensChange: (Int) -> Unit,
    onLanguageChange: (AppLanguage) -> Unit,
    onNavigateToRegexCleanup: () -> Unit,
    onDeleteNovelPrompt: (String) -> Unit,
    // Auto Backup
    onAutoBackupEnabledChange: (Boolean) -> Unit,
    onAutoBackupSelectDirectory: () -> Unit,
    onAutoBackupMaxCountChange: (Int) -> Unit,
    onAutoBackupIntervalMinutesChange: (Long) -> Unit,
    onAutoBackupIncludeImagesChange: (Boolean) -> Unit,
    onAutoBackupIncludeSettingsChange: (Boolean) -> Unit,
    onAutoBackupIncludePluginsChange: (Boolean) -> Unit,
    onExportLogs: () -> Unit = {},
    reading: ReadingPreferences? = null,
    layout: LayoutPreferences? = null,
    narration: NarrationRuntime? = null,
    groups: Set<SettingsGroup>? = null,
    onOpenGroup: (SettingsGroup) -> Unit = {},
) {
    val expanded = groups != null

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                onRefreshSizes()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val showNovelPromptsDialog = remember { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    val currentLanguageObj = remember(state.currentLanguage.value) {
        AppLanguageProvider.fromCode(state.currentLanguage.value)
            ?: AppLanguageProvider.supportedLanguages.first()
    }

    fun matchesText(spec: SettingsGroupSpec): Boolean {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) return true
        return spec.title.lowercase().contains(q) ||
            spec.summary.lowercase().contains(q) ||
            spec.keywords.any { it.isNotBlank() && (it.contains(q) || q.contains(it)) }
    }

    val specs = listOf(
        SettingsGroupSpec(
            group = SettingsGroup.Appearance,
            title = SettingsGroup.Appearance.label(),
            summary = SettingsGroup.Appearance.hint(),
            icon = Icons.Outlined.Palette,
            keywords = listOf("theme", "dark", "amoled", "language", "color", "font"),
            content = {
                SettingsTheme(
                    currentAppTheme = state.currentAppTheme.value,
                    currentDarkMode = state.currentDarkMode.value,
                    onAppThemeChange = onAppThemeSelected,
                    onDarkModeChange = onDarkModeSelected,
                )
                SettingsDivider()
                SettingsLanguage(
                    currentLanguage = currentLanguageObj,
                    onLanguageChange = onLanguageChange,
                )
            },
        ),
        SettingsGroupSpec(
            group = SettingsGroup.Narration,
            title = SettingsGroup.Narration.label(),
            summary = SettingsGroup.Narration.hint(),
            icon = Icons.Outlined.Headphones,
            keywords = listOf("tts", "text to speech", "supertonic", "voice", "audiobook", "offline audio"),
            content = { narration?.let { SettingsNarration(it) } },
        ),
        SettingsGroupSpec(
            group = SettingsGroup.Reading,
            title = SettingsGroup.Reading.label(),
            summary = SettingsGroup.Reading.hint(),
            icon = Icons.Outlined.MenuBook,
            keywords = listOf(
                "reading", "reader", "font", "size", "line height", "spacing", "justify",
                "hyphen", "screen on", "full screen", "tap", "select", "preload", "prefetch",
            ),
            content = {
                reading?.let { SettingsReading(it) }
            },
        ),
        SettingsGroupSpec(
            group = SettingsGroup.Layout,
            title = SettingsGroup.Layout.label(),
            summary = SettingsGroup.Layout.hint(),
            icon = Icons.Outlined.ViewModule,
            keywords = listOf(
                "layout", "grid", "list", "columns", "for you", "library",
                "read chapters", "grey",
            ),
            content = {
                layout?.let { SettingsLayout(it) }
            },
        ),
        SettingsGroupSpec(
            group = SettingsGroup.Stats,
            title = SettingsGroup.Stats.label(),
            summary = SettingsGroup.Stats.hint(),
            icon = Icons.Outlined.Insights,
            keywords = listOf("stats", "statistics", "streak", "chapters", "episodes", "reading"),
            content = {
                SettingsStats(stats = state.stats.value)
            },
        ),
        SettingsGroupSpec(
            group = SettingsGroup.Library,
            title = SettingsGroup.Library.label(),
            summary = SettingsGroup.Library.hint(),
            icon = Icons.Outlined.Update,
            keywords = listOf(
                "library", "auto update", "update", "version", "nightly",
            ),
            content = {
                LibraryAutoUpdate(state = state.libraryAutoUpdate)
                SettingsDivider()
                AppUpdates(
                    state = state.updateAppSetting,
                    onCheckForUpdatesManual = onCheckForUpdatesManual,
                )
            },
        ),
        SettingsGroupSpec(
            group = SettingsGroup.Sources,
            title = SettingsGroup.Sources.label(),
            summary = SettingsGroup.Sources.hint(),
            icon = Icons.Outlined.Extension,
            keywords = listOf(
                "18+", "adult", "nsfw", "mature", "sources", "extensions", "hide", "show",
                "18", "источники", "расширения", "скрыть", "показать",
            ),
            content = {
                SettingsSources(showAdult = state.extensionsShowAdult)
            },
        ),
        SettingsGroupSpec(
            group = SettingsGroup.Storage,
            title = SettingsGroup.Storage.label(),
            summary = SettingsGroup.Storage.hint(),
            icon = Icons.Outlined.Storage,
            keywords = listOf("storage", "cache", "database", "clean", "size", "images", "video", "manga"),
            content = {
                SettingsData(
                    databaseSize = state.databaseSize.value,
                    imagesFolderSize = state.imageFolderSize.value,
                    novelCacheSize = state.novelCacheSize.value,
                    mangaCacheSize = state.mangaCacheSize.value,
                    offlineVideoSize = state.offlineVideoSize.value,
                    isCleaningDatabase = state.isCleaningDatabase.value,
                    isCleaningImages = state.isCleaningImages.value,
                    isCleaningNovelCache = state.isCleaningNovelCache.value,
                    isCleaningMangaCache = state.isCleaningMangaCache.value,
                    isCleaningOfflineVideo = state.isCleaningOfflineVideo.value,
                    onRequestCleanDatabase = onRequestCleanDatabase,
                    onRequestCleanImageFolder = onRequestCleanImageFolder,
                    onRequestCleanNovelCache = onRequestCleanNovelCache,
                    onRequestCleanMangaCache = onRequestCleanMangaCache,
                    onRequestCleanOfflineVideo = onRequestCleanOfflineVideo,
                )
            },
        ),
        SettingsGroupSpec(
            group = SettingsGroup.Backup,
            title = SettingsGroup.Backup.label(),
            summary = SettingsGroup.Backup.hint(),
            icon = Icons.Outlined.SettingsBackupRestore,
            keywords = listOf("backup", "restore", "export", "import", "logs", "directory"),
            content = {
                SettingsBackup(
                    onBackupData = onBackupData,
                    onRestoreData = onRestoreData,
                    autoBackupEnabled = state.autoBackupEnabled.value,
                    onAutoBackupEnabledChange = onAutoBackupEnabledChange,
                    autoBackupDirectoryUri = state.autoBackupDirectoryUri.value,
                    autoBackupDirectoryDisplayName = state.autoBackupDirectoryDisplayName.value,
                    onAutoBackupSelectDirectory = onAutoBackupSelectDirectory,
                    autoBackupMaxCount = state.autoBackupMaxCount.value,
                    onAutoBackupMaxCountChange = onAutoBackupMaxCountChange,
                    autoBackupIntervalMinutes = state.autoBackupIntervalMinutes.value,
                    onAutoBackupIntervalMinutesChange = onAutoBackupIntervalMinutesChange,
                    autoBackupIncludeImages = state.autoBackupIncludeImages.value,
                    onAutoBackupIncludeImagesChange = onAutoBackupIncludeImagesChange,
                    autoBackupIncludeSettings = state.autoBackupIncludeSettings.value,
                    onAutoBackupIncludeSettingsChange = onAutoBackupIncludeSettingsChange,
                    autoBackupIncludePlugins = state.autoBackupIncludePlugins.value,
                    onAutoBackupIncludePluginsChange = onAutoBackupIncludePluginsChange,
                    autoBackupLastTimestamp = state.autoBackupLastTimestamp.value,
                )
            },
        ),
        SettingsGroupSpec(
            group = SettingsGroup.Translation,
            title = SettingsGroup.Translation.label(),
            summary = SettingsGroup.Translation.hint(),
            icon = Icons.Outlined.Translate,
            keywords = listOf(
                "translate", "translation", "gemini", "openai", "prompt", "api key",
                "model", "regex", "cleanup", "batch",
            ),
            content = {
                SettingsGeminiTranslation(
                    translationProvider = state.translationProvider.value,
                    onTranslationProviderChange = onTranslationProviderChange,
                    translationGlobalMode = state.translationGlobalMode.value,
                    onTranslationGlobalModeChange = onTranslationGlobalModeChange,
                    hasGlobalPair = state.hasGlobalPair.value,
                    geminiApiKey = state.geminiApiKey.value,
                    geminiModel = state.geminiModel.value,
                    googlePaApiKeys = state.googlePaApiKeys.value,
                    openAiBaseUrl = state.openAiBaseUrl.value,
                    openAiApiKeys = state.openAiApiKeys.value,
                    openAiModel = state.openAiModel.value,
                    activeSystemPrompt = state.activeSystemPrompt.value,
                    promptPresets = state.promptPresets.value,
                    promptUseEnglishLocale = state.promptUseEnglishLocale.value,
                    onGeminiApiKeyChange = onGeminiApiKeyChange,
                    onGeminiModelChange = onGeminiModelChange,
                    onGooglePaApiKeysChange = onGooglePaApiKeysChange,
                    onOpenAiBaseUrlChange = onOpenAiBaseUrlChange,
                    onOpenAiApiKeysChange = onOpenAiApiKeysChange,
                    onOpenAiModelChange = onOpenAiModelChange,
                    onActiveSystemPromptChange = onActiveSystemPromptChange,
                    onPromptUseEnglishLocaleChange = onPromptUseEnglishLocaleChange,
                    onSavePreset = onSavePreset,
                    onDeletePreset = onDeletePreset,
                    llmBatchSize = state.llmBatchSize.value,
                    llmMaxOutputTokens = state.llmMaxOutputTokens.value,
                    onLlmBatchSizeChange = onLlmBatchSizeChange,
                    onLlmMaxOutputTokensChange = onLlmMaxOutputTokensChange,
                    novelPromptCount = state.translationNovelPrompts.value.size,
                    onNovelPromptsClick = { showNovelPromptsDialog.value = true },
                )
                SettingsDivider()
                SettingsRegexCleanup(onNavigateToRegexCleanup = onNavigateToRegexCleanup)
            },
        ),
        SettingsGroupSpec(
            group = SettingsGroup.Network,
            title = SettingsGroup.Network.label(),
            summary = SettingsGroup.Network.hint(),
            icon = Icons.Outlined.Public,
            keywords = listOf("network", "user agent", "cloudflare", "timeout", "delay", "mass add"),
            content = {
                val context = LocalContext.current
                SettingsNetwork(
                    context = context,
                    scraperUserAgent = state.scraperUserAgent,
                    cloudflareBypassEnabled = state.cloudflareBypassEnabled,
                    cloudflareChallengeTimeoutSeconds = state.cloudflareChallengeTimeoutSeconds,
                    massAddDelayMs = state.massAddDelayMs,
                    onMassAddDelayChange = onMassAddDelayChange,
                    downloadDelayMs = state.downloadDelayMs,
                    onDownloadDelayChange = onDownloadDelayChange,
                )
            },
        ),
        SettingsGroupSpec(
            group = SettingsGroup.Support,
            title = SettingsGroup.Support.label(),
            summary = SettingsGroup.Support.hint(),
            icon = Icons.Outlined.FavoriteBorder,
            keywords = listOf("support", "about", "donate", "telegram", "github", "credits", "version", "logs"),
            content = {
                SettingsAbout(appVersion = state.appVersion)
                SettingsDivider()
                SettingsSupport(onExportLogs = onExportLogs)
            },
        ),
    )

    val searching = !expanded && searchQuery.isNotBlank()
    val tab = settingsTabs.getOrElse(selectedTab) { settingsTabs.first() }
    val visibleSpecs = specs.filter { spec ->
        val inScope = if (groups != null) spec.group in groups else searching || spec.group in tab.groups
        inScope && (spec.group != SettingsGroup.Narration || narration != null) && matchesText(spec)
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier.widthIn(max = 720.dp).fillMaxSize().imePadding(),
        ) {
            if (!expanded) {
                SettingsTitleBar(
                    title = stringResource(R.string.title_settings),
                    searching = showSearch,
                    onToggleSearch = {
                        showSearch = !showSearch
                        if (!showSearch) searchQuery = ""
                    },
                )
                if (showSearch) {
                    PremiumSearchField(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        onClear = { searchQuery = "" },
                    )
                } else {
                    SettingsTabRow(
                        tabs = settingsTabs.map { stringResource(it.labelRes) to it.icon },
                        selectedIndex = settingsTabs.indexOf(tab),
                        onSelect = { selectedTab = it },
                    )
                }
            }
            key(tab, searching, groups) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(
                        start = DreamoraSpacing.screenH,
                        end = DreamoraSpacing.screenH,
                        top = DreamoraSpacing.md,
                        bottom = if (expanded) DreamoraSpacing.xl else DreamoraSpacing.navBarClearance,
                    ),
                    verticalArrangement = Arrangement.spacedBy(DreamoraSpacing.md),
                ) {
                    items(visibleSpecs, key = { it.group.name }) { spec ->
                        SettingsPanel {
                            if (!expanded && (searching || spec.group == SettingsGroup.Narration)) {
                                val currentNarration = if (spec.group == SettingsGroup.Narration) narration else null
                                val summary = if (currentNarration != null) {
                                    val profile by currentNarration.settings.collectAsStateWithLifecycle()
                                    narrationModeName(profile.mode)
                                } else spec.summary
                                SettingsNavItem(
                                    icon = spec.icon,
                                    title = spec.title,
                                    subtitle = summary,
                                    onClick = { onOpenGroup(spec.group) },
                                )
                            } else {
                                spec.content()
                            }
                        }
                    }
                    if (visibleSpecs.isEmpty()) item {
                        DreamoraEmptyState(
                            icon = Icons.Outlined.Search,
                            title = stringResource(R.string.settings_nothing_matches_title),
                            message = "",
                            modifier = Modifier.padding(top = DreamoraSpacing.xl),
                        )
                    }
                }
            }
        }
    }

    if (showNovelPromptsDialog.value) {
        SettingsNovelPromptsDialog(
            novelPrompts = state.translationNovelPrompts.value,
            onDeleteNovelPrompt = onDeleteNovelPrompt,
            onDismiss = { showNovelPromptsDialog.value = false },
        )
    }

    val confirmationType = state.cleanConfirmationType.value
    if (confirmationType != null) {
        val titleRes = when (confirmationType) {
            CleanConfirmationType.DATABASE -> R.string.clean_database
            CleanConfirmationType.IMAGES_FOLDER -> R.string.clean_images_folder
            CleanConfirmationType.NOVEL_CACHE -> R.string.clean_novel_cache
            CleanConfirmationType.MANGA_CACHE -> R.string.clean_manga_cache
            CleanConfirmationType.OFFLINE_VIDEO -> R.string.clean_offline_video
        }
        val textRes = when (confirmationType) {
            CleanConfirmationType.DATABASE -> R.string.clean_database_confirmation
            CleanConfirmationType.IMAGES_FOLDER -> R.string.clean_images_folder_confirmation
            CleanConfirmationType.NOVEL_CACHE -> R.string.clean_novel_cache_confirmation
            CleanConfirmationType.MANGA_CACHE -> R.string.clean_manga_cache_confirmation
            CleanConfirmationType.OFFLINE_VIDEO -> R.string.clean_offline_video_confirmation
        }
        AlertDialog(
            onDismissRequest = onDismissClean,
            title = {
                Text(
                    text = stringResource(id = titleRes),
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Text(
                    text = stringResource(id = textRes),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                OutlinedButton(
                    onClick = onConfirmClean,
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)
                ) {
                    Text(stringResource(id = android.R.string.ok))
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = onDismissClean,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                ) {
                    Text(stringResource(id = R.string.cancel))
                }
            }
        )
    }
}

@PreviewThemes
@Composable
private fun Preview() {
    val isDark = isSystemInDarkTheme()
    InternalTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            SettingsScreenBody(
                state = SettingsScreenState(
                    currentAppTheme = remember { mutableStateOf(AppTheme.DEFAULT) },
                    currentDarkMode = remember { mutableStateOf(DarkMode.SYSTEM) },
                    currentLanguage = remember { mutableStateOf("en") },
                    databaseSize = remember { mutableStateOf("1 MB") },
                    imageFolderSize = remember { mutableStateOf("10 MB") },
                    isCleaningDatabase = remember { mutableStateOf(false) },
                    isCleaningImages = remember { mutableStateOf(false) },
                    novelCacheSize = remember { mutableStateOf("3 MB") },
                    mangaCacheSize = remember { mutableStateOf("2 MB") },
                    offlineVideoSize = remember { mutableStateOf("500 MB") },
                    isCleaningNovelCache = remember { mutableStateOf(false) },
                    isCleaningMangaCache = remember { mutableStateOf(false) },
                    isCleaningOfflineVideo = remember { mutableStateOf(false) },
                    updateAppSetting = SettingsScreenState.UpdateApp(
                        currentAppVersion = "1.0.0",
                        appUpdateCheckerEnabled = remember { mutableStateOf(true) },
                        showNewVersionDialog = remember { mutableStateOf(null) },
                        checkingForNewVersion = remember { mutableStateOf(true) },
                    ),
                    libraryAutoUpdate = SettingsScreenState.LibraryAutoUpdate(
                        autoUpdateEnabled = remember { mutableStateOf(true) },
                        autoUpdateIntervalHours = remember { mutableIntStateOf(24) },
                        onSendTestNotification = {},
                    ),
                    massAddDelayMs = remember { derivedStateOf { 2000L } },
                    downloadDelayMs = remember { derivedStateOf { 2000L } },
                    geminiApiKey = remember { derivedStateOf { "" } },
                    geminiModel = remember { derivedStateOf { "" } },
                    translationProvider = remember { mutableStateOf("GOOGLE_PA") },
                    translationGlobalMode = remember { mutableStateOf(false) },
                    hasGlobalPair = remember { derivedStateOf { false } },
                    googlePaApiKeys = remember { derivedStateOf { "" } },
                    scraperUserAgent = remember { mutableStateOf("") },
                    cloudflareBypassEnabled = remember { mutableStateOf(true) },
                    cloudflareChallengeTimeoutSeconds = remember { mutableStateOf(120) },
                    extensionsShowAdult = remember { mutableStateOf(false) },
                    openAiBaseUrl = remember { derivedStateOf { "" } },
                    openAiApiKeys = remember { derivedStateOf { "" } },
                    openAiModel = remember { derivedStateOf { "gpt-4o-mini" } },
                    activeSystemPrompt = remember { derivedStateOf { "" } },
                    promptPresets = remember { derivedStateOf { emptyList<Pair<String, String>>() } },
                    promptUseEnglishLocale = remember { derivedStateOf { true } },
                    llmBatchSize = remember { derivedStateOf { 60 } },
                    llmMaxOutputTokens = remember { derivedStateOf { 0 } },
                    autoBackupEnabled = remember { mutableStateOf(false) },
                    autoBackupDirectoryUri = remember { derivedStateOf { "" } },
                    autoBackupDirectoryDisplayName = remember { mutableStateOf("") },
                    autoBackupMaxCount = remember { derivedStateOf { 5 } },
                    autoBackupIntervalMinutes = remember { derivedStateOf { 60L } },
                    autoBackupIncludeImages = remember { derivedStateOf { false } },
                    autoBackupIncludeSettings = remember { derivedStateOf { true } },
                    autoBackupIncludePlugins = remember { derivedStateOf { true } },
                    autoBackupLastTimestamp = remember { derivedStateOf { 0L } },
                    translationNovelPrompts = remember { derivedStateOf { emptyMap<String, NovelPromptData>() } },
                    cleanConfirmationType = remember { mutableStateOf(null) },
                ),
                onRefreshSizes = { },
                onRequestCleanDatabase = { },
                onRequestCleanImageFolder = { },
                onRequestCleanNovelCache = { },
                onRequestCleanMangaCache = { },
                onRequestCleanOfflineVideo = { },
                onConfirmClean = { },
                onDismissClean = { },
                onMassAddDelayChange = { },
                onDownloadDelayChange = { },
                onBackupData = { },
                onRestoreData = { },
                onCheckForUpdatesManual = { },
                onGeminiApiKeyChange = { },
                onGeminiModelChange = { },
                onTranslationProviderChange = { },
                onTranslationGlobalModeChange = { },
                onGooglePaApiKeysChange = { },
                onOpenAiBaseUrlChange = { },
                onOpenAiApiKeysChange = { },
                onOpenAiModelChange = { },
                onActiveSystemPromptChange = { },
                onPromptUseEnglishLocaleChange = { },
                onSavePreset = { _, _ -> },
                onDeletePreset = { },
                onLlmBatchSizeChange = { },
                onLlmMaxOutputTokensChange = { },
                    onLanguageChange = { },
                    onAppThemeSelected = { },
                    onDarkModeSelected = { },
                    onNavigateToRegexCleanup = { },
                    onAutoBackupEnabledChange = { },
                    onAutoBackupSelectDirectory = { },
                    onAutoBackupMaxCountChange = { },
                    onAutoBackupIntervalMinutesChange = { },
                    onAutoBackupIncludeImagesChange = { },
                    onAutoBackupIncludeSettingsChange = { },
                    onAutoBackupIncludePluginsChange = { },
                    onDeleteNovelPrompt = { },
            )
        }
    }
}
