package my.dreamora.extension_compat.usagi

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import tsuki.MangaLoaderContext
import tsuki.MangaParser
import tsuki.bitmap.Bitmap
import tsuki.bitmap.Rect
import tsuki.config.ConfigKey
import tsuki.config.MangaSourceConfig
import tsuki.model.MangaSource
import tsuki.network.UserAgents
import java.util.Locale

/**
 * Host context handed to Tsuki parsers: Dreamora's network stack, persistent
 * per-source config defaults, and JS evaluation via the QuickJS host.
 *
 * [parserFactory] resolves a [MangaSource] to a parser instance (used by
 * parsers for related-manga lookups); [allSources] feeds
 * [MangaLoaderContext.getParserSources].
 */
internal class DreamoraMangaLoaderContext(
    context: Context,
    private val networkClient: my.dreamora.network.NetworkClient,
    private val parserFactory: (MangaSource) -> MangaParser,
    private val allSources: () -> List<MangaSource>,
    private val jsEvaluator: suspend (baseUrl: String, script: String) -> String?,
) : MangaLoaderContext() {

    private val appContext = context.applicationContext

    override val httpClient: OkHttpClient = networkClient.okHttpClient
    override val cookieJar: CookieJar = networkClient.cookieJar

    override fun newParserInstance(source: MangaSource): MangaParser = parserFactory(source)

    override fun getParserSources(): List<MangaSource> = allSources()

    @Deprecated("Provide a base url")
    override suspend fun evaluateJs(script: String): String? = evaluateJs("", script)

    override suspend fun evaluateJs(baseUrl: String, script: String): String? =
        jsEvaluator(baseUrl, script)

    override fun getPreferredLocales(): List<Locale> =
        LocaleListCompatHelper.currentLocales()

    override fun getConfig(source: MangaSource): MangaSourceConfig = SourceConfig(source)

    override fun getDefaultUserAgent(): String = UserAgents.FIREFOX_MOBILE

    override fun redrawImageResponse(
        response: Response,
        redraw: (image: Bitmap) -> Bitmap,
    ): Response {
        val body = response.body ?: return response
        val bytes = body.bytes()
        val contentType = body.contentType()
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: return response.newBuilder().body(bytes.toResponseBody(contentType)).build()

        val wrapper = BitmapWrapper(decoded)
        var redrawn: Bitmap? = null
        return try {
            redrawn = redraw(wrapper)
            val result = redrawn as? BitmapWrapper ?: return response
            val out = Buffer()
            result.compressTo(out.outputStream())
            response.newBuilder()
                .body(out.readByteArray().toResponseBody("image/jpeg".toMediaType()))
                .build()
        } catch (e: Exception) {
            response.newBuilder().body(bytes.toResponseBody(contentType)).build()
        } finally {
            wrapper.recycle()
            if (redrawn !== null && redrawn !== wrapper) redrawn.recycle()
        }
    }

    override fun createBitmap(width: Int, height: Int): Bitmap =
        BitmapWrapper(android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888))

    private fun Bitmap.recycle() {
        (this as? BitmapWrapper)?.recycle()
    }

    /**
     * Per-source config backed by SharedPreferences. Keys follow the Tsuki
     * [ConfigKey] name; values are only overrides the app itself wrote —
     * parsers read through here, defaults come from the key.
     */
    private inner class SourceConfig(private val source: MangaSource) : MangaSourceConfig {
        private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        @Suppress("UNCHECKED_CAST")
        override fun <T> get(key: ConfigKey<T>): T {
            val name = prefName(key.key)
            val value: Any? = when (key) {
                is ConfigKey.Domain ->
                    prefs.getString(name, null)?.takeIf { it in key.presetValues } ?: key.defaultValue

                is ConfigKey.UserAgent ->
                    prefs.getString(name, null) ?: key.defaultValue

                is ConfigKey.ShowSuspiciousContent ->
                    if (prefs.contains(name)) prefs.getBoolean(name, key.defaultValue) else key.defaultValue

                is ConfigKey.SplitByTranslations ->
                    if (prefs.contains(name)) prefs.getBoolean(name, key.defaultValue) else key.defaultValue

                is ConfigKey.PreferredImageServer ->
                    if (prefs.contains(name)) prefs.getString(name, null) else key.defaultValue

                is ConfigKey.UserInput ->
                    prefs.getString(name, null) ?: key.defaultValue
            }
            return value as T
        }

        private fun prefName(key: String): String = "${source.name}|$key"
    }

    companion object {
        private const val PREFS_NAME = "usagi_source_config"
    }
}

/** Android-backed [Bitmap] for parsers that descramble images. */
internal class BitmapWrapper(
    private val bitmap: android.graphics.Bitmap,
) : Bitmap {
    private val canvas by lazy { Canvas(bitmap) }

    override val width: Int get() = bitmap.width
    override val height: Int get() = bitmap.height

    override fun drawBitmap(sourceBitmap: Bitmap, src: Rect, dst: Rect) {
        val source = (sourceBitmap as? BitmapWrapper)?.bitmap
            ?: error("Bitmap redraw source was not created by Dreamora")
        canvas.drawBitmap(
            source,
            android.graphics.Rect(src.left, src.top, src.right, src.bottom),
            android.graphics.Rect(dst.left, dst.top, dst.right, dst.bottom),
            null,
        )
    }

    fun compressTo(out: java.io.OutputStream) {
        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
    }

    fun recycle() {
        if (!bitmap.isRecycled) bitmap.recycle()
    }
}

/** Small indirection so the context stays readable. */
private object LocaleListCompatHelper {
    fun currentLocales(): List<Locale> {
        val list = android.os.LocaleList.getAdjustedDefault()
        return (0 until list.size()).mapNotNull { list.get(it) }
    }
}
