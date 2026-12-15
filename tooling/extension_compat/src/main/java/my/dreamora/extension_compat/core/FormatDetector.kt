package my.dreamora.extension_compat.core

/**
 * Detects an extension's ecosystem from the repository/file URL and, if needed,
 * from the content. Detection runs BEFORE download: indexes by URL and extension;
 * content is used for single files (bookSource JSON, a JS plugin).
 *
 * Rules (order matters — most specific first):
 *
 * 1. Repository indexes:
 *    - `plugins.min.json` (array of {id,name,site,lang,version,url,iconUrl})
 *      → LNREADER
 *    - `manifest.json` with a `scrapers[]` array → NUVIO
 *    - `repo.json` with {name, pluginLists[]} → CLOUDSTREAM
 * 2. Single files, by content:
 *    - JSON with bookSourceName/ruleSearch/ruleBookInfo → LEGADO
 *    - JS with `popularNovels`/`parseNovel`/`exports.default` → LNREADER
 *    - JS with `getStreams` + `module.exports` → NUVIO
 *    - .jar (dexed Usagi plugin) → USAGI
 *    - .cs3 (zip: classes.dex + manifest.json) → CLOUDSTREAM
 * 3. Removed formats (Mihon/Tachiyomi/Aniyomi APKs, Mangayomi) → Unknown.
 * 4. YAML → the existing Lua path (NOT compat; never reaches this detector).
 */
object FormatDetector {

    sealed interface Detection {
        data class Detected(val ecosystem: CompatEcosystem) : Detection
        data object Unknown : Detection
        /** The format needs the user to clarify (e.g. a .apk without metadata). */
        data class Ambiguous(val candidates: List<CompatEcosystem>) : Detection
    }

    /** Detection by URL (a repository index or a direct file link). */
    fun detectFromUrl(url: String): Detection {
        val lower = url.lowercase()
        val path = lower.substringBefore('?').substringBefore('#')

        // ── Repository indexes ─────────────────────────────────────────────────────
        if (path.endsWith("plugins.min.json") || path.endsWith("plugins.json") && path.contains("lnreader")) {
            return Detection.Detected(CompatEcosystem.LNREADER)
        }
        if (path.endsWith("manifest.json")) {
            return Detection.Detected(CompatEcosystem.NUVIO)
        }
        if (path.endsWith("repo.json")) {
            return Detection.Detected(CompatEcosystem.CLOUDSTREAM)
        }

        // ── Single files, by extension ──────────────────────────────────────────────
        when {
            path.endsWith(".cs3") -> return Detection.Detected(CompatEcosystem.CLOUDSTREAM)
            path.endsWith(".jar") -> return Detection.Detected(CompatEcosystem.USAGI)
            path.endsWith(".apk") -> return Detection.Unknown // removed format
            path.endsWith(".lua") -> return Detection.Unknown // Lua is outside the compat layer
            path.endsWith(".json") -> {
                // bookSource or an index — decided by content
                return Detection.Ambiguous(
                    listOf(CompatEcosystem.LEGADO, CompatEcosystem.LNREADER, CompatEcosystem.NUVIO)
                )
            }
            path.endsWith(".js") -> {
                return Detection.Ambiguous(
                    listOf(CompatEcosystem.LNREADER, CompatEcosystem.NUVIO)
                )
            }
        }
        return Detection.Unknown
    }

    /**
     * Detection by file content (the first bytes/lines).
     * @param fileName original file name (may be null when text is pasted in).
     * @param head the first ~4 KB of content.
     */
    fun detectFromContent(fileName: String?, head: String): Detection {
        val name = fileName?.lowercase() ?: ""
        val content = head.trimStart('\uFEFF', ' ', '\n', '\r', '\t')

        // .cs3 is a zip, binary — match by name
        if (name.endsWith(".cs3")) return Detection.Detected(CompatEcosystem.CLOUDSTREAM)

        // JSON content
        if (content.startsWith("{") || content.startsWith("[")) {
            // Legado bookSource
            if (content.contains("\"bookSourceName\"") || content.contains("\"ruleSearch\"") ||
                content.contains("\"ruleBookInfo\"") || content.contains("\"ruleToc\"")
            ) {
                return Detection.Detected(CompatEcosystem.LEGADO)
            }
            // An array of bookSources is Legado too
            if (content.contains("\"bookSourceUrl\"")) {
                return Detection.Detected(CompatEcosystem.LEGADO)
            }
            // LNReader index: an array of objects with id/site/lang/version/url
            if (name.endsWith("plugins.min.json") ||
                (content.contains("\"site\"") && content.contains("\"iconUrl\"") && content.contains("\"lang\""))
            ) {
                return Detection.Detected(CompatEcosystem.LNREADER)
            }
            // Nuvio catalog manifest: {name, scrapers:[{id, filename, ...}]}
            if (content.contains("\"scrapers\"")) {
                return Detection.Detected(CompatEcosystem.NUVIO)
            }
            // Removed formats stay unknown on purpose.
            if (content.contains("\"typeSource\"") || content.contains("\"itemType\"") ||
                content.contains("\"isManga\"") ||
                (content.contains("\"apk\"") && content.contains("\"sources\""))
            ) {
                return Detection.Unknown
            }
            // CloudStream repo: pluginLists
            if (content.contains("\"pluginLists\"")) {
                return Detection.Detected(CompatEcosystem.CLOUDSTREAM)
            }
            // A short bookSource without the keys above — try Legado by structure
            if (content.contains("\"bookSourceUrl\"") || content.contains("\"bookSourceType\"")) {
                return Detection.Detected(CompatEcosystem.LEGADO)
            }
            return Detection.Unknown
        }

        // JS content: removed Mangayomi sources are no longer detected.
        if (content.startsWith("const mangayomiSources") || content.startsWith("var mangayomiSources") ||
            content.startsWith("let mangayomiSources") || content.contains("mangayomiSources =") ||
            content.contains("extends MProvider")
        ) {
            return Detection.Unknown
        }
        if (content.contains("getStreams") && content.contains("module.exports")) {
            return Detection.Detected(CompatEcosystem.NUVIO)
        }
        if (content.contains("popularNovels") || content.contains("parseNovel") ||
            content.contains("parseChapter") || content.contains("searchNovels")
        ) {
            return Detection.Detected(CompatEcosystem.LNREADER)
        }
        // exports.default is LNReader's shape; a bare CommonJS export could be
        // either JS ecosystem, so it stays ambiguous.
        if (content.contains("exports.default") || content.contains("module.exports")) {
            return Detection.Ambiguous(listOf(CompatEcosystem.LNREADER, CompatEcosystem.NUVIO))
        }

        return Detection.Unknown
    }
}
