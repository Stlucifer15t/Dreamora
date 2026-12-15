package my.dreamora.text_to_speech.engine.supertonic

import kotlinx.coroutines.runBlocking
import my.dreamora.text_to_speech.engine.TtsCacheKey
import my.dreamora.text_to_speech.engine.TtsEngineException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class TtsModelManagerTest {
    @get:Rule val folder = TemporaryFolder()

    private val content = "pinned model contents"
    private val model = SupertonicModels.SUPERTONIC_3.copy(
        files = listOf(TtsModelFile("onnx/example.onnx", content.length.toLong(), TtsCacheKey.sha256Hex(content))),
    )

    @Test
    fun interruptedFileResumesAndIsOnlyInstalledAfterVerification() {
        val offsets = mutableListOf<Long>()
        val manager = TtsModelManager(folder.root) { _, partial, _, _ ->
            offsets.add(partial.length())
            if (offsets.size == 1) {
                partial.writeText(content.take(5))
                throw IOException("Interrupted transfer")
            }
            partial.appendText(content.drop(partial.length().toInt()))
        }
        assertThrows(IOException::class.java) { runBlocking { manager.downloadModel(model) } }
        assertFalse(manager.isModelComplete(model))
        runBlocking {
            manager.downloadModel(model)
            assertEquals(listOf(0L, 5L), offsets)
            assertTrue(manager.verifyIntegrity(model))
            manager.downloadModel(model)
            assertEquals(2, offsets.size)
            assertTrue(manager.deleteModel(model))
            assertFalse(manager.isModelComplete(model))
        }
    }

    @Test
    fun sameSizeCorruptionIsRetriedButNeverInstalled() {
        var attempts = 0
        val manager = TtsModelManager(folder.root) { _, partial, size, _ ->
            attempts++
            partial.writeText("x".repeat(size.toInt()))
        }
        assertThrows(TtsEngineException.ModelCorrupt::class.java) { runBlocking { manager.downloadModel(model) } }
        assertEquals(2, attempts)
        assertFalse(manager.isModelComplete(model))
        assertFalse(File(manager.modelDir(model), "example.onnx").exists())
    }

    @Test
    fun onlyKnownV3ExpressionsReachTheModel() {
        val map = LongArray(256) { it.toLong() }
        fun String.asModelText(expressions: Boolean): String =
            supertonicTextIds(this, "en", map, expressions).map { it.toInt().toChar() }.joinToString("")

        assertEquals("<en><sigh> Hello.</en>", "<sigh> <markup> Hello.</markup>".asModelText(true))
        assertEquals("<en>Hello.</en>", "<sigh> Hello.".asModelText(false))
    }
}
