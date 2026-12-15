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
    val files: List<TtsModelFile>,
    /** BCP-47-ish language codes the model accepts. */
    val languages: Set<String>,
    /** Pass `na` for language-agnostic mode. */
    val supportsAgnosticLang: Boolean = false,
    /** Sample rate of generated audio. */
    val sampleRateHz: Int = 44100,
) {
    val totalBytes: Long = files.sumOf { it.sizeBytes }
    val voices: List<String> = files.filter { it.remotePath.startsWith("voice_styles/") }
        .map { it.name.removeSuffix(".json") }
}

data class TtsModelFile(
    val remotePath: String,
    val sizeBytes: Long,
    val sha256: String,
) {
    val name: String get() = remotePath.substringAfterLast('/')
}

/** Public, pinned Supertonic model sources. */
object SupertonicModels {

    private const val ORG = "supertone-oss-archive"

    val SUPERTONIC_3_LANGS: Set<String> = setOf(
        "en", "ko", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et", "fi", "fr", "hi", "hr",
        "hu", "id", "it", "lt", "lv", "nl", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk", "vi", "na",
    )

    val SUPERTONIC_2_LANGS: Set<String> = setOf("en", "ko", "es", "pt", "fr")

    // Sizes and SHA-256 digests belong to the pinned snapshots, not the rounded file sizes
    // shown on the hosting site. For weights, SHA-256 is the upstream Git LFS object ID.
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
            TtsModelFile("onnx/duration_predictor.onnx", 3_700_147, "c3eb91414d5ff8a7a239b7fe9e34e7e2bf8a8140d8375ffb14718b1c639325db"),
            TtsModelFile("onnx/text_encoder.onnx", 36_416_150, "c7befd5ea8c3119769e8a6c1486c4edc6a3bc8365c67621c881bbb774b9902ff"),
            TtsModelFile("onnx/vector_estimator.onnx", 256_534_781, "883ac868ea0275ef0e991524dc64f16b3c0376efd7c320af6b53f5b780d7c61c"),
            TtsModelFile("onnx/vocoder.onnx", 101_424_195, "085de76dd8e8d5836d6ca66826601f615939218f90e519f70ee8a36ed2a4c4ba"),
            TtsModelFile("onnx/tts.json", 8_253, "42078d3aef1cd43ab43021f3c54f47d2d75ceb4e75f627f118890128b06a0d09"),
            TtsModelFile("onnx/unicode_indexer.json", 277_676, "9bf7346e43883a81f8645c81224f786d43c5b57f3641f6e7671a7d6c493cb24f"),
            TtsModelFile("voice_styles/F1.json", 292_046, "bbdec6ee00231c2c742ad05483df5334cab3b52fda3ba38e6a07059c4563dbc2"),
            TtsModelFile("voice_styles/F2.json", 292_423, "7c722c6a72707b1a77f035d67f0d1351ba187738e06f7683e8c72b1df3477fc6"),
            TtsModelFile("voice_styles/F3.json", 290_794, "12f6ef2573baa2defa1128069cb59f203e3ab67c92af77b42df8a0e3a2f7c6ab"),
            TtsModelFile("voice_styles/F4.json", 291_808, "c2fa764c1225a76dfc3e2c73e8aa4f70d9ee48793860eb34c295fff01c2e032b"),
            TtsModelFile("voice_styles/F5.json", 291_479, "45966e73316415626cf41a7d1c6f3b4c70dbc1ba2bee5c1978ef0ce33244fc8d"),
            TtsModelFile("voice_styles/M1.json", 291_748, "e35604687f5d23694b8e91593a93eec0e4eca6c0b02bb8ed69139ab2ea6b0a5b"),
            TtsModelFile("voice_styles/M2.json", 292_055, "b76cbf62bac707c710cf0ae5aba5e31eea1a6339a9734bfae33ab98499534a50"),
            TtsModelFile("voice_styles/M3.json", 290_198, "ea1ac35ccb91b0d7ecad533a2fbd0eec10c91513d8951e3b25fbba99954e159b"),
            TtsModelFile("voice_styles/M4.json", 291_522, "ca8eefad4fcd989c9379032ff3e50738adc547eeb5e221b82593a6d7b3bac303"),
            TtsModelFile("voice_styles/M5.json", 291_469, "dd22b92740314321f8ae11c5e87f8dd60d060f15dd3a632b5adf77f471f77af2"),
        ),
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
            TtsModelFile("onnx/duration_predictor.onnx", 1_521_526, "6d556b3691165c364be91dc0bd894656b5949f5acd2750d8ec2f954010845011"),
            TtsModelFile("onnx/text_encoder.onnx", 27_431_318, "dd5f535ed629f7df86071043e15f541ce1b2ab7f1bdbce4c7892b307bca79fa3"),
            TtsModelFile("onnx/vector_estimator.onnx", 132_471_364, "105e9d66fd8756876b210a6b4aa03fc393b1eaca3a8dadcc8d9a3bc785c86a35"),
            TtsModelFile("onnx/vocoder.onnx", 101_405_066, "19bd51f47a186069c752403518a40f7ea4c647455056d2511f7249691ecddf7c"),
            TtsModelFile("onnx/tts.json", 8_699, "ee531d9af9b80438a2ed703e22155ee6c83b12595ab22fd3bb6de94c7502fe96"),
            TtsModelFile("onnx/unicode_indexer.json", 262_196, "b7662a73a0703f43b97c0f2e089f8e8325e26f5d841aca393b5a54c509c92df1"),
            TtsModelFile("voice_styles/F1.json", 420_050, "6106950ebeb8a5da29ea22075f605db659cd07dbc288a68292543d9129aa250f"),
            TtsModelFile("voice_styles/F2.json", 420_293, "8b97feb16d79ac0447136796708feac5f83dbabe92a5be1168212653c38729ae"),
            TtsModelFile("voice_styles/F3.json", 419_887, "7eda5bccb4e6eb7f228fa182462d5fcf982d77628234603599027f0734d70c29"),
            TtsModelFile("voice_styles/F4.json", 419_642, "e056fc2bee393edc8bff761eb28f33fb461e8dad828c3b05348a010ac1b7bb79"),
            TtsModelFile("voice_styles/F5.json", 419_709, "ce7645ad7e3c13cca04e0d62bf890ef9ac401988005ba8f5e9c9b59257bc6931"),
            TtsModelFile("voice_styles/M1.json", 420_510, "a04c823cbda6dd1c7de131ec68fea83bbb70d7f29d61623304eb871e3b83b5a1"),
            TtsModelFile("voice_styles/M2.json", 420_285, "7ddd07bf873a3fd67d09ef4e8293b486beb658158b47e371166198e4c6926072"),
            TtsModelFile("voice_styles/M3.json", 420_005, "e8e77a56459e4dc8cdfeb88e6f778dc9a0adf22e1184414f4b0e82a5d1edbe72"),
            TtsModelFile("voice_styles/M4.json", 419_957, "95322725e4d25d9ed4e7dcccbf0f3726b0e9a2471d876b7942373218dbd30174"),
            TtsModelFile("voice_styles/M5.json", 419_619, "be52f82327da63ff18481ce2dd8060c7df432e0168d748745ef3e21b92d706a5"),
        ),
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
        return "${spec.sourceUrl}/resolve/${spec.revision}/$remotePath"
    }
}
