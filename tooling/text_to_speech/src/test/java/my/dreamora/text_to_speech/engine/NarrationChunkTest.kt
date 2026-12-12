package my.dreamora.text_to_speech.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NarrationChunkTest {
    @Test
    fun sentenceRangesPointAtUnmodifiedText() {
        val raw = "  Dr. Rivera opened the door.  “Who’s there?”  <breath> Then she heard footsteps."
        val chunks = narrationChunks(raw, "en").toList()
        assertEquals("Dr. Rivera opened the door.", chunks.first().text)
        assertTrue(chunks.any { "Who’s there?" in it.text })
        assertTrue(chunks.any { "<breath>" in it.text })
        chunks.forEach { chunk -> assertEquals(chunk.text, raw.substring(chunk.range)) }
    }

    @Test
    fun longPassagesCanBeConsumedInBoundedChunksWithoutLosingContent() {
        val raw = "A long sentence ".repeat(1_000).trim() + "."
        val chunks = narrationChunks(raw, "en").toList()
        assertTrue(chunks.all { it.text.length <= 260 })
        assertEquals(raw, chunks.joinToString(" ") { it.text })
    }

    @Test
    fun hardSplitDoesNotBreakAnExpressionTagOrSurrogatePair() {
        val raw = "a".repeat(116) + "<laugh>" + "😀" + "x".repeat(118) + "."
        val chunks = narrationChunks(raw, "na").toList()
        assertTrue(chunks.any { "<laugh>" in it.text })
        assertTrue(chunks.none { it.text.last().isHighSurrogate() || it.text.first().isLowSurrogate() })
        assertEquals(raw, chunks.joinToString("") { it.text })
    }
}
