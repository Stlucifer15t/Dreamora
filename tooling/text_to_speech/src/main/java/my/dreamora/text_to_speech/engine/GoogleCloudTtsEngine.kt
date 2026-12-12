package my.dreamora.text_to_speech.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.ln

/**
 * Google Cloud Text-to-Speech via a **secure self-hosted proxy** (see `tools/tts-proxy-node`).
 * No Google API key ever ships inside the app; the proxy holds Google credentials and applies
 * auth, request validation, rate limits, monthly character caps, cache + usage. Google Cloud
 * TTS itself is a metered online engine with free monthly allowances then per-character cost.
 *
 * Engine is [isAvailable] only when a proxy URL + app token are configured and the proxy
 * reports `googleConfigured`. Failure throws [TtsEngineException]; it never returns silence.
 *
 * **Not yet verified against a live Google Cloud project.**
 */
class GoogleCloudTtsEngine(
    private val proxyBaseUrl: () -> String,
    private val appToken: () -> String,
    private val httpClient: OkHttpClient = defaultClient(),
    private val languageHint: () -> String = { "en-US" },
) : TtsEngine {

    override val id: TtsEngineId = TtsEngineId.GOOGLE_CLOUD

    override val capabilities: TtsCapabilities = TtsCapabilities(
        speed = true,
        pitch = true,
        volume = true,   // volumeGainDb per request; device volume still applies
        ssml = true,
        expressionTags = false,  // Cloud TTS uses SSML, not Supertonic <laugh>; nothing invented
        offline = false,
        sentenceHighlight = false,
        wordHighlight = false,
        languages = emptySet(),  // live list comes from GET /v1/voices
    )

    override suspend fun isAvailable(): Boolean = withContext(Dispatchers.IO) {
        val base = baseUrlOrNull() ?: return@withContext false
        runCatching {
            val req = Request.Builder().url(base + "/health").get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                val body = resp.body.string()
                val json = Json.parseToJsonElement(body).jsonObject
                (json["ok"]?.jsonPrimitive?.boolean ?: false) &&
                    (json["googleConfigured"]?.jsonPrimitive?.boolean ?: false)
            }
        }.getOrDefault(false)
    }

    override suspend fun listVoices(): List<TtsVoice> = withContext(Dispatchers.IO) {
        val base = baseUrlOrNull() ?: throw TtsEngineException.EngineUnavailable("proxy URL not configured")
        val req = Request.Builder().url(base + "/v1/voices").get().header("x-tts-token", appToken()).build()
        try {
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body.string()
                if (!resp.isSuccessful) checkResponse(resp.code, raw)
                val json = Json.parseToJsonElement(raw).jsonObject
                val voices = json["voices"]?.jsonArray ?: emptyList<kotlinx.serialization.json.JsonElement>()
                voices.mapNotNull { v ->
                    val o = v.jsonObject
                    val name = o["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val langs = o["languageCodes"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
                    TtsVoice(
                        id = name,
                        name = name,
                        engineId = TtsEngineId.GOOGLE_CLOUD,
                        language = langs.firstOrNull() ?: "",
                        locale = langs.firstOrNull(),
                        gender = o["ssmlGender"]?.jsonPrimitive?.contentOrNull,
                        needsNetwork = true,
                        family = voiceFamilyOf(name),
                    )
                }
            }
        } catch (e: TtsEngineException) { throw e }
        catch (e: IOException) { throw TtsEngineException.NetworkInterrupted("voice list failed: ${e.message}", e) }
    }

    override suspend fun synthesize(request: TtsRequest): TtsAudio = withContext(Dispatchers.IO) {
        val base = baseUrlOrNull() ?: throw TtsEngineException.EngineUnavailable("proxy URL not configured")
        if (appToken().isBlank()) throw TtsEngineException.AuthenticationFailed("app token not configured")
        if (request.text.isBlank()) throw TtsEngineException.EngineUnavailable("empty text")
        val voiceName = request.voiceId.ifBlank { throw TtsEngineException.EngineUnavailable("voice not selected") }
        val languageCode = request.language.ifBlank { languageHint() }

        val speakingRate = request.speed.coerceIn(0.25f, 4.0f)
        val pitchSemitones = pitchMultiplierToSemitones(request.pitch)
        val volumeGainDb = volumeMultiplierToGainDb(request.volume)

        val payload = buildJsonObject {
            if (request.isSsml) put("ssml", request.text) else put("text", request.text)
            putJsonObject("voice") {
                put("languageCode", languageCode)
                put("name", voiceName)
            }
            putJsonObject("audioConfig") {
                put("audioEncoding", "LINEAR16")
                put("speakingRate", speakingRate)
                put("pitch", pitchSemitones)
                put("volumeGainDb", volumeGainDb)
                put("sampleRateHertz", 24000)
            }
            put("requestId", request.cacheKey.take(64))
        }

        val req = Request.Builder()
            .url(base + "/v1/synthesize")
            .header("x-tts-token", appToken())
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        val wavBytes = try {
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body.bytes()
                if (!resp.isSuccessful) {
                    val errBody = runCatching { String(raw, Charsets.UTF_8) }.getOrDefault("")
                    checkResponse(resp.code, errBody)
                }
                raw
            }
        } catch (e: TtsEngineException) { throw e }
        catch (e: IOException) { throw TtsEngineException.NetworkInterrupted("synthesis request failed: ${e.message}", e) }

        val (pcm, sampleRate) = try {
            WavDecoder.decodePcm16MonoWav(wavBytes)
        } catch (e: Exception) {
            throw TtsEngineException.AudioDecodingFailed("cannot decode WAV from proxy: ${e.message}", e)
        }
        val durationMs = if (sampleRate > 0) (pcm.size.toLong() * 1000L / sampleRate) else 0L
        TtsAudio(pcm16 = pcm, sampleRateHz = sampleRate, durationMs = durationMs)
    }

    override fun cancel() { /* per-request OkHttp calls are short; nothing to cancel globally */ }

    override suspend fun unload() { /* proxy holds no app-side models */ }

    // ── helpers ───────────────────────────────────────────────────────────────

    private fun baseUrlOrNull(): String? =
        proxyBaseUrl().trim().trimEnd('/').takeIf { it.isNotEmpty() }?.also { validateProxyUrl(it) }

    private fun validateProxyUrl(url: String) {
        val ok = url.startsWith("https://") ||
            url.startsWith("http://localhost") || url.startsWith("http://127.0.0.1") || url.startsWith("http://10.") ||
            url.startsWith("http://192.168.") || url.startsWith("http://172.")
        if (!ok) throw TtsEngineException.EngineUnavailable("proxy URL must be https:// (or local/LAN http for testing): $url")
    }

    private fun checkResponse(code: Int, rawBody: String): Nothing = throw mapHttpError(code, rawBody)

    private fun mapHttpError(code: Int, rawBody: String): TtsEngineException {
        val msg = extractError(rawBody).take(300)
        return when (code) {
            401, 403 -> TtsEngineException.AuthenticationFailed("proxy/google auth failed ($code): $msg")
            413 -> TtsEngineException.EngineUnavailable("request too long ($code): $msg")
            429 -> TtsEngineException.EngineUnavailable("rate limit / monthly cap reached ($code): $msg")
            400 -> TtsEngineException.EngineUnavailable("request rejected ($code): $msg")
            503 -> TtsEngineException.EngineUnavailable("google cloud TTS not configured ($code): $msg")
            in 500..599 -> TtsEngineException.EngineUnavailable("proxy/google error ($code): $msg")
            else -> TtsEngineException.EngineUnavailable("http $code: $msg")
        }
    }

    private fun extractError(rawBody: String): String = runCatching {
        Json.parseToJsonElement(rawBody).jsonObject["error"]?.jsonPrimitive?.contentOrNull
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: rawBody.take(200)

    companion object {
        private val JSON_MEDIA = "application/json".toMediaType()
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(30, TimeUnit.SECONDS)
            .build()

        /** Android pitch multiplier (1.0 = normal) → Google Cloud pitch in semitones, clamped. */
        fun pitchMultiplierToSemitones(multiplier: Float): Float {
            if (multiplier <= 0f) return -20f
            val semitones = (12f * ln(multiplier.toDouble()) / ln(2.0)).toFloat()
            return semitones.coerceIn(-20f, 20f)
        }

        /** App volume multiplier (1.0 = normal) → Google `volumeGainDb`, clamped. */
        fun volumeMultiplierToGainDb(multiplier: Float): Float {
            if (multiplier <= 0f) return -96f
            val db = (20f * ln(multiplier.toDouble()) / ln(10.0)).toFloat()
            return db.coerceIn(-96f, 16f)
        }

        fun voiceFamilyOf(name: String): String? = when {
            name.contains("Neural2") -> "Neural2"
            name.contains("WaveNet", ignoreCase = true) -> "WaveNet"
            name.contains("Studio") -> "Studio"
            name.contains("Chirp") -> "Chirp3HD"
            name.contains("Polyglot") -> "Polyglot"
            name.contains("Standard") -> "Standard"
            name.contains("Journey") -> "Journey"
            name.contains("News") -> "News"
            else -> null
        }
    }
}

