package my.dreamora.extension_compat.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Parsing third-party repository index files into one [CompatRepoEntry] list.
 *
 * Formats verified against live repositories (2026-11):
 *
 * | Ecosystem | Index | Shape |
 * |---|---|---|
 * | Legado | `bookSource.json` / `.txt` | array of bookSources, array of URLs, or a line-per-URL list |
 * | LNReader | `.dist/plugins.min.json` | `[{id,name,site,lang,version,url,iconUrl}]` |
 * | Usagi | GitHub release assets / jar indexes | dexed `plugin.jar` files (see CompatRepositoryManager) |
 * | Nuvio | `manifest.json` | `{name, scrapers:[{id,name,filename,…}]}` |
 * | CloudStream | `repo.json` | `{name, pluginLists:[{name,url}]}` → nested `.cs3` lists |
 *
 * No network and no Android here: plain text in, models out — which is why every
 * format is covered by the `CompatRepoParsersTest` unit test.
 */
object CompatRepoParsers {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    /** Maximum number of entries a TREE repository may yield. */
    const val TREE_ENTRY_LIMIT = 400

    /** A single bookSource file is never huge; bigger means a collection or junk. */
    private const val MAX_TREE_FILE_BYTES = 4_000_000L

    /** Index file candidates, in preference order. */
    val INDEX_FILE_NAMES = listOf(
        "manifest.json",      // Nuvio provider catalog
        "repo.json",          // CloudStream
        "index.json",         // generic indexes
        "manga_index.json",
        "index.min.json",     // CloudStream nested lists
        "plugins.min.json",   // LNReader
        "plugins.json",
        "bookSource.json",    // Legado collections
        "bookSourceNew.json",
        "booksource.json",
        "sources.json",
        "source.json",
        "sources.txt",
        "bookSource.txt",
        "index.txt",
    )

    /** Files that are certainly not sources (noise picked up by a TREE scan). */
    private val TREE_SKIP = listOf(
        "package.json", "package-lock", "tsconfig", "renovate", "crowdin",
        "i18n", "locales", "/res/", "/build/", "/gradle", ".github/", ".gitlab",
        "node_modules", "readme", "changelog", "license", "icon",
    )

    /** Keys under which a Legado export hides the bookSource array. */
    private val LEGADO_WRAPPER_KEYS = listOf("bookSources", "data", "sources", "list")

    data class ParsedIndex(
        val ecosystem: CompatEcosystem,
        val repoName: String = "",
        val signerFingerprint: String = "",
        val entries: List<CompatRepoEntry> = emptyList(),
        /** CloudStream: the repository only points at nested plugin lists. */
        val nestedIndexUrls: List<String> = emptyList(),
    )

    // ── Format detection ───────────────────────────────────────────────────────

    /**
     * Format from content; the order matters — most specific markers first.
     * null = matches no known index, so the caller tries the next candidate
     * from [INDEX_FILE_NAMES].
     */
    fun sniff(text: String, url: String = ""): CompatEcosystem? {
        val head = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        if (head.isBlank()) return null

        if (!head.startsWith("{") && !head.startsWith("[")) {
            // Not JSON: could be a "one URL per line" subscription (Legado .txt)
            val firstLine = head.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
            return if (firstLine != null && firstLine.startsWith("http")) CompatEcosystem.LEGADO else null
        }

        if (head.contains("\"bookSourceName\"") || head.contains("\"bookSourceUrl\"") ||
            head.contains("\"bookSourceType\"") || head.contains("\"ruleBookInfo\"") ||
            head.contains("\"ruleSearch\"") || head.contains("\"ruleToc\"")
        ) {
            return CompatEcosystem.LEGADO
        }
        if (head.contains("\"pluginLists\"")) return CompatEcosystem.CLOUDSTREAM
        if (head.contains("\"scrapers\"")) return CompatEcosystem.NUVIO
        if ((head.contains("\"jarUrl\"") || head.contains("\"downloadUrl\"")) && head.contains(".jar")) {
            return CompatEcosystem.USAGI
        }
        if (head.contains("\"site\"") && head.contains("\"url\"")) return CompatEcosystem.LNREADER

        // Content is inconclusive — last resort: the file name
        return when {
            url.endsWith("plugins.min.json") || url.endsWith("plugins.json") -> CompatEcosystem.LNREADER
            url.endsWith("manifest.json") -> CompatEcosystem.NUVIO
            url.contains("booksource", ignoreCase = true) -> CompatEcosystem.LEGADO
            else -> null
        }
    }

