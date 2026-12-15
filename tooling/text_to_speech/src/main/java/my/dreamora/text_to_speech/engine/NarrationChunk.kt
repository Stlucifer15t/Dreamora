package my.dreamora.text_to_speech.engine

import java.text.BreakIterator
import java.util.Locale

internal data class NarrationChunk(val text: String, val range: IntRange)

/** The source ranges stay valid even though the model receives normalized speech text. */
internal fun narrationChunks(text: String, language: String): Sequence<NarrationChunk> = sequence {
    val maxLength = if (language in setOf("ko", "ja", "na")) 120 else 260
    val sentences = BreakIterator.getSentenceInstance(Locale.forLanguageTag(language)).apply { setText(text) }
    var start = sentences.first()
    var end = sentences.next()
    while (end != BreakIterator.DONE) {
        // Don't stop after a common abbreviation that the platform treated as a sentence.
        if (end < text.length && shortAbbreviation.containsMatchIn(text.substring(maxOf(start, end - 12), end).trimEnd())) {
            end = sentences.next()
            continue
        }
        yieldAll(splitLongSentence(text, start, end, maxLength))
        start = end
        end = sentences.next()
    }
    if (start < text.length) yieldAll(splitLongSentence(text, start, text.length, maxLength))
}

private val shortAbbreviation = Regex("(?i)\\b(?:mr|mrs|ms|dr|prof|sr|jr|e\\.g|i\\.e)\\.$")

private fun splitLongSentence(text: String, start: Int, end: Int, maxLength: Int): Sequence<NarrationChunk> = sequence {
    var cursor = start
    while (cursor < end) {
        var limit = minOf(cursor + maxLength, end)
        if (limit < end) {
            val whitespace = (limit - 1 downTo cursor + maxLength / 2).firstOrNull { text[it].isWhitespace() }
            if (whitespace != null) limit = whitespace + 1
            // Keep a short inline expression intact and avoid splitting UTF-16 surrogate pairs.
            val openingTag = text.lastIndexOf('<', limit - 1)
            if (openingTag > cursor && limit - openingTag <= 10 && text.indexOf('>', openingTag) in limit..(openingTag + 10)) {
                limit = openingTag
            }
            if (text[limit].isLowSurrogate() && text[limit - 1].isHighSurrogate()) limit--
        }
        var first = cursor
        var last = limit
        while (first < last && text[first].isWhitespace()) first++
        while (first < last && text[last - 1].isWhitespace()) last--
        if (first < last) {
            val part = text.substring(first, last)
            if (part.any(Char::isLetterOrDigit)) yield(NarrationChunk(part, first until last))
        }
        cursor = limit
    }
}
