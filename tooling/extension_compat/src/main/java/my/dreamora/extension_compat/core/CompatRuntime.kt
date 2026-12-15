package my.dreamora.extension_compat.core

/**
 * What this build can actually RUN, not just parse.
 *
 * Any ecosystem's index can be parsed and its payload downloaded, but a source
 * only shows up in the Finder when a runtime exists that can execute it. An
 * honest status here keeps the UI from looking broken: "downloaded but not
 * runnable because of X" beats a silent zero-source list.
 */
enum class CompatRuntimeState {
    /** Rules/adapter built in — an installed source works immediately. */
    READY,

    /** Payload is stored, but this ecosystem's runtime is not part of the build. */
    RUNTIME_NOT_BUNDLED,
}

data class CompatRuntimeInfo(
    val state: CompatRuntimeState,
    /** Short label for the UI chip. */
    val badge: String,
    /** The "why" plus what is needed to make it work. */
    val detail: String,
)

object CompatRuntime {

    private val READY = setOf(
        CompatEcosystem.LEGADO, CompatEcosystem.LNREADER,
        CompatEcosystem.USAGI, CompatEcosystem.NUVIO,
    )

    val runnableEcosystems: Set<CompatEcosystem> get() = READY

    fun isRunnable(ecosystem: CompatEcosystem): Boolean = ecosystem in READY

    fun of(ecosystem: CompatEcosystem): CompatRuntimeInfo = when (ecosystem) {
        CompatEcosystem.LEGADO -> CompatRuntimeInfo(
            state = CompatRuntimeState.READY,
            badge = "ready",
            detail = "Legado bookSource rules run on the built-in rule engine " +
                "(CSS/XPath/JSONPath/@js). Installed sources appear in Finder.",
        )

        CompatEcosystem.TACHIYOMI, CompatEcosystem.ANIYOMI, CompatEcosystem.MANGAYOMI ->
            CompatRuntimeInfo(
                state = CompatRuntimeState.RUNTIME_NOT_BUNDLED,
                badge = "removed",
                detail = "This extension format was removed. Manga now uses " +
                    "Usagi/Kotatsu (Tsuki) plugin jars, novels use LNReader plugins, " +
                    "and movies/TV use Nuvio providers. Uninstall and reinstall from a supported catalog.",
            )

        CompatEcosystem.USAGI -> CompatRuntimeInfo(
            state = CompatRuntimeState.READY,
            badge = "ready",
            detail = "Usagi/Kotatsu plugins are dexed jars built against the Tsuki " +
                "parser library. Installed plugins appear in Finder as manga sources.",
        )

        CompatEcosystem.NUVIO -> CompatRuntimeInfo(
            state = CompatRuntimeState.READY,
            badge = "ready",
            detail = "Nuvio providers run in a QuickJS runtime with fetch, axios, " +
                "cheerio and crypto-js shims. Enabled providers resolve movie/TV streams.",
        )

        CompatEcosystem.LNREADER -> CompatRuntimeInfo(
            state = CompatRuntimeState.READY,
            badge = "ready",
            detail = "LNReader plugins run in a QuickJS runtime with the LNReader host " +
                "(@libs/fetch, storage, cheerio, dayjs). Installed plugins appear in Finder.",
        )

        CompatEcosystem.CLOUDSTREAM -> CompatRuntimeInfo(
            state = CompatRuntimeState.RUNTIME_NOT_BUNDLED,
            badge = "video runtime",
            detail = "CloudStream providers are Kotlin/JS plugins for video. Package is stored; " +
                "the MainAPI/ExtractorApi host is not part of this build.",
        )
    }
}
