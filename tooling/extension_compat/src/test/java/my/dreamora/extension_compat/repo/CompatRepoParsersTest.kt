package my.dreamora.extension_compat.repo

import my.dreamora.extension_compat.core.CompatEcosystem
import my.dreamora.extension_compat.core.CompatPayloadKind
import my.dreamora.extension_compat.core.CompatRepoParsers
import my.dreamora.extension_compat.core.CompatRepoEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Index parsers are tested against live formats: Legado collections and
 * subscription lists, LNReader, Usagi jar indexes, Nuvio manifests, CloudStream.
 */
class CompatRepoParsersTest {

    private val repoId = "test-repo"

    // ── Usagi / Nuvio ────────────────────────────────────────────────────────

    @Test
    fun `usagi jar index yields jar entries`() {
        val index = """
[
  { "id": "mangadex", "name": "MangaDex", "version": "1.2.0", "downloadUrl": "https://github.com/o/r/releases/download/v1/mangadex.jar", "lang": "en" },
  { "id": "notes", "name": "Not a jar", "url": "https://o/readme.txt" }
]
        """.trimIndent()
        assertEquals(CompatEcosystem.USAGI, CompatRepoParsers.sniff(index))
        val parsed = CompatRepoParsers.parseUsagi(repoId, "https://host/index.json", index)
        assertEquals(CompatEcosystem.USAGI, parsed.ecosystem)
        val entry = parsed.entries.single()
        assertEquals("mangadex", entry.key)
        assertEquals("MangaDex", entry.name)
        assertEquals("1.2.0", entry.version)
        assertEquals("manga", entry.contentType)
        assertEquals(CompatPayloadKind.JAR, entry.payloadKind)
        assertTrue(entry.payloadUrl.endsWith("mangadex.jar"))
    }

    @Test
    fun `nuvio manifest yields provider entries`() {
        val manifest = """
{
  "name": "Yoru's Repo",
  "version": "1.0.0",
  "scrapers": [
    {
      "id": "uhdmovies",
      "name": "UHDMovies",
      "description": "Multiple resolution",
      "version": "1.2.0",
      "supportedTypes": ["movie", "tv"],
      "filename": "providers/uhdmovies.js",
      "logo": "https://x/logo.png",
      "contentLanguage": ["en"],
      "formats": ["mkv", "mp4"]
    }
  ]
}
        """.trimIndent()
        assertEquals(CompatEcosystem.NUVIO, CompatRepoParsers.sniff(manifest))
        val parsed = CompatRepoParsers.parseNuvio(repoId, "https://raw.githubusercontent.com/o/r/main/manifest.json", manifest)
        assertEquals("Yoru's Repo", parsed.repoName)
        val entry = parsed.entries.single()
        assertEquals("uhdmovies", entry.key)
        assertEquals("UHDMovies", entry.name)
        assertEquals("video", entry.contentType)
        assertEquals(CompatPayloadKind.JS, entry.payloadKind)
        assertEquals("https://raw.githubusercontent.com/o/r/main/providers/uhdmovies.js", entry.payloadUrl)
        assertEquals("movie,tv", entry.extra["supportedTypes"])
        assertEquals("mkv,mp4", entry.extra["formats"])
    }

    // ── Legado ───────────────────────────────────────────────────────────────

    private val legadoCollection = """
[
  {
    "bookSourceName": "First Novel",
    "bookSourceUrl": "https://novel-one.example",
    "bookSourceGroup": "Novel\n自用",
    "bookSourceType": 0,
    "customOrder": 3,
    "searchUrl": "/search.php?keyword={{key}}&page={{page}}",
    "ruleSearch": { "bookList": ".result-item", "bookName": ".title@text" },
    "ruleBookInfo": { "name": "[property=bookName]" },
    "ruleToc": { "chapterList": "#chapterList a" },
    "lastUpdateTime": 1710000000000
  },
  {
    "bookSourceName": "Manga Two",
    "bookSourceUrl": "https://manga-two.example",
    "bookSourceGroup": "18+ 漫画",
    "bookSourceType": 2,
    "ruleSearch": { "bookList": ".box1", "bookUrl": ".box2 a@href" }
  },
  {
    "bookSourceName": "Broken Without Rules",
    "bookSourceUrl": "https://broken.example"
  },
  {
    "bookSourceName": "Broken Without Rules 2",
    "bookSourceUrl": "https://broken2.example",
    "ruleSearch": { "bookList": "" }
  }
]
    """.trimIndent()

