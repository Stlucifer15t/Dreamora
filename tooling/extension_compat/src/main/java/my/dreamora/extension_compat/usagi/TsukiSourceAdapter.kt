package my.dreamora.extension_compat.usagi

import my.dreamora.core.LanguageCode
import my.dreamora.core.PagedList
import my.dreamora.core.Response
import my.dreamora.extension_compat.js.BoundedCache
import my.dreamora.extension_compat.js.absoluteUrl
import my.dreamora.network.ImageRequestHeaders
import my.dreamora.scraper.ActiveFilters
import my.dreamora.scraper.LuaFilter
import my.dreamora.scraper.LuaFilterOption
import my.dreamora.scraper.SourceInterface
import my.dreamora.scraper.domain.BookResult
import my.dreamora.scraper.domain.ChapterResult
import kotlinx.coroutines.CancellationException
import org.jsoup.Jsoup
import timber.log.Timber
import tsuki.MangaParser
import tsuki.core.PagedMangaParser
import tsuki.model.ContentRating
import tsuki.model.ContentType
import tsuki.model.Demographic
import tsuki.model.Manga
import tsuki.model.MangaChapter
import tsuki.model.MangaListFilter
import tsuki.model.MangaListFilterOptions
import tsuki.model.MangaSource
import tsuki.model.MangaState
import tsuki.model.RATING_UNKNOWN
import tsuki.model.SortOrder
import tsuki.util.generateUid
import java.util.Locale

/**
 * Adapts one Tsuki parser (Usagi/Kotatsu plugin) to [SourceInterface].
 *
 * Book and chapter identities stay ordinary absolute URLs on the source's own
 * domain, so Dreamora's source matching (URL prefix) keeps working. Full
 * Tsuki objects are cached for the session; after a restart they are
 * reconstructed from the URL (relative path + generated uid), which is how
 * Tsuki parsers themselves derive ids.
 */
