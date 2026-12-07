package my.dreamora.text_to_speech.engine.supertonic

import my.dreamora.text_to_speech.engine.TtsEngineId

/**
 * Downloadable model definition. Everything needed to fetch, verify and load one engine version.
 * Source repos are public archives; no auth is required.
 */
data class TtsModelSpec(
    val engineId: TtsEngineId,
    val versionKey: String,
    val displayName: String,
    val modelVersion: String,
    /** Public repository root (no credentials). */
    val sourceUrl: String,
    /** Pinned upstream revision for reproducible downloads. */
    val revision: String,
    val licenseName: String,
    val licenseUrl: String,
    /** Files that must all be present for the model to be considered complete. */
    val files: List<TtsModelFile>,
    /** Voice-style JSON files (one per voice). */
    val voices: List<TtsVoiceFile>,
    /** BCP-47-ish language codes the model accepts. */
    val languages: Set<String>,
    /** Pass `na` for language-agnostic mode. */
    val supportsAgnosticLang: Boolean = false,
    /** Sample rate of generated audio. */
    val sampleRateHz: Int = 44100,
) {
    val totalBytes: Long get() = (files.sumOf { it.sizeBytes ?: 0L } + voices.sumOf { it.sizeBytes ?: 0L })
}

data class TtsModelFile(
    val name: String,
    val sizeBytes: Long? = null,
    /** Remote path inside the repository, e.g. `onnx/duration_predictor.onnx`. */
    val remotePath: String,
)

data class TtsVoiceFile(
    val id: String,
    val displayName: String,
    val remotePath: String,
    val sizeBytes: Long? = null,
)

/** Public, pinned Supertonic model sources. */
object SupertonicModels {

    private const val ORG = "supertone-oss-archive"

    val SUPERTONIC_3_LANGS: Set<String> = setOf(
        "en", "ko", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et", "fi", "fr", "hi", "hr",
        "hu", "id", "it", "lt", "lv", "nl", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk", "vi", "na",
    )

    val SUPERTONIC_2_LANGS: Set<String> = setOf("en", "ko", "es", "pt", "fr")

    /** Supertonic 3: ~99M params, 31 languages, expression tags. v2-compatible ONNX interface. */
    val SUPERTONIC_3 = TtsModelSpec(
        engineId = TtsEngineId.SUPERTONIC_3,
        versionKey = "supertonic3",
        displayName = "Supertonic 3",
        modelVersion = "v1.7.3 (archived snapshot aafc6e3)",
        sourceUrl = "https://huggingface.co/$ORG/supertonic-3",
        revision = "aafc6e32416a594460b32413efc49d7fe4ce6d46",
        licenseName = "OpenRAIL-M (model) / MIT (code)",
        licenseUrl = "https://huggingface.co/$ORG/supertonic-3/blob/main/LICENSE",
        files = listOf(
            TtsModelFile("duration_predictor.onnx", 3_700_000, "onnx/duration_predictor.onnx"),
            TtsModelFile("text_encoder.onnx", 36_400_000, "onnx/text_encoder.onnx"),
            TtsModelFile("vector_estimator.onnx", 257_000_000, "onnx/vector_estimator.onnx"),
            TtsModelFile("vocoder.onnx", 101_000_000, "onnx/vocoder.onnx"),
            TtsModelFile("tts.json", 8_250, "onnx/tts.json"),
            TtsModelFile("unicode_indexer.json", 278_000, "onnx/unicode_indexer.json"),
        ),
        voices = listOf("F1", "F2", "F3", "F4", "F5", "M1", "M2", "M3", "M4", "M5").map { v ->
            TtsVoiceFile(v, v, "voice_styles/$v.json", 292_000)
        },
        languages = SUPERTONIC_3_LANGS,
        supportsAgnosticLang = true,
        sampleRateHz = 44100,
    )

    /** Supertonic 2: ~66M params, 5 languages. Same public ONNX contract; different weights + tokenizer. */
    val SUPERTONIC_2 = TtsModelSpec(
        engineId = TtsEngineId.SUPERTONIC_2,
        versionKey = "supertonic2",
        displayName = "Supertonic 2",
        modelVersion = "v1.6.0 (archived snapshot 7edbcd0)",
        sourceUrl = "https://huggingface.co/$ORG/supertonic-2",
        revision = "7edbcd0bba8cd579100a353a9e0b2b49cad7c875",
        licenseName = "OpenRAIL-M (model) / MIT (code)",
        licenseUrl = "https://huggingface.co/$ORG/supertonic-2/blob/main/LICENSE",
        files = listOf(
            TtsModelFile("duration_predictor.onnx", 1_520_000, "onnx/duration_predictor.onnx"),
            TtsModelFile("text_encoder.onnx", 27_400_000, "onnx/text_encoder.onnx"),
            TtsModelFile("vector_estimator.onnx", 132_000_000, "onnx/vector_estimator.onnx"),
            TtsModelFile("vocoder.onnx", 101_000_000, "onnx/vocoder.onnx"),
            TtsModelFile("tts.json", 8_700, "onnx/tts.json"),
            TtsModelFile("unicode_indexer.json", 262_000, "onnx/unicode_indexer.json"),
        ),
        voices = listOf("F1", "F2", "F3", "F4", "F5", "M1", "M2", "M3", "M4", "M5").map { v ->
            TtsVoiceFile(v, v, "voice_styles/$v.json", 420_000)
        },
        languages = SUPERTONIC_2_LANGS,
        supportsAgnosticLang = false,
        sampleRateHz = 44100,
    )

    fun forEngine(id: TtsEngineId): TtsModelSpec? = when (id) {
        TtsEngineId.SUPERTONIC_3 -> SUPERTONIC_3
        TtsEngineId.SUPERTONIC_2 -> SUPERTONIC_2
        else -> null
    }

    /** Resolve a file inside a pinned repo. `https://huggingface.co/{org}/{repo}/resolve/{revision}/{path}`. */
    fun resolveUrl(spec: TtsModelSpec, remotePath: String): String {
        val repo = spec.sourceUrl.substringAfterLast('/')
        return "https://huggingface.co/$ORG/$repo/resolve/${spec.revision}/$remotePath"
    }
}
