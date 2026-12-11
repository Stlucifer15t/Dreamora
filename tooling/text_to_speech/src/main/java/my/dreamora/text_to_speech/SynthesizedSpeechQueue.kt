package my.dreamora.text_to_speech

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import my.dreamora.text_to_speech.engine.NarrationRuntime
import my.dreamora.text_to_speech.engine.NarrationVoice
import my.dreamora.text_to_speech.engine.TtsAudio
import my.dreamora.text_to_speech.engine.TtsEngineException
import my.dreamora.text_to_speech.engine.narrationChunks

/** Translates file-based/model audio into the reader's existing utterance events. */
internal class SynthesizedSpeechQueue<T>(
    scope: CoroutineScope,
    runtime: NarrationRuntime,
    onChunkStart: suspend (T, String, IntRange, Boolean) -> Unit,
    onItemFinished: suspend (T) -> Unit,
    onError: (Exception) -> Unit,
) {
    private data class Request<T>(val text: String, val item: T, val profile: NarrationVoice, val start: Int)
    private data class Chunk<T>(
        val item: T,
        val sourceText: String,
        val audio: TtsAudio? = null,
        val range: IntRange? = null,
        val first: Boolean = false,
        val last: Boolean = false,
        val failure: Exception? = null,
    )
    private val requests = Channel<Request<T>>(Channel.UNLIMITED)

    private val job = scope.launch(Dispatchers.Default) {
        // A rendezvous boundary lets synthesis build only the next chunk while the current one plays.
        val chunks = flow {
            for ((text, item, profile, start) in requests) {
                val parts = narrationChunks(text, profile.voice.language).dropWhile { it.range.last < start }.iterator()
                var first = true
                if (!parts.hasNext()) emit(Chunk(item, text, last = true))
                while (parts.hasNext()) {
                    val part = parts.next()
                    val audio = try {
                        runtime.synthesize(part.text, profile)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        // Let an already playing chunk finish before showing the next chunk's error.
                        emit(Chunk(item, text, failure = error))
                        return@flow
                    }
                    emit(Chunk(item, text, audio, part.range, first = first, last = !parts.hasNext()))
                    first = false
                }
            }
        }
        try {
            val prepared = if (runtime.settings.value.lowMemory) chunks else chunks.buffer(0)
            prepared.collect { chunk ->
                chunk.failure?.let { throw it }
                if (chunk.audio != null && chunk.range != null) {
                    runtime.play(chunk.audio) {
                        withContext(Dispatchers.Main.immediate) {
                            onChunkStart(chunk.item, chunk.sourceText, chunk.range, chunk.first)
                        }
                    }
                }
                if (chunk.last) {
                    if (chunk.audio != null) delay(150)
                    withContext(Dispatchers.Main.immediate) { onItemFinished(chunk.item) }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            withContext(Dispatchers.Main.immediate) { onError(error) }
        } catch (error: OutOfMemoryError) {
            withContext(Dispatchers.Main.immediate) {
                onError(TtsEngineException.OutOfMemory("Not enough memory to play narration", error))
            }
        } finally {
            requests.cancel()
        }
    }

    fun enqueue(text: String, item: T, profile: NarrationVoice, start: Int) {
        requests.trySend(Request(text, item, profile, start))
    }

    fun stop() {
        requests.cancel()
        job.cancel()
    }
}
