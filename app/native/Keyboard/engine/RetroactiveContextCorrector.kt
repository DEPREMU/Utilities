package com.package.name.keyboard.engine

import java.util.Locale

internal data class RetroactiveCorrectionCandidate(
    val originalToken: String,
    val precedingTokenLower: String?,
    val committedAtMs: Long,
    val isProtected: Boolean,
)

internal data class RetroactiveCorrectionResult(
    val originalToken: String,
    val correctedToken: String,
    val confidenceRatio: Double,
)

internal class RetroactiveContextCorrector(
    private val bigramModel: BigramModel,
    private val trigramModel: TrigramModel,
    private val neuralScoreProvider: ((List<String>, String) -> Double)? = null,
) {
    private val lock = Any()
    private var previousCandidate: RetroactiveCorrectionCandidate? = null
    private var twoWordsBackLower: String? = null

    fun recordCommittedToken(
        rawToken: String,
        isProtected: Boolean,
        timestampMs: Long,
    ) {
        val trimmed = rawToken.trim()
        if (trimmed.isEmpty()) return
        synchronized(lock) {
            val prevLower = previousCandidate?.originalToken?.lowercase(Locale.ROOT)
            twoWordsBackLower = prevLower
            previousCandidate = RetroactiveCorrectionCandidate(
                originalToken = trimmed,
                precedingTokenLower = prevLower,
                committedAtMs = timestampMs,
                isProtected = isProtected || isIntrinsicProtectedToken(trimmed),
            )
        }
    }

    fun getLastCandidateForTesting(): RetroactiveCorrectionCandidate? {
        return synchronized(lock) { previousCandidate }
    }

    fun evaluateCorrectionForPreviousToken(
        newlyCommittedWordLower: String,
        twoWordsBackLowerOverride: String? = null,
        ignoredWordLower: String? = null,
    ): RetroactiveCorrectionResult? {
        val newWordLower = newlyCommittedWordLower.trim().lowercase(Locale.ROOT)
        if (newWordLower.isEmpty()) return null

        val candidate = synchronized(lock) { previousCandidate } ?: return null
        if (candidate.isProtected) return null

        val original = candidate.originalToken
        val origLower = original.lowercase(Locale.ROOT)
        if (ignoredWordLower != null && ignoredWordLower.lowercase(Locale.ROOT) == origLower) {
            return null
        }

        val alternatives = CONFUSION_ALTERNATIVES[origLower] ?: return null
        val wPrev2 = (twoWordsBackLowerOverride ?: candidate.precedingTokenLower)?.lowercase(Locale.ROOT)

        val originalScore = scoreWordInContext(
            twoWordsBackLower = wPrev2,
            targetLower = origLower,
            nextWordLower = newWordLower,
        )

        var bestAlt: String? = null
        var bestAltScore = 0.0
        for (alt in alternatives) {
            if (alt == origLower) continue
            val altScore = scoreWordInContext(
                twoWordsBackLower = wPrev2,
                targetLower = alt,
                nextWordLower = newWordLower,
            )
            if (altScore > bestAltScore) {
                bestAltScore = altScore
                bestAlt = alt
            }
        }

        val chosen = bestAlt ?: return null
        if (bestAltScore < MIN_CONTEXT_SCORE) return null

        val baseline = maxOf(originalScore, MIN_DENOMINATOR)
        val ratio = bestAltScore / baseline
        if (ratio < REQUIRED_CONFIDENCE_RATIO) return null

        val casedReplacement = if (original.firstOrNull()?.isUpperCase() == true) {
            chosen.replaceFirstChar { it.uppercaseChar() }
        } else {
            chosen
        }
        return RetroactiveCorrectionResult(
            originalToken = original,
            correctedToken = casedReplacement,
            confidenceRatio = ratio,
        )
    }

    fun clear() {
        synchronized(lock) {
            previousCandidate = null
            twoWordsBackLower = null
        }
    }

    private fun scoreWordInContext(
        twoWordsBackLower: String?,
        targetLower: String,
        nextWordLower: String,
    ): Double {
        val triScore = if (!twoWordsBackLower.isNullOrEmpty()) {
            kotlin.math.ln(
                1.0 + trigramModel.scoreTransition(twoWordsBackLower, targetLower, nextWordLower).toDouble(),
            )
        } else {
            0.0
        }
        val leftBiScore = if (!twoWordsBackLower.isNullOrEmpty()) {
            kotlin.math.ln(
                1.0 + bigramModel.scoreTransition(twoWordsBackLower, targetLower).toDouble(),
            )
        } else {
            0.0
        }
        val rightBiScore = kotlin.math.ln(
            1.0 + bigramModel.scoreTransition(targetLower, nextWordLower).toDouble(),
        )
        val curatedPrior = lookupCuratedCollocationScore(twoWordsBackLower, targetLower, nextWordLower)
        val neuralBonus = neuralScoreProvider?.invoke(listOfNotNull(twoWordsBackLower), targetLower) ?: 0.0

        return (triScore * 3.0) + (leftBiScore * 1.1) + (rightBiScore * 1.6) + curatedPrior + (neuralBonus * 20.0)
    }

    private fun lookupCuratedCollocationScore(
        wPrev2: String?,
        cand: String,
        wNext: String,
    ): Double {
        var score = 0.0
        if (wPrev2 != null && Triple(wPrev2, cand, wNext) in STRONG_TRIGRAM_PRIORS) {
            score += 45.0
        }
        if (Pair(cand, wNext) in STRONG_RIGHT_BIGRAM_PRIORS) {
            score += 22.0
        }
        if (wPrev2 != null && Pair(wPrev2, cand) in STRONG_LEFT_BIGRAM_PRIORS) {
            score += 22.0
        }
        return score
    }

    private fun isIntrinsicProtectedToken(token: String): Boolean {
        if (token.any { it.isDigit() }) return true
        if (token.drop(1).any { it.isUpperCase() }) return true
        return false
    }

    private companion object {
        private const val MIN_CONTEXT_SCORE = 12.0
        private const val MIN_DENOMINATOR = 1.0
        private const val REQUIRED_CONFIDENCE_RATIO = 3.0

        private val CONFUSION_ALTERNATIVES: Map<String, List<String>> = mapOf(
            "si" to listOf("sí"),
            "el" to listOf("él"),
            "tu" to listOf("tú"),
            "mi" to listOf("mí"),
            "mas" to listOf("más"),
            "esta" to listOf("está"),
            "que" to listOf("qué"),
            "como" to listOf("cómo"),
            "cuando" to listOf("cuándo"),
            "donde" to listOf("dónde"),
            "quien" to listOf("quién"),
            "se" to listOf("sé"),
            "ano" to listOf("año"),
            "anos" to listOf("años"),
            "form" to listOf("from"),
            "fir" to listOf("for"),
            "teh" to listOf("the"),
            "adn" to listOf("and"),
        )

        private val STRONG_TRIGRAM_PRIORS: Set<Triple<String, String, String>> = setOf(
            Triple("dijo", "sí", "ayer"),
            Triple("dijo", "sí", "hoy"),
            Triple("que", "sí", "quiero"),
            Triple("que", "sí", "puedo"),
            Triple("que", "sí", "vamos"),
            Triple("con", "él", "ayer"),
            Triple("con", "él", "hoy"),
            Triple("para", "él", "mismo"),
            Triple("no", "está", "aquí"),
            Triple("no", "está", "bien"),
            Triple("todo", "está", "bien"),
            Triple("away", "from", "home"),
            Triple("come", "from", "there"),
            Triple("far", "from", "here"),
            Triple("back", "from", "work"),
            Triple("happy", "new", "year"),
        )

        private val STRONG_RIGHT_BIGRAM_PRIORS: Set<Pair<String, String>> = setOf(
            "está" to "bien",
            "está" to "aquí",
            "está" to "listo",
            "está" to "disponible",
            "sí" to "claro",
            "sí" to "quiero",
            "sí" to "puedo",
            "él" to "dijo",
            "él" to "quiere",
            "él" to "tiene",
            "from" to "home",
            "from" to "work",
            "años" to "después",
            "años" to "atrás",
            "the" to "world",
            "the" to "meeting",
            "for" to "you",
        )

        private val STRONG_LEFT_BIGRAM_PRIORS: Set<Pair<String, String>> = setOf(
            "dijo" to "sí",
            "creo" to "sí",
            "con" to "él",
            "para" to "él",
            "para" to "mí",
            "no" to "está",
            "ya" to "está",
            "todo" to "está",
            "away" to "from",
            "came" to "from",
            "muchos" to "años",
            "dos" to "años",
        )
    }
}