    @Test
    fun `legado collection keeps only usable sources and maps content type`() {
        assertEquals(CompatEcosystem.LEGADO, CompatRepoParsers.sniff(legadoCollection))
        val parsed = CompatRepoParsers.parseLegado(repoId, "https://host/bookSource.json", legadoCollection)
        assertEquals(2, parsed.entries.size)

        val novel = parsed.entries.first { it.key == "https://novel-one.example" }
        assertEquals("First Novel", novel.name)
        assertEquals("https://novel-one.example", novel.baseUrl)
        assertEquals("", novel.contentType)
        assertFalse(novel.nsfw)
        assertEquals("https://novel-one.example", novel.inlineKey)
        assertEquals("3", novel.extra["customOrder"])

        val manga = parsed.entries.first { it.key == "https://manga-two.example" }
        assertEquals("manga", manga.contentType)
        assertTrue("an 18+ group marks the entry nsfw", manga.nsfw)
    }

    @Test
    fun `legado inline payload keeps fields our model does not know`() {
        val raw = CompatRepoParsers.extractSourceJson(legadoCollection, "https://novel-one.example")
        assertNotNull(raw)
        assertTrue(raw!!.contains("customOrder"))
        assertTrue(raw.contains("lastUpdateTime"))
        assertTrue(raw.contains("ruleBookInfo"))
        // The neighbouring object must not leak in
        assertFalse(raw.contains("manga-two"))
        assertNull(CompatRepoParsers.extractSourceJson(legadoCollection, "https://nope.example"))
    }

    @Test
    fun `legado wrapped export form is supported`() {
        val wrapped = """
{
  "manifestVersion": 1,
  "bookSources": [
    {
      "bookSourceName": "Wrapped One",
      "bookSourceUrl": "https://wrapped.example",
      "searchUrl": "/s/{{key}}",
      "ruleSearch": { "bookList": ".a" }
    }
  ]
}
        """.trimIndent()
        val parsed = CompatRepoParsers.parseLegado(repoId, "https://host/export.json", wrapped)
        assertEquals(1, parsed.entries.size)
        assertEquals("Wrapped One", parsed.entries.first().name)
        assertNotNull(CompatRepoParsers.extractSourceJson(wrapped, "https://wrapped.example"))
    }

    @Test
    fun `legado single source file yields one entry`() {
        val single = """
{
  "bookSourceName": "Solo",
  "bookSourceUrl": "https://solo.example",
  "searchUrl": "/q/{{key}}",
  "ruleSearch": { "bookList": ".li" }
}
        """.trimIndent()
        val parsed = CompatRepoParsers.parseLegado(repoId, "https://host/solo.json", single)
        assertEquals(1, parsed.entries.size)
        assertEquals("https://solo.example", parsed.entries.first().key)
    }

    @Test
    fun `legado url list forms produce downloadable entries`() {
        val asJsonArray = """
[
  "https://alpha.example/bookSource.json",
  "https://beta.example/source.json"
]
        """.trimIndent()
        val fromArray = CompatRepoParsers.parseLegado(repoId, "https://host/list.json", asJsonArray)
        assertEquals(2, fromArray.entries.size)
        assertEquals("https://alpha.example/bookSource.json", fromArray.entries.first().payloadUrl)
        assertEquals(CompatPayloadKind.JSON, fromArray.entries.first().payloadKind)

        val asText = """
            https://gamma.example/books.json
            # a comment line, must be ignored
            https://delta.example/books.json
        """.trimIndent()
        val fromText = CompatRepoParsers.parseLegado(repoId, "https://host/sources.txt", asText)
        assertEquals(2, fromText.entries.size)
        assertEquals("https://gamma.example", fromText.entries.first().baseUrl)
    }

    // ── LNReader ─────────────────────────────────────────────────────────────

    @Test
    fun `lnreader plugins index maps site and code url`() {
        val index = """
[
  {
    "id": "arnovel",
    "name": "ArNovel",
    "site": "https://ar-no.com/",
    "lang": "العربية",
    "version": "2.4.1",
    "url": "https://raw.githubusercontent.com/lnreader/lnreader-plugins/plugins/v3.0.0/.js/src/plugins/arabic/ArNovel[madara].js",
    "iconUrl": "https://raw.githubusercontent.com/lnreader/lnreader-plugins/main/public/icon.png"
  },
  { "id": "mangaline", "name": "MangaLine", "site": "https://mangaline.example", "lang": "en", "version": "1.0.0", "url": "https://cdn.example/MangaLine.js", "isManga": true }
]
        """.trimIndent()
        assertEquals(CompatEcosystem.LNREADER, CompatRepoParsers.sniff(index, "https://host/plugins.min.json"))
        val parsed = CompatRepoParsers.parseLNReader(repoId, "https://host/.dist/plugins.min.json", index)
        assertEquals(2, parsed.entries.size)
        val ar = parsed.entries.first { it.key == "arnovel" }
        assertEquals("ArNovel", ar.name)
        assertEquals("https://ar-no.com", ar.baseUrl)
        assertEquals(CompatPayloadKind.JS, ar.payloadKind)
        assertEquals("2.4.1", ar.version)
        assertNotNull(ar.iconUrl)
        assertEquals("manga", parsed.entries.first { it.key == "mangaline" }.contentType)
    }