    /** Detect the format and parse it. null when the format is unknown. */
    fun parse(repoId: String, indexUrl: String, text: String): ParsedIndex? {
        val ecosystem = sniff(text, indexUrl) ?: return null
        return parse(ecosystem, repoId, indexUrl, text)
    }

    fun parse(
        ecosystem: CompatEcosystem,
        repoId: String,
        indexUrl: String,
        text: String,
    ): ParsedIndex = when (ecosystem) {
        // Removed formats: entries in old caches decode but yield nothing.
        CompatEcosystem.TACHIYOMI, CompatEcosystem.ANIYOMI, CompatEcosystem.MANGAYOMI ->
            ParsedIndex(ecosystem)

        CompatEcosystem.LEGADO -> parseLegado(repoId, indexUrl, text)
        CompatEcosystem.LNREADER -> parseLNReader(repoId, indexUrl, text)
        CompatEcosystem.USAGI -> parseUsagi(repoId, indexUrl, text)
        CompatEcosystem.NUVIO -> parseNuvio(repoId, indexUrl, text)
        CompatEcosystem.CLOUDSTREAM -> parseCloudStream(repoId, indexUrl, text)
    }

    // ── Legado ───────────────────────────────────────────────────────────────

    /**
     * A bookSource collection. Shapes seen in live repositories:
     *  - an array of bookSource objects (`entr0pia/MyLegadoSource` → `bookSource.json`);
     *  - a wrapper `{bookSources:[…]}` / `{data:[…]}` (in-app export);
     *  - a single bookSource object;
     *  - an array of URL strings or a line-per-URL `.txt` — then the payload is fetched.
     *
     * Inline objects are never re-encoded: install takes their original text
     * out of the index cache ([extractSourceJson]) so that fields missing from
     * our model are not lost.
     */
    fun parseLegado(repoId: String, indexUrl: String, text: String): ParsedIndex {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ParsedIndex(CompatEcosystem.LEGADO)
        val repoName = decodeName(indexUrl.substringAfterLast('/')).ifBlank { hostOf(indexUrl) }

        // a) line-per-URL list
        if (!trimmed.startsWith("[") && !trimmed.startsWith("{")) {
            val urls = trimmed.lineSequence()
                .map { it.trim() }
                .filter { it.startsWith("http://") || it.startsWith("https://") }
                .distinct()
                .toList()
            return ParsedIndex(
                ecosystem = CompatEcosystem.LEGADO,
                repoName = repoName,
                entries = urls.mapNotNull { legadoUrlEntry(repoId, it) },
            )
        }

        val objects = inlineSources(trimmed)

        // b) array of URL strings
        if (objects.isEmpty()) {
            val urls = trimmed.parseArray()
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                ?.filter { it.startsWith("http") }
                .orEmpty()
            if (urls.isNotEmpty()) {
                return ParsedIndex(
                    ecosystem = CompatEcosystem.LEGADO,
                    repoName = repoName,
                    entries = urls.distinct().mapNotNull { legadoUrlEntry(repoId, it) },
                )
            }
        }

        val entries = objects.mapIndexedNotNull { i, obj ->
            val bookUrl = obj.stringOr("bookSourceUrl").trim()
            val name = obj.stringOr("bookSourceName").trim()
            if (bookUrl.isBlank() && name.isBlank()) return@mapIndexedNotNull null
            // Without search rules a source is useless: Legado fills in defaults itself,
            // but we do not guess — such a source only clutters the list.
            val hasSearch = obj["ruleSearch"].asObject().stringOr("bookList").isNotBlank() ||
                obj.stringOr("searchUrl").isNotBlank() ||
                obj["ruleExplore"].asObject().stringOr("bookList").isNotBlank()
            if (!hasSearch) return@mapIndexedNotNull null
            val group = obj.stringOr("bookSourceGroup")
            val key = bookUrl.ifBlank { "$name#$i" }
            CompatRepoEntry(
                key = key,
                repoId = repoId,
                name = name.ifBlank { hostOf(bookUrl) },
                ecosystem = CompatEcosystem.LEGADO,
                baseUrl = bookUrl.substringBefore("{{").trimEnd('/'),
                inlineKey = key,
                contentType = when (obj.longOf("bookSourceType")) {
                    2L -> "manga"
                    4L -> "video"
                    1L -> "audio"
                    else -> ""
                },
                nsfw = isNsfwGroup(group),
                description = group.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim(),
                payloadKind = CompatPayloadKind.JSON,
                extra = meta(
                    "comment" to obj.stringOr("bookSourceComment").ifBlank { null }?.take(200),
                    "customOrder" to obj.stringOr("customOrder").ifBlank { null },
                    "lastUpdateTime" to obj.stringOr("lastUpdateTime").ifBlank { null },
                ),
            )
        }.distinctByKey(CompatRepoEntry::key)

        return ParsedIndex(
            ecosystem = CompatEcosystem.LEGADO,
            repoName = repoName,
            entries = entries,
        )
    }

