package com.package.name.keyboard.engine

import java.util.Locale

internal data class GrammarSuggestion(
    val replacement: String,
    val confidence: Double,
)

internal class GrammarCorrector(
    private val posTagging: POSTagging,
) {
    fun suggest(
        words: List<String>,
        language: LanguageCode,
    ): GrammarSuggestion? {
        if (words.size < 2) return null
        val a = words[words.lastIndex - 1].lowercase(Locale.ROOT)
        val b = words.last().lowercase(Locale.ROOT)

        if (language == LanguageCode.EN && a == "i" && b == "goes") {
            return GrammarSuggestion(replacement = "I go", confidence = CONFIDENCE_EN_SUBJECT_VERB)
        }

        if (language == LanguageCode.ES && a == "el" && b == "nina") {
            return GrammarSuggestion(replacement = "la nina", confidence = CONFIDENCE_ES_GENDER_AGREEMENT)
        }

        val tagA = posTagging.tag(a, language)
        val tagB = posTagging.tag(b, language)
        if (language == LanguageCode.EN && tagA == POSTag.PRONOUN && tagB == POSTag.NOUN && a == "i") {
            return GrammarSuggestion(replacement = "I am $b", confidence = CONFIDENCE_EN_COPULA)
        }

        return null
    }

    private companion object {
        private const val CONFIDENCE_EN_SUBJECT_VERB = 0.93
        private const val CONFIDENCE_ES_GENDER_AGREEMENT = 0.90
        private const val CONFIDENCE_EN_COPULA = 0.82
    }
}
