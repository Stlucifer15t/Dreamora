package my.dreamora.text_to_speech.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class WavDecoderTest {

    /** Build a minimal PCM16 mono WAV. */
    fun wav(samples: ShortArray, sampleRate: Int = 24000, channels: Int = 1, bits: Int = 16, format: Int = 1): ByteArray {
        val byteRate = sampleRate * channels * bits / 8
        val blockAlign = channels * bits / 8
        val dataSize = samples.size * 2
        val out = ByteArrayOutputStream()
        fun wStr(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        fun wInt(v: Int) { out.write(v and 0xFF); out.write((v shr 8) and 0xFF); out.write((v shr 16) and 0xFF); out.write((v shr 24) and 0xFF) }
        fun wShort(v: Int) { out.write(v and 0xFF); out.write((v shr 8) and 0xFF) }
        wStr("RIFF"); wInt(36 + dataSize); wStr("WAVE")
        wStr("fmt "); wInt(16); wShort(format); wShort(channels); wInt(sampleRate); wInt(byteRate); wShort(blockAlign); wShort(bits)
        wStr("data"); wInt(dataSize)
        samples.forEach { s -> wShort(s.toInt() and 0xFFFF) }
        return out.toByteArray()
    }

    @Test
    fun `decodes PCM16 mono wav round trip`() {
        val samples = shortArrayOf(0, 1, -1, 32767, -32768, 1234, -4321, 100)
        val bytes = wav(samples, sampleRate = 44100)
        val (pcm, rate) = WavDecoder.decodePcm16MonoWav(bytes)
        assertEquals(44100, rate)
        assertEquals(samples.toList(), pcm.toList())
    }

    @Test
    fun `skips extra chunks before data`() {
        // insert a LIST chunk between fmt and data
        val samples = shortArrayOf(5, 6, 7)
        val base = wav(samples)
        // rebuild with a LIST chunk inserted at offset 36
        val prefix = base.copyOfRange(0, 36)
        val data = base.copyOfRange(36, base.size)
        val listChunk = ByteArray(8 + 4).also { "LIST".toByteArray(Charsets.US_ASCII).copyInto(it, 0); it[4] = 4; it[8] = 'x'.code.toByte() }
        val combined = prefix + listChunk + data
        val riffSize = combined.size - 8
        combined[4] = (riffSize and 0xFF).toByte(); combined[5] = ((riffSize shr 8) and 0xFF).toByte()
        combined[6] = ((riffSize shr 16) and 0xFF).toByte(); combined[7] = ((riffSize shr 24) and 0xFF).toByte()
        val (pcm, _) = WavDecoder.decodePcm16MonoWav(combined)
        assertEquals(samples.toList(), pcm.toList())
    }

    @Test
    fun `rejects garbage and wrong formats`() {
        assertThrows(Exception::class.java) { WavDecoder.decodePcm16MonoWav(ByteArray(4)) }
        assertThrows(Exception::class.java) { WavDecoder.decodePcm16MonoWav("not a wav at all".toByteArray()) }
        assertThrows(Exception::class.java) { WavDecoder.decodePcm16MonoWav(wav(shortArrayOf(1), channels = 2)) }
        assertThrows(Exception::class.java) { WavDecoder.decodePcm16MonoWav(wav(shortArrayOf(1), bits = 8)) }
        assertThrows(Exception::class.java) { WavDecoder.decodePcm16MonoWav(wav(shortArrayOf(1), format = 3)) }
    }
}

class GoogleCloudTtsEngineMappingTest {
    @Test fun `pitch multiplier to semitones is monotonic + correct`() {
        assertEquals(0f, GoogleCloudTtsEngine.pitchMultiplierToSemitones(1f), 1e-4f)
        assertEquals(12f, GoogleCloudTtsEngine.pitchMultiplierToSemitones(2f), 1e-3f)
        assertEquals(-12f, GoogleCloudTtsEngine.pitchMultiplierToSemitones(0.5f), 1e-3f)
        assertEquals(7.02f, GoogleCloudTtsEngine.pitchMultiplierToSemitones(1.5f), 1e-2f)
        assertTrue(GoogleCloudTtsEngine.pitchMultiplierToSemitones(99f) <= 20f)
        assertTrue(GoogleCloudTtsEngine.pitchMultiplierToSemitones(0.001f) >= -20f)
    }
    @Test fun `volume multiplier to dB`() {
        assertEquals(0f, GoogleCloudTtsEngine.volumeMultiplierToGainDb(1f), 1e-4f)
        assertEquals(6.0206f, GoogleCloudTtsEngine.volumeMultiplierToGainDb(2f), 1e-3f)   // +6dB = 2x amplitude
        assertEquals(-96f, GoogleCloudTtsEngine.volumeMultiplierToGainDb(0f), 1e-4f)
        assertTrue(GoogleCloudTtsEngine.volumeMultiplierToGainDb(99f) <= 16f)
    }
    @Test fun `voice family detection`() {
        assertEquals("Neural2", GoogleCloudTtsEngine.voiceFamilyOf("en-US-Neural2-F"))
        assertEquals("WaveNet", GoogleCloudTtsEngine.voiceFamilyOf("en-US-WaveNet-D"))
        assertEquals("Standard", GoogleCloudTtsEngine.voiceFamilyOf("en-US-Standard-A"))
        assertEquals("Studio", GoogleCloudTtsEngine.voiceFamilyOf("en-US-Studio-Q"))
    }
}
