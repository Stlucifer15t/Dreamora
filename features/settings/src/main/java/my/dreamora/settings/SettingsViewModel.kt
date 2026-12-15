package my.dreamora.settings

import androidx.compose.runtime.getValue
import my.dreamora.feature.local_database.DAOs.ChapterDao
import my.dreamora.feature.local_database.DAOs.LibraryDao
import my.dreamora.feature.local_database.DAOs.ReadingHistoryDao
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.viewModelScope
import androidx.core.content.FileProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.ViewModel
import my.dreamora.coreui.theme.AppTheme
import my.dreamora.coreui.theme.DarkMode
import my.dreamora.core.appPreferences.AppLanguage
import my.dreamora.data.AppRemoteRepository
import my.dreamora.data.AppRepository
import my.dreamora.core.AppCoroutineScope
import my.dreamora.core.AppFileResolver
import my.dreamora.core.isCoverValid
import my.dreamora.core.Toasty
import my.dreamora.core.OfflineVideoCleaner
import my.dreamora.core.appPreferences.AppPreferences
import my.dreamora.tooling.application_workers.AppWorkersInteractions
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import my.dreamora.core.readingtime.summarizeReadingLog
import my.dreamora.scraper.Scraper
import my.dreamora.settings.BuildConfig
import my.dreamora.debug.MemoryDiagnostics
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
internal class SettingsViewModel @Inject constructor(
    private val appRepository: AppRepository,
    private val appScope: AppCoroutineScope,
    private val appPreferences: AppPreferences,
    @ApplicationContext private val context: Context,
    private val appFileResolver: AppFileResolver,
    private val notificationsCenter: my.dreamora.coreui.states.NotificationsCenter,
    private val appRemoteRepository: AppRemoteRepository,
    private val toasty: Toasty,
    private val appWorkersInteractions: AppWorkersInteractions,
    private val offlineVideoCleaner: OfflineVideoCleaner,
    private val libraryDao: LibraryDao,
    private val readingHistoryDao: ReadingHistoryDao,
    private val chapterDao: ChapterDao,
    private val scraper: Scraper,
    val narrationRuntime: my.dreamora.text_to_speech.engine.NarrationRuntime,
) : ViewModel() {

    /** Source name for the Most Read list, resolved the same way the history screen does. */
    private fun sourceNameOf(bookUrl: String): String? {
        val id = scraper.getSourceId(bookUrl) ?: return null
        return scraper.sourcesList.find { it.id == id }?.resolveName(context)
    }

    /**
     * Reader defaults. These are the reader panel's own preference states, not a mirror —
     * the two screens cannot disagree because there is only one value behind both.
     */
    val reading = ReadingPreferences(appPreferences, viewModelScope)

    /**
     * The Layout screen's handle on the same preferences the tabs read. Built here, not in the
     * composable, so the For You tab and the library pick the values up while the screen that
     * edits them is still open.
     */
    val layout = LayoutPreferences(appPreferences, viewModelScope)

    // -1 in every field means "not read yet"; the stats screen renders those as an ellipsis
    // rather than a confident zero while the first query is in flight.
    private val _stats = mutableStateOf(
        ReadingStats(
            libraryBooks = -1,
            chaptersRead = -1,
            streakDays = -1,
            booksFinished = -1,
            daysActive = -1,
            moviesInLibrary = -1,
            episodesWatched = -1,
            watchSeconds = -1,
        )
    )

    var onRestartApp: (() -> Unit)? = null

    var isCleaningDatabase = mutableStateOf(false)
    var isCleaningImages = mutableStateOf(false)
    var isCleaningNovelCache = mutableStateOf(false)
    var isCleaningMangaCache = mutableStateOf(false)
    var isCleaningOfflineVideo = mutableStateOf(false)

    private val cloudflareBypassEnabled by appPreferences.CLOUDFLARE_BYPASS_ENABLED.state(viewModelScope)

    private val appThemePref = appPreferences.APP_THEME.state(viewModelScope)
    private val darkModePref = appPreferences.THEME_DARK_MODE.state(viewModelScope)

    val state = SettingsScreenState(
        databaseSize = mutableStateOf(""),
        imageFolderSize = mutableStateOf(""),
        isCleaningDatabase = isCleaningDatabase,
        isCleaningImages = isCleaningImages,
        currentLanguage = appPreferences.APP_LANGUAGE_CODE.state(viewModelScope),
        currentAppTheme = derivedStateOf {
            try { AppTheme.valueOf(appThemePref.value) }
            catch (_: Exception) { AppTheme.DEFAULT }
        },
        currentDarkMode = derivedStateOf {
            try { DarkMode.valueOf(darkModePref.value) }
            catch (_: Exception) { DarkMode.SYSTEM }
        },
        updateAppSetting = SettingsScreenState.UpdateApp(
            currentAppVersion = appRemoteRepository.getCurrentAppVersion().toString(),
            showNewVersionDialog = mutableStateOf(null),
            appUpdateCheckerEnabled = appPreferences.GLOBAL_APP_UPDATER_CHECKER_ENABLED.state(
                viewModelScope
            ),
            checkingForNewVersion = mutableStateOf(false)
        ),
        libraryAutoUpdate = SettingsScreenState.LibraryAutoUpdate(
            autoUpdateEnabled = appPreferences.GLOBAL_APP_AUTOMATIC_LIBRARY_UPDATES_ENABLED.state(
                viewModelScope
            ),
            autoUpdateIntervalHours = appPreferences.GLOBAL_APP_AUTOMATIC_LIBRARY_UPDATES_INTERVAL_HOURS.state(
                viewModelScope
            ),
            onSendTestNotification = { sendTestNewChapterNotification() },
        ),
        massAddDelayMs = appPreferences.MASS_ADD_DELAY_MS.state(viewModelScope),
        downloadDelayMs = appPreferences.DOWNLOAD_DELAY_MS.state(viewModelScope),
        geminiApiKey = appPreferences.TRANSLATION_GEMINI_API_KEY.state(viewModelScope),
        geminiModel = appPreferences.TRANSLATION_GEMINI_MODEL.state(viewModelScope),
        translationProvider = appPreferences.TRANSLATION_PROVIDER.state(viewModelScope),
        translationGlobalMode = appPreferences.TRANSLATION_GLOBAL_MODE.state(viewModelScope),
        hasGlobalPair = derivedStateOf {
            appPreferences.GLOBAL_TRANSLATION_PREFERRED_SOURCE.value.isNotBlank() &&
                appPreferences.GLOBAL_TRANSLATION_PREFERRED_TARGET.value.isNotBlank()
        },
        googlePaApiKeys = appPreferences.TRANSLATION_GOOGLE_PA_API_KEYS.state(viewModelScope),
        scraperUserAgent = appPreferences.SCRAPER_USER_AGENT.state(viewModelScope),
        cloudflareBypassEnabled = appPreferences.CLOUDFLARE_BYPASS_ENABLED.state(viewModelScope),
        cloudflareChallengeTimeoutSeconds = appPreferences.CLOUDFLARE_CHALLENGE_TIMEOUT_SECONDS.state(viewModelScope),
        extensionsShowAdult = appPreferences.EXTENSIONS_SHOW_ADULT.state(viewModelScope),
        openAiBaseUrl          = appPreferences.TRANSLATION_OPENAI_BASE_URL.state(viewModelScope),
        openAiApiKeys          = appPreferences.TRANSLATION_OPENAI_API_KEYS.state(viewModelScope),
        openAiModel            = appPreferences.TRANSLATION_OPENAI_MODEL.state(viewModelScope),
        activeSystemPrompt     = appPreferences.TRANSLATION_ACTIVE_SYSTEM_PROMPT.state(viewModelScope),
        promptPresets          = appPreferences.TRANSLATION_PROMPT_PRESETS.state(viewModelScope),
        promptUseEnglishLocale = appPreferences.TRANSLATION_PROMPT_USE_ENGLISH_LOCALE.state(viewModelScope),
        llmBatchSize           = appPreferences.TRANSLATION_BATCH_SIZE.state(viewModelScope),
        llmMaxOutputTokens     = appPreferences.TRANSLATION_MAX_OUTPUT_TOKENS.state(viewModelScope),
        translationNovelPrompts = appPreferences.TRANSLATION_NOVEL_PROMPTS.state(viewModelScope),
        autoBackupEnabled = appPreferences.BACKUP_AUTO_ENABLED.state(viewModelScope),
        autoBackupDirectoryUri = appPreferences.BACKUP_AUTO_DIRECTORY_URI.state(viewModelScope),
        autoBackupDirectoryDisplayName = mutableStateOf(
            resolveDirectoryName(appPreferences.BACKUP_AUTO_DIRECTORY_URI.value)
        ),
        autoBackupMaxCount = appPreferences.BACKUP_AUTO_MAX_COUNT.state(viewModelScope),
        autoBackupIntervalMinutes = appPreferences.BACKUP_AUTO_INTERVAL_MINUTES.state(viewModelScope),
        autoBackupIncludeImages = appPreferences.BACKUP_AUTO_INCLUDE_IMAGES.state(viewModelScope),
        autoBackupIncludeSettings = appPreferences.BACKUP_AUTO_INCLUDE_SETTINGS.state(viewModelScope),
        autoBackupIncludePlugins = appPreferences.BACKUP_AUTO_INCLUDE_PLUGINS.state(viewModelScope),
        autoBackupLastTimestamp = appPreferences.BACKUP_AUTO_LAST_TIMESTAMP.state(viewModelScope),
        novelCacheSize = mutableStateOf("…"),
        mangaCacheSize = mutableStateOf("…"),
        offlineVideoSize = mutableStateOf("…"),
        isCleaningNovelCache = isCleaningNovelCache,
        isCleaningMangaCache = isCleaningMangaCache,
        isCleaningOfflineVideo = isCleaningOfflineVideo,
        cleanConfirmationType = mutableStateOf(null),
        appVersion = appRemoteRepository.getDisplayVersion(),
        stats = _stats,
    )

    /**
     * Posts one notification on the channel the real new-chapter alerts use, so the permission,
     * the channel and the notification shade can be checked before a chapter is ever involved.
     */
    fun sendTestNewChapterNotification() {
        if (!androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            android.widget.Toast.makeText(
                context,
                my.dreamora.strings.R.string.library_test_notification_blocked,
                android.widget.Toast.LENGTH_LONG,
            ).show()
            return
        }
        notificationsCenter.showNotification(
            channelId = "New chapters",
            channelName = context.getString(my.dreamora.strings.R.string.notification_channel_name_new_chapters),
            notificationId = TEST_NOTIFICATION_ID,
            importance = android.app.NotificationManager.IMPORTANCE_DEFAULT,
        ) {
            setContentTitle(context.getString(my.dreamora.strings.R.string.library_test_notification_title))
            setContentText(context.getString(my.dreamora.strings.R.string.library_test_notification_text))
            setAutoCancel(true)
        }
    }

    init {
        updateDatabaseSize()
        updateImagesFolderSize()
        updateNovelCacheSize()
        updateMangaCacheSize()
        updateOfflineVideoSize()
        viewModelScope.launch {
            appRepository.eventDataRestored.collect {
                updateDatabaseSize()
                updateImagesFolderSize()
            }
        }

        // The hub's counters come from the tables the app already writes, so they stay
        // correct after a finished chapter or a download without any refresh hook.
        viewModelScope.launch {
            libraryDao.booksInLibraryFlow().collect { books ->
                _stats.value = _stats.value.copy(
                    libraryBooks = books.size,
                    booksFinished = books.count { it.completed },
                    moviesInLibrary = books.count {
                        it.contentType.equals("video", ignoreCase = true)
                    },
                )
            }
        }
        viewModelScope.launch {
            readingHistoryDao.getAllFlow().collect { rows ->
                // The video half rides along on the same read: the app has no playback timer,
                // so an episode counts when the player stored a position for it, and its share
                // of the watch time is that position capped at the episode's own length.
                _stats.value = _stats.value.copy(
                    chaptersRead = rows.sumOf { it.readChapters },
                    streakDays = readingStreakDays(rows.map { it.lastReadEpochTimeMilli }),
                    daysActive = activeDays(rows.map { it.lastReadEpochTimeMilli }),
                    episodesWatched = chapterDao.countWatchedEpisodes(),
                    watchSeconds = chapterDao.sumWatchedMs()?.div(1000L) ?: 0L,
                )
            }
        }

        // Measured reading time (ReadingTimer) joined with the history rows that name each book.
        // Nothing here is estimated: the log holds only sessions the reader actually measured.
        viewModelScope.launch {
            combine(
                readingHistoryDao.getAllFlow(),
                appPreferences.READING_TIME_LOG.flow(),
            ) { rows, log -> rows to log }.collect { (rows, log) ->
                val periods = summarizeReadingLog(log, System.currentTimeMillis())
                val rowByUrl = rows.associateBy { it.bookUrl }
                val mostRead = periods.perBookMs.asSequence()
                    .mapNotNull { (url, ms) ->
                        val row = rowByUrl[url] ?: return@mapNotNull null
                        MostReadBook(
                            bookUrl = url,
                            title = row.bookTitle,
                            coverUrl = row.bookCoverUrl,
                            sourceName = sourceNameOf(url),
                            seconds = ms / 1000L,
                        )
                    }
                    .take(3)
                    .toList()
                _stats.value = _stats.value.copy(
                    readSecondsToday = periods.todayMs / 1000L,
                    readSecondsThisWeek = periods.weekMs / 1000L,
                    readSecondsThisMonth = periods.monthMs / 1000L,
                    readSecondsAllTime = periods.allTimeMs / 1000L,
                    weekDailySeconds = periods.weekDailyMs.map { it / 1000L },
                    daysWithReadingWeek = periods.daysWithReadingWeek,
                    daysWithReadingMonth = periods.daysWithReadingMonth,
                    mostRead = mostRead,
                )
            }
        }

        // Show notification when Cloudflare bypass setting changes
        viewModelScope.launch {
            var previousValue = cloudflareBypassEnabled
            appPreferences.CLOUDFLARE_BYPASS_ENABLED.flow().collect { newValue ->
                if (newValue != previousValue) {
                    toasty.show(R.string.cloudflare_bypass_restart_required)
                    previousValue = newValue
                }
            }
        }

    }

    fun requestCleanDatabase() {
        state.cleanConfirmationType.value = CleanConfirmationType.DATABASE
    }

    private fun cleanDatabase() = appScope.launch(Dispatchers.IO) {
        if (isCleaningDatabase.value) return@launch

        try {
            isCleaningDatabase.value = true
            toasty.show(R.string.cleaning_database)

            appRepository.settings.clearNonLibraryData()
            appRepository.vacuum()
            updateDatabaseSizeAndWait()
            kotlinx.coroutines.delay(500)

            toasty.show(R.string.database_cleaned_successfully)

        } catch (e: Exception) {
            toasty.show(R.string.database_clean_failed)
            Timber.e(e)
        } finally {
            isCleaningDatabase.value = false
        }
    }

    private suspend fun updateDatabaseSizeAndWait() {
        val size = appRepository.getDatabaseSizeBytes()
        withContext(Dispatchers.Main) {
            state.databaseSize.value = Formatter.formatFileSize(appPreferences.context, size)
        }
    }

    fun requestCleanImageFolder() {
        state.cleanConfirmationType.value = CleanConfirmationType.IMAGES_FOLDER
    }

    private fun cleanImagesFolder() = appScope.launch(Dispatchers.IO) {
        if (isCleaningImages.value) return@launch

        try {
            isCleaningImages.value = true
            toasty.show(R.string.cleaning_images_folder)

            val libraryBooks = appRepository.libraryBooks.getAllInLibrary()
            val libraryFolderNames = libraryBooks.asSequence()
                .map { appFileResolver.getLocalBookFolderName(it.url) }
                .toSet()

            val booksFolder = appRepository.settings.folderBooks

            // Self-heal: delete corrupt/non-image cover files so they are re-downloaded
            // on the next library update / cover backfill instead of staying broken forever.
            booksFolder.listFiles()
                ?.asSequence()
                ?.filter { it.isDirectory && it.name in libraryFolderNames }
                ?.forEach { folder ->
                    val cover = File(folder, AppFileResolver.COVER_PATH_RELATIVE_TO_BOOK)
                    if (cover.exists() && !isCoverValid(cover)) {
                        Timber.d("cleanImagesFolder: deleting corrupt cover in ${folder.name}")
                        cover.delete()
                    }
                }

            val foldersToDelete = booksFolder.listFiles()
                ?.asSequence()
                ?.filter { it.isDirectory && it.exists() }
                ?.filter { it.name !in libraryFolderNames }
                ?.toList() ?: emptyList()

            var deletedCount = 0
            foldersToDelete.forEach { folder ->
                try {
                    folder.deleteRecursively()
                    deletedCount++
                } catch (e: Exception) {
                    Timber.e(e)
                }
            }

            context.cacheDir.resolve("image_cache").deleteRecursively()
            withContext(Dispatchers.Main) {
                coil3.SingletonImageLoader.get(context).memoryCache?.clear()
            }

            updateImagesFolderSizeAndWait()
            kotlinx.coroutines.delay(500)

            if (deletedCount > 0) {
                toasty.show(context.getString(R.string.images_folder_cleaned, deletedCount))
            } else {
                toasty.show(R.string.images_folder_already_clean)
            }

        } catch (e: Exception) {
            toasty.show(R.string.images_folder_clean_failed)
            Timber.e(e)
        } finally {
            isCleaningImages.value = false
        }
    }

    fun onAppThemeChange(appTheme: AppTheme) {
        appPreferences.APP_THEME.value = appTheme.name
    }

    fun onDarkModeChange(darkMode: DarkMode) {
        appPreferences.THEME_DARK_MODE.value = darkMode.name
    }

    fun onLanguageChange(language: AppLanguage) {
        appPreferences.APP_LANGUAGE_CODE.value = language.code
        toasty.show(context.getString(R.string.language_changed_to, language.getDisplayName()))
        onRestartApp?.invoke()
    }

    fun onGooglePaApiKeysChange(keys: String) {
        appPreferences.TRANSLATION_GOOGLE_PA_API_KEYS.value = keys
        appPreferences.TRANSLATION_GOOGLE_PA_CACHED_KEY.value = ""
        appPreferences.TRANSLATION_GOOGLE_PA_KEY_LAST_CHECKED.value = 0L
    }

    fun onGeminiApiKeyChange(apiKey: String) {
        appPreferences.TRANSLATION_GEMINI_API_KEY.value = apiKey
    }

    fun onGeminiModelChange(model: String) {
        appPreferences.TRANSLATION_GEMINI_MODEL.value = model
    }

    fun onOpenAiBaseUrlChange(url: String) {
        appPreferences.TRANSLATION_OPENAI_BASE_URL.value = url
    }

    fun onOpenAiApiKeysChange(keys: String) {
        appPreferences.TRANSLATION_OPENAI_API_KEYS.value = keys
    }

    fun onOpenAiModelChange(model: String) {
        appPreferences.TRANSLATION_OPENAI_MODEL.value = model
    }

    fun onActiveSystemPromptChange(prompt: String) {
        appPreferences.TRANSLATION_ACTIVE_SYSTEM_PROMPT.value = prompt
    }

    fun onPromptUseEnglishLocaleChange(useEnglish: Boolean) {
        appPreferences.TRANSLATION_PROMPT_USE_ENGLISH_LOCALE.value = useEnglish
    }

    fun onLlmBatchSizeChange(size: Int) {
        appPreferences.TRANSLATION_BATCH_SIZE.value = size.coerceAtLeast(1)
    }

    fun onLlmMaxOutputTokensChange(tokens: Int) {
        appPreferences.TRANSLATION_MAX_OUTPUT_TOKENS.value = tokens.coerceAtLeast(0)
    }

    fun onSavePromptPreset(name: String, prompt: String) {
        val current = appPreferences.TRANSLATION_PROMPT_PRESETS.value.toMutableList()
        val existingIndex = current.indexOfFirst { it.first == name }
        if (existingIndex != -1) {
            current[existingIndex] = name to prompt
        } else {
            current.add(name to prompt)
        }
        appPreferences.TRANSLATION_PROMPT_PRESETS.value = current
    }

    fun onDeletePromptPreset(name: String) {
        val current = appPreferences.TRANSLATION_PROMPT_PRESETS.value.toMutableList()
        current.removeAll { it.first == name }
        appPreferences.TRANSLATION_PROMPT_PRESETS.value = current
    }

    fun onPreferOnlineTranslationChange(prefer: Boolean) {
        appPreferences.TRANSLATION_PREFER_ONLINE.value = prefer
    }
    fun onTranslationProviderChange(provider: String) {
        appPreferences.TRANSLATION_PROVIDER.value = provider
    }

    fun onTranslationGlobalModeChange(global: Boolean) {
        // FIX-C: turning global mode on is blocked until the global
        // language pair (source/target) is set. Turning it off is always allowed.
        if (global && !state.hasGlobalPair.value) return
        appPreferences.TRANSLATION_GLOBAL_MODE.value = global
    }

    fun onDeleteNovelPrompt(bookUrl: String) {
        val current = appPreferences.TRANSLATION_NOVEL_PROMPTS.value.toMutableMap()
        current.remove(bookUrl)
        appPreferences.TRANSLATION_NOVEL_PROMPTS.value = current
    }

    private fun updateDatabaseSize() = viewModelScope.launch {
        updateDatabaseSizeAndWait()
    }

    private suspend fun updateImagesFolderSizeAndWait() {
        val size = getFolderSizeBytes(appRepository.settings.folderBooks)
        withContext(Dispatchers.Main) {
            state.imageFolderSize.value = Formatter.formatFileSize(appPreferences.context, size)
        }
    }

    private fun updateImagesFolderSize() = viewModelScope.launch {
        updateImagesFolderSizeAndWait()
    }

    private fun updateNovelCacheSize() = viewModelScope.launch {
        val size = appRepository.settings.getNovelCacheSizeBytes()
        withContext(Dispatchers.Main) {
            state.novelCacheSize.value = Formatter.formatFileSize(appPreferences.context, size)
        }
    }

    private fun updateMangaCacheSize() = viewModelScope.launch {
        val size = appRepository.settings.getMangaCacheSizeBytes()
        withContext(Dispatchers.Main) {
            state.mangaCacheSize.value = Formatter.formatFileSize(appPreferences.context, size)
        }
    }

    private suspend fun updateOfflineVideoSizeAndWait() {
        // The video download folder (filesDir/video_downloads) is measured recursively
        val size = withContext(Dispatchers.IO) {
            File(context.filesDir, "video_downloads")
                .walk()
                .filter { it.isFile }
                .sumOf { it.length() }
        }
        withContext(Dispatchers.Main) {
            state.offlineVideoSize.value = Formatter.formatFileSize(appPreferences.context, size)
        }
    }

    private fun updateOfflineVideoSize() = viewModelScope.launch {
        updateOfflineVideoSizeAndWait()
    }

    fun requestCleanNovelCache() {
        state.cleanConfirmationType.value = CleanConfirmationType.NOVEL_CACHE
    }

    fun requestCleanMangaCache() {
        state.cleanConfirmationType.value = CleanConfirmationType.MANGA_CACHE
    }

    fun requestCleanOfflineVideo() {
        state.cleanConfirmationType.value = CleanConfirmationType.OFFLINE_VIDEO
    }

    private fun cleanNovelCache() = appScope.launch(Dispatchers.IO) {
        if (isCleaningNovelCache.value) return@launch

        try {
            isCleaningNovelCache.value = true
            toasty.show(R.string.cleaning_novel_cache)

            appRepository.settings.clearNovelCache()
            updateNovelCacheSize()
            kotlinx.coroutines.delay(500)

            toasty.show(R.string.novel_cache_cleaned)
        } catch (e: Exception) {
            toasty.show(R.string.novel_cache_clean_failed)
            Timber.e(e)
        } finally {
            isCleaningNovelCache.value = false
        }
    }

    private fun cleanMangaCache() = appScope.launch(Dispatchers.IO) {
        if (isCleaningMangaCache.value) return@launch

        try {
            isCleaningMangaCache.value = true
            toasty.show(R.string.cleaning_manga_cache)

            appRepository.settings.clearMangaCache()
            updateMangaCacheSize()
            kotlinx.coroutines.delay(500)

            toasty.show(R.string.manga_cache_cleaned)
        } catch (e: Exception) {
            toasty.show(R.string.manga_cache_clean_failed)
            Timber.e(e)
        } finally {
            isCleaningMangaCache.value = false
        }
    }

    private fun cleanOfflineVideo() = appScope.launch(Dispatchers.IO) {
        if (isCleaningOfflineVideo.value) return@launch

        try {
            isCleaningOfflineVideo.value = true
            toasty.show(R.string.cleaning_offline_video)

            // media3 deletes asynchronously and serialised (one remove task at a
            // time), so we neither confirm "deleted" nor wait on a timer —
            // the toast above only reports the start, and the size refreshes on ON_RESUME.
            offlineVideoCleaner.removeAll()
        } catch (e: Exception) {
            toasty.show(R.string.offline_video_clean_failed)
            Timber.e(e)
        } finally {
            isCleaningOfflineVideo.value = false
        }
    }

    fun dumpDebugInfo() = appScope.launch(Dispatchers.IO) {
        if (BuildConfig.DEBUG) {
            MemoryDiagnostics.logMemoryStats("SettingsViewModel")
            toasty.show("Memory stats logged to logcat")
        }
    }

    fun exportLogs() {
        val logFile = File(context.filesDir, "logs/app.log")
        if (!logFile.exists()) {
            toasty.show(R.string.no_logs_available)
            return
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            logFile
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Dreamora logs")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(intent, context.getString(R.string.export_logs))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun confirmCleanAction() {
        when (state.cleanConfirmationType.value) {
            CleanConfirmationType.DATABASE -> cleanDatabase()
            CleanConfirmationType.IMAGES_FOLDER -> cleanImagesFolder()
            CleanConfirmationType.NOVEL_CACHE -> cleanNovelCache()
            CleanConfirmationType.MANGA_CACHE -> cleanMangaCache()
            CleanConfirmationType.OFFLINE_VIDEO -> cleanOfflineVideo()
            null -> return
        }
        state.cleanConfirmationType.value = null
    }

    fun dismissCleanAction() {
        state.cleanConfirmationType.value = null
    }

    fun onCheckForUpdatesManual() {
        viewModelScope.launch {
            state.updateAppSetting.checkingForNewVersion.value = true
            val current = appRemoteRepository.getCurrentAppVersion()
            appRemoteRepository.getLastAppVersion()
                .onSuccess { new ->
                    if (new.version > current) {
                        state.updateAppSetting.showNewVersionDialog.value = new
                    } else {
                        toasty.show(R.string.you_already_have_the_last_version)
                    }
                }.onError {
                    toasty.show(R.string.failed_to_check_last_app_version)
                }
            state.updateAppSetting.checkingForNewVersion.value = false
        }
    }

    /**
     * Refresh all size displays (database, images, novel cache, manga cache,
     * offline videos).
     * Called every time the settings screen becomes visible.
     */
    fun refreshSizes() {
        updateDatabaseSize()
        updateImagesFolderSize()
        updateNovelCacheSize()
        updateMangaCacheSize()
        updateOfflineVideoSize()
    }

    fun onMassAddDelayChange(newDelayMs: Long) {
        appPreferences.MASS_ADD_DELAY_MS.value = newDelayMs
    }

    fun onDownloadDelayChange(newDelayMs: Long) {
        appPreferences.DOWNLOAD_DELAY_MS.value = newDelayMs
    }

    private suspend fun getFolderSizeBytes(file: File): Long = withContext(Dispatchers.IO) {
        fun dirSize(dir: File): Long {
            if (!dir.exists()) return 0L
            var total = 0L
            dir.walk().forEach { if (it.isFile) total += it.length() }
            return total
        }
        val booksSize = dirSize(file)
        val coilCacheSize = dirSize(context.cacheDir.resolve("image_cache"))
        booksSize + coilCacheSize
    }

    // ── Auto Backup Methods ─────────────────────────────────────────────────

    private fun resolveDirectoryName(uriString: String): String {
        if (uriString.isEmpty()) return ""
        return try {
            val treeUri = Uri.parse(uriString)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri)
            )
            // Try to get display name from the tree
            val cursor = context.contentResolver.query(
                docUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null
            )
            cursor?.use {
                if (it.moveToFirst()) {
                    it.getString(0) ?: ""
                } else ""
            } ?: ""
        } catch (e: Exception) {
            ""
        }
    }

    private fun updateDirectoryName(uri: String) {
        val displayName = resolveDirectoryName(uri)
        (state.autoBackupDirectoryDisplayName as? MutableState<String>)?.value = displayName
    }

    fun onAutoBackupEnabledChange(enabled: Boolean) {
        Timber.d( "onAutoBackupEnabledChange: enabled=$enabled")
        if (enabled) {
            val uri = appPreferences.BACKUP_AUTO_DIRECTORY_URI.value
            Timber.d( "onAutoBackupEnabledChange: directoryUri='$uri'")
            if (uri.isEmpty()) {
                toasty.show(R.string.auto_backup_select_directory_first)
                return
            }
            // Check write permission by attempting to create a test file
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val treeUri = Uri.parse(uri)
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(
                        treeUri,
                        DocumentsContract.getTreeDocumentId(treeUri)
                    )
                    val testFileName = ".backup_permission_test_${System.currentTimeMillis()}"
                    val createdUri = DocumentsContract.createDocument(
                        context.contentResolver,
                        docUri,
                        "application/octet-stream",
                        testFileName
                    )
                    if (createdUri != null) {
                        DocumentsContract.deleteDocument(context.contentResolver, createdUri)
                        Timber.d( "onAutoBackupEnabledChange: permission OK, enabling")
                        appPreferences.BACKUP_AUTO_ENABLED.value = true
                        Timber.d( "onAutoBackupEnabledChange: calling runAutoBackupNow")
                        appWorkersInteractions.runAutoBackupNow()
                        withContext(Dispatchers.Main) {
                            toasty.show(R.string.auto_backup_enabled)
                        }
                    } else {
                        withContext(Dispatchers.Main) {
                            toasty.show(R.string.auto_backup_no_permission)
                        }
                    }
                } catch (e: Exception) {
                    Timber.e(e, "Permission check failed")
                    withContext(Dispatchers.Main) {
                        toasty.show(R.string.auto_backup_no_permission)
                    }
                }
            }
        } else {
            appPreferences.BACKUP_AUTO_ENABLED.value = false
            appWorkersInteractions.cancelAutoBackup()
            toasty.show(R.string.auto_backup_disabled)
        }
    }

    fun onAutoBackupDirectoryUriChange(uri: String) {
        appPreferences.BACKUP_AUTO_DIRECTORY_URI.value = uri
        updateDirectoryName(uri)
    }

    fun onAutoBackupMaxCountChange(count: Int) {
        appPreferences.BACKUP_AUTO_MAX_COUNT.value = count.coerceIn(1, 50)
    }

    fun onAutoBackupIntervalMinutesChange(minutes: Long) {
        Timber.d( "onAutoBackupIntervalMinutesChange: minutes=$minutes")
        appPreferences.BACKUP_AUTO_INTERVAL_MINUTES.value = minutes.coerceAtLeast(60L)
        if (appPreferences.BACKUP_AUTO_ENABLED.value) {
            Timber.d( "onAutoBackupIntervalMinutesChange: auto backup enabled, scheduling")
            appWorkersInteractions.scheduleAutoBackup(minutes)
            viewModelScope.launch {
                withContext(Dispatchers.Main) {
                    toasty.show(R.string.auto_backup_interval_updated)
                }
            }
        }
    }

    fun onAutoBackupIncludeImagesChange(include: Boolean) {
        appPreferences.BACKUP_AUTO_INCLUDE_IMAGES.value = include
    }

    fun onAutoBackupIncludeSettingsChange(include: Boolean) {
        appPreferences.BACKUP_AUTO_INCLUDE_SETTINGS.value = include
    }

    fun onAutoBackupIncludePluginsChange(include: Boolean) {
        appPreferences.BACKUP_AUTO_INCLUDE_PLUGINS.value = include
    }
}

// Фиксированный id тестового уведомления: повторный тест заменяет предыдущее, а не плодит новые.
private const val TEST_NOTIFICATION_ID = 0x7e57
