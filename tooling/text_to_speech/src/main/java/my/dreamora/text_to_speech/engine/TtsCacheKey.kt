package my.dreamora.text_to_speech.engine

import java.security.MessageDigest

/**
 * Stable audio cache key: text + engine + voice + settings. Two requests with identical
 * inputs produce identical keys and reuse cached audio; changing any of them invalidates.
 */
object TtsCacheKey {

    fun of(
        text: String,
        engineId: TtsEngineId,
        voiceId: String,
        language: String,
        speed: Float,
        pitch: Float,
        qualitySteps: Int,
        expressionMode: String = "",
        preprocessorVersion: String = NarrationPreprocessor.VERSION,
    ): String {
        val normalizedSpeed = ((speed * 100).toInt()) / 100f
        val normalizedPitch = ((pitch * 100).toInt()) / 100f
        val material = buildString {
            append(preprocessorVersion).append('|')
            append(engineId.persistedKey).append('|')
            append(voiceId).append('|')
            append(language).append('|')
            append(normalizedSpeed).append('|')
            append(normalizedPitch).append('|')
            append(qualitySteps).append('|')
            append(expressionMode).append('|')
            append(text)
        }
        return sha256Hex(material)
    }

    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) sb.append(HEX[(b.toInt() shr 4) and 0xF]).append(HEX[b.toInt() and 0xF])
        return sb.toString()
    }

    private val HEX = "0123456789abcdef".toCharArray()
}
