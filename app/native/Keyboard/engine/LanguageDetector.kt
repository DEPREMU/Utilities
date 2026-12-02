package com.package.name.keyboard.engine

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln

internal enum class LanguageCode(val id: String) {
    EN("en"),
    ES("es");

    companion object {
        fun fromIdOrNull(id: String?): LanguageCode? {
            val normalized = id?.trim()?.lowercase(Locale.ROOT) ?: return null
            return entries.firstOrNull { it.id == normalized }
        }
    }
}

internal data class LanguageDetectionResult(
    val language: LanguageCode,
    val confidence: Double,
)

internal data class LanguageDetectionScore(
    val languageId: String,
    val dictionaryHit: Boolean,
    val frequencyLogScore: Double,
    val contextNgramScore: Double,
    val totalScore: Double,
)

internal data class MultiPackDetectionResult(
    val languageId: String,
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

        val vowelRatio = if (letterCount > 0) vowelCount.toDouble() / letterCount.toDouble() else 0.0
        if (vowelRatio > SPANISH_VOWEL_RATIO_THRESHOLD && letterCount >= 4) {
            scoreEs += SPANISH_VOWEL_BIAS
        }

        val total = (scoreEs + scoreEn).coerceAtLeast(MIN_TOTAL_SCORE)
        val topLanguage = if (scoreEs >= scoreEn) LanguageCode.ES else LanguageCode.EN
        val confidence = (abs(scoreEs - scoreEn) / total).coerceIn(0.0, 1.0)

        return LanguageDetectionResult(topLanguage, confidence)
    }

    fun scoreToken(
        tokenLower: String,
        previousWordLower: String?,
        snapshotsByLanguage: Map<String, SuggestionEngine.Snapshot>,
        bigramModel: BigramModel? = null,
    ): List<LanguageDetectionScore> {
        val clean = tokenLower.trim().lowercase(Locale.ROOT)
        if (clean.isEmpty() || snapshotsByLanguage.isEmpty()) return emptyList()

        val scores = ArrayList<LanguageDetectionScore>(snapshotsByLanguage.size)
        for ((langId, snapshot) in snapshotsByLanguage) {
            val trie = snapshot.binaryTrie
            var exactHit = false
            var freqLogScore = 0.0

            if (trie != null) {
                val nodeIdx = trie.findNode(clean)
                if (nodeIdx >= 0 && trie.isTerminal(nodeIdx)) {
                    exactHit = true
                    val freq = trie.frequency(nodeIdx).coerceAtLeast(1)
                    freqLogScore = (ln(freq.toDouble() + 1.0) / 14.0).coerceIn(0.05, 1.0)
                } else if (clean.length >= 2 && nodeIdx >= 0) {
                    freqLogScore = PREFIX_MATCH_SCORE
                }
            }

            if (!exactHit) {
                val overlayNodeIdx = findOverlayNodeIndex(snapshot.nodes, clean)
                if (overlayNodeIdx >= 0) {
                    val terminalFreq = overlayTerminalFreq(snapshot.nodes, overlayNodeIdx)
                    if (terminalFreq > 0) {
                        exactHit = true
                        freqLogScore = maxOf(freqLogScore, (ln(terminalFreq.toDouble() + 1.0) / 14.0).coerceIn(0.05, 1.0))
                    } else if (clean.length >= 2) {
                        freqLogScore = maxOf(freqLogScore, PREFIX_MATCH_SCORE)
                    }
                }
            }

            val contextScore = if (!previousWordLower.isNullOrEmpty() && bigramModel != null) {
                val bi = bigramModel.scoreTransition(previousWordLower, clean)
                if (bi > 0) (ln(bi.toDouble() + 1.0) / 10.0).coerceIn(0.0, 0.85) else 0.0
            } else {
                0.0
            }

            val orthographicPrior = computeOrthographicPrior(langId, clean)
            val hitBonus = if (exactHit) DICTIONARY_HIT_BONUS else 0.0
            val totalScore = hitBonus + freqLogScore + contextScore + orthographicPrior

            scores.add(
                LanguageDetectionScore(
                    languageId = langId,
                    dictionaryHit = exactHit,
                    frequencyLogScore = freqLogScore,
                    contextNgramScore = contextScore,
                    totalScore = totalScore,
                ),
            )
        }
        return scores.sortedByDescending { it.totalScore }
    }

    fun detectAcrossSnapshots(
        text: String,
        snapshotsByLanguage: Map<String, SuggestionEngine.Snapshot>,
        bigramModel: BigramModel? = null,
    ): MultiPackDetectionResult? {
        if (text.isBlank() || snapshotsByLanguage.size < 2) return null
        val tokens = extractNormalizedTokens(text)
        if (tokens.isEmpty()) return null
        val letterCount = tokens.sumOf { it.length }
        if (letterCount < minWindowChars) return null

        val window = tokens.takeLast(MULTI_PACK_WINDOW_TOKENS)
        val totals = LinkedHashMap<String, Double>(snapshotsByLanguage.size * 2)
        val hitsByLang = HashMap<String, Int>(snapshotsByLanguage.size * 2)
        for (langId in snapshotsByLanguage.keys) {
            totals[langId] = 0.0
        }

        for (i in window.indices) {
            val token = window[i]
            val prev = if (i > 0) window[i - 1] else null
            val scores = scoreToken(token, prev, snapshotsByLanguage, bigramModel)
            for (score in scores) {
                totals[score.languageId] = (totals[score.languageId] ?: 0.0) + score.totalScore
                if (score.dictionaryHit) {
                    hitsByLang[score.languageId] = (hitsByLang[score.languageId] ?: 0) + 1
                }
            }
        }

        val ranked = totals.entries.sortedByDescending { it.value }
        if (ranked.size < 2) return null
        val top = ranked[0]
        val second = ranked[1]
        if (top.value <= MIN_TOTAL_SCORE) return null
        if ((hitsByLang[top.key] ?: 0) == 0 && (top.value - second.value) < MIN_NON_HIT_MARGIN) {
            return null
        }
        val denom = (top.value + second.value).coerceAtLeast(MIN_TOTAL_SCORE)
        val confidence = ((top.value - second.value) / denom).coerceIn(0.0, 1.0)
        return MultiPackDetectionResult(languageId = top.key, confidence = confidence)
    }

    private fun extractNormalizedTokens(text: String): List<String> {
        val out = ArrayList<String>(12)
        val sb = StringBuilder(16)
        for (ch in text.lowercase(Locale.ROOT)) {
            if (ch.isLetter() || ch in SPANISH_HINT_CHARS || ch in EXTENDED_HINT_CHARS) {
                if (ch.isLetter()) {
                    sb.append(ch)
                }
            } else if (sb.isNotEmpty()) {
                out.add(sb.toString())
                sb.setLength(0)
            }
        }
        if (sb.isNotEmpty()) {
            out.add(sb.toString())
        }
        return out
    }

    private fun findOverlayNodeIndex(
        nodes: List<SuggestionEngine.TrieNode>,
        wordLower: String,
    ): Int {
        if (nodes.isEmpty()) return -1
        var idx = 0
        for (ch in wordLower) {
            val code = ch.code - 'a'.code
            val next = if (code in 0 until 26) {
                nodes[idx].childrenBasic[code]
            } else {
                nodes[idx].childrenExtra?.get(ch) ?: -1
            }
            if (next < 0) return -1
            idx = next
        }
        return idx
    }

    private fun overlayTerminalFreq(
        nodes: List<SuggestionEngine.TrieNode>,
        nodeIdx: Int,
    ): Int {
        if (nodeIdx !in nodes.indices) return 0
        val terminal = nodes[nodeIdx]
        return if (terminal.isTerminal) terminal.frequency.coerceAtLeast(1) else 0
    }

    private fun computeOrthographicPrior(langId: String, tokenLower: String): Double {
        var bonus = 0.0
        when (langId) {
            "es" -> {
                if (tokenLower.any { it in SPANISH_HINT_CHARS }) bonus += 1.4
                if (tokenLower in SPANISH_HINTS || tokenLower in SPANISH_COMMON_TOKENS) bonus += 0.65
            }
            "en" -> {
                if (tokenLower.any { it == 'k' || it == 'w' }) bonus += 0.45
                if (tokenLower in ENGLISH_HINTS || tokenLower in ENGLISH_COMMON_TOKENS) bonus += 0.65
            }
            "fr" -> {
                if (tokenLower.any { it in FRENCH_HINT_CHARS }) bonus += 1.25
                if (tokenLower in FRENCH_HINTS) bonus += 0.65
            }
            "de" -> {
                if (tokenLower.any { it in GERMAN_HINT_CHARS }) bonus += 1.35
                if (tokenLower in GERMAN_HINTS) bonus += 0.65
            }
            "pt" -> {
                if (tokenLower.any { it in PORTUGUESE_HINT_CHARS }) bonus += 1.3
                if (tokenLower in PORTUGUESE_HINTS) bonus += 0.65
            }
            "it" -> {
                if (tokenLower.any { it in ITALIAN_HINT_CHARS }) bonus += 1.15
                if (tokenLower in ITALIAN_HINTS) bonus += 0.65
            }
        }
        return bonus
    }

    private companion object {
        private const val DEFAULT_MIN_WINDOW_CHARS = 0
        private const val SPANISH_CHAR_WEIGHT = 2.3
        private const val ENGLISH_CHAR_WEIGHT = 0.8
        private const val WORD_HINT_WEIGHT = 1.1
        private const val SPANISH_VOWEL_RATIO_THRESHOLD = 0.47
        private const val SPANISH_VOWEL_BIAS = 0.35
        private const val MIN_TOTAL_SCORE = 0.001
        private const val MIN_NON_HIT_MARGIN = 0.2
        private const val DICTIONARY_HIT_BONUS = 1.0
        private const val PREFIX_MATCH_SCORE = 0.25
        private const val MULTI_PACK_WINDOW_TOKENS = 6

        private val SPANISH_HINT_CHARS = setOf('á', 'é', 'í', 'ó', 'ú', 'ü', 'ñ', '¿', '¡')
        private val FRENCH_HINT_CHARS = setOf('à', 'â', 'ç', 'é', 'è', 'ê', 'ë', 'î', 'ï', 'ô', 'ù', 'û', 'ü', 'ÿ', 'œ', 'æ')
        private val GERMAN_HINT_CHARS = setOf('ä', 'ö', 'ü', 'ß')
        private val PORTUGUESE_HINT_CHARS = setOf('ã', 'õ', 'ç', 'á', 'à', 'â', 'é', 'ê', 'í', 'ó', 'ô', 'ú')
        private val ITALIAN_HINT_CHARS = setOf('à', 'è', 'é', 'ì', 'ò', 'ù')
        private val EXTENDED_HINT_CHARS = FRENCH_HINT_CHARS + GERMAN_HINT_CHARS + PORTUGUESE_HINT_CHARS + ITALIAN_HINT_CHARS
        private val VOWELS = setOf('a', 'e', 'i', 'o', 'u', 'á', 'é', 'í', 'ó', 'ú', 'ü')
        private val ENGLISH_HINTS = setOf("the", "and", "you", "are", "with", "this")
        private val ENGLISH_COMMON_TOKENS = setOf("mall", "meeting", "today", "tomorrow", "check", "please", "from", "that", "have")
        private val SPANISH_HINTS = setOf("que", "con", "para", "está", "una", "los", "las")
        private val SPANISH_COMMON_TOKENS = setOf("vamos", "al", "hoy", "mañana", "hola", "buenos", "gracias", "tengo", "necesito", "quiero")
        private val FRENCH_HINTS = setOf("bonjour", "merci", "avec", "pour", "dans", "suis", "nous", "vous", "les", "des", "une", "est", "monde")
        private val GERMAN_HINTS = setOf("der", "die", "das", "und", "ist", "mit", "für", "nicht", "ich", "wir", "hallo", "danke")
        private val PORTUGUESE_HINTS = setOf("não", "sim", "com", "para", "uma", "você", "olá", "obrigado")
        private val ITALIAN_HINTS = setOf("ciao", "grazie", "con", "per", "una", "sono", "che", "non")
    }
}
