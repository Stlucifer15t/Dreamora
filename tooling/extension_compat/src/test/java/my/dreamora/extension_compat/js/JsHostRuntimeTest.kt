package my.dreamora.extension_compat.js

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import my.dreamora.core.Response
import my.dreamora.extension_compat.lnreader.LnReaderSourceAdapter
import my.dreamora.extension_compat.nuvio.NuvioSourceAdapter
import my.dreamora.network.ImageRequestHeaders
import my.dreamora.network.NetworkClient
import okhttp3.CookieJar
import okhttp3.Request
import my.dreamora.scraper.ActiveFilters
import my.dreamora.scraper.LuaFilter
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Runs the real JS host (bundle + host-common + ecosystem host) in QuickJS, the same
 * path the app takes, with a canned HTTP layer. Covers the adapter mapping: catalog,
 * filters, book details, chapter lists and chapter text.
 */
class JsHostRuntimeTest {

    private val scripts = JsHostScripts.load { path -> File("src/main/assets/$path").readText() }

    /** Serves [body] for every request and records the URLs asked for. */
    private class CannedHttp(var body: String = "") : JsHttp {
        val urls = mutableListOf<String>()
        val requests = mutableListOf<JsHttpRequest>()

        override suspend fun execute(request: JsHttpRequest): JsHttpResponse {
            urls += request.url
            requests += request
            return JsHttpResponse(
                status = 200,
                url = request.url,
                headers = mapOf("content-type" to "text/html; charset=utf-8"),
                body = body.toByteArray(Charsets.UTF_8),
            )
        }
    }

    /** NetworkClient that refuses everything: stream mapping needs no network. */
    private class OfflineNetworkClient : NetworkClient {
        override val cookieJar: CookieJar = CookieJar.NO_COOKIES

        override suspend fun call(request: Request.Builder, followRedirects: Boolean): okhttp3.Response =
            throw UnsupportedOperationException("offline test")

        override suspend fun get(url: String): okhttp3.Response =
            throw UnsupportedOperationException("offline test")

        override suspend fun getWithHeaders(url: String, headers: Map<String, String>): okhttp3.Response =
            throw UnsupportedOperationException("offline test")

        override suspend fun get(url: android.net.Uri.Builder): okhttp3.Response =
            throw UnsupportedOperationException("offline test")
    }

    private val lnPlugin = """
        const cheerio = require('cheerio');
        const { fetchText, fetchApi } = require('@libs/fetch');
        const { FilterTypes } = require('@libs/filterInputs');
        const { NovelStatus } = require('@libs/novelStatus');
        const dayjs = require('dayjs');
        class Sample {
          constructor() {
            this.id = 'sample'; this.name = 'Sample Site'; this.site = 'https://sample.test'; this.version = '1.0.0';
            this.imageRequestInit = { headers: { Referer: this.site } };
            this.filters = {
              genre: { type: FilterTypes.Picker, label: 'Genre', value: 'all',
                       options: [{ label: 'All', value: 'all' }, { label: 'Fantasy', value: 'fantasy' }] },
            };
          }
          async popularNovels(page, { filters }) {
            const html = await fetchText('https://sample.test/list?p=' + page + '&g=' + filters.genre.value);
            const $ = cheerio.load(html);
            return $('.novel').map((i, el) => ({ name: $(el).find('a').text(), path: $(el).find('a').attr('href'), cover: $(el).find('img').attr('src') })).get();
          }
          async parseNovel(path) {
            const $ = cheerio.load(await fetchText('https://sample.test' + path));
            return { name: $('h1').text(), summary: $('.sum').text(), author: 'A', genres: 'Fantasy, Action', status: NovelStatus.Ongoing,
              chapters: $('.ch').map((i, el) => ({ name: $(el).text(), path: $(el).attr('href'), releaseTime: '2024-01-02T10:00:00Z' })).get() };
          }
          async parseChapter(path) { return '<p>Chapter body ' + dayjs('2024-01-02').format('YYYY') + '</p>'; }
          async searchNovels(term, page) { return [{ name: 'Found ' + term, path: '/novel/9' }]; }
          async submitForm() {
            const form = new FormData();
            form.append('q', 'hello world');
            form.append('page', '2');
            const res = await fetchApi('https://sample.test/submit', { method: 'POST', body: form });
            return await res.text();
          }
        }
        module.exports = { default: new Sample() };
    """.trimIndent()

