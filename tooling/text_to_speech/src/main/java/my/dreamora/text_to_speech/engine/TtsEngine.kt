package my.dreamora.text_to_speech.engine

/**
 * One text-to-speech backend. Every engine in the app (Android system TTS, Google Cloud TTS,
 * Supertonic 2, Supertonic 3) implements this so the shared audiobook player never needs to
 * know which one is speaking.
 *
 * Implementations must be safe to call from a background thread; [synthesize] must not block
 * the main UI thread. An engine that is not ready throws [TtsEngineException] — it never
 * returns silence, never pretends to have produced audio, and never crashes the caller.
 */
interface TtsEngine {

    /** Stable id, persisted in settings. */
    val id: TtsEngineId

    /** What this engine can actually do. The UI only offers controls whose capability is true. */
    val capabilities: TtsCapabilities

    /** True when the engine can synthesize right now (model downloaded, proxy reachable, system voice installed...). */
    suspend fun isAvailable(): Boolean

    /** Voices this engine currently exposes. Empty when unavailable. */
    suspend fun listVoices(): List<TtsVoice>

    /**
     * Synthesize [text] with [voice]. Returns real audio; throws [TtsEngineException] on any
     * failure. [cacheKey] is the stable content key the caller derived — engines may use it to
     * skip repeated work but must not return cached audio for different text.
     */
    suspend fun synthesize(request: TtsRequest): TtsAudio

    /** Stop any in-flight work for this engine. Must not throw. */
    fun cancel()

    /** Release models/tensors/sessions. The engine can be [isAvailable] checked again later. */
    suspend fun unload()
}

/** Which engines exist. */
enum class TtsEngineId(val persistedKey: String) {
    /** Android's own `android.speech.tts.TextToSpeech`, with whatever voices are installed. Separate from Google Cloud TTS. */
    ANDROID_SYSTEM("android_system"),

    /** Google Cloud Text-to-Speech via a secure backend proxy. Never holds API credentials. */
    GOOGLE_CLOUD("google_cloud"),

    /** Supertonic 3 on-device ONNX, model downloaded on demand. */
    SUPERTONIC_3("supertonic_3"),

    /** Supertonic 2 on-device ONNX, model downloaded on demand. */
    SUPERTONIC_2("supertonic_2"),
    ;

    companion object {
        fun fromKey(key: String?): TtsEngineId? =
            entries.firstOrNull { it.persistedKey == key || it.name == key }
    }
}

/**
 * User-facing engine selection. [AUTOMATIC] resolves to a concrete [TtsEngineId] at play time
 * with [TtsEngineSelection]; it is never persisted as the engine that actually speaks.
 */
enum class TtsEngineMode(val persistedKey: String) {
    GOOGLE_CLOUD("google_cloud"),
    SUPERTONIC_3("supertonic_3"),
    SUPERTONIC_2("supertonic_2"),
    ANDROID_SYSTEM("android_system"),
    AUTOMATIC("automatic"),
    ;

    companion object {
        fun fromKey(key: String?): TtsEngineMode =
            entries.firstOrNull { it.persistedKey == key || it.name == key } ?: ANDROID_SYSTEM
    }
}

/** Honest capability surface. A control is only rendered when its capability is true. */
data class TtsCapabilities(
    /** Speaking speed. */
    val speed: Boolean = true,
    /** Pitch. */
    val pitch: Boolean = false,
    /** Volume handled by the engine (vs. Android audio volume). */
    val volume: Boolean = false,
    /** SSML input supported (Google Cloud). */
    val ssml: Boolean = false,
    /** Inline expression tags such as `<laugh>`, `<breath>`, `<sigh>`. */
    val expressionTags: Boolean = false,
    /** Works with no network after model download. */
    val offline: Boolean = false,
    /** Sentence-level position callbacks for highlighting. */
    val sentenceHighlight: Boolean = false,
    /** Word-level position callbacks for highlighting. */
    val wordHighlight: Boolean = false,
    /** Languages offered. */
    val languages: Set<String> = emptySet(),
)

/** A voice inside an engine. */
data class TtsVoice(
    val id: String,
    val name: String,
    val engineId: TtsEngineId,
    val language: String,
    val locale: String? = null,
    val gender: String? = null,
    val qualityTier: String? = null,
    val needsNetwork: Boolean = false,
    /** Engine-specific extra (e.g. Google voice family Neural2/WaveNet/Standard/Studio). */
    val family: String? = null,
)

/** One synthesis request. */
data class TtsRequest(
    /** Text or SSML. When [isSsml] the engine must not re-wrap it. */
    val text: String,
    val isSsml: Boolean = false,
    val voiceId: String,
    val language: String,
    /** 1.0 = normal. Clamped by the engine to its supported range. */
    val speed: Float = 1.0f,
    /** 1.0 = normal. Only applied when capability `pitch`. */
    val pitch: Float = 1.0f,
    /** 0..1. Only applied when capability `volume`. */
    val volume: Float = 1.0f,
    /** 1 = fastest offline; higher = better quality slower (Supertonic total-step). */
    val qualitySteps: Int = 8,
    /** Pronunciation applied before synthesis; also applied by [NarrationPreprocessor]. */
    val ssmlAudioBreakBetweenSentencesMs: Int = 0,
    /** Stable cache key derived from text+engine+voice+settings; see `TtsCacheKey`. */
    val cacheKey: String,
    val expressions: Boolean = true,
)

/** Real generated audio. */
data class TtsAudio(
    /** PCM16 little-endian mono samples. */
    val pcm16: ShortArray,
    val sampleRateHz: Int,
    /** Silence prepended/appended is the caller's business; engines return exactly what the model made. */
    val durationMs: Long,
) {
    fun byteSize(): Long = pcm16.size.toLong() * 2
}

/** Typed failure. The reader must survive every case. */
sealed class TtsEngineException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class MissingModel(engineId: TtsEngineId, message: String) : TtsEngineException(message)
    class ModelCorrupt(message: String, cause: Throwable? = null) : TtsEngineException(message, cause)
    class DownloadFailed(message: String, cause: Throwable? = null) : TtsEngineException(message, cause)
    class InsufficientStorage(message: String) : TtsEngineException(message)
    class UnsupportedLanguage(message: String) : TtsEngineException(message)
    class AuthenticationFailed(message: String) : TtsEngineException(message)
    class NetworkInterrupted(message: String, cause: Throwable? = null) : TtsEngineException(message, cause)
    class AudioDecodingFailed(message: String, cause: Throwable? = null) : TtsEngineException(message, cause)
    class OutOfMemory(message: String, cause: Throwable? = null) : TtsEngineException(message, cause)
    class UnsupportedGpu(message: String) : TtsEngineException(message)
    class EngineUnavailable(message: String) : TtsEngineException(message)
    class Cancelled(message: String = "cancelled") : TtsEngineException(message)
}
