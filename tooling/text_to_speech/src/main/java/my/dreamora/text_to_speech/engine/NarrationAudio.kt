package my.dreamora.text_to_speech.engine

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException

internal val narrationAudioAttributes: AudioAttributes
    get() = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

/** Plays at most one bounded PCM chunk without blocking the UI thread. */
internal suspend fun playNarrationAudio(audio: TtsAudio, onStart: suspend () -> Unit = {}) = withContext(Dispatchers.Default) {
    val bufferSize = AudioTrack.getMinBufferSize(audio.sampleRateHz, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
    if (bufferSize <= 0) throw TtsEngineException.AudioDecodingFailed("Audio output is unavailable")
    val track = AudioTrack(
        narrationAudioAttributes,
        AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(audio.sampleRateHz).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
        bufferSize, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE,
    )
    try {
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            throw TtsEngineException.AudioDecodingFailed("Could not open the audio output")
        }
        val samples = audio.pcm16
        var queued = track.write(samples, 0, samples.size, AudioTrack.WRITE_NON_BLOCKING)
        if (queued < 0) throw TtsEngineException.AudioDecodingFailed("The audio output rejected samples")
        onStart()
        ensureActive()
        track.play()
        var lastFrame = 0
        var lastProgress = SystemClock.elapsedRealtime()
        while (lastFrame < samples.size) {
            ensureActive()
            if (queued < samples.size) {
                val count = track.write(samples, queued, samples.size - queued, AudioTrack.WRITE_NON_BLOCKING)
                if (count < 0) throw TtsEngineException.AudioDecodingFailed("Audio output was interrupted")
                queued += count
            }
            val position = track.playbackHeadPosition
            if (position > lastFrame) {
                lastFrame = position
                lastProgress = SystemClock.elapsedRealtime()
            } else if (SystemClock.elapsedRealtime() - lastProgress > 5_000) {
                throw TtsEngineException.AudioDecodingFailed("Audio output stopped progressing")
            }
            if (lastFrame < samples.size) delay(16)
        }
    } finally {
        runCatching { track.pause() }
        runCatching { track.flush() }
        track.release()
    }
}

/** Bounded cache; no book text is stored in a filename or an index. Called under the synthesis lock. */
internal class NarrationAudioCache(private val root: File) {
    fun get(key: String): TtsAudio? {
        val file = File(root, "$key.pcm")
        if (!file.isFile) return null
        if (System.currentTimeMillis() - file.lastModified() > TTL_MS) {
            file.delete()
            return null
        }
        return try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                val rate = input.readInt()
                val count = input.readInt()
                if (rate != 44_100 || count !in 1..(rate * 60) || file.length() != 8L + count * 2L) {
                    throw IOException("Invalid cached narration")
                }
                val samples = ShortArray(count) { input.readShort() }
                file.setLastModified(System.currentTimeMillis())
                TtsAudio(samples, rate, count * 1000L / rate)
            }
        } catch (_: IOException) {
            file.delete()
            null
        }
    }

    fun put(key: String, audio: TtsAudio) {
        if (!root.mkdirs() && !root.isDirectory) return
        val file = File(root, "$key.pcm")
        val partial = File(root, "$key.part")
        try {
            DataOutputStream(partial.outputStream().buffered()).use { output ->
                output.writeInt(audio.sampleRateHz)
                output.writeInt(audio.pcm16.size)
                for (sample in audio.pcm16) output.writeShort(sample.toInt())
            }
            partial.renameTo(file)
        } catch (_: IOException) {
            // Full cache storage must not interrupt current speech.
        } finally {
            partial.delete()
        }
        val files = root.listFiles().orEmpty().sortedByDescending(File::lastModified)
        val now = System.currentTimeMillis()
        var retained = 0L
        for (entry in files) {
            val bytes = entry.length()
            if (entry.extension == "pcm" && now - entry.lastModified() <= TTL_MS && retained + bytes <= MAX_BYTES) {
                retained += bytes
            } else entry.delete()
        }
    }

    companion object {
        private const val TTL_MS = 30L * 24 * 60 * 60 * 1000
        private const val MAX_BYTES = 96L * 1024 * 1024
    }
}
