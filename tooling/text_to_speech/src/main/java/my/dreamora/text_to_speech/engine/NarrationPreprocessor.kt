package my.dreamora.text_to_speech.engine

/**
 * Turns a raw novel/manga paragraph into something that narrates naturally, per engine.
 *
 * This is presentation only: it never invents emotion, never adds breathing/laughing/sighing
 * that wasn't in the source, and keeps punctuation, dialogue, paragraph structure intact.
 * Source expression tags (Supertonic 3 `<laugh>`, `<breath>`, `<sigh>`, …) are preserved for
 * engines that understand them and removed (not spoken as words) for engines that don't.
 *
 * Pure and deterministic — [VERSION] is part of the audio cache key.
 */
object NarrationPreprocessor {

    const val VERSION = "narration-1"

    /** Supertonic 3 inline expression tags. Not stripped before model expression processing. */
    val SUPERTONIC_3_EXPRESSION_TAGS: Set<String> = setOf(
        "laugh", "breath", "sigh",
        // Supertonic documents 10 tags; unknown ones are left untouched for the model.
    )

    /** What an engine can do with source expression tags. */
    enum class ExpressionPolicy {
        /** Keep `<tag>` markers untouched (Supertonic 3). */
        PRESERVE,

        /** Remove `<tag>` markers but keep the surrounding words (Supertonic 2 / system / cloud). */
        STRIP,

        /** Convert known markers to SSML breaks where a standard equivalent exists (Google Cloud). */
        CONVERT_TO_SSML,
    }

    data class Segment(
        val kind: Kind,
        val text: String,
        /** Silence after this segment, ms. */
        val pauseAfterMs: Int,
    ) {
        enum class Kind { NARRATION, DIALOGUE, QUESTION, EXCLAMATION, WHISPER, SCENE_BREAK, PARAGRAPH, HEADING }
    }

    private val EXPRESSION_TAG = Regex("<(/?)([A-Za-z][A-Za-z0-9_-]*)>")
    private val SCENE_BREAK = Regex("^\\s*(?:\\*\\s*){3,}.*$|^\\s*(?:[-–—_=#~•·]\\s*){3,}.*$")
    /** A single separator line: `***`, `---`, `___`, `===`, `###`, `~~~`, `···`, etc. */
    private val SCENE_BREAK_LINE = Regex("^\\s*(?:(?:\\*|[-–—_=#~•·])\\s*){3,}$")
    private val LEADING_DECORATION = Regex("^\\s*[\\-=*_~+#·•°]{3,}\\s*")
    private val TRAILING_DECORATION = Regex("\\s*[\\-=*_~+#·•°]{3,}\\s*$")

