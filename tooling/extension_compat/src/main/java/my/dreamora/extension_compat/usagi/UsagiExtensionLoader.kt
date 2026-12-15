package my.dreamora.extension_compat.usagi

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import my.dreamora.extension_compat.core.CompatEcosystem
import my.dreamora.extension_compat.core.CompatException
import my.dreamora.extension_compat.core.CompatExtensionLoader
import my.dreamora.extension_compat.core.CompatInstallRecord
import my.dreamora.extension_compat.js.JsHostScripts
import my.dreamora.extension_compat.js.JsHttp
import my.dreamora.extension_compat.js.JsPluginRuntime
import my.dreamora.extension_compat.js.MemoryJsStorage
import my.dreamora.extension_compat.js.NetworkJsHttp
import my.dreamora.extension_compat.js.jsString
import my.dreamora.network.NetworkClient
import my.dreamora.scraper.SourceInterface
import timber.log.Timber
import tsuki.MangaLoaderContext
import tsuki.MangaParser
import tsuki.model.MangaSource
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Usagi/Kotatsu manga plugins: a dexed `plugin.jar` built against the Tsuki
 * parser library. The jar is written under codeCache keyed by payload hash,
 * loaded with [UsagiPluginClassLoader], and every generated
 * `MangaParserSource` enum entry becomes a [TsukiSourceAdapter].
 *
 * Runtimes are cached per record+payload hash: the compat registry reloads on
 * every install/toggle, and reloading dex classloaders each time is wasteful.
 */
