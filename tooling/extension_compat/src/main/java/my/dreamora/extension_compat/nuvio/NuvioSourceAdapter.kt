package my.dreamora.extension_compat.nuvio

import my.dreamora.core.LanguageCode
import my.dreamora.core.PagedList
import my.dreamora.core.Response
import my.dreamora.extension_compat.js.JsPluginRuntime
import my.dreamora.extension_compat.js.jsString
import my.dreamora.network.NetworkClient
import my.dreamora.network.getRequest
import my.dreamora.scraper.SourceInterface
import my.dreamora.scraper.domain.BookResult
import my.dreamora.scraper.domain.ChapterResult
import my.dreamora.scraper.domain.VideoSource
import my.dreamora.scraper.domain.VideoSubtitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import timber.log.Timber
import java.net.URLEncoder
import java.util.Locale

/**
 * Adapts one Nuvio provider (a JS module in [JsPluginRuntime]) to
 * [SourceInterface]. Providers resolve streams by TMDB id, so the catalog is
 * TMDB itself (scraped from themoviedb.org pages — no API key needed) and
 * book/chapter URLs carry the provider namespace:
 *
 *   book:    nuvio://<provider>/movie/<tmdbId>          (…/tv/<tmdbId>)
 *   episode: nuvio://<provider>/tv/<tmdbId>/<season>/<episode>
 *   film:    nuvio://<provider>/movie/<tmdbId>/1/1
 *
 * The provider-specific scheme is also the baseUrl, so Dreamora's
 * prefix-based source matching always routes a title to the provider that
 * was chosen when browsing.
 */
