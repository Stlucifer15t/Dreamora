package my.dreamora.text_to_speech.engine.supertonic

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import my.dreamora.text_to_speech.engine.NarrationPreprocessor
import my.dreamora.text_to_speech.engine.TtsAudio
import my.dreamora.text_to_speech.engine.TtsCapabilities
import my.dreamora.text_to_speech.engine.TtsEngine
import my.dreamora.text_to_speech.engine.TtsEngineException
import my.dreamora.text_to_speech.engine.TtsEngineId
import my.dreamora.text_to_speech.engine.TtsRequest
import my.dreamora.text_to_speech.engine.TtsVoice
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Locale
import java.util.Random
import kotlin.math.roundToInt

/** CPU port of Supertone's published ONNX examples (MIT). Each release loads its own
 * config, character index, graphs and voice tensors from its pinned installation. */
class SupertonicOnnxEngine(
    private val spec: TtsModelSpec,
    private val models: TtsModelManager,
    private val checkMemory: () -> Unit = {},
) : TtsEngine {
    override val id = spec.engineId
    override val capabilities = TtsCapabilities(
        expressionTags = id == TtsEngineId.SUPERTONIC_3,
        offline = true,
        sentenceHighlight = true,
        languages = spec.languages,
    )

    private val sessionLock = Mutex()
    private val runLock = Any()
    private var sessions: SupertonicSessions? = null
    private var activeRun: OrtSession.RunOptions? = null

    override suspend fun isAvailable(): Boolean = withContext(Dispatchers.IO) { models.isModelComplete(spec) }

    override suspend fun listVoices(): List<TtsVoice> = if (isAvailable()) {
        spec.voices.map { TtsVoice(id = it, name = it, engineId = id, language = "") }
    } else emptyList()

    override suspend fun synthesize(request: TtsRequest): TtsAudio = withContext(Dispatchers.Default) {
        sessionLock.withLock {
            val language = request.language.lowercase(Locale.ROOT).substringBefore('-')
            if (language !in spec.languages) throw TtsEngineException.UnsupportedLanguage(language)
            if (request.voiceId !in spec.voices || request.isSsml) {
                throw TtsEngineException.EngineUnavailable("Choose a supported voice and plain text")
            }
            if (!models.isModelComplete(spec)) {
                throw TtsEngineException.MissingModel(id, "${spec.displayName} is not installed")
            }
            try {
                checkMemory()
                val model = sessions ?: SupertonicSessions.open(models.modelDir(spec), spec).also { sessions = it }
                ensureActive()
                OrtSession.RunOptions().use { options ->
                    synchronized(runLock) { activeRun = options }
                    try {
                        coroutineScope {
                            val terminateOnCancel = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                                try {
                                    awaitCancellation()
                                } finally {
                                    this@SupertonicOnnxEngine.cancel()
                                }
                            }
                            try {
                                model.synthesize(request, language, options)
                            } finally {
                                terminateOnCancel.cancel()
                            }
                        }
                    } finally {
                        synchronized(runLock) { activeRun = null }
                    }
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: OutOfMemoryError) {
                closeSessions()
                throw TtsEngineException.OutOfMemory("Not enough memory for ${spec.displayName}", failure)
            } catch (failure: LinkageError) {
                closeSessions()
                throw TtsEngineException.EngineUnavailable("ONNX Runtime is unavailable on this device")
            } catch (failure: TtsEngineException) {
                if (failure is TtsEngineException.OutOfMemory) closeSessions()
                throw failure
            } catch (failure: Exception) {
                ensureActive()
                closeSessions()
                throw TtsEngineException.ModelCorrupt("${spec.displayName} could not synthesize this passage", failure)
            }
        }
    }

    override fun cancel() {
        synchronized(runLock) { runCatching { activeRun?.setTerminate(true) } }
    }

    override suspend fun unload() = withContext(Dispatchers.Default) { sessionLock.withLock { closeSessions() } }

    private fun closeSessions() {
        sessions?.close()
        sessions = null
    }
}