    @Test
    fun lnReaderAdapterMapsCatalogDetailsAndChapters() = runBlocking {
        val http = CannedHttp()
        val runtime = JsPluginRuntime.create(http, MemoryJsStorage(), scripts, scripts.lnReader, "lnreader")
        try {
            val meta = runtime.evaluate("__lnLoad(${jsString(lnPlugin)})", "plugin.js")
            assertNotNull(meta)
            // The plugin's imageRequestInit.headers travel in the metadata, as the loader reads them.
            assertTrue(meta!!.contains("\"imageHeaders\":{\"Referer\":\"https://sample.test\"}"))
            assertTrue(meta!!.contains("\"hasSearch\":true"))
            // The loader hands the plugin's own filter definitions to the adapter.
            val pluginFilters = Json.parseToJsonElement(meta!!).jsonObject["filters"]?.jsonObject
            val imageHeaders = Json.parseToJsonElement(meta).jsonObject["imageHeaders"]?.jsonObject
                ?.mapValues { it.value.jsonPrimitive.content } ?: emptyMap()

            val adapter = LnReaderSourceAdapter(
                id = "lnreader:sample",
                name = "Sample Site",
                baseUrl = "https://sample.test",
                runtime = runtime,
                filters = pluginFilters,
                hasSearch = true,
                hasPages = false,
                imageHeaders = imageHeaders,
            )

            http.body = """<div class="novel"><a href="/novel/1">First</a><img src="/c1.jpg"></div>""" +
                """<div class="novel"><a href="/novel/2">Second</a></div>"""
            val popular = adapter.getCatalogList(0)
            assertTrue(popular is Response.Success)
            val items = (popular as Response.Success).data.list
            assertEquals(listOf("First", "Second"), items.map { it.title })
            assertEquals("https://sample.test/novel/1", items[0].url)
            // A relative cover becomes absolute, and the plugin's image headers are registered for it.
            assertEquals("https://sample.test/c1.jpg", items[0].coverImageUrl)
            assertEquals(mapOf("Referer" to "https://sample.test"), ImageRequestHeaders.headersFor(items[0].coverImageUrl))

            val filters = adapter.getFilterList()
            assertTrue(filters is Response.Success)
            assertEquals(listOf("genre"), (filters as Response.Success).data.map { it.key })

            adapter.getCatalogFiltered(0, ActiveFilters(selectValues = mapOf("genre" to "fantasy")))
            assertTrue("filter was not sent: ${http.urls}", http.urls.last().contains("g=fantasy"))

            http.body = """<h1>Title</h1><div class="sum">Summary text</div>""" +
                """<a class="ch" href="/c/1">Ch 1</a><a class="ch" href="/c/2">Ch 2</a>"""
            val chapters = adapter.getChapterList("https://sample.test/novel/1")
            assertTrue(chapters is Response.Success)
            val list = (chapters as Response.Success).data
            assertEquals(listOf("Ch 1", "Ch 2"), list.map { it.title })
            assertEquals(1704189600L, list[0].uploaded)

            val title = adapter.getBookTitle("https://sample.test/novel/1")
            assertEquals("Title", (title as Response.Success).data)
            val genres = adapter.getBookGenres("https://sample.test/novel/1")
            assertEquals(listOf("Fantasy", "Action"), (genres as Response.Success).data)

            val doc = Jsoup.parse("<html></html>", "https://sample.test/c/1")
            assertEquals("<p>Chapter body 2024</p>", adapter.getChapterText(doc))
        } finally {
            runtime.close()
        }
    }

