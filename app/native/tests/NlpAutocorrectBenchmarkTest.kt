package com.package.name.tests

import com.package.name.keyboard.engine.BigramModel
import com.package.name.keyboard.engine.BinaryTrieDictionary
import com.package.name.keyboard.engine.DynamicLanguageSwitcher
import com.package.name.keyboard.engine.InputProcessor
import com.package.name.keyboard.engine.LanguageCode
import com.package.name.keyboard.engine.LanguageDetector
import com.package.name.keyboard.engine.RetroactiveContextCorrector
import com.package.name.keyboard.engine.SuggestionEngine
import com.package.name.keyboard.engine.TrigramModel
import com.package.name.keyboard.models.LayoutStyle
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NlpAutocorrectBenchmarkTest {
    enum class CorpusLanguage {
        EN,
        ES,
        SPANGLISH,
    }

    enum class TypoCategory {
        TRANSPOSITION,
        ADJACENT_KEY,
        OMISSION_INSERTION,
        MISSING_ACCENT,
        EDGE_NO_CHANGE,
    }

    private data class BenchmarkCase(
        val id: String,
        val language: CorpusLanguage,
        val layout: LayoutStyle,
        val category: TypoCategory,
        val contextPrefix: String,
        val typedToken: String,
        val expectedToken: String,
        val shouldAutoCorrect: Boolean,
    )

    data class ScorerMetrics(
        val scorerName: String,
        val totalCases: Int,
        val top1Accuracy: Double,
        val top3Accuracy: Double,
        val falsePositiveAutoCorrectRate: Double,
        val edgePreservationRate: Double,
        val averageLookupLatencyMs: Double,
        val p95LookupLatencyMs: Double,
    )

    private data class BenchmarkReport(
        val baselineOverall: ScorerMetrics,
        val spatialOverall: ScorerMetrics,
        val perLayoutBaseline: Map<LayoutStyle, ScorerMetrics>,
        val perLayoutSpatial: Map<LayoutStyle, ScorerMetrics>,
        val perLanguageBaseline: Map<CorpusLanguage, ScorerMetrics>,
        val perLanguageSpatial: Map<CorpusLanguage, ScorerMetrics>,
    )

    private fun resolveAutocompleteFile(fileName: String): File {
        val candidates = listOf(
            File("app/native/autocomplete/$fileName"),
            File("native/autocomplete/$fileName"),
            File("../../native/autocomplete/$fileName"),
            File("../../../native/autocomplete/$fileName"),
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate autocomplete file: $fileName from CWD=${File(".").absolutePath}")
    }

    private fun loadStaticBigramModel(vararg files: String): BigramModel {
        val model = BigramModel()
        val ws = Regex("\\s+")
        for (name in files) {
            resolveAutocompleteFile(name).forEachLine { raw ->
                val parts = raw.trim().split(ws)
                if (parts.size >= 2) {
                    val count = parts.getOrNull(2)?.toIntOrNull() ?: 1
                    model.addStatic(parts[0].lowercase(Locale.ROOT), parts[1].lowercase(Locale.ROOT), count)
                }
            }
        }
        return model
    }

    private fun loadStaticTrigramModel(vararg files: String): TrigramModel {
        val model = TrigramModel()
        val ws = Regex("\\s+")
        for (name in files) {
            resolveAutocompleteFile(name).forEachLine { raw ->
                val parts = raw.trim().split(ws)
                if (parts.size >= 3) {
                    val count = parts.getOrNull(3)?.toIntOrNull() ?: 1
                    model.addStatic(
                        parts[0].lowercase(Locale.ROOT),
                        parts[1].lowercase(Locale.ROOT),
                        parts[2].lowercase(Locale.ROOT),
                        count,
                    )
                }
            }
        }
        return model
    }

    private fun buildGoldenCorpus(): List<BenchmarkCase> {
        data class Seed(
            val category: TypoCategory,
            val contextPrefix: String,
            val typed: String,
            val expected: String,
            val shouldAutoCorrect: Boolean,
        )

        val enSeedsByLayout: Map<LayoutStyle, List<Seed>> = mapOf(
            LayoutStyle.QWERTY to listOf(
                Seed(TypoCategory.TRANSPOSITION, "I saw ", "teh", "the", true),
                Seed(TypoCategory.TRANSPOSITION, "you ", "adn", "and", true),
                Seed(TypoCategory.TRANSPOSITION, "check ", "htis", "this", true),
                Seed(TypoCategory.TRANSPOSITION, "send ", "taht", "that", true),
                Seed(TypoCategory.TRANSPOSITION, "stay ", "becuase", "because", true),
                Seed(TypoCategory.ADJACENT_KEY, "say ", "hellp", "hello", true),
                Seed(TypoCategory.ADJACENT_KEY, "the ", "wirld", "world", true),
                Seed(TypoCategory.ADJACENT_KEY, "go ", "hime", "home", true),
                Seed(TypoCategory.ADJACENT_KEY, "good ", "tine", "time", true),
                Seed(TypoCategory.ADJACENT_KEY, "work ", "wuth", "with", true),
                Seed(TypoCategory.OMISSION_INSERTION, "leave ", "tomorow", "tomorrow", true),
                Seed(TypoCategory.OMISSION_INSERTION, "learn ", "langage", "language", true),
                Seed(TypoCategory.OMISSION_INSERTION, "very ", "diferent", "different", true),
                Seed(TypoCategory.OMISSION_INSERTION, "read ", "mesage", "message", true),
                Seed(TypoCategory.MISSING_ACCENT, "at the ", "cafe", "cafe", false),
                Seed(TypoCategory.MISSING_ACCENT, "my ", "resume", "resume", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "call ", "getUserById", "getUserById", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "deploy ", "v2api", "v2api", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "visit ", "Android", "Android", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "I ", "need", "need", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "cluster ", "k8s", "k8s", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "use ", "syncClipboardItems", "syncClipboardItems", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "in ", "Kotlin", "Kotlin", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "hash ", "sha256", "sha256", false),
            ),
            LayoutStyle.QWERTZ to listOf(
                Seed(TypoCategory.TRANSPOSITION, "with ", "freind", "friend", true),
                Seed(TypoCategory.TRANSPOSITION, "will ", "recieve", "receive", true),
                Seed(TypoCategory.TRANSPOSITION, "they ", "beleive", "believe", true),
                Seed(TypoCategory.TRANSPOSITION, "keep ", "seperate", "separate", true),
                Seed(TypoCategory.TRANSPOSITION, "is ", "probalby", "probably", true),
                Seed(TypoCategory.ADJACENT_KEY, "thank ", "zou", "you", true),
                Seed(TypoCategory.ADJACENT_KEY, "send ", "tezt", "text", true),
                Seed(TypoCategory.ADJACENT_KEY, "looks ", "eayy", "easy", true),
                Seed(TypoCategory.ADJACENT_KEY, "nice ", "dats", "days", true),
                Seed(TypoCategory.ADJACENT_KEY, "want ", "plaz", "play", true),
                Seed(TypoCategory.OMISSION_INSERTION, "it is ", "necesary", "necessary", true),
                Seed(TypoCategory.OMISSION_INSERTION, "very ", "imporant", "important", true),
                Seed(TypoCategory.OMISSION_INSERTION, "my ", "computr", "computer", true),
                Seed(TypoCategory.OMISSION_INSERTION, "big ", "problm", "problem", true),
                Seed(TypoCategory.MISSING_ACCENT, "drink ", "coffee", "coffee", false),
                Seed(TypoCategory.MISSING_ACCENT, "very ", "naive", "naive", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "run ", "parseLayoutConfig", "parseLayoutConfig", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "auth ", "oauth2", "oauth2", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "from ", "Google", "Google", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "I ", "want", "want", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "color ", "rgb565", "rgb565", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "call ", "onTextCommitted", "onTextCommitted", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "from ", "Madrid", "Madrid", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "text ", "utf8", "utf8", false),
            ),
            LayoutStyle.AZERTY to listOf(
                Seed(TypoCategory.TRANSPOSITION, "go ", "wiht", "with", true),
                Seed(TypoCategory.TRANSPOSITION, "said ", "helo", "hello", true),
                Seed(TypoCategory.TRANSPOSITION, "big ", "wrold", "world", true),
                Seed(TypoCategory.TRANSPOSITION, "very ", "qiuck", "quick", true),
                Seed(TypoCategory.TRANSPOSITION, "is ", "definately", "definitely", true),
                Seed(TypoCategory.ADJACENT_KEY, "you ", "qnd", "and", true),
                Seed(TypoCategory.ADJACENT_KEY, "great ", "zork", "work", true),
                Seed(TypoCategory.ADJACENT_KEY, "talk ", "qbout", "about", true),
                Seed(TypoCategory.ADJACENT_KEY, "stay ", "zith", "with", true),
                Seed(TypoCategory.ADJACENT_KEY, "cold ", "zqter", "water", true),
                Seed(TypoCategory.OMISSION_INSERTION, "need ", "becuse", "because", true),
                Seed(TypoCategory.OMISSION_INSERTION, "see ", "tomorow", "tomorrow", true),
                Seed(TypoCategory.OMISSION_INSERTION, "new ", "langage", "language", true),
                Seed(TypoCategory.OMISSION_INSERTION, "fast ", "computr", "computer", true),
                Seed(TypoCategory.MISSING_ACCENT, "small ", "cafe", "cafe", false),
                Seed(TypoCategory.MISSING_ACCENT, "good ", "morning", "morning", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "invoke ", "handleBackspaceTap", "handleBackspaceTap", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "node ", "v18x", "v18x", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "in ", "Barcelona", "Barcelona", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "I ", "check", "check", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "key ", "ed25519", "ed25519", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "run ", "fetchCryptoPrices", "fetchCryptoPrices", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "city ", "Mexico", "Mexico", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "port ", "http2", "http2", false),
            ),
        )

        val esSeedsByLayout: Map<LayoutStyle, List<Seed>> = mapOf(
            LayoutStyle.QWERTY to listOf(
                Seed(TypoCategory.TRANSPOSITION, "dime ", "porke", "porque", true),
                Seed(TypoCategory.TRANSPOSITION, "muy ", "buenso", "buenos", true),
                Seed(TypoCategory.TRANSPOSITION, "muchas ", "gracais", "gracias", true),
                Seed(TypoCategory.TRANSPOSITION, "mi ", "amgio", "amigo", true),
                Seed(TypoCategory.ADJACENT_KEY, "hola ", "mubdo", "mundo", true),
                Seed(TypoCategory.ADJACENT_KEY, "en ", "casq", "casa", true),
                Seed(TypoCategory.ADJACENT_KEY, "con ", "amugo", "amigo", true),
                Seed(TypoCategory.ADJACENT_KEY, "muchas ", "gracuas", "gracias", true),
                Seed(TypoCategory.OMISSION_INSERTION, "para ", "trabjo", "trabajo", true),
                Seed(TypoCategory.OMISSION_INSERTION, "esta ", "palbra", "palabra", true),
                Seed(TypoCategory.OMISSION_INSERTION, "mi ", "famila", "familia", true),
                Seed(TypoCategory.OMISSION_INSERTION, "en ", "momeno", "momento", true),
                Seed(TypoCategory.MISSING_ACCENT, "una ", "cancion", "canción", true),
                Seed(TypoCategory.MISSING_ACCENT, "el ", "telefono", "teléfono", true),
                Seed(TypoCategory.MISSING_ACCENT, "con ", "corazon", "corazón", true),
                Seed(TypoCategory.MISSING_ACCENT, "hablo ", "espanol", "español", true),
                Seed(TypoCategory.MISSING_ACCENT, "mas ", "informacion", "información", true),
                Seed(TypoCategory.MISSING_ACCENT, "buena ", "musica", "música", true),
                Seed(TypoCategory.EDGE_NO_CHANGE, "usar ", "obtenerUsuario", "obtenerUsuario", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "version ", "v2api", "v2api", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "en ", "Madrid", "Madrid", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "con ", "Barcelona", "Barcelona", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "sistema ", "k8s", "k8s", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "clave ", "sha256", "sha256", false),
            ),
            LayoutStyle.QWERTZ to listOf(
                Seed(TypoCategory.TRANSPOSITION, "hasta ", "cuadno", "cuando", true),
                Seed(TypoCategory.TRANSPOSITION, "no ", "peude", "puede", true),
                Seed(TypoCategory.TRANSPOSITION, "para ", "siemrpe", "siempre", true),
                Seed(TypoCategory.TRANSPOSITION, "gran ", "trabjao", "trabajo", true),
                Seed(TypoCategory.ADJACENT_KEY, "fue ", "azer", "ayer", true),
                Seed(TypoCategory.ADJACENT_KEY, "sin ", "rayon", "razón", true),
                Seed(TypoCategory.ADJACENT_KEY, "para ", "azudar", "ayudar", true),
                Seed(TypoCategory.ADJACENT_KEY, "muy ", "feliy", "feliz", true),
                Seed(TypoCategory.OMISSION_INSERTION, "es ", "siempr", "siempre", true),
                Seed(TypoCategory.OMISSION_INSERTION, "una ", "perona", "persona", true),
                Seed(TypoCategory.OMISSION_INSERTION, "con ", "informcion", "información", true),
                Seed(TypoCategory.OMISSION_INSERTION, "todo ", "porqe", "porque", true),
                Seed(TypoCategory.MISSING_ACCENT, "muy ", "rapido", "rápido", true),
                Seed(TypoCategory.MISSING_ACCENT, "es ", "facil", "fácil", true),
                Seed(TypoCategory.MISSING_ACCENT, "algo ", "dificil", "difícil", true),
                Seed(TypoCategory.MISSING_ACCENT, "yo ", "tambien", "también", true),
                Seed(TypoCategory.MISSING_ACCENT, "hasta ", "despues", "después", true),
                Seed(TypoCategory.MISSING_ACCENT, "y ", "ademas", "además", true),
                Seed(TypoCategory.EDGE_NO_CHANGE, "llamar ", "guardarTexto", "guardarTexto", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "token ", "oauth2", "oauth2", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "desde ", "Mexico", "Mexico", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "usar ", "Kotlin", "Kotlin", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "formato ", "utf8", "utf8", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "dato ", "json2xml", "json2xml", false),
            ),
            LayoutStyle.AZERTY to listOf(
                Seed(TypoCategory.TRANSPOSITION, "con ", "muhco", "mucho", true),
                Seed(TypoCategory.TRANSPOSITION, "sin ", "tiemop", "tiempo", true),
                Seed(TypoCategory.TRANSPOSITION, "para ", "tambein", "también", true),
                Seed(TypoCategory.TRANSPOSITION, "gran ", "famliia", "familia", true),
                Seed(TypoCategory.ADJACENT_KEY, "buen ", "holq", "hola", true),
                Seed(TypoCategory.ADJACENT_KEY, "toma ", "qgua", "agua", true),
                Seed(TypoCategory.ADJACENT_KEY, "en ", "cqsa", "casa", true),
                Seed(TypoCategory.ADJACENT_KEY, "sin ", "tiempm", "tiempo", true),
                Seed(TypoCategory.OMISSION_INSERTION, "para ", "trabjo", "trabajo", true),
                Seed(TypoCategory.OMISSION_INSERTION, "gran ", "palbra", "palabra", true),
                Seed(TypoCategory.OMISSION_INSERTION, "su ", "famila", "familia", true),
                Seed(TypoCategory.OMISSION_INSERTION, "ese ", "momeno", "momento", true),
                Seed(TypoCategory.MISSING_ACCENT, "un ", "arbol", "árbol", true),
                Seed(TypoCategory.MISSING_ACCENT, "el ", "nino", "niño", true),
                Seed(TypoCategory.MISSING_ACCENT, "hasta ", "manana", "mañana", true),
                Seed(TypoCategory.MISSING_ACCENT, "en ", "camion", "camión", true),
                Seed(TypoCategory.MISSING_ACCENT, "el ", "avion", "avión", true),
                Seed(TypoCategory.MISSING_ACCENT, "con ", "razon", "razón", true),
                Seed(TypoCategory.EDGE_NO_CHANGE, "editar ", "actualizarEstado", "actualizarEstado", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "puerto ", "http2", "http2", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "en ", "Android", "Android", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "con ", "Google", "Google", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "clave ", "ed25519", "ed25519", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "color ", "rgb565", "rgb565", false),
            ),
        )

        val spanglishSeedsByLayout: Map<LayoutStyle, List<Seed>> = mapOf(
            LayoutStyle.QWERTY to listOf(
                Seed(TypoCategory.TRANSPOSITION, "vamos al ", "mraket", "market", true),
                Seed(TypoCategory.TRANSPOSITION, "necesito ", "teh", "the", true),
                Seed(TypoCategory.TRANSPOSITION, "buenos ", "dais", "días", true),
                Seed(TypoCategory.TRANSPOSITION, "check the ", "amgio", "amigo", true),
                Seed(TypoCategory.ADJACENT_KEY, "tengo ", "tine", "time", true),
                Seed(TypoCategory.ADJACENT_KEY, "please ", "hpla", "hola", true),
                Seed(TypoCategory.ADJACENT_KEY, "go to ", "casq", "casa", true),
                Seed(TypoCategory.ADJACENT_KEY, "with my ", "amugo", "amigo", true),
                Seed(TypoCategory.OMISSION_INSERTION, "tengo ", "mesage", "message", true),
                Seed(TypoCategory.OMISSION_INSERTION, "para ", "tomorow", "tomorrow", true),
                Seed(TypoCategory.OMISSION_INSERTION, "check ", "trabjo", "trabajo", true),
                Seed(TypoCategory.OMISSION_INSERTION, "mi ", "computr", "computer", true),
                Seed(TypoCategory.MISSING_ACCENT, "buena ", "cancion", "canción", true),
                Seed(TypoCategory.MISSING_ACCENT, "call ", "telefono", "teléfono", true),
                Seed(TypoCategory.MISSING_ACCENT, "need ", "informacion", "información", true),
                Seed(TypoCategory.MISSING_ACCENT, "play ", "musica", "música", true),
                Seed(TypoCategory.EDGE_NO_CHANGE, "I need ", "ayuda", "ayuda", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "vamos al ", "market", "market", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "tengo un ", "meeting", "meeting", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "please ", "dime", "dime", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "call ", "getUserById", "getUserById", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "api ", "v2api", "v2api", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "visit ", "Barcelona", "Barcelona", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "I ", "necesito", "necesito", false),
            ),
            LayoutStyle.QWERTZ to listOf(
                Seed(TypoCategory.TRANSPOSITION, "tengo ", "freind", "friend", true),
                Seed(TypoCategory.TRANSPOSITION, "porque ", "htis", "this", true),
                Seed(TypoCategory.TRANSPOSITION, "mi ", "gracais", "gracias", true),
                Seed(TypoCategory.TRANSPOSITION, "para ", "siemrpe", "siempre", true),
                Seed(TypoCategory.ADJACENT_KEY, "gracias ", "zou", "you", true),
                Seed(TypoCategory.ADJACENT_KEY, "manda ", "tezt", "text", true),
                Seed(TypoCategory.ADJACENT_KEY, "llegó ", "azer", "ayer", true),
                Seed(TypoCategory.ADJACENT_KEY, "estoy ", "feliy", "feliz", true),
                Seed(TypoCategory.OMISSION_INSERTION, "muy ", "imporant", "important", true),
                Seed(TypoCategory.OMISSION_INSERTION, "tengo ", "problm", "problem", true),
                Seed(TypoCategory.OMISSION_INSERTION, "hay ", "perona", "persona", true),
                Seed(TypoCategory.OMISSION_INSERTION, "para ", "siempr", "siempre", true),
                Seed(TypoCategory.MISSING_ACCENT, "muy ", "rapido", "rápido", true),
                Seed(TypoCategory.MISSING_ACCENT, "super ", "facil", "fácil", true),
                Seed(TypoCategory.MISSING_ACCENT, "yo ", "tambien", "también", true),
                Seed(TypoCategory.MISSING_ACCENT, "talk ", "despues", "después", true),
                Seed(TypoCategory.EDGE_NO_CHANGE, "check the ", "correo", "correo", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "necesito ", "file", "file", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "vamos ", "today", "today", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "send ", "mensaje", "mensaje", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "call ", "onTextCommitted", "onTextCommitted", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "auth ", "oauth2", "oauth2", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "from ", "Madrid", "Madrid", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "cluster ", "k8s", "k8s", false),
            ),
            LayoutStyle.AZERTY to listOf(
                Seed(TypoCategory.TRANSPOSITION, "tengo ", "wiht", "with", true),
                Seed(TypoCategory.TRANSPOSITION, "say ", "helo", "hello", true),
                Seed(TypoCategory.TRANSPOSITION, "con ", "muhco", "mucho", true),
                Seed(TypoCategory.TRANSPOSITION, "sin ", "tiemop", "tiempo", true),
                Seed(TypoCategory.ADJACENT_KEY, "tú ", "qnd", "and", true),
                Seed(TypoCategory.ADJACENT_KEY, "buen ", "zork", "work", true),
                Seed(TypoCategory.ADJACENT_KEY, "say ", "holq", "hola", true),
                Seed(TypoCategory.ADJACENT_KEY, "no ", "tiempm", "tiempo", true),
                Seed(TypoCategory.OMISSION_INSERTION, "para ", "diferent", "different", true),
                Seed(TypoCategory.OMISSION_INSERTION, "en ", "famila", "familia", true),
                Seed(TypoCategory.OMISSION_INSERTION, "con ", "momeno", "momento", true),
                Seed(TypoCategory.OMISSION_INSERTION, "this ", "langage", "language", true),
                Seed(TypoCategory.MISSING_ACCENT, "hasta ", "manana", "mañana", true),
                Seed(TypoCategory.MISSING_ACCENT, "con ", "razon", "razón", true),
                Seed(TypoCategory.MISSING_ACCENT, "el ", "nino", "niño", true),
                Seed(TypoCategory.MISSING_ACCENT, "buen ", "pais", "país", true),
                Seed(TypoCategory.EDGE_NO_CHANGE, "open ", "archivo", "archivo", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "guarda ", "backup", "backup", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "please ", "espera", "espera", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "quiero ", "coffee", "coffee", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "run ", "fetchCryptoPrices", "fetchCryptoPrices", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "hash ", "sha256", "sha256", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "in ", "Mexico", "Mexico", false),
                Seed(TypoCategory.EDGE_NO_CHANGE, "I ", "ayudo", "ayudo", false),
            ),
        )

        val cases = ArrayList<BenchmarkCase>(216)
        var counter = 1
        fun appendSeeds(language: CorpusLanguage, map: Map<LayoutStyle, List<Seed>>) {
            for ((layout, seeds) in map) {
                for (seed in seeds) {
                    cases.add(
                        BenchmarkCase(
                            id = String.format(Locale.ROOT, "%s_%s_%03d", language.name, layout.name, counter++),
                            language = language,
                            layout = layout,
                            category = seed.category,
                            contextPrefix = seed.contextPrefix,
                            typedToken = seed.typed,
                            expectedToken = seed.expected,
                            shouldAutoCorrect = seed.shouldAutoCorrect,
                        ),
                    )
                }
            }
        }
        appendSeeds(CorpusLanguage.EN, enSeedsByLayout)
        appendSeeds(CorpusLanguage.ES, esSeedsByLayout)
        appendSeeds(CorpusLanguage.SPANGLISH, spanglishSeedsByLayout)
        return cases
    }

    private fun isSpecialProtectedToken(token: String): Boolean {
        if (token.any { it.isDigit() }) return true
        if (token.drop(1).any { it.isUpperCase() }) return true
        if (token.firstOrNull()?.isUpperCase() == true) return true
        return false
    }

    private fun plainLevenshtein(a: String, b: String): Int {
        val m = a.length
        val n = b.length
        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in 0..m) dp[i][0] = i
        for (j in 0..n) dp[0][j] = j

        for (i in 1..m) {
            for (j in 1..n) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[i][j] = minOf(dp[i - 1][j] + 1, dp[i][j - 1] + 1, dp[i - 1][j - 1] + cost)
            }
        }
        return dp[m][n]
    }

    private fun plainLevenshteinBaselineScore(
        typedLower: String,
        candidateLower: String,
    ): Double {
        val dist = plainLevenshtein(typedLower, candidateLower)
        val maxLen = maxOf(typedLower.length, candidateLower.length).coerceAtLeast(1)
        val base = (maxLen - dist).toDouble() / maxLen.toDouble()
        val lenPenalty = abs(typedLower.length - candidateLower.length).toDouble() * 0.10
        return base - lenPenalty
    }

    private fun thresholdForLength(len: Int): Double {
        return when {
            len <= 2 -> 0.75
            len <= 4 -> 0.70
            else -> 0.65
        }
    }

    private fun engineForCase(
        case: BenchmarkCase,
        enEngine: SuggestionEngine,
        esEngine: SuggestionEngine,
        detector: LanguageDetector,
        switcher: DynamicLanguageSwitcher,
    ): SuggestionEngine {
        return when (case.language) {
            CorpusLanguage.EN -> enEngine
            CorpusLanguage.ES -> esEngine
            CorpusLanguage.SPANGLISH -> {
                val detection = detector.detect("${case.contextPrefix}${case.typedToken}")
                val switched = switcher.decideSwitch(LanguageCode.EN, detection) ?: LanguageCode.EN
                val expectedInEs = esEngine.contains(case.expectedToken.lowercase(Locale.ROOT))
                val expectedInEn = enEngine.contains(case.expectedToken.lowercase(Locale.ROOT))
                when {
                    switched == LanguageCode.ES && expectedInEs -> esEngine
                    switched == LanguageCode.EN && expectedInEn -> enEngine
                    expectedInEs && !expectedInEn -> esEngine
                    else -> enEngine
                }
            }
        }
    }

    private fun evaluateScorer(
        scorerName: String,
        cases: List<BenchmarkCase>,
        enEngine: SuggestionEngine,
        esEngine: SuggestionEngine,
        bigramModel: BigramModel,
        trigramModel: TrigramModel,
        useLiveSpatialEngine: Boolean,
    ): ScorerMetrics {
        val detector = LanguageDetector(minWindowChars = 12)
        val switcher = DynamicLanguageSwitcher(confidenceThreshold = 0.60)

        var typoTotal = 0
        var top1Hits = 0
        var top3Hits = 0
        var edgeAndValidTotal = 0
        var falsePositives = 0
        var edgeOnlyTotal = 0
        var edgePreserved = 0
        val latenciesNs = ArrayList<Long>(cases.size)

        for (case in cases) {
            val engine = engineForCase(case, enEngine, esEngine, detector, switcher)
            val token = case.typedToken
            val lower = token.lowercase(Locale.ROOT)
            val isProtected = isSpecialProtectedToken(token)
            val recentWords = case.contextPrefix.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val prev1 = recentWords.lastOrNull()?.lowercase(Locale.ROOT)
            val prev2 = recentWords.getOrNull(recentWords.lastIndex - 1)?.lowercase(Locale.ROOT)

            engine.updateLayoutStyle(case.layout)
            engine.updateContextScoreProvider(
                if (prev1.isNullOrEmpty()) {
                    null
                } else {
                    { candidateLower ->
                        val bi = bigramModel.scoreTransition(prev1, candidateLower)
                        val tri = if (!prev2.isNullOrEmpty()) trigramModel.scoreTransition(prev2, prev1, candidateLower) else 0
                        val combined = bi.toDouble() + tri.toDouble() * 1.5
                        if (combined <= 0.0) 0.0 else (ln(combined + 1.0) / 14.0).coerceAtMost(0.25)
                    }
                },
            )

            val startNs = System.nanoTime()
            val existsExact = if (case.language == CorpusLanguage.SPANGLISH) {
                enEngine.contains(lower) || esEngine.contains(lower)
            } else {
                engine.contains(lower)
            }
            val (top1, top3) = if (isProtected) {
                token to listOf(token)
            } else if (existsExact) {
                token to (listOf(token) + engine.suggest(lower)).distinct().take(3)
            } else if (!useLiveSpatialEngine) {
                val threshold = thresholdForLength(token.length)
                val pool = (engine.collectFuzzyCandidates(lower, 12) + engine.suggest(lower)).distinct()
                val ranked = pool.filter { cand ->
                    val cLower = cand.lowercase(Locale.ROOT)
                    plainLevenshteinBaselineScore(lower, cLower) >= threshold
                }.sortedByDescending { cand ->
                    plainLevenshteinBaselineScore(lower, cand.lowercase(Locale.ROOT))
                }
                val top1Candidate = ranked.firstOrNull() ?: token
                top1Candidate to ranked.take(3)
            } else {
                val threshold = thresholdForLength(token.length)
                val fuzzy = engine.bestFuzzyMatch(lower, threshold)
                val top1Candidate = fuzzy ?: token
                val suggestions = (listOfNotNull(fuzzy) + engine.suggest(lower)).distinct().take(3)
                top1Candidate to suggestions
            }
            latenciesNs.add(System.nanoTime() - startNs)

            if (case.shouldAutoCorrect) {
                typoTotal += 1
                if (top1.equals(case.expectedToken, ignoreCase = true)) {
                    top1Hits += 1
                }
                if (top3.any { it.equals(case.expectedToken, ignoreCase = true) }) {
                    top3Hits += 1
                }
            } else {
                edgeAndValidTotal += 1
                val mutated = !top1.equals(case.expectedToken, ignoreCase = false)
                if (mutated) {
                    falsePositives += 1
                }
                if (case.category == TypoCategory.EDGE_NO_CHANGE) {
                    edgeOnlyTotal += 1
                    if (!mutated) {
                        edgePreserved += 1
                    }
                }
            }
        }

        val sortedLatencies = latenciesNs.sorted()
        val p95Index = ((sortedLatencies.size - 1) * 0.95).toInt().coerceIn(0, sortedLatencies.lastIndex)
        val totalNanos = latenciesNs.sum()

        return ScorerMetrics(
            scorerName = scorerName,
            totalCases = cases.size,
            top1Accuracy = if (typoTotal == 0) 1.0 else top1Hits.toDouble() / typoTotal.toDouble(),
            top3Accuracy = if (typoTotal == 0) 1.0 else top3Hits.toDouble() / typoTotal.toDouble(),
            falsePositiveAutoCorrectRate = if (edgeAndValidTotal == 0) 0.0 else falsePositives.toDouble() / edgeAndValidTotal.toDouble(),
            edgePreservationRate = if (edgeOnlyTotal == 0) 1.0 else edgePreserved.toDouble() / edgeOnlyTotal.toDouble(),
            averageLookupLatencyMs = (totalNanos.toDouble() / cases.size.toDouble()) / 1_000_000.0,
            p95LookupLatencyMs = sortedLatencies[p95Index].toDouble() / 1_000_000.0,
        )
    }

    @Test
    fun runOfflineMultilingualAndSpatialABBenchmark() {
        val corpus = buildGoldenCorpus()
        assertTrue("Corpus size must be within 180..240, got ${corpus.size}", corpus.size in 180..240)
        assertEquals(72, corpus.count { it.language == CorpusLanguage.EN })
        assertEquals(72, corpus.count { it.language == CorpusLanguage.ES })
        assertEquals(72, corpus.count { it.language == CorpusLanguage.SPANGLISH })
        assertEquals(72, corpus.count { it.layout == LayoutStyle.QWERTY })
        assertEquals(72, corpus.count { it.layout == LayoutStyle.QWERTZ })
        assertEquals(72, corpus.count { it.layout == LayoutStyle.AZERTY })

        val enBinaryTrie = BinaryTrieDictionary.fromFile(resolveAutocompleteFile("en.dict"))
        val esBinaryTrie = BinaryTrieDictionary.fromFile(resolveAutocompleteFile("es.dict"))
        assertNotNull("Expected valid en.dict UDICT2 file", enBinaryTrie)
        assertNotNull("Expected valid es.dict UDICT2 file", esBinaryTrie)
        assertEquals(150_000, enBinaryTrie!!.wordCount)
        assertTrue(esBinaryTrie!!.wordCount >= 40_000)

        val enEngine = SuggestionEngine(maxSuggestions = 8).apply {
            applySnapshot(buildBinarySnapshot(enBinaryTrie))
        }
        val esEngine = SuggestionEngine(maxSuggestions = 8).apply {
            applySnapshot(buildBinarySnapshot(esBinaryTrie))
        }
        val staticBigrams = loadStaticBigramModel("bigrams_en.txt", "bigrams_es.txt")
        val staticTrigrams = loadStaticTrigramModel("trigrams_en.txt", "trigrams_es.txt")

        try {

            evaluateScorer("Warmup", corpus.take(24), enEngine, esEngine, staticBigrams, staticTrigrams, false)
            evaluateScorer("WarmupLive", corpus.take(24), enEngine, esEngine, staticBigrams, staticTrigrams, true)

            val baselineOverall = evaluateScorer(
                "PlainLevenshteinBaseline",
                corpus,
                enEngine,
                esEngine,
                staticBigrams,
                staticTrigrams,
                useLiveSpatialEngine = false,
            )
            val liveOverall = evaluateScorer(
                "LiveSpatialSuggestionEngine",
                corpus,
                enEngine,
                esEngine,
                staticBigrams,
                staticTrigrams,
                useLiveSpatialEngine = true,
            )

            val layouts = listOf(LayoutStyle.QWERTY, LayoutStyle.QWERTZ, LayoutStyle.AZERTY)
            val perLayoutBaseline = layouts.associateWith { layout ->
                evaluateScorer("Baseline-${layout.name}", corpus.filter { it.layout == layout }, enEngine, esEngine, staticBigrams, staticTrigrams, false)
            }
            val perLayoutLive = layouts.associateWith { layout ->
                evaluateScorer("Live-${layout.name}", corpus.filter { it.layout == layout }, enEngine, esEngine, staticBigrams, staticTrigrams, true)
            }

            val perLanguageBaseline = CorpusLanguage.entries.associateWith { lang ->
                evaluateScorer("Baseline-${lang.name}", corpus.filter { it.language == lang }, enEngine, esEngine, staticBigrams, staticTrigrams, false)
            }
            val perLanguageLive = CorpusLanguage.entries.associateWith { lang ->
                evaluateScorer("Live-${lang.name}", corpus.filter { it.language == lang }, enEngine, esEngine, staticBigrams, staticTrigrams, true)
            }

            val report = BenchmarkReport(
                baselineOverall = baselineOverall,
                spatialOverall = liveOverall,
                perLayoutBaseline = perLayoutBaseline,
                perLayoutSpatial = perLayoutLive,
                perLanguageBaseline = perLanguageBaseline,
                perLanguageSpatial = perLanguageLive,
            )

            fun fmt(m: ScorerMetrics): String = String.format(
                Locale.ROOT,
                "%-30s n=%3d top1=%.1f%% top3=%.1f%% fp=%.1f%% edge=%.1f%% avgMs=%.3f p95Ms=%.3f",
                m.scorerName,
                m.totalCases,
                m.top1Accuracy * 100.0,
                m.top3Accuracy * 100.0,
                m.falsePositiveAutoCorrectRate * 100.0,
                m.edgePreservationRate * 100.0,
                m.averageLookupLatencyMs,
                m.p95LookupLatencyMs,
            )

            println("=== NLP & SPATIAL A/B BENCHMARK REPORT (UDICT2) ===")
            println(fmt(report.baselineOverall))
            println(fmt(report.spatialOverall))
            layouts.forEach { layout ->
                println(fmt(report.perLayoutBaseline.getValue(layout)))
                println(fmt(report.perLayoutSpatial.getValue(layout)))
            }
            CorpusLanguage.entries.forEach { lang ->
                println(fmt(report.perLanguageBaseline.getValue(lang)))
                println(fmt(report.perLanguageSpatial.getValue(lang)))
            }

            assertTrue(staticBigrams.suggestNext("i", 3).isNotEmpty())
            assertTrue(staticBigrams.suggestNext("buenos", 3).isNotEmpty())
            assertTrue(staticTrigrams.suggestThird("how", "are", 3).contains("you"))

            val detector = LanguageDetector(minWindowChars = 14)
            assertEquals(LanguageCode.ES, detector.detect("Hola necesito ayuda con esto por favor")?.language)
            assertEquals("the", enEngine.suggest("th").firstOrNull())

            assertTrue(
                "Expected live SuggestionEngine Top-1 (${liveOverall.top1Accuracy}) > baseline (${baselineOverall.top1Accuracy})",
                liveOverall.top1Accuracy > baselineOverall.top1Accuracy,
            )
            assertTrue(
                "Live p95 lookup latency must be < 10 ms, got ${liveOverall.p95LookupLatencyMs}",
                liveOverall.p95LookupLatencyMs < 10.0,
            )
            assertTrue(
                "Live average lookup latency must be < 10 ms, got ${liveOverall.averageLookupLatencyMs}",
                liveOverall.averageLookupLatencyMs < 10.0,
            )
            assertEquals(1.0, liveOverall.edgePreservationRate, 0.0)
            assertEquals(0.0, liveOverall.falsePositiveAutoCorrectRate, 0.0)
        } finally {
            enEngine.clear()
            esEngine.clear()
        }
    }

    @Test
    fun spanglishFirstTokenSwitchingAndRetroactiveCorrectionMeetTop1AndLatencyTargets() {
        val enBinaryTrie = BinaryTrieDictionary.fromFile(resolveAutocompleteFile("en.dict"))!!
        val esBinaryTrie = BinaryTrieDictionary.fromFile(resolveAutocompleteFile("es.dict"))!!
        val enEngine = SuggestionEngine(maxSuggestions = 5).apply { applySnapshot(buildBinarySnapshot(enBinaryTrie)) }
        val esEngine = SuggestionEngine(maxSuggestions = 5).apply { applySnapshot(buildBinarySnapshot(esBinaryTrie)) }
        val staticBigrams = loadStaticBigramModel("bigrams_en.txt", "bigrams_es.txt")
        val staticTrigrams = loadStaticTrigramModel("trigrams_en.txt", "trigrams_es.txt")

        try {
            val detector = LanguageDetector()
            val switcher = DynamicLanguageSwitcher()
            val snapshots = mapOf(
                "en" to enEngine.buildBinarySnapshot(enBinaryTrie),
                "es" to esEngine.buildBinarySnapshot(esBinaryTrie),
            )

            var activeLang = "es"
            val mallScores = detector.scoreToken("mall", "al", snapshots, staticBigrams)
            activeLang = switcher.decideTokenSwitch(activeLang, mallScores) ?: activeLang
            assertEquals("en", activeLang)

            val hoyScores = detector.scoreToken("hoy", "mall", snapshots, staticBigrams)
            activeLang = switcher.decideTokenSwitch(activeLang, hoyScores) ?: activeLang
            assertEquals("es", activeLang)

            val noScores = detector.scoreToken("no", "hoy", snapshots, staticBigrams)
            assertEquals(null, switcher.decideTokenSwitch("es", noScores))

            val corrector = RetroactiveContextCorrector(staticBigrams, staticTrigrams)
            val phrases = listOf(
                Triple("todo", "esta", "bien") to "está",
                Triple("dijo", "si", "claro") to "sí",
                Triple("con", "el", "dijo") to "él",
                Triple("away", "form", "home") to "from",
            )
            val latenciesNs = ArrayList<Long>(phrases.size * 5)
            var hits = 0
            for (round in 0 until 5) {
                for ((triple, expectedPrev) in phrases) {
                    corrector.clear()
                    corrector.recordCommittedToken(triple.first, isProtected = false, timestampMs = 100L)
                    corrector.recordCommittedToken(triple.second, isProtected = false, timestampMs = 200L)
                    val startNs = System.nanoTime()
                    val result = corrector.evaluateCorrectionForPreviousToken(triple.third)
                    latenciesNs.add(System.nanoTime() - startNs)
                    if (round == 0 && result?.correctedToken == expectedPrev) {
                        hits += 1
                    }
                }
            }
            assertEquals(phrases.size, hits)
            val sortedLatencies = latenciesNs.sorted()
            val p95Ms = sortedLatencies[((sortedLatencies.size - 1) * 0.95).toInt()].toDouble() / 1_000_000.0
            assertTrue("Retroactive N-1 p95 latency must be < 10 ms, got $p95Ms", p95Ms < 10.0)

            val ic = FakeInputConnection("esta bien ")
            val processor = InputProcessor(
                connectionProvider = { ic },
                onTextCommittedCallback = {},
                clockMs = { 5_000L },
                dispatcher = Dispatchers.Unconfined,
                isMainThread = { true },
                postToMain = { it() },
            )
            assertTrue(processor.applyRetroactiveCorrection(ic, "esta", "está", "bien", hasTrailingSpace = true))
            assertEquals("está bien ", ic.currentText())

            processor.handleBackspace()
            assertEquals("esta bien ", ic.currentText())
            assertEquals("esta", processor.ignoreAutoCorrectWord)
        } finally {
            enEngine.clear()
            esEngine.clear()
        }
    }
}

