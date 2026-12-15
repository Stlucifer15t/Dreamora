package my.dreamora.text_to_speech.engine.supertonic

import kotlinx.coroutines.runBlocking
import my.dreamora.text_to_speech.engine.TtsEngineId
import my.dreamora.text_to_speech.engine.TtsRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class SupertonicInferenceTest {
    @Test
    fun supertonic3ProducesSpeech() = smoke(SupertonicModels.SUPERTONIC_3)

    @Test
    fun supertonic2ProducesSpeech() = smoke(SupertonicModels.SUPERTONIC_2)

    private fun smoke(spec: TtsModelSpec) {
        val path = System.getenv("SUPERTONIC_SMOKE_MODELS")
        assumeNotNull(path)
        runBlocking {
            val client = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
            val models = TtsModelManager(File(checkNotNull(path)), TtsModelManager.okHttpDownloader(client))
            models.downloadModel(spec)
            assertTrue(models.verifyIntegrity(spec))
            val engine = SupertonicOnnxEngine(spec, models)
            try {
                val text = if (spec.engineId == TtsEngineId.SUPERTONIC_3) "<breath> The door opened, and the story began."
                else "The door opened, and the story began."
                val audio = engine.synthesize(TtsRequest(text, voiceId = "F1", language = "en", cacheKey = ""))
                assertEquals(44_100, audio.sampleRateHz)
                assertTrue("Invalid narration duration", audio.durationMs in 500L..15_000L)
                assertTrue("Expected a non-silent waveform", audio.pcm16.count { abs(it.toInt()) > 100 } > 2_000)
            } finally {
                engine.unload()
            }
        }
    }
}