    private fun legadoUrlEntry(repoId: String, url: String): CompatRepoEntry? {
        val host = url.removePrefix("https://").removePrefix("http://").substringBefore('/')
        if (host.isBlank()) return null
        return CompatRepoEntry(
            key = url,
            repoId = repoId,
            name = decodeName(url.substringAfterLast('/').substringBeforeLast('.')).ifBlank { host },
            ecosystem = CompatEcosystem.LEGADO,
            baseUrl = "https://$host",
            payloadUrl = url,
            payloadKind = CompatPayloadKind.fromUrlOrName(url),
            description = host,
        )
    }

    /** bookSource objects inlined in the index (array, wrapper or single object). */
    private fun inlineSources(trimmed: String): List<JsonObject> {
        if (trimmed.startsWith("[")) return trimmed.parseArray().orEmpty().filterIsInstance<JsonObject>()
        val root = trimmed.parseObject() ?: return emptyList()
        for (key in LEGADO_WRAPPER_KEYS) {
            val arr = root.arrayOfObjects(key)
            if (arr.isNotEmpty()) return arr
        }
        return if (root.stringOr("bookSourceName").isNotBlank() ||
            root.stringOr("bookSourceUrl").isNotBlank()
        ) listOf(root) else emptyList()
    }

    private fun isNsfwGroup(group: String): Boolean {
        val g = group.lowercase()
        return listOf("18+", "r18", "nsfw", "成人", "里番", "禁漫").any { g.contains(it) }
    }

    /**
     * The original JSON of one bookSource, taken from the cached index text by
     * [CompatRepoEntry.inlineKey] (bookSourceUrl, less often bookSourceName).
     */
    fun extractSourceJson(indexText: String, key: String): String? {
        val trimmed = indexText.trim()
        if (trimmed.isEmpty() || key.isBlank()) return null
        val elements = topLevelArrayElements(trimmed)
            ?: return trimmed.takeIf { it.startsWith("{") && it.matchesLegadoKey(key) }
        for (slice in elements) {
            if (slice.trim().matchesLegadoKey(key)) return slice.trim()
        }
        return null
    }

    /** Text of the bookSource object whose bookSourceUrl/bookSourceName == [key]. */
    private fun String.matchesLegadoKey(key: String): Boolean {
        val obj = runCatching { trim().parseObject() }.getOrNull() ?: return false
        return obj.stringOr("bookSourceUrl").trim() == key ||
            obj.stringOr("bookSourceName").trim() == key
    }

