package my.dreamora.text_to_speech.engine

/**
 * Resolves a [TtsEngineMode] to a concrete engine id. Pure so it can be unit-tested; the
 * caller supplies what is actually available right now.
 *
 * Core rule from the product requirements: **Automatic must never silently consume paid
 * Cloud API credits.** A metered engine is only chosen when the user explicitly enabled
 * metered fallback; otherwise automatic prefers local offline engines and ends at Android
 * system TTS.
 */
object TtsEngineSelection {

    data class Availability(
        val androidSystemAvailable: Boolean = false,
        val googleCloudAvailable: Boolean = false,
        /** A metered engine (Google Cloud) costs money per character. */
        val googleCloudMetered: Boolean = true,
        val supertonic3Downloaded: Boolean = false,
        val supertonic2Downloaded: Boolean = false,
        val online: Boolean = false,
        /** User allows automatic mode to fall back to a metered cloud engine. */
        val allowMeteredFallback: Boolean = false,
        /** User's preferred engine inside automatic mode. */
        val preferred: TtsEngineId = TtsEngineId.SUPERTONIC_3,
        /** Rough device performance 0..1 for local inference; below this, prefer system TTS. */
        val devicePerformance: Float = 0.5f,
    )

    /** Resolve [mode] to a concrete engine, or null when nothing can speak. */
    fun resolve(mode: TtsEngineMode, availability: Availability): TtsEngineId? = when (mode) {
        TtsEngineMode.GOOGLE_CLOUD ->
            TtsEngineId.GOOGLE_CLOUD.takeIf { availability.googleCloudAvailable }

        TtsEngineMode.SUPERTONIC_3 ->
            TtsEngineId.SUPERTONIC_3.takeIf { availability.supertonic3Downloaded }

        TtsEngineMode.SUPERTONIC_2 ->
            TtsEngineId.SUPERTONIC_2.takeIf { availability.supertonic2Downloaded }

        TtsEngineMode.ANDROID_SYSTEM ->
            TtsEngineId.ANDROID_SYSTEM.takeIf { availability.androidSystemAvailable }

        TtsEngineMode.AUTOMATIC -> resolveAutomatic(availability)
    }

    /**
     * Automatic order:
     * 1. the user's preferred engine if it is available;
     * 2. local offline engines (Supertonic 3 → Supertonic 2) when downloaded;
     * 3. Android system TTS;
     * 4. Google Cloud **only** when online AND [Availability.allowMeteredFallback].
     *
     * Nothing here ever picks a metered engine on its own.
     */
    fun resolveAutomatic(a: Availability): TtsEngineId? {
        fun local(id: TtsEngineId): Boolean = when (id) {
            TtsEngineId.SUPERTONIC_3 -> a.supertonic3Downloaded
            TtsEngineId.SUPERTONIC_2 -> a.supertonic2Downloaded
            TtsEngineId.ANDROID_SYSTEM -> a.androidSystemAvailable
            TtsEngineId.GOOGLE_CLOUD -> false
        }

        // 1. preferred
        if (a.preferred != TtsEngineId.GOOGLE_CLOUD && local(a.preferred)) return a.preferred
        if (a.preferred == TtsEngineId.GOOGLE_CLOUD && a.googleCloudAvailable && a.online && a.allowMeteredFallback) {
            return TtsEngineId.GOOGLE_CLOUD
        }

        // 2. local offline, best first; on weak devices system TTS is more efficient
        val localOrder = buildList {
            add(TtsEngineId.SUPERTONIC_3)
            add(TtsEngineId.SUPERTONIC_2)
        }.sortedByDescending { it == a.preferred }
        val usableLocal = localOrder.firstOrNull { local(it) }
        if (usableLocal != null) return usableLocal

        // 3. system
        if (a.androidSystemAvailable) return TtsEngineId.ANDROID_SYSTEM

        // 4. metered cloud, only with explicit opt-in
        if (a.googleCloudAvailable && a.online && a.allowMeteredFallback) return TtsEngineId.GOOGLE_CLOUD

        return null
    }

    /** A short, honest status line for the settings UI. */
    fun describeResolution(mode: TtsEngineMode, availability: Availability): String {
        val resolved = resolve(mode, availability)
        return when {
            mode == TtsEngineMode.AUTOMATIC && resolved == TtsEngineId.GOOGLE_CLOUD ->
                "Automatic → Google Cloud (metered fallback you enabled)"
            mode == TtsEngineMode.AUTOMATIC && resolved == TtsEngineId.SUPERTONIC_3 ->
                "Automatic → Supertonic 3 (offline)"
            mode == TtsEngineMode.AUTOMATIC && resolved == TtsEngineId.SUPERTONIC_2 ->
                "Automatic → Supertonic 2 (offline)"
            mode == TtsEngineMode.AUTOMATIC && resolved == TtsEngineId.ANDROID_SYSTEM ->
                "Automatic → Android system voice"
            mode == TtsEngineMode.AUTOMATIC -> "Automatic → nothing available"
            resolved == null -> "Not available"
            else -> resolved.name
        }
    }
}
