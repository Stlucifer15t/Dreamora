package my.dreamora.extension_compat.di

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import my.dreamora.extension_compat.core.CompatExtensionLoader
import my.dreamora.extension_compat.core.CompatLoaders
import my.dreamora.extension_compat.core.CompatSourceProviderImpl
import my.dreamora.extension_compat.core.CompatStorage
import my.dreamora.extension_compat.legado.LegadoExtensionLoader
import my.dreamora.extension_compat.lnreader.LnReaderExtensionLoader
import my.dreamora.extension_compat.nuvio.NuvioExtensionLoader
import my.dreamora.extension_compat.usagi.UsagiExtensionLoader
import my.dreamora.scraper.CompatSourceProvider
import java.io.File
import javax.inject.Singleton

/**
 * The one binding that has to be a `@Binds`: [CompatSourceProviderImpl] is constructed
 * by Dagger itself. A Dagger module may not mix abstract (`@Binds`) and non-static
 * (`@Provides`) members, which is why the providers below live in [CompatProviderModule].
 */
@InstallIn(SingletonComponent::class)
@Module
abstract class CompatModule {

    @Binds
    @Singleton
    abstract fun bindCompatSourceProvider(impl: CompatSourceProviderImpl): CompatSourceProvider
}

/**
 * Hand-written providers for the compat layer.
 *
 * Loaders are handed over as a [CompatLoaders] registry rather than an injected `Set`:
 * `@Binds @IntoSet`, `@Multibinds` + `@Provides @IntoSet` and finally a plain
 * `@Provides Set<CompatExtensionLoader>` were each rejected by
 * `:app:hiltJavaCompileDebug` with `MissingBinding:
 * java.util.Set<? extends CompatExtensionLoader>` — Dagger always reads an injected
 * set as a wildcard and never matched any of them. A dedicated type has nothing to
 * mismatch. A new ecosystem is registered in [provideLoaders], one place to grep.
 */
@InstallIn(SingletonComponent::class)
@Module
object CompatProviderModule {

    @Provides
    @Singleton
    fun provideCompatStorage(@ApplicationContext context: Context): CompatStorage =
        CompatStorage(File(context.filesDir, CompatStorage.DIR_NAME))

    /**
     * Every ecosystem the app can load: Legado rule sources, LNReader novel
     * plugins, Usagi/Kotatsu manga plugin jars (Tsuki), and Nuvio video
     * providers. Removed formats (Mihon/Tachiyomi/Aniyomi APKs, Mangayomi)
     * intentionally have no loader here: their records surface as load errors
     * with an explanation instead of silently vanishing.
     */
    @Provides
    @Singleton
    fun provideLoaders(
        legado: LegadoExtensionLoader,
        lnReader: LnReaderExtensionLoader,
        usagi: UsagiExtensionLoader,
        nuvio: NuvioExtensionLoader,
    ): CompatLoaders = CompatLoaders(listOf(legado, lnReader, usagi, nuvio))
}