    @Test
    fun formDataIsSentAsMultipart() = runBlocking {
        val http = CannedHttp(body = "ok")
        val runtime = JsPluginRuntime.create(http, MemoryJsStorage(), scripts, scripts.lnReader, "lnreader")
        try {
            runtime.evaluate("__lnLoad(${jsString(lnPlugin)})", "plugin.js")
            val result = runtime.call("__lnDispatch", "submitForm", "[]")
            assertEquals("\"ok\"", result)
            val sent = http.requests.single()
            assertEquals("POST", sent.method)
            val contentType = sent.headers["Content-Type"].orEmpty()
            assertTrue("not multipart: $contentType", contentType.startsWith("multipart/form-data; boundary="))
            val boundary = contentType.substringAfter("boundary=")
            val body = sent.body.orEmpty()
            assertTrue(body.contains("Content-Disposition: form-data; name=\"q\"\r\n\r\nhello world\r\n"))
            assertTrue(body.endsWith("--$boundary--\r\n"))
        } finally {
            runtime.close()
        }
    }

    @Test
    fun aesGcmIsAvailableToLnReaderPlugins() = runBlocking {
        val runtime = JsPluginRuntime.create(CannedHttp(), MemoryJsStorage(), scripts, scripts.lnReader, "lnreader")
        try {
            val result = runtime.evaluate(
                """
                (function () {
                  var gcm = __hostRequire('@libs/aes').gcm;
                  var key = new Uint8Array(16); for (var i = 0; i < 16; i++) key[i] = i + 1;
                  var iv = new Uint8Array(12); for (var j = 0; j < 12; j++) iv[j] = j + 7;
                  var sealed = gcm(key, iv).encrypt(new TextEncoder().encode('hello novel'));
                  return new TextDecoder().decode(gcm(key, iv).decrypt(sealed));
                })()
                """.trimIndent(),
                "aes.js",
            )
            assertEquals("hello novel", result)
        } finally {
            runtime.close()
        }
    }

    @Test
    fun currentLnReaderHostModulesAreAvailable() = runBlocking {
        val runtime = JsPluginRuntime.create(CannedHttp(), MemoryJsStorage(), scripts, scripts.lnReader, "lnreader")
        try {
            val plugin = """
                const { PluginError, checkResponse, assertNoChallenge, isPluginError } = require('@libs/pluginError');
                const { utf8ToBytes, bytesToUtf8 } = require('@libs/utils');
                const { encode, decode } = require('urlencode');
                class Current {
                  constructor() {
                    this.id = 'current'; this.name = 'Current'; this.site = 'https://sample.test'; this.version = '3.0.0';
                    this.filters = {
                      tags: { type: 'MultiText', label: 'Tags', value: ['default'] },
                    };
                  }
                  async popularNovels() {
                    try {
                      checkResponse({ ok: false, status: 404, url: 'https://sample.test/missing' }, {
                        notFoundCode: PluginError.ChapterNotFound,
                      });
                      return [{ name: 'no error', path: '/x' }];
                    } catch (e) {
                      return [{
                        name: [e.code, e.status, isPluginError(e), e.name].join('|'),
                        path: '/x',
                      }];
                    }
                  }
                  async parseChapter() {
                    let challengeCode = '';
                    try {
                      assertNoChallenge('<title>Just a moment...</title>', 'https://sample.test/a', 'https://sample.test/a');
                    } catch (e) {
                      challengeCode = e.code;
                    }
                    return challengeCode + '|' + bytesToUtf8(utf8ToBytes(decode(encode('héllo'))));
                  }
                }
                module.exports = { default: new Current() };
            """.trimIndent()
            runtime.evaluate("__lnLoad(${jsString(plugin)})", "plugin.js")

            val popular = runtime.call(
                "__lnDispatch",
                "popularNovels",
                """[1,{"showLatestNovels":false,"filters":{}}]""",
            )
            val first = Json.parseToJsonElement(popular!!).jsonArray.single().jsonObject
            assertEquals(
                "Chapter not found (404), it may have been removed from this source.|404|true|PluginError",
                first["name"]?.jsonPrimitive?.content,
            )
            assertEquals(
                "\"Captcha error, please open in webview|héllo\"",
                runtime.call("__lnDispatch", "parseChapter", """["/chapter/1"]"""),
            )
        } finally {
            runtime.close()
        }
    }