/** Strict PCM16 mono WAV reader. Verified format; rejects everything else. */
object WavDecoder {

    data class WavAudio(val pcm16: ShortArray, val sampleRateHz: Int)

    fun decodePcm16MonoWav(bytes: ByteArray): Pair<ShortArray, Int> {
        val a = decode(bytes); return a.pcm16 to a.sampleRateHz
    }

    fun decode(bytes: ByteArray): WavAudio {
        require(bytes.size >= 12) { "too short for WAV header" }
        require(ascii(bytes, 0, 4) == "RIFF" || ascii(bytes, 0, 4) == "RIFX") { "not RIFF" }
        require(ascii(bytes, 0, 4) == "RIFF") { "RIFX big-endian not supported" }   // Google emits RIFF LE
        require(ascii(bytes, 8, 4) == "WAVE") { "not WAVE" }

        var pos = 12
        var sampleRate = -1
        var bitsPerSample = -1
        var numChannels = -1
        var audioFormat = -1
        var dataStart = -1
        var dataLen = -1

        while (pos + 8 <= bytes.size) {
            val chunkId = ascii(bytes, pos, 4)
            val chunkSize = leInt(bytes, pos + 4).let { if (it < 0) bytes.size - pos - 8 else it }
            val chunkData = pos + 8
            when (chunkId) {
                "fmt " -> {
                    require(chunkSize >= 16) { "fmt chunk too small" }
                    audioFormat = leShort(bytes, chunkData)
                    numChannels = leShort(bytes, chunkData + 2)
                    sampleRate = leInt(bytes, chunkData + 4)
                    bitsPerSample = leShort(bytes, chunkData + 14)
                }
                "data" -> { dataStart = chunkData; dataLen = minOf(chunkSize, bytes.size - chunkData) }
            }
            if (dataStart >= 0 && sampleRate > 0) break   // can stop early
            // chunks are word-aligned
            pos = chunkData + chunkSize + (chunkSize and 1)
        }

        require(sampleRate > 0) { "no fmt chunk" }
        require(audioFormat == 1) { "not PCM (format=$audioFormat)" }
        require(numChannels == 1) { "not mono ($numChannels channels)" }
        require(bitsPerSample == 16) { "not 16-bit ($bitsPerSample)" }
        require(dataStart >= 0 && dataLen > 0) { "no data chunk" }
        require(dataLen % 2 == 0) { "odd PCM byte count" }

        val sampleCount = dataLen / 2
        val pcm = ShortArray(sampleCount)
        var i = 0; var p = dataStart
        while (i < sampleCount) {
            val lo = bytes[p].toInt() and 0xFF
            val hi = bytes[p + 1].toInt()   // signed
            pcm[i] = ((hi shl 8) or lo).toShort()
            p += 2; i++
        }
        return WavAudio(pcm16 = pcm, sampleRateHz = sampleRate)
    }

    private fun ascii(b: ByteArray, off: Int, len: Int): String = String(b, off, len, Charsets.US_ASCII)
    private fun leShort(b: ByteArray, off: Int): Int = (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)
    private fun leInt(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or ((b[off + 3].toInt() and 0xFF) shl 24)
}