    // ── LNReader ─────────────────────────────────────────────────────────────

    /** `[{"id":"azora","name":"…","site":"https://…","lang":"en","version":"2.4.1","url":"…/x.js","iconUrl":"…"}]` */
    fun parseLNReader(repoId: String, indexUrl: String, text: String): ParsedIndex {
        val array = text.trim().parseArray() ?: return ParsedIndex(CompatEcosystem.LNREADER)
        val entries = array.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.stringOr("id")
            val name = obj.stringOr("name")
            if (id.isBlank() && name.isBlank()) return@mapNotNull null
            val codeUrl = obj.stringOr("url", "sourceUrl", "codeUrl")
            CompatRepoEntry(
                key = id.ifBlank { name },
                repoId = repoId,
                name = name.ifBlank { id },
                ecosystem = CompatEcosystem.LNREADER,
                version = obj.stringOr("version"),
                versionCode = obj.longOf("versionCode") ?: 0L,
                language = obj.languagesOr("lang", "language"),
                baseUrl = obj.stringOr("site", "source").trimEnd('/'),
                payloadUrl = absolutize(indexUrl, codeUrl),
                iconUrl = obj.stringOr("iconUrl", "icon").ifBlank { null },
                contentType = if (obj.boolOr("isManga")) "manga" else "",
                nsfw = obj.boolOr("nsfw") || obj.boolOr("contentWarning"),
                description = obj.stringOr("description"),
                payloadKind = CompatPayloadKind.JS,
            )
        }.distinctByKey(CompatRepoEntry::key)
        return ParsedIndex(
            ecosystem = CompatEcosystem.LNREADER,
            repoName = indexUrl.substringAfterLast('/').ifBlank { hostOf(indexUrl) },
            entries = entries,
        )
    }

    // ── Usagi / Kotatsu (Tsuki plugin jars) ───────────────────────────────────

    /**
     * A jar index: an array, or `{plugins|extensions:[…]}`, whose rows point at
     * dexed plugin jars via `url`/`downloadUrl`/`jarUrl`. The usual Usagi
     * distribution (GitHub release assets) is handled in CompatRepositoryManager;
     * this covers plain hosted indexes. One row = one jar = one or more sources.
     */
    fun parseUsagi(repoId: String, indexUrl: String, text: String): ParsedIndex {
        val trimmed = text.trim()
        val objects: List<JsonObject> = if (trimmed.startsWith("[")) {
            trimmed.parseArray().orEmpty().filterIsInstance<JsonObject>()
        } else {
            val root = trimmed.parseObject()
            root.arrayOfObjects("plugins")
                .ifEmpty { root.arrayOfObjects("extensions") }
                .ifEmpty { root.arrayOfObjects("sources") }
        }
        val entries = objects.mapNotNull { obj ->
            val jarUrl = absolutize(
                indexUrl,
                obj.stringOr("jarUrl", "downloadUrl", "url", "sourceUrl"),
            )
            if (!jarUrl.substringBefore('?').endsWith(".jar", ignoreCase = true)) return@mapNotNull null
            val fallbackName = jarUrl.substringAfterLast('/').substringBeforeLast('.')
            val name = obj.stringOr("name", "title").ifBlank { fallbackName }
            val declaredType = obj.stringOr("contentType", "type").lowercase()
            CompatRepoEntry(
                key = obj.stringOr("id", "key").ifBlank { fallbackName.ifBlank { name } },
                repoId = repoId,
                name = name,
                ecosystem = CompatEcosystem.USAGI,
                version = obj.stringOr("version", "versionName", "tag"),
                language = obj.languagesOr("lang", "language"),
                baseUrl = obj.stringOr("baseUrl", "site", "homeUrl").trimEnd('/'),
                payloadUrl = jarUrl,
                iconUrl = obj.stringOr("iconUrl", "icon", "logo").ifBlank { null },
                contentType = if (declaredType == "video") "video" else "manga",
                nsfw = obj.boolOr("nsfw"),
                description = obj.stringOr("description"),
                payloadKind = CompatPayloadKind.JAR,
            )
        }.distinctByKey(CompatRepoEntry::key)
        return ParsedIndex(
            ecosystem = CompatEcosystem.USAGI,
            repoName = indexUrl.substringAfterLast('/').ifBlank { hostOf(indexUrl) },
            entries = entries,
        )
    }

    // ── Nuvio ─────────────────────────────────────────────────────────────────

    /**
     * Nuvio provider catalog: `{name, version, scrapers:[{id,name,version,
     * filename,supportedTypes,formats,logo,contentLanguage,…}]}`. One row = one
     * JS provider file; installing downloads it into the Nuvio runtime.
     */
    fun parseNuvio(repoId: String, indexUrl: String, text: String): ParsedIndex {
        val root = text.trim().parseObject() ?: return ParsedIndex(CompatEcosystem.NUVIO)
        val scrapers = root.arrayOfObjects("scrapers")
        val entries = scrapers.mapNotNull { obj ->
            val id = obj.stringOr("id", "key")
            val name = obj.stringOr("name", "title")
            val filename = obj.stringOr("filename", "url", "file")
            if (id.isBlank() && name.isBlank() && filename.isBlank()) return@mapNotNull null
            val types = (obj["supportedTypes"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                .orEmpty()
            val formats = (obj["formats"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                .orEmpty()
            CompatRepoEntry(
                key = id.ifBlank { name.ifBlank { filename.substringAfterLast('/') } },
                repoId = repoId,
                name = name.ifBlank { id },
                ecosystem = CompatEcosystem.NUVIO,
                version = obj.stringOr("version"),
                language = obj.languagesOr("contentLanguage", "lang", "language"),
                payloadUrl = absolutize(indexUrl, filename),
                iconUrl = obj.stringOr("logo", "iconUrl", "icon").ifBlank { null },
                contentType = "video",
                description = obj.stringOr("description"),
                payloadKind = CompatPayloadKind.JS,
                extra = meta(
                    "supportedTypes" to types.joinToString(",").ifBlank { null },
                    "formats" to formats.joinToString(",").ifBlank { null },
                    "author" to obj.stringOr("author").ifBlank { null },
                ),
            )
        }.distinctByKey(CompatRepoEntry::key)
        return ParsedIndex(
            ecosystem = CompatEcosystem.NUVIO,
            repoName = root.stringOr("name").ifBlank { hostOf(indexUrl) },
            entries = entries,
        )
    }

    // ── CloudStream ──────────────────────────────────────────────────────────

    /**
     * `repo.json` = `{"name":"…","pluginLists":[{"name":"v1.0","url":"…/index.min.json"}]}`.
     * Nested lists are returned as [ParsedIndex.nestedIndexUrls] — the manager
     * [CompatRepositoryManager] loads them (one extra request per repository).
     */
    fun parseCloudStream(repoId: String, indexUrl: String, text: String): ParsedIndex {
        val trimmed = text.trim()
        if (trimmed.startsWith("{")) {
            val root = trimmed.parseObject()
            val lists = root.arrayOfObjects("pluginLists")
            if (lists.isNotEmpty()) {
                return ParsedIndex(
                    ecosystem = CompatEcosystem.CLOUDSTREAM,
                    repoName = root.stringOr("name").ifBlank { hostOf(indexUrl) },
                    nestedIndexUrls = lists.map { absolutize(indexUrl, it.stringOr("url")) }
                        .filter { it.isNotBlank() }
                        .distinct(),
                )
            }
        }
        return ParsedIndex(
            ecosystem = CompatEcosystem.CLOUDSTREAM,
            repoName = hostOf(indexUrl),
            entries = parseCloudStreamList(repoId, indexUrl, text),
        )
    }

    /** An already expanded plugin list: `[{name,version,url,iconUrl,description,authors[]}]`. */
    fun parseCloudStreamList(repoId: String, indexUrl: String, text: String): List<CompatRepoEntry> {
        val trimmed = text.trim()
        val array: List<JsonElement> = if (trimmed.startsWith("[")) {
            trimmed.parseArray().orEmpty()
        } else {
            trimmed.parseObject().arrayOfObjects("plugins")
        }
        return array.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val name = obj.stringOr("name")
            val url = absolutize(indexUrl, obj.stringOr("url", "apkUrl"))
            if (name.isBlank() && url.isBlank()) return@mapNotNull null
            val authors = obj["authors"] as? JsonArray
            CompatRepoEntry(
                key = obj.stringOr("pkg").ifBlank { url.ifBlank { name } },
                repoId = repoId,
                name = name.ifBlank { hostOf(url) },
                ecosystem = CompatEcosystem.CLOUDSTREAM,
                version = obj.stringOr("version", "versionName"),
                versionCode = obj.longOf("versionCode") ?: 0L,
                language = obj.languagesOr("language", "lang"),
                payloadUrl = url,
                iconUrl = obj.stringOr("iconUrl").ifBlank { null },
                contentType = "video",
                nsfw = obj.boolOr("nsfw"),
                description = authors
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    .orEmpty()
                    .joinToString(", ")
                    .ifBlank { obj.stringOr("description") },
                payloadKind = CompatPayloadKind.fromUrlOrName(url.ifBlank { "plugin.cs3" }),
            )
        }.distinctByKey(CompatRepoEntry::key)
    }

    // ── TREE: a repository with no index, sources as separate files ────────────

    data class TreeFile(val path: String, val size: Long = 0)

    /**
     * `jiwangyihao/source-j-legado` keeps every bookSource in its own file
     * (`bilinovel.json`, `masiro.json`, …), there is no index file — so the file
     * itself is the source and its payload is downloaded from the raw URL.
     */
    fun parseTree(
        repoId: String,
        rawBase: String,
        files: List<TreeFile>,
        ecosystem: CompatEcosystem?,
    ): List<CompatRepoEntry> {
        val base = rawBase.trimEnd('/')
        return files.asSequence()
            .filter { it.size in 1..MAX_TREE_FILE_BYTES }
            .filter { !isTreeJunk(it.path) }
            .mapNotNull { file ->
                val kind = when (file.path.substringAfterLast('.', "").lowercase()) {
                    "json" -> CompatPayloadKind.JSON
                    "js" -> CompatPayloadKind.JS
                    "jar" -> CompatPayloadKind.JAR
                    else -> return@mapNotNull null
                }
                val eco = when {
                    kind == CompatPayloadKind.JAR -> CompatEcosystem.USAGI
                    ecosystem != null -> ecosystem
                    kind == CompatPayloadKind.JS -> CompatEcosystem.LNREADER
                    else -> CompatEcosystem.LEGADO
                }
                CompatRepoEntry(
                    key = file.path,
                    repoId = repoId,
                    name = decodeName(
                    file.path.substringAfterLast('/').substringBeforeLast('.')
                )
                    .replace('-', ' ')
                    .replace('_', ' ')
                    .ifBlank { file.path },
                    ecosystem = eco,
                    payloadUrl = "$base/${file.path.trimStart('/')}",
                    payloadKind = kind,
                    size = file.size,
                )
            }
            .sortedBy { it.key }
            .take(TREE_ENTRY_LIMIT)
            .toList()
    }

    private fun isTreeJunk(path: String): Boolean {
        val p = path.lowercase()
        if (TREE_SKIP.any { p.contains(it) }) return true
        // The index was already looked for separately — a tree scan skips it
        return INDEX_FILE_NAMES.any { p.endsWith(it) }
    }

    // ── Utilities ──────────────────────────────────────────────────────────────

    /** `https://host/dir/index.json` + `x.apk` → `https://host/dir/x.apk`. */
    fun absolutize(indexUrl: String, relative: String): String {
        val rel = relative.trim()
        if (rel.isEmpty()) return ""
        if (rel.startsWith("http://") || rel.startsWith("https://")) return rel
        if (rel.startsWith("//")) return "https:$rel"
        val scheme = indexUrl.substringBefore("://", "")
        val host = indexUrl.substringAfter("://", "").substringBefore('/')
        if (scheme.isEmpty() || host.isEmpty()) return rel
        if (rel.startsWith("/")) return "$scheme://$host$rel"
        val dir = indexUrl.substringBeforeLast('/', "")
        return if (dir.isBlank() || !dir.contains("://")) {
            "$scheme://$host/$rel"
        } else {
            "$dir/$rel"
        }
    }

    /** What a downloaded bookSource payload says about itself. */
    data class LegadoPayloadMeta(
        val name: String,
        val baseUrl: String,
        val contentType: String,
    )

    /**
     * The self-description of a Legado payload, used to name an installed record.
     *
     * A repository that keeps one source per file has no source name in its listing at all —
     * `bilinovel.json` is a filename, and the real name is the `bookSourceName` inside the
     * file. Only a payload holding exactly one bookSource is described this way: a collection
     * gets its sources' own names when they load, and inventing one name for the record would
     * be a guess about a set of sources.
     */
    fun legadoPayloadMeta(text: String): LegadoPayloadMeta? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_TREE_FILE_BYTES) return null
        val objects = when {
            trimmed.startsWith("[") -> trimmed.parseArray().orEmpty().filterIsInstance<JsonObject>()
            trimmed.startsWith("{") -> inlineSources(trimmed)
            else -> return null
        }
        if (objects.size != 1) return null
        val obj = objects.single()
        val name = obj.stringOr("bookSourceName").trim()
        if (name.isBlank()) return null
        return LegadoPayloadMeta(
            name = name,
            baseUrl = obj.stringOr("bookSourceUrl").trim().substringBefore("{{").trimEnd('/'),
            contentType = when (obj.longOf("bookSourceType")) {
                2L -> "manga"
                4L -> "video"
                1L -> "audio"
                else -> ""
            },
        )
    }

    private fun List<JsonObject>.sourceNames(): String =
        mapNotNull { it.stringOr("name", "language", "lang").ifBlank { null } }
            .distinct()
            .joinToString(", ")
            .take(200)

    private fun hostOf(url: String): String =
        url.removePrefix("https://").removePrefix("http://").substringBefore('/')

    /**
     * A name taken out of a repository listing. GitHub's tree API percent-encodes non-ASCII
     * paths, so a Chinese bookSource file arrives as `%E7%AC%94%E9%98%81%E5%AD%97.json` and
     * the UI shows escape sequences where a name belongs. Best-effort: a malformed escape
     * keeps the raw text instead of dropping the entry with it.
     */
    internal fun decodeName(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.contains('%')) return trimmed
        return runCatching {
            java.net.URLDecoder.decode(trimmed.replace("+", "%2B"), "UTF-8")
        }.getOrDefault(trimmed)
    }

    private fun String.parseObject(): JsonObject? =
        runCatching { json.parseToJsonElement(this) as? JsonObject }.getOrNull()

    private fun String.parseArray(): List<JsonElement>? =
        runCatching { (json.parseToJsonElement(this) as? JsonArray)?.toList() }.getOrNull()

    private fun JsonElement?.asObject(): JsonObject? = this as? JsonObject

    private fun JsonObject?.arrayOfObjects(key: String): List<JsonObject> =
        ((this?.get(key)) as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()

    /**
     * Value of the first non-empty field. Strings, numbers and booleans are all
     * converted to text: repositories write `"version": 26` and `"version": "26"`
     * in different indexes, and we only need the text.
     */
    private fun JsonObject?.stringOr(vararg keys: String): String {
        val self = this ?: return ""
        for (k in keys) {
            val v = (self[k] as? JsonPrimitive)?.contentOrNull?.trim()
            if (!v.isNullOrEmpty()) return v
        }
        return ""
    }

    /** Reads a language field that may be a single string ("en") or an array (["en","es"]).
     * Returns comma-separated codes (e.g. "en,es") for downstream consumers. */
    private fun JsonObject?.languagesOr(vararg keys: String): String {
        val self = this ?: return ""
        for (k in keys) {
            val v = self[k] ?: continue
            when (v) {
                is JsonPrimitive -> {
                    val s = v.contentOrNull?.trim()
                    if (!s.isNullOrEmpty()) return s
                }
                is JsonArray -> {
                    val codes = v.mapNotNull {
                        (it as? JsonPrimitive)?.contentOrNull?.trim()
                    }.filter { it.isNotEmpty() }
                    if (codes.isNotEmpty()) return codes.joinToString(",")
                }
                else -> Unit // objects and null are not language values
            }
        }
        return ""
    }

    private fun JsonObject?.longOf(vararg keys: String): Long? {
        val self = this ?: return null
        for (k in keys) {
            val p = self[k] as? JsonPrimitive ?: continue
            p.longOrNull?.let { return it }
            p.contentOrNull?.trim()?.toLongOrNull()?.let { return it }
        }
        return null
    }

    private fun JsonObject?.boolOr(key: String): Boolean {
        val p = this?.get(key) as? JsonPrimitive ?: return false
        p.booleanOrNull?.let { return it }
        return when (p.contentOrNull?.trim()?.lowercase()) {
            "true", "1", "yes" -> true
            else -> false
        }
    }
}