    @Test
    fun multiTextFiltersAreSentToLnReaderPlugins() = runBlocking {
        val runtime = JsPluginRuntime.create(CannedHttp(), MemoryJsStorage(), scripts, scripts.lnReader, "lnreader")
        try {
            val plugin = """
                class Tagged {
                  constructor() {
                    this.id = 'tagged'; this.name = 'Tagged'; this.site = 'https://sample.test'; this.version = '1.0.0';
                  }
                  async popularNovels(page, { filters }) {
                    return [{ name: filters.tags.value.join('+'), path: '/novel/1' }];
                  }
                }
                module.exports = { default: new Tagged() };
            """.trimIndent()
            runtime.evaluate("__lnLoad(${jsString(plugin)})", "plugin.js")
            val filters = Json.parseToJsonElement(
                """{"tags":{"type":"MultiText","label":"Tags","value":["default"]}}""",
            ).jsonObject
            val adapter = LnReaderSourceAdapter(
                id = "lnreader:tagged",
                name = "Tagged",
                baseUrl = "https://sample.test",
                runtime = runtime,
                filters = filters,
                hasSearch = false,
                hasPages = false,
            )

            val listed = adapter.getFilterList()
            assertTrue(listed is Response.Success)
            assertTrue((listed as Response.Success).data.single() is LuaFilter.TagInput)

            val filtered = adapter.getCatalogFiltered(
                0,
                ActiveFilters(tagInputValues = mapOf("tags" to listOf("action", "fantasy"))),
            )
            assertTrue(filtered is Response.Success)
            assertEquals(
                "action+fantasy",
                (filtered as Response.Success).data.list.single().title,
            )

            val unfiltered = adapter.getCatalogList(0)
            assertEquals(
                "default",
                (unfiltered as Response.Success).data.list.single().title,
            )
        } finally {
            runtime.close()
        }
    }

    @Test
    fun nuvioProviderResolvesStreamsThroughAdapter() = runBlocking {
        val http = CannedHttp(body = "<html><body><b>720p</b></body></html>")
        val runtime = JsPluginRuntime.create(http, MemoryJsStorage(), scripts, scripts.nuvio, "nuvio")
        try {
            val provider = """
                const axios = require('axios');
                const cheerio = require('cheerio-without-node-native');
                const CryptoJS = require('crypto-js');
                module.exports = {
                  getStreams: async (tmdbId, mediaType, season, episode) => {
                    const res = await axios.get('https://sample.test/page');
                    const quality = cheerio.load(res.data)('b').text();
                    const decrypted = CryptoJS.AES.decrypt(
                      CryptoJS.AES.encrypt(String(tmdbId), 'secret').toString(), 'secret'
                    ).toString(CryptoJS.enc.Utf8);
                    return [{
                      url: 'https://cdn.test/' + decrypted + '/' + season + '/' + episode + '.m3u8',
                      quality: quality,
                      headers: { Referer: 'https://sample.test' },
                      subtitles: [{ url: 'https://sample.test/en.vtt', label: 'English', lang: 'en' }],
                    }];
                  },
                };
            """.trimIndent()
            runtime.evaluate("__nvLoad(${jsString(provider)})", "provider.js")

            val adapter = NuvioSourceAdapter(
                recordId = "nuvio:sample",
                providerId = "sample",
                providerName = "Sample",
                iconUrlValue = null,
                runtime = runtime,
                networkClient = OfflineNetworkClient(),
            )
            val result = adapter.getVideoList("nuvio://sample/tv/42/2/3")
            assertTrue("expected Success but was: $result", result is Response.Success)
            val videos = (result as Response.Success).data
            assertEquals(1, videos.size)
            assertEquals("https://cdn.test/42/2/3.m3u8", videos[0].url)
            assertEquals("720p", videos[0].quality)
            assertEquals("https://sample.test", videos[0].headers["Referer"])
            assertEquals(listOf("English"), videos[0].subtitles.map { it.label })
        } finally {
            runtime.close()
        }
    }

    @Test
    fun brokenPluginReportsAnErrorInsteadOfCrashing() = runBlocking {
        val runtime = JsPluginRuntime.create(CannedHttp(), MemoryJsStorage(), scripts, scripts.lnReader, "lnreader")
        try {
            val result = runCatching { runtime.evaluate("__lnLoad(\"throw new Error('boom')\")", "bad.js") }
            assertTrue(result.isFailure)
        } finally {
            runtime.close()
        }
    }
}
