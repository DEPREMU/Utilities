package com.package.name.keyboard.engine

import java.util.Locale

internal enum class POSTag {
    PRONOUN,
    VERB,
    ARTICLE,
    NOUN,
    UNKNOWN,
}

internal data class TaggedWord(
    val word: String,
    val tag: POSTag,
)

internal class POSTagging {
    fun tag(word: String, language: LanguageCode): POSTag {
        val w = word.lowercase(Locale.ROOT)
        if (w.isBlank()) return POSTag.UNKNOWN

        return when (language) {
            LanguageCode.EN -> when {
                w in EN_PRONOUNS -> POSTag.PRONOUN
                w in EN_VERBS -> POSTag.VERB
                w in EN_ARTICLES -> POSTag.ARTICLE
                else -> POSTag.NOUN
            }
            LanguageCode.ES -> when {
                w in ES_PRONOUNS -> POSTag.PRONOUN
                w in ES_VERBS -> POSTag.VERB
                w in ES_ARTICLES -> POSTag.ARTICLE
                else -> POSTag.NOUN
            }
        }
    }

    private companion object {
        private val EN_PRONOUNS = setOf("i", "you", "he", "she", "we", "they")
        private val EN_VERBS = setOf("go", "goes", "is", "are", "do", "does")
        private val EN_ARTICLES = setOf("a", "an", "the")

        private val ES_PRONOUNS = setOf("yo", "tu", "el", "ella", "nosotros", "ellos")
        private val ES_VERBS = setOf("soy", "eres", "es", "somos", "son")
        private val ES_ARTICLES = setOf("el", "la", "los", "las", "un", "una")
    }
}