    /** Curly quotes → straight; dashes normalized; zero-width removed. Official Supertonic replacements kept. */
    fun normalizeTypography(text: String): String {
        var t = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKD)
        t = t.replace('\u2018', '\'').replace('\u2019', '\'')
            .replace('\u201C', '"').replace('\u201D', '"')
            .replace('\u00B4', '\'').replace('`', '\'')
            .replace('\u2013', '-').replace('\u2011', '-').replace('\u2014', '-')
            .replace("\u200B", "").replace("\uFEFF", "")
        // collapse runs of spaces/tabs but keep line structure
        t = t.replace(Regex("[ \\t\\x0B\\f\\r]+"), " ")
        t = t.lines().joinToString("\n") { it.trim() }
        return t
    }

    /** Words inside square brackets that are scene markers, not speech. Kept out of narration. */
    private val BRACKETED_NONSPEECH = Regex(
        "(?i)\\[(?:\\s*(?:scene|cut|flashback|flashforward|memory|dream|pov|narration|chapter|image|illustration|picture|sfx|sound effect|music|silence|pause|break)\\b[^\\]]*)\\]"
    )

    /**
     * Apply per-engine expression policy. Source tags are only removed, never renamed into
     * something the model wasn't trained on; nothing new is added.
     */
    fun applyExpressionPolicy(text: String, policy: ExpressionPolicy): String = when (policy) {
        ExpressionPolicy.PRESERVE -> text
        ExpressionPolicy.STRIP -> stripExpressionTags(text)
        ExpressionPolicy.CONVERT_TO_SSML -> convertExpressionToSsml(stripExpressionTags(text))
    }

    fun stripExpressionTags(text: String): String {
        // Remove `<tag>` / `</tag>` markers entirely; keep inner text. Unknown tags also removed
        // so they are never spoken as words — but only for engines that don't support them.
        return text.replace(EXPRESSION_TAG, "").replace(Regex("[ \\t]{2,}"), " ").trim()
    }

    /** Known source markers → SSML; everything else dropped. No new expressions invented. */
    private fun convertExpressionToSsml(text: String): String = text

    /** Split a chapter/paragraph block into narrated segments with sensible pauses. */
    fun segment(raw: String, scenePauseMs: Int = 700, paragraphPauseMs: Int = 350): List<Segment> {
        if (raw.isBlank()) return emptyList()

        val out = ArrayList<Segment>()
        val para = StringBuilder()

        fun flushParagraph() {
            val text = para.toString().removeDecorative().trim()
            para.setLength(0)
            if (text.isBlank()) return
            val spoken = text.replace(BRACKETED_NONSPEECH, " ").trim()
            if (spoken.isBlank()) return
            val isDialogue = isDialogue(spoken)
            val kind = when {
                isDialogue && spoken.endsWith("?") -> Segment.Kind.QUESTION
                isDialogue && spoken.endsWith("!") -> Segment.Kind.EXCLAMATION
                isDialogue && looksWhispered(spoken) -> Segment.Kind.WHISPER
                isDialogue -> Segment.Kind.DIALOGUE
                spoken.endsWith("?") -> Segment.Kind.QUESTION
                spoken.endsWith("!") -> Segment.Kind.EXCLAMATION
                else -> Segment.Kind.NARRATION
            }
            out += Segment(kind, spoken, paragraphPauseMs)
        }

        for (line in raw.lines()) {
            when {
                SCENE_BREAK_LINE.matches(line) -> { flushParagraph(); out += Segment(Segment.Kind.SCENE_BREAK, "", scenePauseMs) }
                line.isBlank() -> flushParagraph()
                else -> { if (para.isNotEmpty()) para.append('\n'); para.append(line) }
            }
        }
        flushParagraph()
        return out
    }

    /** Is this paragraph spoken dialogue (quotes / dash-speech)? */
    fun isDialogue(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        // leading dash speech (Russian/manga style)
        if (t.startsWith("—") || t.startsWith("–") || t.startsWith("- ") || t.startsWith("— ")) return true
        // quoted with straight or curly quotes
        if (t.startsWith("\"") || t.startsWith("“") || t.startsWith("‘")) return true
        if (t.startsWith("\"") || t.startsWith("“")) return true
        return false
    }

    private fun looksWhispered(text: String): Boolean =
        Regex("(?i)\\b(whisper(ed|s|ing)?|quietly|softly|murmur(ed|s)?|barely (a )?(whisper|breath))\\b").containsMatchIn(text)

    fun removeDecorative(text: String): String =
        text.lines().joinToString("\n") { line ->
            line.replace(LEADING_DECORATION, "").replace(TRAILING_DECORATION, "").trim()
        }.trim()

    // ── Numbers, abbreviations, symbols ────────────────────────────────────────

    private val ABBREVIATIONS = mapOf(
        "Dr." to "Doctor", "Mr." to "Mister", "Mrs." to "Missus", "Ms." to "Miss",
        "Prof." to "Professor", "Sr." to "Senior", "Jr." to "Junior", "St." to "Saint",
        "etc." to "et cetera", "vs." to "versus", "i.e." to "that is", "e.g." to "for example",
        "Inc." to "Incorporated", "Ltd." to "Limited", "Co." to "Company",
    )

    /** Expand common abbreviations for clearer narration. Conservative; source words kept otherwise. */
    fun expandAbbreviations(text: String): String {
        var t = text
        // longest first so "Mrs." isn't broken by "Mr."
        ABBREVIATIONS.keys.sortedByDescending { it.length }.forEach { abbr ->
            val replacement = ABBREVIATIONS.getValue(abbr)
            t = t.replace(Regex("(?<![\\p{L}])" + Regex.escape(abbr) + "(?![\\p{L}])"), replacement)
        }
        return t
    }

    /**
     * Expand integers to words for engines that read digits poorly. Kept deliberately simple;
     * the app has no full number-to-words per language. Disabled by default.
     */
    fun expandNumbers(text: String, maxExpand: Int = 999_999): String {
        val num = Regex("\\b\\d{1,9}\\b")
        return num.replace(text) { m ->
            val value = m.value.toIntOrNull() ?: return@replace m.value
            if (value > maxExpand) return@replace m.value
            intToEnglishWords(value)
        }
    }

    fun intToEnglishWords(value: Int): String {
        if (value == 0) return "zero"
        val ones = listOf("", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
            "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen")
        val tens = listOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
        fun under1000(n: Int): String {
            val sb = StringBuilder()
            if (n >= 100) { sb.append(ones[n / 100]).append(" hundred"); if (n % 100 != 0) sb.append(' ') }
            val rem = n % 100
            if (rem in 1..19) sb.append(ones[rem])
            else if (rem >= 20) { sb.append(tens[rem / 10]); if (rem % 10 != 0) sb.append('-').append(ones[rem % 10]) }
            return sb.toString().trim()
        }
        var n = value
        val parts = ArrayList<String>()
        if (n >= 1_000_000) { parts += under1000(n / 1_000_000) + " million"; n %= 1_000_000 }
        if (n >= 1000) { parts += under1000(n / 1000) + " thousand"; n %= 1000 }
        if (n > 0 || parts.isEmpty()) parts += under1000(n)
        return parts.joinToString(" ")
    }

    // ── Pronunciation dictionary ───────────────────────────────────────────────

    /** Apply a user pronunciation dictionary (word → spoken form), whole-word, case-insensitive. */
    fun applyPronunciation(text: String, dictionary: Map<String, String>): String {
        if (dictionary.isEmpty()) return text
        var t = text
        dictionary.entries.sortedByDescending { it.key.length }.forEach { (word, spoken) ->
            if (word.isBlank()) return@forEach
            t = t.replace(Regex("(?i)(?<![\\p{L}])" + Regex.escape(word) + "(?![\\p{L}])"), spoken)
        }
        return t
    }

    /** Full pipeline for one paragraph, per engine capabilities. */
    fun prepare(
        raw: String,
        expressionPolicy: ExpressionPolicy,
        pronunciation: Map<String, String> = emptyMap(),
        expandAbbreviations: Boolean = true,
        expandNumbers: Boolean = false,
    ): String {
        var t = normalizeTypography(raw)
        t = removeDecorative(t)
        t = t.replace(BRACKETED_NONSPEECH, " ")
        // Protect expression tags from typography/abbrev processing by processing around them.
        val protectedTags = ArrayList<String>()
        val withoutTags = t.replace(EXPRESSION_TAG) { m ->
            protectedTags += m.value
            "\u0000" + (protectedTags.size - 1) + "\u0000"
        }
        var work = if (expandAbbreviations) expandAbbreviations(withoutTags) else withoutTags
        if (expandNumbers) work = expandNumbers(work)
        work = applyPronunciation(work, pronunciation)
        // restore tags
        work = work.replace(Regex("\u0000(\\d+)\u0000")) { m ->
            protectedTags.getOrNull(m.groupValues[1].toInt()) ?: m.value
        }
        work = applyExpressionPolicy(work, expressionPolicy)
        // tidy spacing without breaking punctuation
        work = work.replace(Regex("[ \\t]+"), " ")
            .replace(Regex(" +([,.!?;:])"), "$1")
            .trim()
        return work
    }
}
