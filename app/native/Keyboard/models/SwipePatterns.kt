package com.package.name.keyboard.models

import com.package.name.keyboard.engine.LanguageCode

internal object SwipePatterns {
    val patternsByLanguage: Map<LanguageCode, List<String>> = mapOf(
        LanguageCode.EN to listOf("ing", "tion", "ed"),
        LanguageCode.ES to listOf("cion", "mente", "ado"),
    )
}