    // ── CloudStream ──────────────────────────────────────────────────────────

    @Test
    fun `cloudstream repo json exposes nested plugin lists`() {
        val repo = """
{
  "name": "CloudStream Community",
  "status": 0,
  "pluginLists": [
    { "name": "v1.0", "url": "https://raw.githubusercontent.com/repo/plugins/main/index.min.json" },
    { "name": "v0.4", "url": "https://raw.githubusercontent.com/repo/plugins/legacy/index.min.json" }
  ]
}
        """.trimIndent()
        assertEquals(CompatEcosystem.CLOUDSTREAM, CompatRepoParsers.sniff(repo))
        val parsed = CompatRepoParsers.parseCloudStream(repoId, "https://host/repo.json", repo)
        assertEquals("CloudStream Community", parsed.repoName)
        assertEquals(2, parsed.nestedIndexUrls.size)
        assertTrue(parsed.nestedIndexUrls.first().endsWith("index.min.json"))
        assertTrue(parsed.entries.isEmpty())
    }

    @Test
    fun `cloudstream plugin list yields cs3 payloads`() {
        val list = """
[
  { "name": "Animes", "version": "26", "url": "https://host/releases/Animes.cs3", "iconUrl": null, "description": "Anime provider", "authors": ["someone"] }
]
        """.trimIndent()
        val entries = CompatRepoParsers.parseCloudStreamList(repoId, "https://host/index.min.json", list)
        val entry = entries.single()
        assertEquals("Animes", entry.name)
        assertEquals(CompatPayloadKind.CS3, entry.payloadKind)
        assertEquals("video", entry.contentType)
        assertEquals("someone", entry.description)
    }

    // ── TREE scan ───────────────────────────────────────────────────────────────

    @Test
    fun `tree scan turns json files into legado entries and skips junk`() {
        val files = listOf(
            CompatRepoParsers.TreeFile("bilinovel.json", 54_411),
            CompatRepoParsers.TreeFile("masiro.json", 7_686),
            CompatRepoParsers.TreeFile("README.md", 14_455),
            CompatRepoParsers.TreeFile("package.json", 900),
            CompatRepoParsers.TreeFile("utils/icon.png", 12),
            CompatRepoParsers.TreeFile("huge.json", 90_000_000),
        )
        val entries = CompatRepoParsers.parseTree(
            repoId = repoId,
            rawBase = "https://raw.githubusercontent.com/o/r/main",
            files = files,
            ecosystem = null,
        )
        assertEquals(2, entries.size)
        val first = entries.first()
        assertEquals("bilinovel.json", first.key)
        assertEquals("bilinovel", first.name)
        assertEquals(CompatEcosystem.LEGADO, first.ecosystem)
        assertEquals(
            "https://raw.githubusercontent.com/o/r/main/bilinovel.json",
            first.payloadUrl,
        )
    }

    @Test
    fun `tree scan is capped so a giant repo cannot explode the list`() {
        val files = (1..3000).map { CompatRepoParsers.TreeFile("src/s$it.json", 1_000) }
        val entries = CompatRepoParsers.parseTree(repoId, "https://raw/x/y/main", files, CompatEcosystem.LEGADO)
        assertEquals(CompatRepoParsers.TREE_ENTRY_LIMIT, entries.size)
    }

    // ── utilities ───────────────────────────────────────────────────────────────

    @Test
    fun `absolutize handles relative, root-relative and protocol relative urls`() {
        val index = "https://host/dir/sub/index.min.json"
        assertEquals("https://host/dir/sub/x.apk", CompatRepoParsers.absolutize(index, "x.apk"))
        assertEquals("https://host/top/x.apk", CompatRepoParsers.absolutize(index, "/top/x.apk"))
        assertEquals("https://cdn/x.apk", CompatRepoParsers.absolutize(index, "//cdn/x.apk"))
        assertEquals("http://other/x", CompatRepoParsers.absolutize(index, "http://other/x"))
        assertEquals("", CompatRepoParsers.absolutize(index, "  "))
    }

