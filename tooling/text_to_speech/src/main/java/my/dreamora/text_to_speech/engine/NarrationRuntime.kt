package my.dreamora.text_to_speech.engine

import android.app.ActivityManager
import android.content.Context
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Process
import android.os.SystemClock
import androidx.annotation.MainThread
import androidx.annotation.StringRes
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import my.dreamora.strings.R
import my.dreamora.text_to_speech.engine.supertonic.SupertonicModels
import my.dreamora.text_to_speech.engine.supertonic.SupertonicOnnxEngine
import my.dreamora.text_to_speech.engine.supertonic.TtsModelManager
import my.dreamora.text_to_speech.engine.supertonic.TtsModelSpec
import okhttp3.OkHttpClient
import timber.log.Timber
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class OfflineVoiceSettings(
    val voice: String,
    val language: String,
    val speed: Float = 1f,
    val expressions: Boolean = true,
)

data class NarrationSettings(
    val mode: TtsEngineMode,
    val voices: Map<TtsEngineId, OfflineVoiceSettings>,
    val cacheAudio: Boolean = true,
    val lowMemory: Boolean = false,
)

data class NarrationVoice(val engine: TtsEngineId, val voice: OfflineVoiceSettings)

data class LocalModelStatus(
    val ready: Boolean = false,
    val downloading: Boolean = false,
    val removing: Boolean = false,
    val bytes: Long = 0,
    @StringRes val error: Int? = null,
)

