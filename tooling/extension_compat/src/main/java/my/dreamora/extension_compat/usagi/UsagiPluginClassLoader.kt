package my.dreamora.extension_compat.usagi

import dalvik.system.DexClassLoader

/**
 * Class loader for a dexed Usagi plugin jar.
 *
 * The shared Tsuki API must come from the app (parent-first), otherwise parser
 * instances would not implement the host's [tsuki.MangaParser]. The plugin's
 * generated factory/enum (`tsuki.MangaParserFactoryKt`,
 * `tsuki.model.MangaParserSource`) only exist inside the dex, so they are
 * loaded child-first. Everything else keeps normal DexClassLoader behaviour
 * (parent first, then the dex).
 */
internal class UsagiPluginClassLoader(
    dexPath: String,
    optimizedDirectory: String?,
    parent: ClassLoader,
) : DexClassLoader(dexPath, optimizedDirectory, null, parent) {

    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        if (name == FACTORY_CLASS || name == SOURCE_ENUM_CLASS) {
            val fromDex = runCatching { findClass(name) }.getOrNull()
            if (fromDex != null) {
                if (resolve) resolveClass(fromDex)
                return fromDex
            }
        }
        return super.loadClass(name, resolve)
    }

    companion object {
        const val FACTORY_CLASS = "tsuki.MangaParserFactoryKt"
        const val SOURCE_ENUM_CLASS = "tsuki.model.MangaParserSource"
    }
}
