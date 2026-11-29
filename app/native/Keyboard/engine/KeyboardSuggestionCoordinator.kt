package com.package.name.keyboard.engine

import android.content.res.AssetManager
import android.os.Handler
import android.os.SystemClock
import android.view.inputmethod.InputConnection
import com.package.name.common.Logger
import com.package.name.keyboard.state.KeyboardRuntimeSettings
import com.package.name.keyboard.state.KeyboardSettingsRepository
import com.package.name.keyboard.ui.KeyboardThemeManager
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class PersonalDictionaryStore(
    private val loadWords: () -> Set<String>,
    private val saveWords: (Set<String>) -> Unit,
    private val onDictionaryChanged: () -> Unit = {},
    private val onResetLearnedHistory: () -> Unit = {},
) {
    private val lock = Any()
    private val words = mutableSetOf<String>()
    private var isLoaded = false

    private fun ensureLoadedLocked() {
        if (isLoaded) return
        for (entry in loadWords()) {
            val normalized = normalizeWord(entry)
            if (normalized.isNotEmpty()) {
                words.add(normalized)
            }
        }
        isLoaded = true
    }

    fun reload() {
        synchronized(lock) {
            words.clear()
            for (entry in loadWords()) {
                val normalized = normalizeWord(entry)
                if (normalized.isNotEmpty()) {
                    words.add(normalized)
                }
            }
            isLoaded = true
        }
    }

    fun clearInMemory() {
        synchronized(lock) {
            words.clear()
            isLoaded = false
        }
    }

    fun getWords(): List<String> {
        return synchronized(lock) {
            ensureLoadedLocked()
            words.sorted()
        }
    }

    fun snapshotWords(): List<String> {
        return synchronized(lock) {
            ensureLoadedLocked()
            words.toList()
        }
    }

    fun contains(rawOrNormalized: String): Boolean {
        val key = normalizeWord(rawOrNormalized)
        if (key.isEmpty()) return false
        return synchronized(lock) {
            ensureLoadedLocked()
            words.contains(key)
        }
    }

    fun addOrUpdate(oldWord: String?, newRawWord: String): Boolean {
        val normalizedNew = normalizeWord(newRawWord)
        if (normalizedNew.isEmpty()) return false
        val normalizedOld = oldWord?.let { normalizeWord(it) }?.takeIf { it.isNotEmpty() }

        val snapshot = synchronized(lock) {
            ensureLoadedLocked()
            var changed = false
            if (normalizedOld != null && normalizedOld != normalizedNew) {
                if (words.remove(normalizedOld)) {
                    changed = true
                }
            }
            if (words.add(normalizedNew)) {
                changed = true
            }
            if (changed) words.toSet() else null
        }

        if (snapshot != null) {
            saveWords(snapshot)
            onDictionaryChanged()
        }
        return true
    }

    fun addIfAbsent(rawOrNormalized: String): Boolean {
        val key = normalizeWord(rawOrNormalized)
        if (key.isEmpty()) return false

        val snapshot = synchronized(lock) {
            ensureLoadedLocked()
            if (words.add(key)) words.toSet() else null
        }

        if (snapshot != null) {
            saveWords(snapshot)
            onDictionaryChanged()
            return true
        }
        return false
    }

    fun remove(rawOrNormalized: String): Boolean {
        val key = normalizeWord(rawOrNormalized)
        if (key.isEmpty()) return false

        val snapshot = synchronized(lock) {
            ensureLoadedLocked()
            if (words.remove(key)) words.toSet() else null
        }

        if (snapshot != null) {
            saveWords(snapshot)
            onDictionaryChanged()
            return true
        }
        return false
    }

    fun toggle(rawOrNormalized: String): Boolean {
        val key = normalizeWord(rawOrNormalized)
        if (key.isEmpty()) return false

        var added = false
        val snapshot = synchronized(lock) {
            ensureLoadedLocked()
            if (words.contains(key)) {
                words.remove(key)
                added = false
            } else {
                words.add(key)
                added = true
            }
            words.toSet()
        }

        saveWords(snapshot)
        onDictionaryChanged()
        return added
    }

    fun clear(clearLearnedHistory: Boolean) {
        synchronized(lock) {
            words.clear()
            isLoaded = true
        }
        saveWords(emptySet())
        if (clearLearnedHistory) {
            onResetLearnedHistory()
        }
        onDictionaryChanged()
    }

    companion object {
        fun normalizeWord(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            return buildString(trimmed.length) {
                for (ch in trimmed) {
                    if (ch.isLetter()) {
                        append(ch.lowercaseChar())
                    }
                }
            }
        }
    }
}

