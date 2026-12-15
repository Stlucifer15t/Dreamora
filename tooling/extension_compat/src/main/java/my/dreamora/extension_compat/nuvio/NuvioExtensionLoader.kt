package my.dreamora.extension_compat.nuvio

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import my.dreamora.extension_compat.core.CompatEcosystem
import my.dreamora.extension_compat.core.CompatException
import my.dreamora.extension_compat.core.CompatExtensionLoader
import my.dreamora.extension_compat.core.CompatInstallRecord
import my.dreamora.extension_compat.core.CompatStorage
import my.dreamora.extension_compat.js.FileJsStorage
import my.dreamora.extension_compat.js.JsHostScripts
import my.dreamora.extension_compat.js.JsHttp
import my.dreamora.extension_compat.js.JsPluginRuntime
import my.dreamora.extension_compat.js.NetworkJsHttp
import my.dreamora.extension_compat.js.jsString
import my.dreamora.network.NetworkClient
import my.dreamora.scraper.SourceInterface
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Nuvio providers: one `.js` file per provider, CommonJS, run in QuickJS with
 * the Nuvio host (`nuvio-host.js`: axios/url/ws shims over the shared fetch).
 * A loaded runtime is kept per record and reused while the payload is
 * unchanged, like the LNReader loader.
 */
@Singleton
internal class NuvioExtensionLoader @Inject constructor(
    private val networkClient: NetworkClient,
    @ApplicationContext private val context: Context,
) : CompatExtensionLoader {

    override val ecosystem: CompatEcosystem = CompatEcosystem.NUVIO

    private val http: JsHttp by lazy { NetworkJsHttp(networkClient) }
    private val scripts: JsHostScripts by lazy {
        JsHostScripts.load { path -> context.assets.open(path).bufferedReader().use { it.readText() } }
    }
    private val loaded = ConcurrentHashMap<String, Loaded>()
    private val closer = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private class Loaded(val key: String, val source: NuvioSourceAdapter)

    override suspend fun load(record: CompatInstallRecord, payload: ByteArray): List<SourceInterface> {
        val code = payload.toString(Charsets.UTF_8)
        val key = "${code.length}:${code.hashCode()}"
        loaded[record.id]?.takeIf { it.key == key }?.let { return listOf(it.source) }

        val storage = FileJsStorage(storageFile(record.id))
        val runtime = JsPluginRuntime.create(http, storage, scripts, scripts.nuvio, "nuvio")
        try {
            runtime.evaluate("__nvLoad(${jsString(code)})", "provider.js")
        } catch (e: Exception) {
            runtime.close()
            throw CompatException("Nuvio provider failed to load: ${e.message}", e, "load")
        }
        val adapter = NuvioSourceAdapter(
            recordId = record.id,
            providerId = providerSlug(record),
            providerName = record.name.ifBlank { record.entryKey },
            iconUrlValue = record.iconUrl.ifBlank { null },
            runtime = runtime,
            networkClient = networkClient,
        )
        loaded.put(record.id, Loaded(key, adapter))?.let { previous ->
            closer.launch { previous.source.close() }
        }
        return listOf(adapter)
    }

    override fun clearCache() {
        val all = loaded.values.toList()
        loaded.clear()
        closer.launch { all.forEach { it.source.close() } }
    }

    private fun storageFile(recordId: String): File {
        val safe = recordId.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(context.filesDir, "${CompatStorage.DIR_NAME}/js-storage/$safe.json")
    }

    /** URL-safe namespace for this provider's book/episode URLs. */
    private fun providerSlug(record: CompatInstallRecord): String {
        val raw = record.entryKey.ifBlank { record.name }
        val slug = raw.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
        return slug.ifBlank { "provider" }
    }
}
