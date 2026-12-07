package my.dreamora.text_to_speech.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsEngineSelectionTest {

    private fun avail(
        system: Boolean = true,
        cloud: Boolean = true,
        s3: Boolean = true,
        s2: Boolean = true,
        online: Boolean = true,
        meteredFallback: Boolean = false,
        preferred: TtsEngineId = TtsEngineId.SUPERTONIC_3,
    ) = TtsEngineSelection.Availability(
        androidSystemAvailable = system,
        googleCloudAvailable = cloud,
        supertonic3Downloaded = s3,
        supertonic2Downloaded = s2,
        online = online,
        allowMeteredFallback = meteredFallback,
        preferred = preferred,
    )

    @Test
    fun `explicit modes map to concrete engines only when available`() {
        assertEquals(TtsEngineId.ANDROID_SYSTEM, TtsEngineSelection.resolve(TtsEngineMode.ANDROID_SYSTEM, avail()))
        assertEquals(TtsEngineId.SUPERTONIC_3, TtsEngineSelection.resolve(TtsEngineMode.SUPERTONIC_3, avail()))
        assertEquals(TtsEngineId.SUPERTONIC_2, TtsEngineSelection.resolve(TtsEngineMode.SUPERTONIC_2, avail()))
        assertEquals(TtsEngineId.GOOGLE_CLOUD, TtsEngineSelection.resolve(TtsEngineMode.GOOGLE_CLOUD, avail()))
        assertNull(TtsEngineSelection.resolve(TtsEngineMode.SUPERTONIC_3, avail(s3 = false)))
    }

    @Test
    fun `automatic prefers preferred local engine`() {
        assertEquals(TtsEngineId.SUPERTONIC_3, TtsEngineSelection.resolve(TtsEngineMode.AUTOMATIC, avail()))
        assertEquals(TtsEngineId.SUPERTONIC_2, TtsEngineSelection.resolve(TtsEngineMode.AUTOMATIC, avail(s3 = false)))
    }

    @Test
    fun `automatic falls back to system tts`() {
        val a = avail(s3 = false, s2 = false, system = true)
        assertEquals(TtsEngineId.ANDROID_SYSTEM, TtsEngineSelection.resolve(TtsEngineMode.AUTOMATIC, a))
    }

    @Test
    fun `automatic never silently uses metered cloud`() {
        // online + cloud available, but no local model and no explicit metered opt-in
        val a = avail(s3 = false, s2 = false, system = false, online = true, meteredFallback = false, cloud = true)
        // system unavailable; cloud not allowed; nothing left
        assertNull(TtsEngineSelection.resolve(TtsEngineMode.AUTOMATIC, a))
        assertTrue(TtsEngineSelection.describeResolution(TtsEngineMode.AUTOMATIC, a).contains("nothing available"))
    }

    @Test
    fun `automatic uses metered cloud only with explicit opt-in`() {
        val a = avail(s3 = false, s2 = false, system = false, online = true, meteredFallback = true, cloud = true)
        assertEquals(TtsEngineId.GOOGLE_CLOUD, TtsEngineSelection.resolve(TtsEngineMode.AUTOMATIC, a))
    }

    @Test
    fun `offline automatic never picks cloud`() {
        val a = avail(s3 = false, s2 = false, system = true, online = false, meteredFallback = true, cloud = true)
        assertEquals(TtsEngineId.ANDROID_SYSTEM, TtsEngineSelection.resolve(TtsEngineMode.AUTOMATIC, a))
    }

    @Test
    fun `engine id round trip`() {
        TtsEngineId.entries.forEach { id ->
            assertEquals(id, TtsEngineId.fromKey(id.persistedKey))
            assertEquals(id, TtsEngineId.fromKey(id.name))
        }
        assertNull(TtsEngineId.fromKey("nope"))
    }

    @Test
    fun `mode round trip defaults to system`() {
        TtsEngineMode.entries.forEach { m -> assertEquals(m, TtsEngineMode.fromKey(m.persistedKey)) }
        assertEquals(TtsEngineMode.ANDROID_SYSTEM, TtsEngineMode.fromKey("garbage"))
    }

    @Test
    fun `cache key is stable and sensitive`() {
        fun key(text: String, voice: String = "M1", speed: Float = 1f) = TtsCacheKey.of(
            text = text, engineId = TtsEngineId.SUPERTONIC_3, voiceId = voice,
            language = "en", speed = speed, pitch = 1f, qualitySteps = 8,
        )
        val a = key("Hello world.")
        assertEquals(a, key("Hello world."))
        assertNotEquals(a, key("Hello world!"))
        assertNotEquals(a, key("Hello world.", voice = "F1"))
        assertNotEquals(a, key("Hello world.", speed = 1.5f))
    }
}