/** Helper for `extra`: null/empty values never enter the map. */
internal fun meta(vararg pairs: Pair<String, String?>): Map<String, String> =
    pairs.mapNotNull { (k, v) -> if (v.isNullOrBlank()) null else k to v }.toMap()

/** Drop duplicate keys, keeping the original order. */
internal fun <T> List<T>.distinctByKey(selector: (T) -> String): List<T> {
    val seen = HashSet<String>(size)
    val out = ArrayList<T>(size)
    for (item in this) {
        if (seen.add(selector(item))) out += item
    }
    return out
}

/**
 * Top-level JSON array → substrings of its elements. The scan respects quotes and
 * nesting so that one bookSource can be cut out verbatim.
 *
 * For a wrapper object we look for the first array under one of the
 * `bookSources`/`data`/`sources`/`list` keys. null when there is no array.
 */
internal fun topLevelArrayElements(text: String): List<String>? {
    val trimmed = text.trim()
    val openBracket = when {
        trimmed.startsWith("[") -> 0
        trimmed.startsWith("{") -> {
            val keyIdx = listOf("bookSources", "data", "sources", "list")
                .mapNotNull { trimmed.indexOf("\"$it\"") }
                .minOrNull()
                ?: return null
            trimmed.indexOf('[', keyIdx).takeIf { it >= 0 } ?: return null
        }

        else -> return null
    }
    return splitArrayElements(trimmed, openBracket)
}

private fun splitArrayElements(text: String, openBracket: Int): List<String>? {
    val out = ArrayList<String>()
    var depth = 0
    var inString = false
    var escaped = false
    var elemStart = -1
    var i = openBracket
    while (i < text.length) {
        val c = text[i]
        if (inString) {
            when {
                escaped -> escaped = false
                c == '\\' -> escaped = true
                c == '"' -> inString = false
            }
            i++
            continue
        }
        if (depth >= 1 && elemStart < 0 && !c.isWhitespace() && c != ',' && c != ']' && c != '}') {
            elemStart = i
        }
        when (c) {
            '"' -> inString = true
            '[', '{' -> depth++
            ']', '}' -> {
                depth--
                if (depth <= 0) {
                    if (c == ']' && elemStart >= 0 && elemStart < i) out += text.substring(elemStart, i)
                    return out.ifEmpty { null }
                }
            }

            ',' -> if (depth == 1 && elemStart >= 0) {
                out += text.substring(elemStart, i)
                elemStart = -1
            }
        }
        i++
    }
    return out.ifEmpty { null }
}