internal class KeyboardSuggestionCoordinator(
    private val assets: AssetManager,
    private val uiHandler: Handler,
    private val serviceScope: CoroutineScope,
    private val settingsRepo: KeyboardSettingsRepository,
    private val themeManager: KeyboardThemeManager,
    private val getSettings: () -> KeyboardRuntimeSettings,
    private val getInputConnection: () -> InputConnection?,
    private val isPrivateMode: () -> Boolean,
    private val areSuggestionsEnabled: () -> Boolean,
    private val shouldAutoCapitalizeNextChar: () -> Boolean,
    private val onRenderSuggestions: (List<String>, Boolean, String?) -> Unit,
    private val onUpdateLanguageBadge: (String) -> Unit,
    private val onSuggestionsUpdated: () -> Unit,
) {
    enum class AutocompleteMode {
        EN,
        ES,
        BOTH,
    }

    private data class LanguageConfig(
        val code: LanguageCode,
        val dictionaryFiles: List<String>,
        val bigramFiles: List<String>,
        val trigramFiles: List<String>,
        val badgeLabel: String,
    )

    private data class PendingSuggestionState(
        val prefix: String? = null,
        val currentWord: String? = null,
        val capitalize: Boolean = false,
        val nextWordBase: String? = null,
        val nextWordMode: Boolean = false,
    )

    private val languageConfigs: Map<LanguageCode, LanguageConfig> = mapOf(
        LanguageCode.EN to LanguageConfig(
            code = LanguageCode.EN,
            dictionaryFiles = listOf(AUTOCOMPLETE_FILE_EN_DICT, AUTOCOMPLETE_FILE_EN),
            bigramFiles = listOf(BIGRAM_FILE_EN),
            trigramFiles = listOf(TRIGRAM_FILE_EN),
            badgeLabel = "EN",
        ),
        LanguageCode.ES to LanguageConfig(
            code = LanguageCode.ES,
            dictionaryFiles = listOf(AUTOCOMPLETE_FILE_ES_DICT, AUTOCOMPLETE_FILE_ES),
            bigramFiles = listOf(BIGRAM_FILE_ES),
            trigramFiles = listOf(TRIGRAM_FILE_ES),
            badgeLabel = "ES",
        ),
    )

    private val personalDictionaryStore = PersonalDictionaryStore(
        loadWords = { settingsRepo.loadUserDictionary() },
        saveWords = { words -> settingsRepo.saveUserDictionary(words) },
        onDictionaryChanged = { refreshDictionarySnapshots() },
        onResetLearnedHistory = { resetLearnedHistory() },
    )
    private val pendingWordCountsLock = Any()
    private val pendingWordCounts = LinkedHashMap<String, Int>(256, 0.75f, true)
    private val whitespaceRegex = Regex("\\s+")

    private val suggestionEngine = SuggestionEngine(DEFAULT_MAX_SUGGESTIONS)
    private val bigramModel = BigramModel()
    private val trigramModel = TrigramModel()
    private val phrasePredictionEngine = PhrasePredictionEngine(trigramModel)
    private val emojiPredictorEngine = EmojiPredictorEngine()
    private val languageDetector = LanguageDetector()
    private val languageSwitcher = DynamicLanguageSwitcher()
    private val gestureDetector = GestureDetector()
    private val posTagging = POSTagging()
    private val grammarCorrector = GrammarCorrector(posTagging)
    private val taggedWordHistory = ArrayDeque<TaggedWord>()

    private var lastCommittedWordLower: String? = null
    private var previousCommittedWordLower: String? = null
    private var activeLanguageCode: LanguageCode = LanguageCode.EN
    var currentAutocompleteMode: AutocompleteMode? = null
        private set

    private var dictionaryLoadJob: Job? = null
    private var cachedEnSnapshot: SuggestionEngine.Snapshot? = null
    private var cachedEsSnapshot: SuggestionEngine.Snapshot? = null

    private var suggestionsJob: Job? = null
    private val suggestionsRequestId = AtomicLong(0L)
    private var pendingSuggestionState = PendingSuggestionState()
    private var suggestionUpdateRunnable: Runnable? = null
    private var isSuggestionUpdateQueued: Boolean = false
    private var lastSuggestionComputeAtMs: Long = 0L

    fun initUserDictionary() {
        personalDictionaryStore.reload()
    }

    fun updateMaxSuggestions(maxSuggestions: Int) {
        suggestionEngine.updateMaxSuggestions(maxSuggestions)
    }

    fun applyAutocompleteMode(mode: AutocompleteMode, persist: Boolean) {
        if (persist) {
            settingsRepo.setSavedAutocompleteMode(mode)
        }

        if (currentAutocompleteMode == mode) {
            updateLanguageBadge()
            return
        }

        currentAutocompleteMode = mode
        dictionaryLoadJob?.cancel()

        val targetLanguage = when (mode) {
            AutocompleteMode.EN -> LanguageCode.EN
            AutocompleteMode.ES -> LanguageCode.ES
            AutocompleteMode.BOTH -> activeLanguageCode
        }
        applyLanguageConfig(targetLanguage)
    }

    fun applyLanguageConfig(code: LanguageCode) {
        activeLanguageCode = code
        updateLanguageBadge()

        val cached = when (code) {
            LanguageCode.EN -> cachedEnSnapshot
            LanguageCode.ES -> cachedEsSnapshot
        }
        if (cached != null) {
            suggestionEngine.applySnapshot(cached)
            updateSuggestions()
            return
        }

        val config = languageConfigs[code] ?: return
        dictionaryLoadJob?.cancel()
        dictionaryLoadJob = serviceScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                suggestionEngine.buildSnapshot(loadWordsSequenceFromAssets(config.dictionaryFiles))
            }
            when (code) {
                LanguageCode.EN -> cachedEnSnapshot = snapshot
                LanguageCode.ES -> cachedEsSnapshot = snapshot
            }
            suggestionEngine.applySnapshot(snapshot)
            updateSuggestions()
        }
    }

    fun updateLanguageBadge() {
        val mode = currentAutocompleteMode ?: AutocompleteMode.EN
        val badgeLabel = when (mode) {
            AutocompleteMode.BOTH -> "AUTO ${languageConfigs[activeLanguageCode]?.badgeLabel ?: activeLanguageCode.name}"
            AutocompleteMode.EN -> languageConfigs[LanguageCode.EN]?.badgeLabel ?: "EN"
            AutocompleteMode.ES -> languageConfigs[LanguageCode.ES]?.badgeLabel ?: "ES"
        }
        onUpdateLanguageBadge(badgeLabel)
    }

    fun loadLanguageModelsFromAssets() {
        val bigramFiles = languageConfigs.values.flatMap { it.bigramFiles }.distinct()
        val trigramFiles = languageConfigs.values.flatMap { it.trigramFiles }.distinct()
        loadBigramModelFromAssets(bigramFiles)
        loadTrigramModelFromAssets(trigramFiles)
    }

    fun tryAutoCorrectOnSpace(
        inputConnection: InputConnection,
        inputProcessor: InputProcessor,
    ): Boolean {
        val currentWord = extractCurrentWord()
        if (currentWord.isNullOrEmpty()) return false

        val currentLower = currentWord.lowercase(Locale.ROOT)
        if (inputProcessor.ignoreAutoCorrectWord != null && inputProcessor.ignoreAutoCorrectWord == currentLower) {
            inputProcessor.ignoreAutoCorrectWord = null
            inputProcessor.clearAutoCorrectionState()
            recordCommittedWord(currentWord)
            return false
        }

        val existsExact = suggestionEngine.contains(currentLower) || isWordInUserDictionary(currentLower)
        if (!existsExact && currentWord.length >= 2) {
            val threshold = getAutoCorrectThreshold(currentWord.length)
            val match = suggestionEngine.bestFuzzyMatch(currentLower, threshold)
            if (!match.isNullOrBlank()) {
                val replacement = if (currentWord.firstOrNull()?.isUpperCase() == true) {
                    match.replaceFirstChar { it.uppercaseChar() }
                } else {
                    match
                }

                if (!inputProcessor.shouldApplyAutoCorrection(currentWord, replacement)) {
                    inputProcessor.clearAutoCorrectionState()
                } else {
                    inputProcessor.recordAutoCorrection(currentWord, replacement, true)
                    inputProcessor.ignoreAutoCorrectWord = null
                    inputProcessor.runBatchEdit(inputConnection) { ic ->
                        ic.deleteSurroundingText(currentWord.length, 0)
                        ic.commitText("$replacement ", 1)
                    }
                    recordCommittedWord(replacement)
                    return true
                }
            }
        }

        recordCommittedWord(currentWord)
        return false
    }

    fun extractCurrentWord(): String? {
        val inputConnection = getInputConnection() ?: return null
        val beforeCursor = inputConnection.getTextBeforeCursor(getSettings().currentWordLookbackChars, 0)
            ?: return null
        if (beforeCursor.isEmpty()) return ""

        var i = beforeCursor.length - 1
        while (i >= 0 && beforeCursor[i].isLetter()) {
            i--
        }
        val start = i + 1
        return if (start >= beforeCursor.length) "" else beforeCursor.substring(start)
    }

    fun normalizeWord(raw: String): String {
        return PersonalDictionaryStore.normalizeWord(raw)
    }

    fun getUserDictionaryWords(): List<String> {
        return personalDictionaryStore.getWords()
    }

    fun isWordInUserDictionary(normalized: String): Boolean {
        return personalDictionaryStore.contains(normalized)
    }

    fun addOrUpdateUserDictionaryWord(oldWord: String?, newRawWord: String): Boolean {
        return personalDictionaryStore.addOrUpdate(oldWord, newRawWord)
    }

    fun removeUserDictionaryWord(normalized: String): Boolean {
        val key = normalizeWord(normalized)
        if (key.isNotEmpty()) {
            synchronized(pendingWordCountsLock) {
                pendingWordCounts.remove(key)
            }
        }
        return personalDictionaryStore.remove(normalized)
    }

    fun clearUserDictionary(clearLearnedHistory: Boolean) {
        synchronized(pendingWordCountsLock) {
            pendingWordCounts.clear()
        }
        personalDictionaryStore.clear(clearLearnedHistory)
    }

    fun toggleUserDictionaryWord(normalized: String) {
        val key = normalizeWord(normalized)
        if (key.isEmpty()) return
        val added = personalDictionaryStore.toggle(key)
        if (!added) {
            synchronized(pendingWordCountsLock) {
                pendingWordCounts.remove(key)
            }
        }
    }

    private fun refreshDictionarySnapshots() {
        cachedEnSnapshot = null
        cachedEsSnapshot = null
        if (currentAutocompleteMode != null) {
            applyLanguageConfig(activeLanguageCode)
        } else {
            updateSuggestions()
        }
    }

    private fun resetLearnedHistory() {
        bigramModel.clear()
        trigramModel.clear()
        emojiPredictorEngine.clear()
        taggedWordHistory.clear()
        lastCommittedWordLower = null
        previousCommittedWordLower = null
        synchronized(pendingWordCountsLock) {
            pendingWordCounts.clear()
        }
    }

    fun learnFromCommittedText(text: String) {
        if (isPrivateMode()) return
        EmojiPredictorEngine.extractEmojis(text).forEach { emoji ->
            emojiPredictorEngine.recordEmojiUsage(emoji)
        }

        val words = extractNormalizedWords(text)
        if (words.isEmpty()) return

        var prev1 = lastCommittedWordLower
        var prev2 = previousCommittedWordLower
        for (word in words) {
            val learned = getLearnableWord(word)
            if (learned == null) {
                prev1 = null
                prev2 = null
                continue
            }
            if (!prev1.isNullOrEmpty()) {
                bigramModel.add(prev1, learned)
            }
            if (!prev2.isNullOrEmpty() && !prev1.isNullOrEmpty()) {
                trigramModel.add(prev2, prev1, learned)
            }
            prev2 = prev1
            prev1 = learned
            pushTaggedWord(learned)
        }
        previousCommittedWordLower = prev2
        lastCommittedWordLower = prev1
    }

    fun recordEmojiUsage(text: String) {
        EmojiPredictorEngine.extractEmojis(text).forEach { emoji ->
            emojiPredictorEngine.recordEmojiUsage(emoji)
        }
    }

    fun recordCommittedWord(word: String) {
        val learned = getLearnableWord(word)
        if (learned == null) {
            previousCommittedWordLower = null
            lastCommittedWordLower = null
            return
        }
        val prev = lastCommittedWordLower
        val prev2 = previousCommittedWordLower
        if (!prev.isNullOrEmpty()) {
            bigramModel.add(prev, learned)
        }
        if (!prev2.isNullOrEmpty() && !prev.isNullOrEmpty()) {
            trigramModel.add(prev2, prev, learned)
        }
        previousCommittedWordLower = prev
        lastCommittedWordLower = learned
        pushTaggedWord(learned)
    }

    fun updateSuggestions() {
        if (!areSuggestionsEnabled() || !themeManager.isAutoCorrectionEnabled) {
            clearAndRenderEmptySuggestions()
            return
        }

        maybeSwitchDynamicLanguage()
        updateLanguageBadge()

        val currentWord = extractCurrentWord()
        if (currentWord.isNullOrEmpty()) {
            val baseWord = lastCommittedWordLower
            if (!baseWord.isNullOrEmpty() && shouldShowNextWordSuggestions()) {
                requestSuggestionUpdate(
                    PendingSuggestionState(
                        nextWordMode = true,
                        nextWordBase = baseWord,
                        capitalize = shouldAutoCapitalizeNextChar(),
                    ),
                )
                return
            }

            clearAndRenderEmptySuggestions()
            return
        }

        val capitalizeFirst = currentWord.firstOrNull()?.isUpperCase() == true
        requestSuggestionUpdate(
            PendingSuggestionState(
                prefix = currentWord.lowercase(Locale.ROOT),
                currentWord = currentWord,
                capitalize = capitalizeFirst,
                nextWordMode = false,
            ),
        )
    }

    fun clearSuggestionScheduling() {
        suggestionsRequestId.incrementAndGet()
        suggestionsJob?.cancel()
        suggestionsJob = null
        pendingSuggestionState = PendingSuggestionState()
        suggestionUpdateRunnable?.let { uiHandler.removeCallbacks(it) }
        isSuggestionUpdateQueued = false
        suggestionUpdateRunnable = null
        lastSuggestionComputeAtMs = 0L
    }

    fun clearAndRenderEmptySuggestions() {
        clearSuggestionScheduling()
        onRenderSuggestions(emptyList(), false, null)
    }

    fun cancelDictionaryLoad() {
        dictionaryLoadJob?.cancel()
        dictionaryLoadJob = null
    }

    fun onTrimMemory() {
        personalDictionaryStore.clearInMemory()
        suggestionEngine.clear()
        bigramModel.clear()
        trigramModel.clear()
        emojiPredictorEngine.clear()
        lastCommittedWordLower = null
        previousCommittedWordLower = null
        taggedWordHistory.clear()
        synchronized(pendingWordCountsLock) {
            pendingWordCounts.clear()
        }
        cachedEnSnapshot = null
        cachedEsSnapshot = null
        clearSuggestionScheduling()
        cancelDictionaryLoad()
    }

    fun destroy() {
        clearSuggestionScheduling()
        cancelDictionaryLoad()
        suggestionEngine.clear()
        bigramModel.clear()
        trigramModel.clear()
        emojiPredictorEngine.clear()
        taggedWordHistory.clear()
        synchronized(pendingWordCountsLock) {
            pendingWordCounts.clear()
        }
        cachedEnSnapshot = null
        cachedEsSnapshot = null
    }

    private fun requestSuggestionUpdate(newState: PendingSuggestionState) {
        val alreadyRunning = suggestionsJob?.isActive == true
        if (newState == pendingSuggestionState && (isSuggestionUpdateQueued || alreadyRunning)) {
            return
        }
        pendingSuggestionState = newState
        scheduleSuggestionUpdate()
    }

    private fun scheduleSuggestionUpdate() {
        if (suggestionUpdateRunnable == null) {
            suggestionUpdateRunnable = Runnable {
                isSuggestionUpdateQueued = false
                runSuggestionUpdate()
            }
        }
        val runnable = suggestionUpdateRunnable ?: return
        uiHandler.removeCallbacks(runnable)
        val now = SystemClock.elapsedRealtime()
        val sinceLast = now - lastSuggestionComputeAtMs
        val minDelay = if (sinceLast >= SUGGESTION_MIN_INTERVAL_MS) 0L else SUGGESTION_MIN_INTERVAL_MS - sinceLast
        isSuggestionUpdateQueued = true
        uiHandler.postDelayed(runnable, maxOf(SUGGESTION_DEBOUNCE_MS, minDelay))
    }

    private fun runSuggestionUpdate() {
        lastSuggestionComputeAtMs = SystemClock.elapsedRealtime()
        val requestId = suggestionsRequestId.incrementAndGet()
        suggestionsJob?.cancel()

        val pendingState = pendingSuggestionState
        val maxSuggestions = getSettings().maxSuggestions
        val currentWord = pendingState.currentWord
        val capitalizeFirst = pendingState.capitalize

        if (pendingState.nextWordMode) {
            val nextWordBase = pendingState.nextWordBase
            if (nextWordBase.isNullOrEmpty()) {
                if (isSuggestionRequestActive(requestId)) {
                    onRenderSuggestions(emptyList(), false, null)
                }
                return
            }

            val recentWords = extractRecentWords(limit = 2)
            val previousWord = recentWords.getOrNull(recentWords.lastIndex - 1)
            suggestionsJob = serviceScope.launch {
                val matches = withContext(Dispatchers.Default) {
                    val out = ArrayList<String>(maxSuggestions * 2)
                    out.addAll(bigramModel.suggestNext(nextWordBase, maxSuggestions))
                    out.addAll(phrasePredictionEngine.suggestPhrases(previousWord, nextWordBase, maxSuggestions))
                    out.distinct().take(maxSuggestions)
                }
                if (!isSuggestionRequestActive(requestId)) return@launch
                onRenderSuggestions(matches, capitalizeFirst, currentWord)
                onSuggestionsUpdated()
            }
            return
        }

        val prefix = pendingState.prefix
        if (prefix.isNullOrEmpty()) {
            if (isSuggestionRequestActive(requestId)) {
                onRenderSuggestions(emptyList(), false, null)
            }
            return
        }

        val recentWords = extractRecentWords(limit = 2)
        val language = activeLanguageCode

        suggestionsJob = serviceScope.launch {
            val filteredMatches = withContext(Dispatchers.Default) {
                val ctx = coroutineContext
                val matches = suggestionEngine.suggest(prefix) { !ctx.isActive || !isSuggestionRequestActive(requestId) }
                if (!ctx.isActive || !isSuggestionRequestActive(requestId)) {
                    return@withContext emptyList()
                }

                val out = ArrayList<String>(maxSuggestions)
                val seen = HashSet<String>(maxSuggestions * 2)
                val currentLower = currentWord?.lowercase(Locale.ROOT)
                for (match in matches) {
                    if (currentLower != null && match.equals(currentLower, ignoreCase = true)) {
                        continue
                    }
                    val lower = match.lowercase(Locale.ROOT)
                    if (!seen.add(lower)) continue
                    out.add(match)
                    if (out.size >= maxSuggestions) break
                }

                val emojiSuggestions = emojiPredictorEngine.predict(currentLower, maxSuggestions)
                for (emoji in emojiSuggestions) {
                    if (out.size >= maxSuggestions) break
                    if (seen.add(emoji)) out.add(emoji)
                }

                val swipeSuffix = gestureDetector.suggestedSuffix(SwipeDirection.RIGHT, language)
                if (!swipeSuffix.isNullOrBlank() && !currentLower.isNullOrBlank() && out.size < maxSuggestions) {
                    val swipeSuggestion = currentLower + swipeSuffix
                    if (seen.add(swipeSuggestion)) {
                        out.add(swipeSuggestion)
                    }
                }

                val grammarContext = recentWords + listOfNotNull(currentLower)
                val grammarSuggestion = grammarCorrector.suggest(grammarContext, language)
                if (grammarSuggestion != null && grammarSuggestion.confidence >= GRAMMAR_CONFIDENCE_THRESHOLD && out.size < maxSuggestions) {
                    if (seen.add(grammarSuggestion.replacement)) {
                        out.add(grammarSuggestion.replacement)
                    }
                }
                out
            }

            if (!isSuggestionRequestActive(requestId)) return@launch
            onRenderSuggestions(filteredMatches, capitalizeFirst, currentWord)
            onSuggestionsUpdated()
        }
    }

    private fun isSuggestionRequestActive(requestId: Long): Boolean {
        return requestId == suggestionsRequestId.get()
    }

    private fun extractNormalizedWords(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val parts = text.split(whitespaceRegex)
        val out = ArrayList<String>(parts.size)
        for (part in parts) {
            val word = normalizeWord(part)
            if (word.isNotEmpty()) out.add(word)
        }
        return out
    }

    private fun getLearnableWord(raw: String): String? {
        if (isPrivateMode()) return null
        val normalized = normalizeWord(raw)
        if (normalized.length < MIN_LEARNABLE_WORD_LENGTH) return null
        if (suggestionEngine.contains(normalized) || personalDictionaryStore.contains(normalized)) {
            return normalized
        }

        val updatedCount = synchronized(pendingWordCountsLock) {
            val nextCount = (pendingWordCounts[normalized] ?: 0) + 1
            pendingWordCounts[normalized] = nextCount
            trimPendingWordCountsLocked(MAX_PENDING_WORD_CACHE)
            nextCount
        }

        if (updatedCount < PENDING_WORD_PROMOTION_THRESHOLD) return null
        synchronized(pendingWordCountsLock) {
            pendingWordCounts.remove(normalized)
        }
        personalDictionaryStore.addIfAbsent(normalized)
        return normalized
    }

    private fun trimPendingWordCountsLocked(targetSize: Int) {
        if (targetSize <= 0) {
            pendingWordCounts.clear()
            return
        }
        val iterator = pendingWordCounts.entries.iterator()
        while (pendingWordCounts.size > targetSize && iterator.hasNext()) {
            iterator.next()
            iterator.remove()
        }
    }

    private fun pushTaggedWord(word: String) {
        val tag = posTagging.tag(word, activeLanguageCode)
        taggedWordHistory.addLast(TaggedWord(word, tag))
        while (taggedWordHistory.size > MAX_TAGGED_HISTORY) {
            taggedWordHistory.removeFirst()
        }
    }

    private fun shouldShowNextWordSuggestions(): Boolean {
        val before = getInputConnection()?.getTextBeforeCursor(1, 0)?.toString().orEmpty()
        return before.isNotEmpty() && before.last().isWhitespace()
    }

    private fun extractRecentWords(limit: Int, lookbackChars: Int = 120): List<String> {
        val before = getInputConnection()?.getTextBeforeCursor(lookbackChars, 0)?.toString().orEmpty()
        if (before.isBlank()) return emptyList()
        return extractNormalizedWords(before).takeLast(limit)
    }

    private fun maybeSwitchDynamicLanguage() {
        if (currentAutocompleteMode != AutocompleteMode.BOTH) return
        val before = getInputConnection()?.getTextBeforeCursor(LANGUAGE_DETECT_LOOKBACK_CHARS, 0)?.toString().orEmpty()
        val detection = languageDetector.detect(before)
        val next = languageSwitcher.decideSwitch(activeLanguageCode, detection) ?: return
        applyLanguageConfig(next)
    }

    private fun loadWordsSequenceFromAssets(fileNames: List<String>): Sequence<String> {
        return sequence {
            var yielded = 0
            for (word in personalDictionaryStore.snapshotWords()) {
                if (yielded >= MAX_DICTIONARY_WORDS) return@sequence
                yield(word)
                yielded += 1
            }

            fileNames.forEach { fileName ->
                if (yielded >= MAX_DICTIONARY_WORDS) return@sequence
                try {
                    assets.open(fileName).bufferedReader().useLines { lines ->
                        for (line in lines) {
                            if (yielded >= MAX_DICTIONARY_WORDS) return@useLines
                            val trimmed = line.trim()
                            if (trimmed.isNotEmpty()) {
                                yield(trimmed)
                                yielded += 1
                            }
                        }
                    }
                } catch (error: Exception) {
                    Logger.w("CustomKeyboard", "Failed to load dictionary file: $fileName", error)
                }
            }
        }
    }

    private fun loadBigramModelFromAssets(fileNames: List<String>) {
        serviceScope.launch {
            withContext(Dispatchers.IO) {
                fileNames.forEach { fileName ->
                    try {
                        assets.open(fileName).bufferedReader().useLines { lines ->
                            for (line in lines) {
                                val trimmed = line.trim()
                                if (trimmed.isEmpty()) continue
                                val parts = trimmed.split(whitespaceRegex)
                                if (parts.size < 2) continue
                                val prev = normalizeWord(parts[0])
                                val next = normalizeWord(parts[1])
                                if (prev.isEmpty() || next.isEmpty()) continue
                                val count = parts.getOrNull(2)?.toIntOrNull() ?: 1
                                bigramModel.add(prev, next, count)
                            }
                        }
                    } catch (error: Exception) {
                        Logger.w("CustomKeyboard", "Failed to load bigram file: $fileName", error)
                    }
                }
            }
        }
    }

    private fun loadTrigramModelFromAssets(fileNames: List<String>) {
        serviceScope.launch {
            withContext(Dispatchers.IO) {
                fileNames.forEach { fileName ->
                    try {
                        assets.open(fileName).bufferedReader().useLines { lines ->
                            for (line in lines) {
                                val trimmed = line.trim()
                                if (trimmed.isEmpty()) continue
                                val parts = trimmed.split(whitespaceRegex)
                                if (parts.size < 3) continue
                                val w1 = normalizeWord(parts[0])
                                val w2 = normalizeWord(parts[1])
                                val w3 = normalizeWord(parts[2])
                                if (w1.isEmpty() || w2.isEmpty() || w3.isEmpty()) continue
                                val count = parts.getOrNull(3)?.toIntOrNull() ?: 1
                                trigramModel.add(w1, w2, w3, count)
                            }
                        }
                    } catch (error: Exception) {
                        Logger.w("CustomKeyboard", "Failed to load trigram file: $fileName", error)
                    }
                }
            }
        }
    }

    private fun getAutoCorrectThreshold(wordLength: Int): Double {
        val settings = getSettings()
        return when {
            wordLength <= 2 -> settings.autoCorrectThresholdShort
            wordLength <= 4 -> settings.autoCorrectThresholdMedium
            else -> settings.autoCorrectThresholdLong
        }.coerceIn(0.0, 1.0)
    }

    private companion object {
        private const val DEFAULT_MAX_SUGGESTIONS = 3
        private const val SUGGESTION_DEBOUNCE_MS = 24L
        private const val SUGGESTION_MIN_INTERVAL_MS = 48L
        private const val GRAMMAR_CONFIDENCE_THRESHOLD = 0.8
        private const val MIN_LEARNABLE_WORD_LENGTH = 3
        private const val PENDING_WORD_PROMOTION_THRESHOLD = 3
        private const val MAX_PENDING_WORD_CACHE = 250
        private const val MAX_TAGGED_HISTORY = 10
        private const val LANGUAGE_DETECT_LOOKBACK_CHARS = 100
        private const val MAX_DICTIONARY_WORDS = 300_000
        private const val AUTOCOMPLETE_FILE_EN_DICT = "en.dict"
        private const val AUTOCOMPLETE_FILE_ES_DICT = "es.dict"
        private const val AUTOCOMPLETE_FILE_EN = "autocomplete_en.txt"
        private const val AUTOCOMPLETE_FILE_ES = "autocomplete_es.txt"
        private const val BIGRAM_FILE_EN = "bigrams_en.txt"
        private const val BIGRAM_FILE_ES = "bigrams_es.txt"
        private const val TRIGRAM_FILE_EN = "trigrams_en.txt"
        private const val TRIGRAM_FILE_ES = "trigrams_es.txt"
    }
}
