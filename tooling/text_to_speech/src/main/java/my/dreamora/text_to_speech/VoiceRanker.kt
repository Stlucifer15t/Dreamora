package my.dreamora.text_to_speech

/**
 * Picks the best available voice when the user hasn't chosen one, instead of silently
 * keeping whatever robotic engine voice Android happened to load. **Changes nothing else**:
 * no text transformation, no renderer changes, no highlighting impact, no forced switch when
 * a voice is already saved. Ranking uses only facts Android reports.
 */
object VoiceRanker {

    data class Candidate(
        val id: String,
        val language: String,      // e.g. en-US / en_US
        val needsInternet: Boolean,
        val quality: Int,          // Android Voice quality; 300 low / 400 normal / 500 high
        val enginePackage: String,
    )

    fun pickBest(voices: List<Candidate>, localeTag: String, currentlyChosenId: String? = null): String? {
        if (voices.isEmpty()) return null
        // An explicit user choice always wins.
        if (!currentlyChosenId.isNullOrBlank() && voices.any { it.id == currentlyChosenId }) return currentlyChosenId

        val wantedLang = localeTag.replace('_', '-').substringBefore('-').lowercase()
        val wantedTag = localeTag.replace('_', '-').lowercase()

        val scored = voices.map { v -> v to score(v, wantedTag, wantedLang) }
        return scored.maxByOrNull { it.second }?.first?.id
    }

    /** Higher is better. Only uses reported facts. */
    fun score(v: Candidate, wantedTag: String, wantedLang: String): Double {
        var s = 0.0
        val lang = v.language.replace('_', '-').lowercase()
        // Language match dominates: an English voice is useless for French prose.
        when {
            lang == wantedTag -> s += 100.0
            lang.substringBefore('-') == wantedLang -> s += 60.0
            wantedLang.isNotEmpty() && lang.substringBefore('-') == wantedLang.substringBefore('-') -> s += 60.0
        }
        // Quality: Android uses 300=low / 400=normal / 500=high.
        s += (v.quality.coerceIn(0, 1000) / 100.0)
        // Network voices in Google's engine are usually the natural ones. Slight edge.
        if (v.needsInternet) s += 8.0
        // Google's own TTS engine, when present, is usually less robotic than vendor fallbacks.
        val pkg = v.enginePackage.lowercase()
        if (pkg == "com.google.android.tts" || pkg.contains("google")) s += 6.0
        if (pkg.contains("samsung") || pkg.contains("espeak") || pkg.contains("flite") || pkg.contains("pico")) s -= 4.0
        // Name hints shipped by Android voices ("...-network" vs "...-local").
        val name = v.id.lowercase()
        if (name.contains("network")) s += 3.0
        if (name.endsWith("-local") || name.contains("-local")) s -= 1.0
        return s
    }
}