internal class TsukiSourceAdapter(
    recordId: String,
    private val parser: MangaParser,
    private val source: MangaSource,
) : SourceInterface.FilterableCatalog {

    override val id: String = "usagi:$recordId:${source.name}"
    override val name: String = source.title
    override val baseUrl: String = domainUrl(parser.domain)
    override val catalogUrl: String = baseUrl
    override val nameStrId: Int = 0
    override val contentType: String =
        if (source.contentType == ContentType.NOVEL) "" else "manga"
    override val language: LanguageCode? = languageFor(source.locale)
    override val iconUrl: String? = null

    private val mangaCache = BoundedCache<String, Manga>(4096)
    private val chapterCache = BoundedCache<String, MangaChapter>(8192)

    @Volatile
    private var filterOptionsCache: MangaListFilterOptions? = null

    private val pageSize: Int =
        ((parser as? PagedMangaParser)?.pageSize ?: DEFAULT_PAGE_SIZE).coerceIn(1, 100)

    private fun domainUrl(domain: String): String {
        val clean = domain.trim().trimEnd('/')
        return when {
            clean.isEmpty() -> "https://${source.name.lowercase(Locale.ROOT)}.invalid"
            clean.startsWith("http://", true) || clean.startsWith("https://", true) -> clean
            else -> "https://$clean"
        }
    }

    private fun languageFor(locale: String): LanguageCode? {
        if (locale.isBlank()) return LanguageCode.MULTILANGUAGE
        val code = locale.substringBefore('-').substringBefore('_').lowercase(Locale.ROOT)
        return LanguageCode.entries.firstOrNull { it.iso639_1.equals(code, true) }
    }

    // ── catalog ───────────────────────────────────────────────────────────────

    override suspend fun getCatalogList(index: Int): Response<PagedList<BookResult>> =
        listPage(index, MangaListFilter.EMPTY, defaultSort())

    override suspend fun getCatalogSearch(index: Int, input: String): Response<PagedList<BookResult>> {
        if (!parser.filterCapabilities.isSearchSupported) {
            return Response.Success(PagedList(emptyList(), index, true))
        }
        return listPage(index, MangaListFilter(query = input), SortOrder.RELEVANCE.takeIf { it in parser.availableSortOrders } ?: defaultSort())
    }

    override suspend fun getCatalogFiltered(index: Int, filters: ActiveFilters): Response<PagedList<BookResult>> {
        val order = filters.sortValues[SORT_KEY]
            ?.let { runCatching { SortOrder.valueOf(it) }.getOrNull() }
            ?.takeIf { it in parser.availableSortOrders }
            ?: defaultSort()
        return listPage(index, tsukiFilter(filters), order)
    }

    private suspend fun listPage(
        index: Int,
        filter: MangaListFilter,
        order: SortOrder,
    ): Response<PagedList<BookResult>> = try {
        val items = parser.getList(offset = index * pageSize, order = order, filter = filter)
        val results = items.map { manga ->
            val url = bookUrlFor(manga)
            BookResult(
                title = manga.title.ifBlank { manga.url },
                url = url,
                coverImageUrl = rememberCover(manga.coverUrl),
            )
        }
        Response.Success(PagedList(results, index, results.isEmpty()))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.e(e, "Tsuki catalog failed [$name]")
        Response.Error(e.message ?: "Catalog failed", e)
    }

    // ── filters ───────────────────────────────────────────────────────────────

    override suspend fun getFilterList(): Response<List<LuaFilter>> = try {
        Response.Success(buildFilterList(filterOptions()))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.e(e, "Tsuki filters failed [$name]")
        Response.Success(emptyList())
    }

    private suspend fun filterOptions(): MangaListFilterOptions =
        filterOptionsCache ?: parser.getFilterOptions().also { filterOptionsCache = it }

    private fun buildFilterList(opts: MangaListFilterOptions): List<LuaFilter> {
        val out = ArrayList<LuaFilter>()
        val sorts = SortOrder.entries.filter { it in parser.availableSortOrders }
        if (sorts.isNotEmpty()) {
            out += LuaFilter.Select(
                key = SORT_KEY,
                label = "Sort",
                options = sorts.map { LuaFilterOption(it.name, sortLabel(it)) },
                defaultValue = defaultSort().name,
            )
        }
        if (opts.availableLocales.isNotEmpty()) {
            out += LuaFilter.Select(
                key = LOCALE_KEY,
                label = "Language",
                options = listOf(LuaFilterOption("", "Any")) +
                    opts.availableLocales.sortedBy { it.displayLanguage }.map {
                        LuaFilterOption(it.toLanguageTag(), it.getDisplayLanguage(Locale.getDefault()))
                    },
                defaultValue = "",
            )
        }
        if (opts.availableTags.isNotEmpty()) {
            val options = opts.availableTags.sortedBy { it.title }
                .map { LuaFilterOption(it.key, it.title) }
            out += if (parser.filterCapabilities.isTagsExclusionSupported) {
                LuaFilter.TriState(TAGS_KEY, "Tags", options)
            } else {
                LuaFilter.CheckboxGroup(TAGS_KEY, "Tags", options, multiselect = true)
            }
        }
        if (opts.availableStates.isNotEmpty()) {
            out += LuaFilter.CheckboxGroup(
                STATES_KEY, "Status",
                opts.availableStates.map { LuaFilterOption(it.name, stateLabel(it)) },
                multiselect = true,
            )
        }
        if (opts.availableContentRating.isNotEmpty()) {
            out += LuaFilter.CheckboxGroup(
                CONTENT_RATING_KEY, "Content rating",
                opts.availableContentRating.map { LuaFilterOption(it.name, ratingLabel(it)) },
                multiselect = true,
            )
        }
        if (opts.availableContentTypes.isNotEmpty()) {
            out += LuaFilter.CheckboxGroup(
                TYPES_KEY, "Type",
                opts.availableContentTypes.map { LuaFilterOption(it.name, it.name.lowercase(Locale.ROOT)) },
                multiselect = true,
            )
        }
        if (opts.availableDemographics.isNotEmpty()) {
            out += LuaFilter.CheckboxGroup(
                DEMOGRAPHICS_KEY, "Demographic",
                opts.availableDemographics.map { LuaFilterOption(it.name, it.name.lowercase(Locale.ROOT)) },
                multiselect = true,
            )
        }
        if (parser.filterCapabilities.isAuthorSearchSupported) {
            out += LuaFilter.TextInput(AUTHOR_KEY, "Author", "")
        }
        return out
    }

    private suspend fun tsukiFilter(active: ActiveFilters): MangaListFilter {
        val opts = runCatching { filterOptions() }.getOrNull()
        val tagsByKey = opts?.availableTags.orEmpty().associateBy { it.key }
        val includeKeys = active.checkboxIncluded[TAGS_KEY].orEmpty() +
            active.triIncluded[TAGS_KEY].orEmpty()
        val excludeKeys = active.triExcluded[TAGS_KEY].orEmpty()
        val localeValue = active.selectValues[LOCALE_KEY]?.takeIf { it.isNotBlank() }
        val locale = localeValue?.let { runCatching { Locale.forLanguageTag(it) }.getOrNull() }
            ?: opts?.availableLocales?.firstOrNull { it.language == Locale.getDefault().language }
        return MangaListFilter(
            tags = includeKeys.mapNotNull { tagsByKey[it] }.toSet(),
            tagsExclude = excludeKeys.mapNotNull { tagsByKey[it] }.toSet(),
            locale = locale,
            states = active.checkboxIncluded[STATES_KEY].orEmpty()
                .mapNotNull { runCatching { MangaState.valueOf(it) }.getOrNull() }.toSet(),
            contentRating = active.checkboxIncluded[CONTENT_RATING_KEY].orEmpty()
                .mapNotNull { runCatching { ContentRating.valueOf(it) }.getOrNull() }.toSet(),
            types = active.checkboxIncluded[TYPES_KEY].orEmpty()
                .mapNotNull { runCatching { ContentType.valueOf(it) }.getOrNull() }.toSet(),
            demographics = active.checkboxIncluded[DEMOGRAPHICS_KEY].orEmpty()
                .mapNotNull { runCatching { Demographic.valueOf(it) }.getOrNull() }.toSet(),
            author = active.textValues[AUTHOR_KEY]?.takeIf { it.isNotBlank() },
        )
    }

    private fun defaultSort(): SortOrder =
        listOf(
            SortOrder.POPULARITY, SortOrder.UPDATED, SortOrder.NEWEST,
            SortOrder.RATING, SortOrder.ALPHABETICAL, SortOrder.RELEVANCE,
        ).firstOrNull { it in parser.availableSortOrders }
            ?: parser.availableSortOrders.firstOrNull()
            ?: SortOrder.POPULARITY

    // ── book details and chapters ─────────────────────────────────────────────

    override suspend fun getChapterList(bookUrl: String): Response<List<ChapterResult>> = try {
        val details = detailsFor(bookUrl)
        val chapters = pickBranch(details.chapters.orEmpty())
        Response.Success(
            chapters.map { chapter ->
                val url = chapterUrlFor(chapter)
                chapterCache.put(url, chapter)
                ChapterResult(
                    title = chapterTitle(chapter),
                    url = url,
                    uploaded = chapter.uploadDate.takeIf { it > 0 }?.let { it / 1000 },
                )
            },
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.e(e, "Tsuki chapters failed [$name]")
        Response.Error(e.message ?: "Chapter list failed", e)
    }

    override suspend fun getBookTitle(bookUrl: String): Response<String?> =
        details(bookUrl) { it.title.takeIf { t -> t.isNotBlank() } }

    override suspend fun getBookDescription(bookUrl: String): Response<String?> =
        details(bookUrl) { it.description?.let(::stripHtml)?.takeIf { t -> t.isNotBlank() } }

    override suspend fun getBookGenres(bookUrl: String): Response<List<String>> =
        details(bookUrl) { it.tags.map { tag -> tag.title } }

    override suspend fun getBookStatus(bookUrl: String): Response<String?> =
        details(bookUrl) { it.state?.let(::stateLabel) }

    override suspend fun getBookCoverImageUrl(bookUrl: String): Response<String?> =
        details(bookUrl) { rememberCover(it.largeCoverUrl ?: it.coverUrl).takeIf { u -> u.isNotEmpty() } }

    override suspend fun getChapterPages(doc: org.jsoup.nodes.Document): List<String>? = try {
        val chapter = chapterFor(doc.location())
        val pages = parser.getPages(chapter)
        if (pages.isEmpty()) null else pages.map { page ->
            val resolved = runCatching { parser.getPageUrl(page) }.getOrDefault(page.url)
            absoluteUrl(baseUrl, resolved).also { registerHeaders(it) }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.e(e, "Tsuki pages failed [$name]")
        null
    }

    private suspend fun <T> details(bookUrl: String, map: (Manga) -> T): Response<T> = try {
        Response.Success(map(detailsFor(bookUrl)))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.e(e, "Tsuki details failed [$name]")
        Response.Error(e.message ?: "Book details failed", e)
    }

    /** getDetails result, cached per book URL for the follow-up calls. */
    private suspend fun detailsFor(bookUrl: String): Manga {
        mangaCache.get(bookUrl)?.let { cached ->
            if (cached.chapters != null) return cached
        }
        val details = parser.getDetails(mangaFor(bookUrl))
        mangaCache.put(bookUrl, details)
        mangaCache.put(bookUrlFor(details), details)
        details.chapters.orEmpty().forEach { chapterCache.put(chapterUrlFor(it), it) }
        return details
    }

    /** Several branches = several translations of the same chapters; pick one list. */
    private fun pickBranch(chapters: List<MangaChapter>): List<MangaChapter> {
        val groups = chapters.groupBy { it.branch }
        if (groups.size <= 1) return chapters
        val preferred = Locale.getDefault().language.lowercase(Locale.ROOT)
        val byLocale = groups.entries.firstOrNull { (branch, _) ->
            branch != null && (
                branch.equals(preferred, true) ||
                    branch.lowercase(Locale.ROOT).startsWith(preferred) ||
                    Locale(branch).language == preferred
                )
        }
        return byLocale?.value
            ?: groups.values.maxByOrNull { it.size }
            ?: chapters
    }

    // ── URL/object reconstruction ─────────────────────────────────────────────

    private fun bookUrlFor(manga: Manga): String {
        val url = absoluteUrl(baseUrl, manga.publicUrl.ifBlank { manga.url })
        mangaCache.put(url, manga)
        return url
    }

    private fun chapterUrlFor(chapter: MangaChapter): String =
        absoluteUrl(baseUrl, chapter.url)

    private fun mangaFor(bookUrl: String): Manga {
        mangaCache.get(bookUrl)?.let { return it }
        val relative = relativeTo(bookUrl)
        return Manga(
            id = generateUid(source, relative),
            title = "",
            altTitles = emptySet(),
            url = relative,
            publicUrl = bookUrl,
            rating = RATING_UNKNOWN,
            contentRating = null,
            coverUrl = null,
            tags = emptySet(),
            state = null,
            authors = emptySet(),
            source = source,
        )
    }

    private fun chapterFor(url: String): MangaChapter {
        chapterCache.get(url)?.let { return it }
        val relative = relativeTo(url)
        return MangaChapter(
            id = generateUid(source, relative),
            title = null,
            number = 0f,
            volume = 0,
            url = relative,
            scanlator = null,
            uploadDate = 0L,
            branch = null,
            source = source,
        )
    }

    private fun relativeTo(url: String): String {
        if (url.startsWith(baseUrl)) {
            val rest = url.removePrefix(baseUrl)
            return if (rest.startsWith("/")) rest else "/$rest"
        }
        return url
    }

    private fun chapterTitle(chapter: MangaChapter): String {
        chapter.title?.takeIf { it.isNotBlank() }?.let { return it }
        val number = chapter.number
        val numberText = when {
            number <= 0f -> ""
            number % 1f == 0f -> number.toInt().toString()
            else -> number.toString().trimEnd('0').trimEnd('.')
        }
        val volume = if (chapter.volume > 0) "Vol. ${chapter.volume} " else ""
        return buildString {
            append(volume)
            if (numberText.isNotEmpty()) append("Chapter ").append(numberText)
            chapter.scanlator?.takeIf { it.isNotBlank() }?.let {
                if (isNotEmpty()) append(" ")
                append("[").append(it).append("]")
            }
            if (isEmpty()) append(chapter.url.substringAfterLast('/').ifBlank { "Chapter" })
        }
    }

    private fun rememberCover(raw: String?): String {
        val url = absoluteUrl(baseUrl, raw.orEmpty())
        if (url.isNotEmpty()) registerHeaders(url)
        return url
    }

    private fun registerHeaders(url: String) {
        if (url.isEmpty()) return
        val headers = runCatching { parser.getRequestHeaders().toMap() }.getOrDefault(emptyMap())
        if (headers.isNotEmpty()) ImageRequestHeaders.remember(url, headers)
    }

    private fun stripHtml(text: String): String =
        if (text.contains('<')) Jsoup.parseBodyFragment(text).wholeText().trim() else text.trim()

    private fun sortLabel(order: SortOrder): String =
        order.name.lowercase(Locale.ROOT).replace('_', ' ')
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }

    private fun stateLabel(state: MangaState): String = when (state) {
        MangaState.ONGOING -> "Ongoing"
        MangaState.FINISHED -> "Completed"
        MangaState.ABANDONED -> "Abandoned"
        MangaState.PAUSED -> "Paused"
        MangaState.UPCOMING -> "Upcoming"
        MangaState.RESTRICTED -> "Restricted"
    }

    private fun ratingLabel(rating: ContentRating): String = when (rating) {
        ContentRating.SAFE -> "Safe"
        ContentRating.SUGGESTIVE -> "Suggestive"
        ContentRating.ADULT -> "Adult"
    }

    companion object {
        private const val DEFAULT_PAGE_SIZE = 20
        private const val SORT_KEY = "sort"
        private const val LOCALE_KEY = "locale"
        private const val TAGS_KEY = "tags"
        private const val STATES_KEY = "states"
        private const val CONTENT_RATING_KEY = "content_ratings"
        private const val TYPES_KEY = "types"
        private const val DEMOGRAPHICS_KEY = "demographics"
        private const val AUTHOR_KEY = "author"
    }
}