    @Test
    fun `sniff returns null for unrelated json`() {
        assertNull(CompatRepoParsers.sniff("""{"a":1,"b":[1,2]}"""))
        assertNull(CompatRepoParsers.sniff("not json at all", "https://host/x.txt"))
        assertNull(CompatRepoParsers.sniff(""))
    }

    @Test
    fun `sniff falls back to file name when content is ambiguous`() {
        val body = """[{"name":"weird","url":"https://x/y.json","id":"q"}]"""
        assertEquals(CompatEcosystem.LNREADER, CompatRepoParsers.sniff(body, "https://host/plugins.min.json"))
        assertNull(CompatRepoParsers.sniff(body, "https://host/novel_index.json"))
    }

    private fun List<CompatRepoEntry>.keySet(): Set<String> = mapTo(HashSet()) { it.key }

    @Test
    fun `duplicate keys collapse to one entry`() {
        val duplicated = """
[
  { "bookSourceName": "Dup", "bookSourceUrl": "https://dup.example", "searchUrl": "/s/{{key}}", "ruleSearch": { "bookList": ".a" } },
  { "bookSourceName": "Dup again", "bookSourceUrl": "https://dup.example", "searchUrl": "/s2/{{key}}", "ruleSearch": { "bookList": ".b" } }
]
        """.trimIndent()
        val parsed = CompatRepoParsers.parseLegado(repoId, "https://host/bookSource.json", duplicated)
        assertEquals(1, parsed.entries.size)
        assertEquals(setOf("https://dup.example"), parsed.entries.keySet())
    }

    // ── Legado names ───────────────────────────────────────────────────────────

    // Fixtures encoded with urllib.parse.quote("笔趣阁") — not by hand.
    @Test
    fun `tree file names are percent decoded so non ascii sources stay readable`() {
        // GitHub's tree API escapes anything outside ASCII, and most Legado repositories
        // name their files after the Chinese source they describe.
        val files = listOf(
            CompatRepoParsers.TreeFile("%E7%AC%94%E8%B6%A3%E9%98%81.json", 12_000),
            CompatRepoParsers.TreeFile("sub/%E5%A4%A7%E9%91%AB%E5%86%B0%E7%AE%B1.json", 9_000),
        )
        val entries = CompatRepoParsers.parseTree(
            repoId = repoId,
            rawBase = "https://raw.githubusercontent.com/o/r/main",
            files = files,
            ecosystem = null,
        )
        assertEquals(2, entries.size)
        assertEquals("笔趣阁", entries.minBy { it.key }.name)
        assertFalse(entries.any { it.name.contains('%') })
    }

    @Test
    fun `legado url list names come from the decoded file name`() {
        val text = "https://raw.githubusercontent.com/o/r/main/%E7%AC%94%E8%B6%A3%E9%98%81.json\n"
        val parsed = CompatRepoParsers.parseLegado(repoId, "https://host/sources.txt", text)
        assertEquals("笔趣阁", parsed.entries.single().name)
    }

    @Test
    fun `single source payload names itself and gives base url`() {
        val meta = CompatRepoParsers.legadoPayloadMeta(
            """
            {
              "bookSourceName": "笔趣阁",
              "bookSourceUrl": "https://www.bqg13.info/search.html?key={{key}}",
              "bookSourceType": 0,
              "customOrder": 0
            }
            """.trimIndent()
        )
        assertEquals("笔趣阁", meta?.name)
        // The rule placeholder is cut off: a record's baseUrl is the site, not a search URL.
        assertEquals("https://www.bqg13.info/search.html?key=", meta?.baseUrl)
        assertEquals("", meta?.contentType)
    }

    @Test
    fun `manga and video payload types are mapped`() {
        assertEquals(
            "manga",
            CompatRepoParsers.legadoPayloadMeta("""{"bookSourceName":"M","bookSourceType":2}""")?.contentType,
        )
        assertEquals(
            "video",
            CompatRepoParsers.legadoPayloadMeta("""{"bookSourceName":"V","bookSourceType":4}""")?.contentType,
        )
    }

    @Test
    fun `a collection payload is not given one invented name`() {
        val meta = CompatRepoParsers.legadoPayloadMeta(
            """[{"bookSourceName":"A"},{"bookSourceName":"B"}]"""
        )
        assertNull(meta)
    }

    @Test
    fun `a payload without a name is not used to rename a record`() {
        assertNull(CompatRepoParsers.legadoPayloadMeta("""{"bookSourceUrl":"https://x.example"}"""))
        assertNull(CompatRepoParsers.legadoPayloadMeta("not json at all"))
    }
}
