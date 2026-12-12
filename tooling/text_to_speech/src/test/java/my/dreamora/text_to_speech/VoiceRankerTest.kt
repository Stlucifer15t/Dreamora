package my.dreamora.text_to_speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceRankerTest {

    private fun v(
        id: String,
        language: String = "en-US",
        needsInternet: Boolean = false,
        quality: Int = 400,
        enginePackage: String = "com.google.android.tts",
    ) = VoiceRanker.Candidate(id, language, needsInternet, quality, enginePackage)

    @Test fun `explicit user choice always wins`() {
        val voices = listOf(v("robotic"), v("en-us-x-iol-network", needsInternet = true, quality = 500))
        assertEquals("robotic", VoiceRanker.pickBest(voices, "en-US", currentlyChosenId = "robotic"))
    }

    @Test fun `empty list returns null - no invented voices`() {
        assertNull(VoiceRanker.pickBest(emptyList(), "en-US"))
    }

    @Test fun `language match dominates quality`() {
        val voices = listOf(
            v("fr-quality", language = "fr-FR", quality = 500),
            v("en-ok", language = "en-US", quality = 300),
        )
        assertEquals("en-ok", VoiceRanker.pickBest(voices, "en-US"))
    }

    @Test fun `higher quality + network + google beats local low`() {
        val voices = listOf(
            v("en-us-x-sfg-local", quality = 300, needsInternet = false, enginePackage = "com.svox.pico"),
            v("en-us-x-iol-network", quality = 500, needsInternet = true, enginePackage = "com.google.android.tts"),
        )
        assertEquals("en-us-x-iol-network", VoiceRanker.pickBest(voices, "en-US"))
    }

    @Test fun `exact locale match beats language-only match`() {
        val voices = listOf(
            v("en-gb", language = "en-GB", quality = 500),
            v("en-us", language = "en-US", quality = 400),
        )
        assertEquals("en-us", VoiceRanker.pickBest(voices, "en-US"))
    }
}
