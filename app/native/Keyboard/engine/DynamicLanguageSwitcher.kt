package com.package.name.keyboard.engine

internal class DynamicLanguageSwitcher(
    private val confidenceThreshold: Double = DEFAULT_CONFIDENCE_THRESHOLD,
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

    private companion object {
        private const val DEFAULT_CONFIDENCE_THRESHOLD = 0.70
    }
}
