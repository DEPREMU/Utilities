package com.package.name.keyboard.engine

internal class DynamicLanguageSwitcher(
    private val confidenceThreshold: Double = DEFAULT_CONFIDENCE_THRESHOLD,
    private val hysteresisMargin: Double = DEFAULT_HYSTERESIS_MARGIN,
) {
    fun decideSwitch(
        current: LanguageCode,
        detection: LanguageDetectionResult?,
    ): LanguageCode? {
        if (detection == null) return null
        if (detection.confidence < confidenceThreshold) return null
        if (detection.language == current) return null
        return detection.language
    }

    fun decideTokenSwitch(
        currentLanguageId: String,
        scores: List<LanguageDetectionScore>,
        margin: Double = hysteresisMargin,
    ): String? {
        if (scores.isEmpty()) return null
        val top = scores.maxByOrNull { it.totalScore } ?: return null
        if (top.languageId == currentLanguageId) return null
        if (top.totalScore <= 0.0) return null

        val currentScore = scores.firstOrNull { it.languageId == currentLanguageId }?.totalScore ?: 0.0
        if (top.totalScore - currentScore < margin) return null
        return top.languageId
    }

    private companion object {
        private const val DEFAULT_CONFIDENCE_THRESHOLD = 0.70
        private const val DEFAULT_HYSTERESIS_MARGIN = 0.45
    }
}
