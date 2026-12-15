package my.dreamora.text_to_speech.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NarrationPreprocessorTest {

    @Test
    fun `expression tags are preserved for engines that support them`() {
        val input = "She smiled. <laugh>That was a joke."
        val out = NarrationPreprocessor.prepare(
            input,
            NarrationPreprocessor.ExpressionPolicy.PRESERVE,
        )
        assertTrue(out.contains("<laugh>"))
    }

    @Test
    fun `breath and sigh tags survive typography normalization`() {
        val input = "Quiet. <breath> Then she spoke. <sigh> Fine."
        val out = NarrationPreprocessor.prepare(
            input,
            NarrationPreprocessor.ExpressionPolicy.PRESERVE,
        )
        assertTrue(out.contains("<breath>"))
        assertTrue(out.contains("<sigh>"))
    }

    @Test
    fun `expression tags are stripped, not spoken, for engines without support`() {
        val input = "She smiled. <laugh>That was a joke."
        val out = NarrationPreprocessor.prepare(
            input,
            NarrationPreprocessor.ExpressionPolicy.STRIP,
        )
        assertFalse(out.contains("<laugh>"))
        assertFalse(out.contains("laugh"))
        assertTrue(out.contains("That was a joke."))
    }

    @Test
    fun `dialogue dash speech is detected`() {
        assertTrue(NarrationPreprocessor.isDialogue("— Hello,"))
        assertTrue(NarrationPreprocessor.isDialogue("- Hello,"))
        assertTrue(NarrationPreprocessor.isDialogue("“Hello,” she said."))
        assertFalse(NarrationPreprocessor.isDialogue("He walked into the room."))
    }

    @Test
    fun `scene separators produce a scene-break segment with no speech`() {
        val segments = NarrationPreprocessor.segment("End of scene.\n\n***\n\nNew scene begins.")
        assertTrue(segments.any { it.kind == NarrationPreprocessor.Segment.Kind.SCENE_BREAK })
    }

    @Test
    fun `decorative separator lines are not spoken`() {
        val out = NarrationPreprocessor.prepare("---\nHello there.", NarrationPreprocessor.ExpressionPolicy.PRESERVE)
        assertFalse(out.contains("-"))
        assertTrue(out.contains("Hello there."))
    }

    @Test
    fun `abbreviations are expanded conservatively`() {
        val out = NarrationPreprocessor.expandAbbreviations("Dr. Smith met Mr. Jones etc.")
        assertTrue(out.contains("Doctor Smith"))
        assertTrue(out.contains("Mister Jones"))
        assertTrue(out.contains("et cetera"))
    }

    @Test
    fun `numbers expand to english words when asked`() {
        assertEquals("twenty-one", NarrationPreprocessor.expandNumbers("21"))
        assertEquals("one hundred five", NarrationPreprocessor.expandNumbers("105"))
        assertEquals("chapter twelve", NarrationPreprocessor.expandNumbers("chapter 12"))
    }

    @Test
    fun `pronunciation dictionary applies whole words only`() {
        val out = NarrationPreprocessor.applyPronunciation("Aria met Ariadne.", mapOf("Aria" to "Ah-ree-ah"))
        assertTrue(out.contains("Ah-ree-ah met"))
        assertTrue(out.contains("Ariadne"))
    }

    @Test
    fun `no expression tags are invented`() {
        val input = "She cried softly."
        val out = NarrationPreprocessor.prepare(input, NarrationPreprocessor.ExpressionPolicy.PRESERVE)
        assertFalse(out.contains("<"))
        assertFalse(out.contains(">"))
    }
}