private class SupertonicSessions(
    private val environment: OrtEnvironment,
    private val directory: File,
    private val spec: TtsModelSpec,
    private val config: ModelConfig,
    private val index: LongArray,
    private val resources: List<AutoCloseable>,
    private val durationPredictor: OrtSession,
    private val textEncoder: OrtSession,
    private val vectorEstimator: OrtSession,
    private val vocoder: OrtSession,
) : AutoCloseable {
    private val random = Random()
    private var voiceId: String? = null
    private var voiceStyle: VoiceStyle? = null

    suspend fun synthesize(request: TtsRequest, language: String, options: OrtSession.RunOptions): TtsAudio {
        val tokens = supertonicTextIds(
            request.text, language, index, request.expressions && spec.engineId == TtsEngineId.SUPERTONIC_3,
        )
        val style = voice(request.voiceId)
        val steps = request.qualitySteps.coerceIn(1, 12)
        val speed = request.speed.takeIf(Float::isFinite)?.coerceIn(0.7f, 2f) ?: 1f
        val textShape = longArrayOf(1, tokens.size.toLong())
        val textMaskShape = longArrayOf(1, 1, tokens.size.toLong())
        OnnxTensor.createTensor(environment, LongBuffer.wrap(tokens), textShape).use { ids ->
            tensor(FloatArray(tokens.size) { 1f }, textMaskShape).use { mask ->
                val textInputs = mapOf("text_ids" to ids, "text_mask" to mask)
                val seconds = durationPredictor.run(textInputs + ("style_dp" to style.duration), options).use { output ->
                    (output[0] as OnnxTensor).floatBuffer.get() / speed
                }
                val samples = (seconds * config.sampleRate).toInt()
                if (!seconds.isFinite() || samples !in 1..(config.sampleRate * MAX_AUDIO_SECONDS)) {
                    throw TtsEngineException.AudioDecodingFailed("The model predicted an invalid audio duration")
                }
                val latentLength = (samples + config.samplesPerLatent - 1) / config.samplesPerLatent
                val latentShape = longArrayOf(1, config.latentChannels.toLong(), latentLength.toLong())
                val noisyLatent = FloatArray(config.latentChannels * latentLength) { random.nextGaussian().toFloat() }
                textEncoder.run(textInputs + ("style_ttl" to style.text), options).use { encoding ->
                    tensor(noisyLatent, latentShape).use { noise ->
                        return generateWaveform(
                            noise, encoding[0] as OnnxTensor, style.text, mask, latentLength, samples, steps, options,
                        )
                    }
                }
            }
        }
    }

    private suspend fun generateWaveform(
        noise: OnnxTensor,
        textEmbedding: OnnxTensor,
        textStyle: OnnxTensor,
        textMask: OnnxTensor,
        latentLength: Int,
        samples: Int,
        steps: Int,
        options: OrtSession.RunOptions,
    ): TtsAudio {
        tensor(FloatArray(latentLength) { 1f }, longArrayOf(1, 1, latentLength.toLong())).use { latentMask ->
            tensor(floatArrayOf(steps.toFloat()), longArrayOf(1)).use { totalSteps ->
                var prior: OrtSession.Result? = null
                try {
                    val inputs = mutableMapOf(
                        "text_emb" to textEmbedding, "style_ttl" to textStyle, "text_mask" to textMask,
                        "latent_mask" to latentMask, "total_step" to totalSteps,
                    )
                    repeat(steps) { step ->
                        kotlin.coroutines.coroutineContext.ensureActive()
                        tensor(floatArrayOf(step.toFloat()), longArrayOf(1)).use { currentStep ->
                            inputs["current_step"] = currentStep
                            inputs["noisy_latent"] = (prior?.get(0) as? OnnxTensor) ?: noise
                            val next = vectorEstimator.run(inputs, options)
                            prior?.close()
                            prior = next
                        }
                    }
                    kotlin.coroutines.coroutineContext.ensureActive()
                    vocoder.run(mapOf("latent" to (checkNotNull(prior)[0] as OnnxTensor)), options).use { result ->
                        val wave = (result[0] as OnnxTensor).floatBuffer
                        val length = minOf(samples, wave.remaining())
                        if (length == 0) throw TtsEngineException.AudioDecodingFailed("The model returned no audio")
                        val pcm = ShortArray(length) {
                            val sample = wave.get()
                            if (!sample.isFinite()) throw TtsEngineException.AudioDecodingFailed("Invalid audio sample")
                            (sample.coerceIn(-1f, 1f) * Short.MAX_VALUE).roundToInt().toShort()
                        }
                        return TtsAudio(pcm, config.sampleRate, length * 1000L / config.sampleRate)
                    }
                } finally {
                    prior?.close()
                }
            }
        }
    }

    private fun voice(id: String): VoiceStyle {
        if (id == voiceId) return checkNotNull(voiceStyle)
        val json = Json.parseToJsonElement(File(directory, "$id.json").readText()).jsonObject
        fun load(key: String): OnnxTensor {
            val value = json.getValue(key).jsonObject
            val shape = value.getValue("dims").jsonArray.map { it.jsonPrimitive.long }.toLongArray()
            val values = value.getValue("data").jsonArray.flatMap { batch ->
                batch.jsonArray.flatMap { row -> row.jsonArray.map { it.jsonPrimitive.float } }
            }.toFloatArray()
            require(shape.size == 3 && shape[0] == 1L && shape.reduce(Long::times) == values.size.toLong())
            return tensor(values, shape)
        }
        val text = load("style_ttl")
        val next = try {
            VoiceStyle(text, load("style_dp"))
        } catch (failure: Throwable) {
            text.close()
            throw failure
        }
        voiceStyle?.close()
        voiceStyle = next
        voiceId = id
        return next
    }

    private fun tensor(data: FloatArray, shape: LongArray): OnnxTensor =
        OnnxTensor.createTensor(environment, FloatBuffer.wrap(data), shape)

    override fun close() {
        runCatching { voiceStyle?.close() }
        resources.asReversed().forEach { runCatching { it.close() } }
    }

    companion object {
        private const val MAX_AUDIO_SECONDS = 60

        fun open(directory: File, spec: TtsModelSpec): SupertonicSessions {
            val config = ModelConfig.read(File(directory, "tts.json"))
            require(config.sampleRate == spec.sampleRateHz)
            val index = Json.parseToJsonElement(File(directory, "unicode_indexer.json").readText())
                .jsonArray.map { it.jsonPrimitive.long }.toLongArray()
            val environment = OrtEnvironment.getEnvironment()
            val resources = mutableListOf<AutoCloseable>()
            try {
                val options = OrtSession.SessionOptions().also { resources.add(it) }
                options.setIntraOpNumThreads(2)
                options.setInterOpNumThreads(1)
                options.setMemoryPatternOptimization(false)
                options.setCPUArenaAllocator(false)
                options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
                fun open(name: String): OrtSession = environment.createSession(File(directory, "$name.onnx").path, options)
                    .also { resources.add(it) }
                return SupertonicSessions(
                    environment, directory, spec, config, index, resources,
                    open("duration_predictor"), open("text_encoder"), open("vector_estimator"), open("vocoder"),
                )
            } catch (failure: Throwable) {
                resources.asReversed().forEach { runCatching { it.close() } }
                throw failure
            }
        }
    }
}

