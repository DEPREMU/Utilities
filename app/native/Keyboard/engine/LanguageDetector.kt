package com.package.name.keyboard.engine

import java.util.Locale
import kotlin.math.abs

internal enum class LanguageCode {
    EN,
    ES,
}

internal data class LanguageDetectionResult(
    val language: LanguageCode,
    val confidence: Double,
)

internal class LanguageDetector(
    private val minWindowChars: Int = DEFAULT_MIN_WINDOW_CHARS,
) {
    fun detect(text: String): LanguageDetectionResult? {
        if (text.isBlank()) return null
        val normalized = text.lowercase(Locale.ROOT)

        var letterCount = 0
        var vowelCount = 0
        var scoreEs = 0.0
        var scoreEn = 0.0
        val tokens = HashSet<String>(16)
        val tokenBuilder = StringBuilder(16)

        for (ch in normalized) {
            val isSpanishHintChar = ch in SPANISH_HINT_CHARS
            if (ch.isLetter() || isSpanishHintChar) {
                letterCount += 1
                if (ch in VOWELS) {
                    vowelCount += 1
                }
                if (isSpanishHintChar) {
                    scoreEs += SPANISH_CHAR_WEIGHT
                } else if (ch == 'k' || ch == 'w') {
                    scoreEn += ENGLISH_CHAR_WEIGHT
                }
                if (ch.isLetter()) {
                    tokenBuilder.append(ch)
                }
            } else if (tokenBuilder.isNotEmpty()) {
                tokens.add(tokenBuilder.toString())
                tokenBuilder.setLength(0)
            }
        }
        if (tokenBuilder.isNotEmpty()) {
            tokens.add(tokenBuilder.toString())
        }

        if (letterCount < minWindowChars) return null

        for (token in tokens) {
            if (token in SPANISH_HINTS) scoreEs += WORD_HINT_WEIGHT
            if (token in ENGLISH_HINTS) scoreEn += WORD_HINT_WEIGHT
        }

        val vowelRatio = vowelCount.toDouble() / letterCount.toDouble()
        if (vowelRatio > SPANISH_VOWEL_RATIO_THRESHOLD) {
            scoreEs += SPANISH_VOWEL_BIAS
        }

        val total = (scoreEs + scoreEn).coerceAtLeast(MIN_TOTAL_SCORE)
        val topLanguage = if (scoreEs >= scoreEn) LanguageCode.ES else LanguageCode.EN
        val confidence = (abs(scoreEs - scoreEn) / total).coerceIn(0.0, 1.0)

        return LanguageDetectionResult(topLanguage, confidence)
    }

    private companion object {
        private const val DEFAULT_MIN_WINDOW_CHARS = 24
        private const val SPANISH_CHAR_WEIGHT = 2.3
        private const val ENGLISH_CHAR_WEIGHT = 0.8
        private const val WORD_HINT_WEIGHT = 1.1
        private const val SPANISH_VOWEL_RATIO_THRESHOLD = 0.47
        private const val SPANISH_VOWEL_BIAS = 0.35
        private const val MIN_TOTAL_SCORE = 0.001

        private val SPANISH_HINT_CHARS = setOf('á', 'é', 'í', 'ó', 'ú', 'ü', 'ñ', '¿', '¡')
        private val VOWELS = setOf('a', 'e', 'i', 'o', 'u', 'á', 'é', 'í', 'ó', 'ú', 'ü')
        private val ENGLISH_HINTS = setOf("the", "and", "you", "are", "with", "this")
        private val SPANISH_HINTS = setOf("que", "con", "para", "está", "una", "los", "las")
    }
}