/** Shared by the Settings screen and reader sessions. Owns one loaded neural engine at a time. */
@Singleton
class NarrationRuntime @Inject constructor(@ApplicationContext private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store = context.getSharedPreferences("narration", Context.MODE_PRIVATE)
    private val cache = NarrationAudioCache(File(context.cacheDir, "narration"))
    private val models = TtsModelManager(
        File(context.noBackupFilesDir, "narration-models"),
        TtsModelManager.okHttpDownloader(OkHttpClient.Builder().readTimeout(45, TimeUnit.SECONDS).build()),
    )
    val modelSpecs = listOf(SupertonicModels.SUPERTONIC_3, SupertonicModels.SUPERTONIC_2)
    private val engines by lazy { modelSpecs.associate { it.engineId to SupertonicOnnxEngine(it, models, ::checkMemory) } }
    private val memoryManager = context.getSystemService(ActivityManager::class.java)
    val localSupported: Boolean = Process.is64Bit()

    private val _settings = MutableStateFlow(loadSettings())
    val settings = _settings.asStateFlow()
    private val _modelStatus = MutableStateFlow<Map<TtsEngineId, LocalModelStatus>>(emptyMap())
    val modelStatus = _modelStatus.asStateFlow()
    private val _freeBytes = MutableStateFlow(0L)
    val freeBytes = _freeBytes.asStateFlow()
    private val _previewEngine = MutableStateFlow<TtsEngineId?>(null)
    val previewEngine = _previewEngine.asStateFlow()
    private val _previewError = MutableStateFlow<Int?>(null)
    val previewError = _previewError.asStateFlow()
    private val _readerPlaying = MutableStateFlow(false)
    val readerPlaying = _readerPlaying.asStateFlow()

    private val readerLock = Any()
    private var readerOwner: Any? = null
    private var previewJob: Job? = null
    private var downloadJob: Job? = null
    private val synthesisLock = Mutex()
    private var loadedEngine: SupertonicOnnxEngine? = null
    private var idleJob: Job? = null
    private val playbackLock = Mutex()

    init {
        refreshStorage()
    }

    @MainThread
    fun refreshStorage() {
        scope.launch {
            _freeBytes.value = models.availableBytes()
            for (spec in modelSpecs) {
                val status = readStatus(spec)
                updateStatus(spec) { if (it.downloading || it.removing) it else status.copy(error = it.error) }
            }
        }
    }

    @MainThread
    fun setMode(value: TtsEngineMode) {
        if (value !in LOCAL_MODES) return
        stopPreview()
        save(_settings.value.copy(mode = value))
    }

    @MainThread
    fun setVoice(id: TtsEngineId, value: OfflineVoiceSettings) {
        val spec = SupertonicModels.forEngine(id) ?: return
        if (value.voice !in spec.voices || value.language !in spec.languages) return
        stopPreview()
        val speed = value.speed.takeIf(Float::isFinite)?.coerceIn(0.7f, 2f) ?: 1f
        save(_settings.value.copy(voices = _settings.value.voices + (id to value.copy(speed = speed))))
    }

    @MainThread
    fun setCacheAudio(value: Boolean) = save(_settings.value.copy(cacheAudio = value))

    @MainThread
    fun setLowMemory(value: Boolean) = save(_settings.value.copy(lowMemory = value))

    @MainThread
    fun reset() {
        stopPreview()
        save(defaultSettings())
    }

    @MainThread
    fun download(spec: TtsModelSpec) {
        if (!localSupported || _modelStatus.value.values.any { it.downloading } ||
            _modelStatus.value[spec.engineId]?.removing == true
        ) return
        updateStatus(spec) { it.copy(downloading = true, error = null) }
        downloadJob = scope.launch {
            var failure: Int? = null
            try {
                var lastUpdate = 0L
                models.downloadModel(spec) { bytes ->
                    val now = SystemClock.elapsedRealtime()
                    if (bytes == spec.totalBytes || now - lastUpdate > 150L) {
                        lastUpdate = now
                        updateStatus(spec) { it.copy(bytes = bytes) }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w(error, "Narration model download failed")
                failure = when (error) {
                    is TtsEngineException.InsufficientStorage -> R.string.narration_no_storage
                    is TtsEngineException.ModelCorrupt -> R.string.narration_download_corrupt
                    else -> R.string.narration_download_error
                }
            } finally {
                withContext(NonCancellable) {
                    val status = readStatus(spec)
                    updateStatus(spec) { status.copy(error = failure) }
                    _freeBytes.value = models.availableBytes()
                }
            }
        }
    }

    @MainThread
    fun pauseDownload() {
        downloadJob?.cancel()
    }

    @MainThread
    fun remove(spec: TtsModelSpec) {
        if (_readerPlaying.value || _modelStatus.value[spec.engineId]?.let { it.downloading || it.removing } == true) return
        stopPreview()
        updateStatus(spec) { it.copy(removing = true, ready = false, error = null) }
        scope.launch {
            val removed = synthesisLock.withLock {
                if (loadedEngine?.id == spec.engineId) unloadEngine()
                models.deleteModel(spec)
            }
            if (TtsEngineId.fromKey(_settings.value.mode.persistedKey) == spec.engineId) {
                setMode(TtsEngineMode.ANDROID_SYSTEM)
            }
            val status = readStatus(spec)
            updateStatus(spec) { status.copy(error = if (removed) null else R.string.narration_remove_error) }
            _freeBytes.value = models.availableBytes()
        }
    }

    fun resolve(options: NarrationSettings): NarrationVoice? {
        if (!localSupported) return null
        val resolved = when (options.mode) {
            TtsEngineMode.AUTOMATIC -> {
                // Low-memory devices keep the installed system voice in Automatic mode.
                if (options.lowMemory || memoryManager?.isLowRamDevice == true) return null
                TtsEngineSelection.resolveAutomatic(TtsEngineSelection.Availability(
                    androidSystemAvailable = true,
                    supertonic3Downloaded = modelStatus.value[TtsEngineId.SUPERTONIC_3]?.ready == true,
                    supertonic2Downloaded = modelStatus.value[TtsEngineId.SUPERTONIC_2]?.ready == true,
                ))
            }
            TtsEngineMode.SUPERTONIC_3 -> TtsEngineId.SUPERTONIC_3
            TtsEngineMode.SUPERTONIC_2 -> TtsEngineId.SUPERTONIC_2
            else -> null
        }
        return resolved?.let { id -> options.voices[id]?.let { NarrationVoice(id, it) } }
    }

    @MainThread
    fun preview(engine: TtsEngineId, text: String) {
        if (!localSupported || text.isBlank() || _readerPlaying.value || _modelStatus.value[engine]?.ready != true) return
        val voice = settings.value.voices[engine] ?: return
        stopPreview()
        _previewError.value = null
        _previewEngine.value = engine
        previewJob = scope.launch {
            try {
                val chunks = narrationChunks(text, voice.language).iterator()
                if (!chunks.hasNext()) throw TtsEngineException.UnsupportedLanguage("No narration text")
                var audio = synthesize(chunks.next().text, NarrationVoice(engine, voice))
                withPreviewFocus {
                    play(audio)
                    while (chunks.hasNext()) {
                        audio = synthesize(chunks.next().text, NarrationVoice(engine, voice))
                        play(audio)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w(error, "Narration voice preview failed")
                _previewError.value = narrationError(error)
            } finally {
                if (previewJob === coroutineContext[Job]) _previewEngine.value = null
            }
        }
    }

    @MainThread
    fun stopPreview() {
        previewJob?.cancel()
        previewJob = null
        _previewEngine.value = null
        _previewError.value = null
    }

    fun setReaderPlaying(owner: Any, playing: Boolean) {
        synchronized(readerLock) {
            if (playing) readerOwner = owner else if (readerOwner === owner) readerOwner = null
            _readerPlaying.value = readerOwner != null
        }
        if (playing) scope.launch { stopPreview() }
    }

    internal suspend fun synthesize(text: String, profile: NarrationVoice): TtsAudio = withContext(Dispatchers.IO) {
        synthesisLock.withLock {
            val spec = checkNotNull(SupertonicModels.forEngine(profile.engine))
            if (!models.isModelComplete(spec)) throw TtsEngineException.MissingModel(profile.engine, spec.displayName)
            val voice = profile.voice
            val steps = 8
            val keepAudio = settings.value.cacheAudio
            val key = TtsCacheKey.of(
                text, profile.engine, voice.voice, voice.language, voice.speed, 1f, steps,
                expressionMode = voice.expressions.toString(),
                preprocessorVersion = "${NarrationPreprocessor.VERSION}-${spec.revision}",
            )
            if (keepAudio) cache.get(key)?.let { return@withLock it }
            val engine = engines.getValue(profile.engine)
            if (loadedEngine !== engine) {
                unloadEngine()
                loadedEngine = engine
            }
            idleJob?.cancel()
            try {
                engine.synthesize(TtsRequest(
                    text = text, voiceId = voice.voice, language = voice.language, speed = voice.speed,
                    qualitySteps = steps, cacheKey = key, expressions = voice.expressions,
                )).also { if (keepAudio) cache.put(key, it) }
            } finally {
                idleJob = scope.launch(Dispatchers.Default) {
                    delay(if (settings.value.lowMemory) 10_000 else 60_000)
                    synthesisLock.withLock { unloadEngine() }
                }
            }
        }
    }

    internal suspend fun play(audio: TtsAudio, onStart: suspend () -> Unit = {}) {
        playbackLock.withLock { playNarrationAudio(audio, onStart) }
    }

    private suspend fun withPreviewFocus(block: suspend () -> Unit) {
        val manager = context.getSystemService(AudioManager::class.java)
            ?: throw TtsEngineException.AudioDecodingFailed("Audio manager unavailable")
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(narrationAudioAttributes)
            .setOnAudioFocusChangeListener { if (it < 0) previewJob?.cancel() }
            .build()
        if (_readerPlaying.value || manager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            throw TtsEngineException.AudioDecodingFailed("Audio focus unavailable")
        }
        try {
            block()
        } finally {
            manager.abandonAudioFocusRequest(request)
        }
    }

    private suspend fun unloadEngine() {
        loadedEngine?.unload()
        loadedEngine = null
    }

    private fun checkMemory() {
        if (!localSupported) throw TtsEngineException.EngineUnavailable("Local narration requires a 64-bit app process")
        val memory = ActivityManager.MemoryInfo()
        memoryManager?.getMemoryInfo(memory)
        if (memory.lowMemory) throw TtsEngineException.OutOfMemory("The device is low on memory")
    }

    private suspend fun readStatus(spec: TtsModelSpec): LocalModelStatus = withContext(Dispatchers.IO) {
        LocalModelStatus(ready = models.isModelComplete(spec), bytes = models.bytesStored(spec))
    }

    private fun updateStatus(spec: TtsModelSpec, update: (LocalModelStatus) -> LocalModelStatus) {
        _modelStatus.update { all -> all + (spec.engineId to update(all[spec.engineId] ?: LocalModelStatus())) }
    }

    private fun defaultSettings() = NarrationSettings(
        mode = TtsEngineMode.ANDROID_SYSTEM,
        voices = modelSpecs.associate { spec ->
            val language = Locale.getDefault().language.takeIf { it in spec.languages }
                ?: if (spec.supportsAgnosticLang) "na" else "en"
            spec.engineId to OfflineVoiceSettings(voice = spec.voices.first(), language = language)
        },
    )

    private fun loadSettings(): NarrationSettings {
        val defaults = defaultSettings()
        val mode = TtsEngineMode.fromKey(store.getString("engine", null)).takeIf { it in LOCAL_MODES } ?: defaults.mode
        val profiles = modelSpecs.associate { spec ->
            val key = spec.versionKey
            val fallback = defaults.voices.getValue(spec.engineId)
            val voice = store.getString("$key.voice", null)?.takeIf { it in spec.voices } ?: fallback.voice
            val language = store.getString("$key.language", null)?.takeIf { it in spec.languages } ?: fallback.language
            val speed = store.getFloat("$key.speed", 1f).takeIf(Float::isFinite)?.coerceIn(0.7f, 2f) ?: 1f
            spec.engineId to OfflineVoiceSettings(voice, language, speed, store.getBoolean("$key.expressions", true))
        }
        return NarrationSettings(mode, profiles, store.getBoolean("cache", true), store.getBoolean("low_memory", false))
    }

    private fun save(value: NarrationSettings) {
        val edit = store.edit().putString("engine", value.mode.persistedKey)
            .putBoolean("cache", value.cacheAudio).putBoolean("low_memory", value.lowMemory)
        for (spec in modelSpecs) {
            val profile = value.voices.getValue(spec.engineId)
            val key = spec.versionKey
            edit.putString("$key.voice", profile.voice).putString("$key.language", profile.language)
                .putFloat("$key.speed", profile.speed).putBoolean("$key.expressions", profile.expressions)
        }
        edit.apply()
        _settings.value = value
    }

    companion object {
        private val LOCAL_MODES = setOf(TtsEngineMode.ANDROID_SYSTEM, TtsEngineMode.SUPERTONIC_3, TtsEngineMode.SUPERTONIC_2, TtsEngineMode.AUTOMATIC)
    }
}

@StringRes
fun narrationError(error: Exception): Int = when (error) {
    is TtsEngineException.MissingModel -> R.string.narration_model_missing
    is TtsEngineException.OutOfMemory -> R.string.narration_memory_error
    is TtsEngineException.UnsupportedLanguage -> R.string.narration_language_error
    is TtsEngineException.AudioDecodingFailed -> R.string.narration_output_error
    else -> R.string.narration_synthesis_error
}