private data class VoiceStyle(val text: OnnxTensor, val duration: OnnxTensor) : AutoCloseable {
    override fun close() {
        try {
            text.close()
        } finally {
            duration.close()
        }
    }
}

private data class ModelConfig(val sampleRate: Int, val samplesPerLatent: Int, val latentChannels: Int) {
    companion object {
        fun read(file: File): ModelConfig {
            val root = Json.parseToJsonElement(file.readText()).jsonObject
            val ae = root.getValue("ae").jsonObject
            val ttl = root.getValue("ttl").jsonObject
            val compression = ttl.getValue("chunk_compress_factor").jsonPrimitive.int
            return ModelConfig(
                ae.getValue("sample_rate").jsonPrimitive.int,
                ae.getValue("base_chunk_size").jsonPrimitive.int * compression,
                ttl.getValue("latent_dim").jsonPrimitive.int * compression,
            ).also { require(it.samplesPerLatent > 0 && it.latentChannels > 0) }
        }
    }
}

private val symbolReplacements = mapOf('_' to ' ', '[' to ' ', ']' to ' ', '|' to ' ', '/' to ' ', '#' to ' ', '→' to ' ', '←' to ' ')
private val whitespace = Regex("\\s+")
private const val ENDING_PUNCTUATION = ".!?;:,'\")]…。」』】〉》›»؟？！"

/** Keep supported inline expressions until tokenization, then add the model's language wrapper. */
internal fun supertonicTextIds(text: String, language: String, index: LongArray, expressions: Boolean): LongArray {
    val policy = if (expressions) NarrationPreprocessor.ExpressionPolicy.PRESERVE else NarrationPreprocessor.ExpressionPolicy.STRIP
    val prepared = NarrationPreprocessor.prepare(text, policy, expandAbbreviations = language == "en")
    val compatible = buildString {
        for (character in prepared) {
            val mapped = symbolReplacements[character] ?: character
            if (mapped.isWhitespace()) append(' ')
            else if (index.getOrNull(mapped.code)?.let { it >= 0 } == true) append(mapped)
        }
    }.replace(whitespace, " ").trim()
    if (compatible.isEmpty()) throw TtsEngineException.UnsupportedLanguage("No supported text for $language")
    val punctuation = if (compatible.last() in ENDING_PUNCTUATION) "" else "."
    val wrapped = "<$language>$compatible$punctuation</$language>"
    if (wrapped.length > 1_024) throw TtsEngineException.EngineUnavailable("Narration chunk is too long")
    return LongArray(wrapped.length) { index[wrapped[it].code] }
}