internal class NuvioSourceAdapter(
    recordId: String,
    private val providerId: String,
    providerName: String,
    private val iconUrlValue: String?,
    private val runtime: JsPluginRuntime,
    private val networkClient: NetworkClient,
) : SourceInterface.Catalog {

    override val id: String = "nuvio:$recordId"
    override val name: String = providerName
    override val baseUrl: String = "nuvio://$providerId/"
    override val catalogUrl: String = baseUrl
    override val nameStrId: Int = 0
    override val contentType: String = "video"
    override val language: LanguageCode = LanguageCode.MULTILANGUAGE
    override val iconUrl: String? = iconUrlValue

    suspend fun close() = runtime.close()

    // ── catalog (TMDB pages) ──────────────────────────────────────────────────

    override suspend fun getCatalogList(index: Int): Response<PagedList<BookResult>> {
        if (index > 0) return Response.Success(PagedList(emptyList(), index, true))
        return try {
            val doc = fetchTmdb("/")
                ?: return Response.Error("TMDB home page unavailable", Exception("TMDB fetch failed"))
            val items = mediaCards(doc).map { it.toBookResult() }
            Response.Success(PagedList(items, index, items.isEmpty()))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "Nuvio catalog failed [$name]")
            Response.Error(e.message ?: "Catalog failed", e)
        }
    }

    override suspend fun getCatalogSearch(index: Int, input: String): Response<PagedList<BookResult>> = try {
        val query = URLEncoder.encode(input, "UTF-8").replace("+", "%20")
        val page = index + 1
        val items = ArrayList<BookResult>()
        for (type in listOf("movie", "tv")) {
            val doc = fetchTmdb("/search/$type?query=$query&page=$page") ?: continue
            items += mediaCards(doc).filter { it.type == type }.map { it.toBookResult() }
        }
        val distinct = items.distinctBy { it.url }
        Response.Success(PagedList(distinct, index, distinct.isEmpty()))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.e(e, "Nuvio search failed [$name]")
        Response.Error(e.message ?: "Search failed", e)
    }

    // ── book details and episodes ─────────────────────────────────────────────

    override suspend fun getBookTitle(bookUrl: String): Response<String?> =
        detail(bookUrl) { doc -> doc.selectFirst("h2")?.text()?.trim()?.takeIf { it.isNotEmpty() } }

    override suspend fun getBookDescription(bookUrl: String): Response<String?> =
        detail(bookUrl) { doc ->
            doc.selectFirst("meta[name=description]")?.attr("content")?.trim()?.takeIf { it.isNotEmpty() }
        }

    override suspend fun getBookGenres(bookUrl: String): Response<List<String>> =
        detail(bookUrl) { doc -> doc.select(".genres a, div.genres a").map { it.text().trim() }.filter { it.isNotEmpty() } }

    override suspend fun getBookCoverImageUrl(bookUrl: String): Response<String?> =
        detail(bookUrl) { doc ->
            doc.selectFirst("meta[property=og:image]")?.attr("content")?.takeIf { it.isNotBlank() }
                ?: doc.selectFirst("img.poster")?.absUrl("src")?.takeIf { it.isNotBlank() }
        }

    override suspend fun getChapterList(bookUrl: String): Response<List<ChapterResult>> = try {
        val ref = parseRef(bookUrl)
            ?: return Response.Error("Not a Nuvio title URL: $bookUrl", IllegalArgumentException(bookUrl))
        val chapters = if (ref.type == "movie") {
            listOf(
                ChapterResult(
                    title = fetchTmdb(ref.pagePath)?.selectFirst("h2")?.text()?.trim()
                        ?.takeIf { it.isNotEmpty() } ?: "Movie",
                    url = episodeUrl(ref, 1, 1),
                    uploaded = null,
                ),
            )
        } else {
            tvEpisodes(ref)
        }
        Response.Success(chapters)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.e(e, "Nuvio episodes failed [$name]")
        Response.Error(e.message ?: "Episode list failed", e)
    }

    private suspend fun tvEpisodes(ref: TmdbRef): List<ChapterResult> {
        val out = ArrayList<ChapterResult>()
        var emptyStreak = 0
        for (season in 0..MAX_SEASON) {
            val doc = fetchTmdb("/tv/${ref.id}/season/$season") ?: break
            val episodes = episodeLinks(doc, ref.id, season)
            if (episodes.isEmpty()) {
                emptyStreak++
                if (out.isNotEmpty() && emptyStreak >= 2) break
                if (out.isEmpty() && season >= 3) break
                continue
            }
            emptyStreak = 0
            episodes.forEach { (episode, title) ->
                out += ChapterResult(
                    title = title.ifBlank { "Episode $episode" },
                    url = episodeUrl(ref, season, episode),
                    uploaded = null,
                )
            }
            if (out.size >= MAX_EPISODES) break
        }
        return out
    }

    // ── streams ───────────────────────────────────────────────────────────────

    override suspend fun getVideoList(episodeUrl: String): Response<List<VideoSource>> = try {
        val ref = parseRef(episodeUrl)
            ?: return Response.Error("Not a Nuvio episode URL: $episodeUrl", IllegalArgumentException(episodeUrl))
        val args = buildJsonArray {
            add(JsonPrimitive(ref.id))
            add(JsonPrimitive(ref.type))
            add(ref.season?.let { JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull)
            add(ref.episode?.let { JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull)
        }
        val raw = runtime.callNoArgs("__nvDispatch(${jsString(args.toString())})") ?: "[]"
        val array = Json.parseToJsonElement(raw) as? JsonArray ?: JsonArray(emptyList())
        Response.Success(array.mapNotNull { element -> (element as? JsonObject)?.toVideoSource() })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.e(e, "Nuvio streams failed [$name]")
        Response.Error(e.message ?: "Stream resolve failed", e)
    }

    private fun JsonObject.toVideoSource(): VideoSource? {
        val url = (this["url"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: return null
        val quality = listOf("quality", "title", "name")
            .firstNotNullOfOrNull { key -> (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } }
            ?: ""
        val headers = ((this["headers"] as? JsonObject)?.entries?.mapNotNull { (name, value) ->
            (value as? JsonPrimitive)?.contentOrNull?.let { name to it }
        }?.toMap() ?: emptyMap<String, String>())
        val subtitles = ((this["subtitles"] as? JsonArray)?.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val subUrl = (obj["url"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            VideoSubtitle(
                url = subUrl,
                label = (obj["label"] as? JsonPrimitive)?.contentOrNull
                    ?: (obj["name"] as? JsonPrimitive)?.contentOrNull
                    ?: "",
                lang = (obj["lang"] as? JsonPrimitive)?.contentOrNull ?: "",
            )
        } ?: emptyList())
        return VideoSource(url = url, quality = quality, headers = headers, subtitles = subtitles)
    }

    // ── TMDB page helpers ─────────────────────────────────────────────────────

    private suspend fun <T> detail(bookUrl: String, map: (Document) -> T): Response<T> = try {
        val ref = parseRef(bookUrl)
        val doc = ref?.let { fetchTmdb(it.pagePath) }
        Response.Success(map(doc ?: Jsoup.parse("")))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.e(e, "Nuvio details failed [$name]")
        Response.Error(e.message ?: "Book details failed", e)
    }

    private suspend fun fetchTmdb(path: String): Document? = withContext(Dispatchers.IO) {
        runCatching {
            networkClient.call(getRequest("https://www.themoviedb.org$path")).use { response ->
                if (response.code == 404) return@use null
                val body = response.body?.string().orEmpty()
                if (body.isEmpty()) null else Jsoup.parse(body, "https://www.themoviedb.org$path")
            }
        }.onFailure { Timber.d(it, "Nuvio: TMDB fetch %s failed", path) }.getOrNull()
    }

    private data class TmdbRef(
        val type: String,
        val id: String,
        val season: Int?,
        val episode: Int?,
    ) {
        val pagePath: String get() = "/$type/$id"
    }

    private fun parseRef(url: String): TmdbRef? {
        val match = REF_REGEX.matchEntire(url) ?: return null
        val (type, id, season, episode) = match.destructured
        return TmdbRef(
            type = type,
            id = id,
            season = season.toIntOrNull(),
            episode = episode.toIntOrNull(),
        )
    }

    private fun bookUrl(ref: TmdbRef): String = "$baseUrl${ref.type}/${ref.id}"

    private fun episodeUrl(ref: TmdbRef, season: Int, episode: Int): String =
        "${bookUrl(ref)}/$season/$episode"

    private data class MediaCard(
        val type: String,
        val id: String,
        val title: String,
        val poster: String?,
    )

    private fun MediaCard.toBookResult(): BookResult = BookResult(
        title = title,
        url = bookUrl(TmdbRef(type, id, null, null)),
        coverImageUrl = poster.orEmpty(),
    )

    /** TMDB cards carry data-media-type anchors around poster + h2 title. */
    private fun mediaCards(doc: Document): List<MediaCard> {
        val byKey = LinkedHashMap<String, MediaCard>()
        doc.select("a[data-media-type]").forEach { anchor ->
            val type = anchor.attr("data-media-type").lowercase(Locale.ROOT)
            if (type != "movie" && type != "tv") return@forEach
            val href = anchor.attr("href")
            val id = Regex("/$type/(\\d+)").find(href)?.groupValues?.get(1) ?: return@forEach
            val key = "$type/$id"
            if (byKey.containsKey(key)) return@forEach
            val card = anchor.parents().firstOrNull { it.selectFirst("h2") != null } ?: anchor
            val title = card.selectFirst("h2")?.text()?.trim()?.takeIf { it.isNotEmpty() }
                ?: anchor.selectFirst("img")?.attr("alt")?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@forEach
            val poster = card.selectFirst("img.poster")?.absUrl("src")?.takeIf { it.isNotBlank() }
            byKey[key] = MediaCard(type, id, title, poster)
        }
        return byKey.values.toList()
    }

    private fun episodeLinks(doc: Document, tmdbId: String, season: Int): List<Pair<Int, String>> {
        val pattern = Regex("/tv/${Regex.escape(tmdbId)}/season/$season/episode/(\\d+)")
        val byEpisode = sortedMapOf<Int, String>()
        doc.select("a[href]").forEach { anchor ->
            val episode = pattern.find(anchor.attr("href"))?.groupValues?.get(1)?.toIntOrNull()
                ?: return@forEach
            if (byEpisode.containsKey(episode)) return@forEach
            val card = anchor.parents().firstOrNull {
                it.selectFirst("h2") != null || it.selectFirst("h3") != null
            }
            val title = card?.selectFirst("h3, h2")?.text()?.trim().orEmpty()
            byEpisode[episode] = title
        }
        return byEpisode.entries.map { (episode, title) -> episode to title }
    }

    companion object {
        private val REF_REGEX = Regex("^nuvio://[^/]+/(movie|tv)/(\\d+)(?:/(\\d+)/(\\d+))?/?$")
        private const val MAX_SEASON = 30
        private const val MAX_EPISODES = 2000
    }
}