@Singleton
class UsagiExtensionLoader @Inject constructor(
    private val networkClient: NetworkClient,
    @ApplicationContext private val context: Context,
) : CompatExtensionLoader {

    override val ecosystem: CompatEcosystem = CompatEcosystem.USAGI

    private val http: JsHttp by lazy { NetworkJsHttp(networkClient) }
    private val scripts: JsHostScripts by lazy {
        JsHostScripts.load { path -> context.assets.open(path).bufferedReader().use { it.readText() } }
    }

    /** source name -> factory invocation for that plugin's parser. */
    private class Creator(
        val enumClass: Class<*>,
        val constant: Any,
        val factoryMethod: Method,
    )

    private val creators = ConcurrentHashMap<String, Creator>()
    private val loaded = ConcurrentHashMap<String, Loaded>()
    private val classLoaders = ConcurrentHashMap<String, ClassLoader>()

    private inner class Loaded(
        val key: String,
        val sources: List<SourceInterface>,
    )

    private val loaderContext: DreamoraMangaLoaderContext by lazy {
        DreamoraMangaLoaderContext(
            context = context,
            networkClient = networkClient,
            parserFactory = { source -> createParser(source) },
            allSources = {
                creators.values.map { it.constant }.filterIsInstance<MangaSource>()
            },
            jsEvaluator = { baseUrl, script -> evaluateJs(baseUrl, script) },
        )
    }

    override suspend fun load(record: CompatInstallRecord, payload: ByteArray): List<SourceInterface> {
        val sha = sha256Hex(payload)
        val cacheKey = "${payload.size}:$sha"
        loaded[record.id]?.takeIf { it.key == cacheKey }?.let { return it.sources }

        val sources = withContext(Dispatchers.IO) { loadFromDex(record, payload, sha) }
        loaded.put(record.id, Loaded(cacheKey, sources))
        return sources
    }

    override fun clearCache() {
        loaded.clear()
        // Classloaders/creators intentionally stay: parsers already handed out
        // may still create sibling parsers through the loader context.
        Timber.d("Usagi: source cache cleared")
    }

    private fun loadFromDex(
        record: CompatInstallRecord,
        payload: ByteArray,
        sha: String,
    ): List<SourceInterface> {
        val dir = File(context.codeCacheDir, "usagi/$sha").apply { mkdirs() }
        val jar = File(dir, "plugin.jar")
        if (!jar.exists() || jar.length() != payload.size.toLong()) {
            val tmp = File(dir, "plugin.jar.tmp")
            tmp.writeBytes(payload)
            if (!tmp.renameTo(jar)) {
                jar.writeBytes(payload)
                tmp.delete()
            }
        }
        // DexClassLoader refuses a WRITABLE dex file (Android 14+: "Writable dex
        // file ... is not allowed"). Usagi marks its plugin jars read-only for the
        // same reason; the app owns this copy and only ever reads it.
        jar.setReadable(true, false)
        jar.setWritable(false, false)
        jar.setExecutable(false, false)
        val optimizedDir = File(context.codeCacheDir, "usagi-opt/$sha").apply { mkdirs() }
        val classLoader = UsagiPluginClassLoader(
            dexPath = jar.absolutePath,
            optimizedDirectory = optimizedDir.absolutePath,
            parent = javaClass.classLoader ?: context.classLoader,
        )
        classLoaders[record.id] = classLoader

        val factoryClass = loadGenerated(classLoader, UsagiPluginClassLoader.FACTORY_CLASS, record)
        val enumClass = loadGenerated(classLoader, UsagiPluginClassLoader.SOURCE_ENUM_CLASS, record)
        val factoryMethod = try {
            factoryClass.getMethod("newParser", enumClass, MangaLoaderContext::class.java)
        } catch (e: NoSuchMethodException) {
            throw CompatException(
                "Usagi plugin ${record.name} has no Tsuki parser factory " +
                    "(${factoryClass.name}.newParser): ${e.message}",
                e, "load",
            )
        }

        val constants = enumClass.enumConstants.orEmpty()
        if (constants.isEmpty()) {
            throw CompatException("Usagi plugin ${record.name} declares no manga sources", operation = "load")
        }

        val sources = ArrayList<SourceInterface>()
        for (constant in constants) {
            val source = constant as? MangaSource ?: continue
            if (source.isBroken) {
                Timber.d("Usagi: skipping broken source %s from %s", source.name, record.name)
                continue
            }
            creators[source.name] = Creator(enumClass, constant, factoryMethod)
            val parser = invokeFactory(Creator(enumClass, constant, factoryMethod), record)
            sources += TsukiSourceAdapter(record.id, parser, source)
        }
        if (sources.isEmpty()) {
            throw CompatException("Usagi plugin ${record.name} produced no usable sources", operation = "load")
        }
        Timber.d("Usagi: loaded %d source(s) from %s", sources.size, record.name)
        return sources
    }

    private fun loadGenerated(
        classLoader: ClassLoader,
        className: String,
        record: CompatInstallRecord,
    ): Class<*> = try {
        classLoader.loadClass(className)
    } catch (e: ClassNotFoundException) {
        throw CompatException(
            "Usagi plugin ${record.name} is not a Tsuki plugin: $className is missing. " +
                "Install a dexed Usagi plugin jar (built against Tsuki), not a Tachiyomi APK or a JVM jar.",
            e, "load",
        )
    }

    private fun createParser(source: MangaSource): MangaParser {
        val creator = creators[source.name]
            ?: throw IllegalStateException("No Usagi plugin loaded for source ${source.name}")
        return invokeFactory(creator, null)
    }

    private fun invokeFactory(creator: Creator, record: CompatInstallRecord?): MangaParser {
        val result = try {
            creator.factoryMethod.invoke(null, creator.constant, loaderContext)
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }
        return result as? MangaParser
            ?: throw CompatException(
                "Usagi plugin ${record?.name ?: "?"} factory returned ${result?.javaClass?.name}, expected a Tsuki MangaParser",
                operation = "load",
            )
    }

    /**
     * JS evaluation for parsers (decryption/obfuscation helpers), on the same
     * QuickJS host LNReader plugins use. Pure computations only — the script
     * runs with fetch available but no DOM.
     */
    private suspend fun evaluateJs(baseUrl: String, script: String): String? {
        val runtime = JsPluginRuntime.create(http, MemoryJsStorage(), scripts, scripts.lnReader, "lnreader")
        try {
            val wrapped = "JSON.stringify((function () { return eval(" + jsString(script) + "); })())"
            val raw = runtime.evaluate(wrapped, "evaluate.js") ?: return null
            val parsed = runCatching { Json.parseToJsonElement(raw) }.getOrNull() ?: return raw
            return when (parsed) {
                is JsonNull -> null
                is JsonPrimitive -> parsed.content
                else -> raw
            }
        } finally {
            runtime.close()
        }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
