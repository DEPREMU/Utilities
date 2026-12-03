package com.package.name.tests

import com.package.name.keyboard.engine.BigramModel
import com.package.name.keyboard.engine.BinaryTrieDictionary
import com.package.name.keyboard.engine.DynamicLanguageSwitcher
import com.package.name.keyboard.engine.EmojiPredictorEngine
import com.package.name.keyboard.engine.LanguageCode
import com.package.name.keyboard.engine.LanguageDetectionResult
import com.package.name.keyboard.engine.LanguageDetector
import com.package.name.keyboard.engine.PhrasePredictionEngine
import com.package.name.keyboard.engine.SuggestionEngine
import com.package.name.keyboard.engine.TrigramModel
import java.io.File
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
    fun extensibleMultiPackScoringSwitchesBeyondEnAndEsWithHysteresis() {
        val engine = SuggestionEngine(maxSuggestions = 4)
        val enSnap = engine.buildSnapshot(sequenceOf("hello 500", "today 400", "mall 300"))
        val esSnap = engine.buildSnapshot(sequenceOf("hola 500", "vamos 450", "amigo 350"))
        val frSnap = engine.buildSnapshot(sequenceOf("bonjour 600", "merci 550", "beaucoup 500"))
        val bigram = BigramModel().apply {
            addStatic("merci", "beaucoup", 400)
            addStatic("vamos", "al", 350)
        }
        val snapshots = mapOf("en" to enSnap, "es" to esSnap, "fr" to frSnap)
        val detector = LanguageDetector()
        val switcher = DynamicLanguageSwitcher()

        val scores = detector.scoreToken(
            tokenLower = "bonjour",
            previousWordLower = "merci",
            snapshotsByLanguage = snapshots,
            bigramModel = bigram,
        )
        assertEquals("fr", switcher.decideTokenSwitch(currentLanguageId = "en", scores = scores))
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

    @Test
    fun udictBinaryTrieAndStaticNgramsProvideDayOneFrequencyRanking() {
        val resolveAsset = { fileName: String ->
            listOf(
                File("app/native/autocomplete/$fileName"),
                File("native/autocomplete/$fileName"),
                File("../../native/autocomplete/$fileName"),
                File("../../../native/autocomplete/$fileName"),
            ).first { it.exists() }
        }

        val enDict = BinaryTrieDictionary.fromFile(resolveAsset("en.dict"))
        val esDict = BinaryTrieDictionary.fromFile(resolveAsset("es.dict"))
        assertNotNull(enDict)
        assertNotNull(esDict)
        assertEquals(150_000, enDict!!.wordCount)
        assertTrue(esDict!!.wordCount >= 40_000)

        val engine = SuggestionEngine(maxSuggestions = 5)
        try {
            engine.applySnapshot(engine.buildBinarySnapshot(enDict, sequenceOf("customtoken 9999")))
            assertTrue(engine.contains("the"))
            assertTrue(engine.contains("customtoken"))
            assertEquals("the", engine.suggest("th").firstOrNull())
            assertEquals("customtoken", engine.suggest("customt").firstOrNull())
        } finally {
            engine.clear()
            esDict.close()
        }

        val bigram = BigramModel()
        bigram.addStatic("good", "morning", 500)
        assertEquals(listOf("morning"), bigram.suggestNext("good", 1))
        bigram.add("good", "afternoon", 25)
        assertEquals(listOf("afternoon", "morning"), bigram.suggestNext("good", 2))
        bigram.clearLearned()
        assertEquals(listOf("morning"), bigram.suggestNext("good", 1))

        bigram.add("good", "evening", 1)
        bigram.clearStatic()
        assertFalse(bigram.suggestNext("good", 5).contains("morning"))
        assertTrue(bigram.suggestNext("good", 5).contains("evening"))
    }

    @Test
    fun detectAcrossSnapshotsIdentifiesThirdPartyLanguagePacksAndHasPrefixHelperWorks() {
        val enEngine = SuggestionEngine(maxSuggestions = 4)
        val esEngine = SuggestionEngine(maxSuggestions = 4)
        val frEngine = SuggestionEngine(maxSuggestions = 4)

        val enSnap = enEngine.buildSnapshot(sequenceOf("always 5000", "and 6000", "hello 4000", "world 3500"))
        val esSnap = esEngine.buildSnapshot(sequenceOf("al 4500", "hola 5000", "mundo 4000"))
        val frSnap = frEngine.buildSnapshot(sequenceOf("bonjour 6000", "monde 5000", "merci 4500"))

        assertTrue(enEngine.hasPrefixOrFuzzyHitInSnapshot(enSnap, "al"))
        assertTrue(enEngine.hasPrefixOrFuzzyHitInSnapshot(enSnap, "an"))
        assertFalse(enEngine.hasPrefixOrFuzzyHitInSnapshot(enSnap, "bonjour"))

        val detector = LanguageDetector(minWindowChars = 8)
        val result = detector.detectAcrossSnapshots(
            text = "bonjour monde merci",
            snapshotsByLanguage = mapOf("en" to enSnap, "es" to esSnap, "fr" to frSnap),
        )
        assertNotNull(result)
        assertEquals("fr", result?.languageId)
        assertTrue((result?.confidence ?: 0.0) >= 0.70)
    }

    @Test
    fun staticNgramModelsEnforceHeapCapsWithoutUnboundedGrowth() {
        val bigrams = BigramModel()
        val trigrams = TrigramModel()

        for (i in 0 until 51_000) {
            bigrams.addStatic("p${i / 100}", "n$i", count = 1)
            trigrams.addStatic("w${i / 100}", "u${i / 200}", "z$i", count = 1)
        }

        assertTrue("Static bigrams should cap at <= 50_000 (got ${bigrams.staticCount()})", bigrams.staticCount() <= 50_000)
        assertTrue("Static trigrams should cap at <= 50_000 (got ${trigrams.staticCount()})", trigrams.staticCount() <= 50_000)
    }
}
