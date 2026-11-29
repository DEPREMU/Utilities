package com.package.name.tests

import com.package.name.keyboard.engine.BigramModel
import com.package.name.keyboard.engine.DynamicLanguageSwitcher
import com.package.name.keyboard.engine.EmojiPredictorEngine
import com.package.name.keyboard.engine.GestureDetector
import com.package.name.keyboard.engine.GrammarCorrector
import com.package.name.keyboard.engine.LanguageCode
import com.package.name.keyboard.engine.LanguageDetectionResult
import com.package.name.keyboard.engine.LanguageDetector
import com.package.name.keyboard.engine.POSTag
import com.package.name.keyboard.engine.POSTagging
import com.package.name.keyboard.engine.PhrasePredictionEngine
import com.package.name.keyboard.engine.SuggestionEngine
import com.package.name.keyboard.engine.SwipeDirection
import com.package.name.keyboard.engine.TrigramModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultilingualTest {
    @Test
    fun languageDetectorDistinguishesEnglishAndSpanishWithoutSubstringFalsePositives() {
        val detector = LanguageDetector(minWindowChars = 16)

        val spanish = detector.detect("Hola, ¿cómo está para una reunión con los amigos?")
        assertNotNull(spanish)
        assertEquals(LanguageCode.ES, spanish?.language)

        val english = detector.detect("You and the team are working with this project today")
        assertNotNull(english)
        assertEquals(LanguageCode.EN, english?.language)

        assertNull(detector.detect("short text"))
    }

    @Test
    fun dynamicLanguageSwitcherRespectsThresholdAndCurrentLanguage() {
        val switcher = DynamicLanguageSwitcher(confidenceThreshold = 0.70)

        assertNull(switcher.decideSwitch(LanguageCode.EN, null))
        assertNull(switcher.decideSwitch(LanguageCode.EN, LanguageDetectionResult(LanguageCode.ES, 0.50)))
        assertNull(switcher.decideSwitch(LanguageCode.EN, LanguageDetectionResult(LanguageCode.EN, 0.90)))
        assertEquals(
            LanguageCode.ES,
            switcher.decideSwitch(LanguageCode.EN, LanguageDetectionResult(LanguageCode.ES, 0.85)),
        )
    }

    @Test
    fun grammarCorrectorAndPosTaggingWorkAcrossLanguages() {
        val pos = POSTagging()
        val corrector = GrammarCorrector(pos)

        assertEquals(POSTag.PRONOUN, pos.tag("I", LanguageCode.EN))
        assertEquals(POSTag.ARTICLE, pos.tag("las", LanguageCode.ES))

        val enFix = corrector.suggest(listOf("I", "goes"), LanguageCode.EN)
        assertEquals("I go", enFix?.replacement)

        val esFix = corrector.suggest(listOf("el", "nina"), LanguageCode.ES)
        assertEquals("la nina", esFix?.replacement)
    }

    @Test
    fun gestureDetectorReturnsLanguageSpecificSuffixes() {
        val detector = GestureDetector()
        assertEquals("ing", detector.suggestedSuffix(SwipeDirection.RIGHT, LanguageCode.EN))
        assertEquals("cion", detector.suggestedSuffix(SwipeDirection.RIGHT, LanguageCode.ES))
        assertNull(detector.suggestedSuffix(SwipeDirection.LEFT, LanguageCode.EN))
    }

    @Test
    fun emojiPredictorExtractsSurrogatePairsAndRanksUsage() {
        val extracted = EmojiPredictorEngine.extractEmojis("Great party \uD83C\uDF89\uD83E\uDD73!")
        assertEquals(listOf("\uD83C\uDF89", "\uD83E\uDD73"), extracted)

        val engine = EmojiPredictorEngine()
        engine.recordEmojiUsage("\uD83D\uDE80")
        engine.recordEmojiUsage("\uD83D\uDE80")
        val predictions = engine.predict("happy", limit = 3)
        assertEquals(listOf("\uD83D\uDE0A", "\uD83D\uDE03", "\uD83D\uDE80"), predictions)
    }

    @Test
    fun suggestionEngineAndNgramModelsSuggestRankedMatches() {
        val engine = SuggestionEngine(maxSuggestions = 3)
        val snapshot = engine.buildSnapshot(
            sequenceOf("hello 500", "help 300", "helium 100", "world 400"),
        )
        engine.applySnapshot(snapshot)

        assertTrue(engine.contains("hello"))
        assertFalse(engine.contains("helo"))
        assertEquals(setOf("hello", "help", "helium"), engine.suggest("hel").toSet())
        assertEquals("hello", engine.bestFuzzyMatch("hllo", 0.65))

        val sameDepthEngine = SuggestionEngine(maxSuggestions = 3)
        sameDepthEngine.applySnapshot(
            sameDepthEngine.buildSnapshot(sequenceOf("helo 500", "help 300", "hell 100")),
        )
        assertEquals(listOf("helo", "help", "hell"), sameDepthEngine.suggest("hel"))

        val bigram = BigramModel()
        bigram.add("good", "morning", 5)
        bigram.add("good", "night", 2)
        assertEquals(listOf("morning", "night"), bigram.suggestNext("good", 2))

        val trigram = TrigramModel()
        trigram.add("how", "are", "you", 10)
        trigram.add("how", "are", "they", 3)
        val phraseEngine = PhrasePredictionEngine(trigram)
        assertEquals(listOf("are you", "are they", "are this"), phraseEngine.suggestPhrases("how", "are", 3))
    }
}
