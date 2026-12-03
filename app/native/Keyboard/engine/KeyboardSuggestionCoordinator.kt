package com.package.name.keyboard.engine

import android.content.res.AssetManager
import android.os.Handler
import android.os.SystemClock
import android.view.inputmethod.InputConnection
import com.package.name.common.Logger
import com.package.name.keyboard.models.KeyboardHitboxGrid
import com.package.name.keyboard.models.LayoutStyle
import com.package.name.keyboard.models.TrajectoryPoint
import com.package.name.keyboard.state.KeyboardRuntimeSettings
import com.package.name.keyboard.state.KeyboardSettingsRepository
import com.package.name.keyboard.state.KeyboardTelemetryTracker
import com.package.name.keyboard.ui.KeyboardThemeManager
import java.io.File
import java.lang.ref.WeakReference
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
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
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val postDelayed: (Runnable, Long) -> Unit = { runnable, delayMs -> uiHandler.postDelayed(runnable, delayMs) },
    private val removeCallbacks: (Runnable) -> Unit = { runnable -> uiHandler.removeCallbacks(runnable) },
) {
    enum class AutocompleteMode {
        EN,
        ES,
        BOTH,
    }

    private data class PendingSuggestionState(
        val prefix: String? = null,
        val currentWord: String? = null,
        val capitalize: Boolean = false,
        val nextWordBase: String? = null,
        val nextWordMode: Boolean = false,
    )

    private val languagePackManager = LanguagePackManager(settingsRepo.appFilesDir)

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
    private val neuralEngine = NeuralLanguageModelEngine()
    private val glideAdaptationStore = GlideAdaptationStore(
        filesDir = settingsRepo.appFilesDir,
        isLearningAllowed = { isLearningAllowed() },
        clockMs = clockMs,
    )
    private val retroactiveCorrector = RetroactiveContextCorrector(
        bigramModel = bigramModel,
        trigramModel = trigramModel,
        neuralScoreProvider = { ctx, cand ->
            if (!neuralEngine.isLoaded) {
                0.0
            } else {
                neuralEngine.scoreNextWords(ctx, 5).firstOrNull { it.first == cand }?.second ?: 0.0
            }
        },
    )
    private val glidePathDecoder = GlidePathDecoder(suggestionEngine, bigramModel, glideAdaptationStore)

    private data class PendingRetroactiveApply(
        val result: RetroactiveCorrectionResult,
        val currentToken: String,
    )

    @Volatile
    private var pendingRetroactiveApply: PendingRetroactiveApply? = null

    fun decodeGlideTrajectory(
        points: List<TrajectoryPoint>,
        hitboxGrid: KeyboardHitboxGrid,
        layoutStyle: LayoutStyle,
        maxCandidates: Int = getSettings().maxSuggestions,
    ): GlideTrajectory {
        if (isPrivateMode() || !areSuggestionsEnabled() || !themeManager.isGestureTypingEnabled) {
            return GlideTrajectory(points = emptyList(), anchorKeys = emptyList(), candidates = emptyList())
        }
        val startNs = System.nanoTime()
        val decoded = glidePathDecoder.decodeTrajectory(
            points = points,
            hitboxGrid = hitboxGrid,
            previousWordLower = lastCommittedWordLower,
            maxCandidates = maxCandidates,
            layoutStyle = layoutStyle,
        )
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        KeyboardTelemetryTracker.shared.recordGlideDecodeLatencyMs(
            latencyMs = elapsedMs,
            isPrivateSession = !isLearningAllowed(),
        )
        return decoded
    }

    fun recordGlideAlternativeSelection(
        firstChar: Char,
        lastChar: Char,
        anchorCount: Int,
        chosenWordLower: String,
    ) {
        if (!isLearningAllowed()) return
        glideAdaptationStore.recordAlternativeSelection(firstChar, lastChar, anchorCount, chosenWordLower)
    }

    fun getNeuralEngineForTesting(): NeuralLanguageModelEngine = neuralEngine

    fun getRetroactiveCorrectorForTesting(): RetroactiveContextCorrector = retroactiveCorrector

    fun getGlideAdaptationStoreForTesting(): GlideAdaptationStore = glideAdaptationStore

    private var lastCommittedWordLower: String? = null
    private var previousCommittedWordLower: String? = null
    @Volatile
    private var activeLanguageId: String = "en"
    private val activeLanguageCode: LanguageCode
        get() = LanguageCode.fromIdOrNull(activeLanguageId) ?: LanguageCode.EN
    var currentAutocompleteMode: AutocompleteMode? = null
        private set

    private data class PendingFlushRequest(
        val force: Boolean,
        val preCapturedSnapshot: KeyboardSettingsRepository.LearnedBackupSnapshot?,
    )

    private var dictionaryLoadJob: Job? = null
    private var preloadPacksJob: Job? = null
    private var bigramLoadJob: Job? = null
    private var trigramLoadJob: Job? = null
    private var languageModelsLoadJob: Job? = null
    private val neuralJobLock = Any()
    private var neuralLifecycleJob: Job? = null
    private val neuralRequestSeq = AtomicLong(0L)
    @Volatile
    private var cachedResolvedPacks: List<ResolvedPackResources> = emptyList()
    @Volatile
    private var isDictionaryEvicted: Boolean = false
    @Volatile
    private var evictionGeneration: Long = 0L
    private val snapshotCacheLock = Any()
    private val cachedPackSnapshots = ConcurrentHashMap<String, SuggestionEngine.Snapshot>()

    private var suggestionsJob: Job? = null
    private val suggestionsRequestId = AtomicLong(0L)
    private var pendingSuggestionState = PendingSuggestionState()
    private var suggestionUpdateRunnable: Runnable? = null
    private var isSuggestionUpdateQueued: Boolean = false
    private var lastSuggestionComputeAtMs: Long = 0L

    private val learnedStateLock = Any()
    private val persistenceIoLock = Any()
    private val flushQueueLock = Any()
    private val pendingFlushQueue = ArrayDeque<PendingFlushRequest>()
    private var flushWorkerJob: Job? = null
    @Volatile
    private var knownBackupRevision: Long = settingsRepo.currentLearnedBackupRevision()
    private var learnedDirty: Boolean = false
    private var dirtyLearnedEventCount: Int = 0
    private var learnedFlushGeneration: Long = 0L
    private val learnedFlushRunnable = Runnable {
        scheduleAsyncLearnedFlush()
    }

    fun initUserDictionary() {
        personalDictionaryStore.reload()
        loadLearnedBackup()
    }

    fun reloadAllFromDisk() {
        cancelScheduledLearnedDebounce()
        synchronized(flushQueueLock) {
            pendingFlushQueue.clear()
        }
        synchronized(persistenceIoLock) {
            synchronized(learnedStateLock) {
                learnedDirty = false
                dirtyLearnedEventCount = 0
                learnedFlushGeneration += 1L
            }
            personalDictionaryStore.reload()
            loadLearnedBackup()
        }
        refreshDictionarySnapshots()
    }

    fun loadLearnedBackup() {
        val info = settingsRepo.loadLearnedBackupWithRevisionInfo()
        knownBackupRevision = info.revision
        applyLoadedBackupSnapshot(info.snapshot, replace = true)
    }

    private fun applyLoadedBackupSnapshot(
        snapshot: KeyboardSettingsRepository.LearnedBackupSnapshot,
        replace: Boolean,
        mergeMax: Boolean = true,
    ) {
        bigramModel.importLearned(snapshot.bigrams, replace = replace)
        trigramModel.importLearned(snapshot.trigrams, replace = replace)
        emojiPredictorEngine.importFrequencies(snapshot.emojiFrequencies, replace = replace, mergeMax = mergeMax)
    }

    private fun mergeBackupSnapshots(
        disk: KeyboardSettingsRepository.LearnedBackupSnapshot,
        local: KeyboardSettingsRepository.LearnedBackupSnapshot,
    ): KeyboardSettingsRepository.LearnedBackupSnapshot {
        val bigrams = LinkedHashMap<Pair<String, String>, Int>()
        disk.bigrams.forEach { bigrams[it.prev to it.next] = it.count }
        local.bigrams.forEach {
            val key = it.prev to it.next
            bigrams[key] = maxOf(bigrams[key] ?: 0, it.count)
        }
        val trigrams = LinkedHashMap<Triple<String, String, String>, Int>()
        disk.trigrams.forEach { trigrams[Triple(it.w1, it.w2, it.w3)] = it.count }
        local.trigrams.forEach {
            val key = Triple(it.w1, it.w2, it.w3)
            trigrams[key] = maxOf(trigrams[key] ?: 0, it.count)
        }
        val emojis = LinkedHashMap<String, Int>(disk.emojiFrequencies)
        local.emojiFrequencies.forEach { (emoji, count) ->
            emojis[emoji] = maxOf(emojis[emoji] ?: 0, count)
        }
        return KeyboardSettingsRepository.LearnedBackupSnapshot(
            bigrams = bigrams.entries.map { (k, c) -> BigramEntry(k.first, k.second, c) },
            trigrams = trigrams.entries.map { (k, c) -> TrigramEntry(k.first, k.second, k.third, c) },
            emojiFrequencies = emojis,
        )
    }

    fun persistLearnedBackup() {
        flushLearnedBackupNow(force = true)
    }

    fun flushLearnedBackupNow(force: Boolean = false) {
        cancelScheduledLearnedDebounce()
        writeSnapshotIfDirtyOrForced(force = force)
    }

    fun flushLearnedBackupAsync(
        force: Boolean = false,
        preCapturedSnapshot: KeyboardSettingsRepository.LearnedBackupSnapshot? = null,
    ) {
        cancelScheduledLearnedDebounce()
        if (!force && preCapturedSnapshot == null) {
            val shouldEnqueue = synchronized(learnedStateLock) { learnedDirty && isLearningAllowed() }
            if (!shouldEnqueue) return
        }
        enqueueFlushRequest(PendingFlushRequest(force = force, preCapturedSnapshot = preCapturedSnapshot))
    }

    private fun markLearnedDataDirty(events: Int = 1) {
        if (!isLearningAllowed() || events <= 0) return
        val shouldFlushImmediately: Boolean
        synchronized(learnedStateLock) {
            learnedDirty = true
            dirtyLearnedEventCount += events
            learnedFlushGeneration += 1L
            shouldFlushImmediately = dirtyLearnedEventCount >= LEARNED_FLUSH_BATCH_THRESHOLD
        }
        if (shouldFlushImmediately) {
            cancelScheduledLearnedDebounce()
            scheduleAsyncLearnedFlush()
        } else {
            scheduleDebouncedLearnedFlush()
        }
    }

    private fun scheduleDebouncedLearnedFlush() {
        removeCallbacks(learnedFlushRunnable)
        postDelayed(learnedFlushRunnable, LEARNED_FLUSH_DEBOUNCE_MS)
    }

    private fun cancelScheduledLearnedDebounce() {
        removeCallbacks(learnedFlushRunnable)
    }

    private fun scheduleAsyncLearnedFlush() {
        val shouldSchedule = synchronized(learnedStateLock) { learnedDirty && isLearningAllowed() }
        if (!shouldSchedule) return
        enqueueFlushRequest(PendingFlushRequest(force = false, preCapturedSnapshot = null))
    }

    private fun enqueueFlushRequest(request: PendingFlushRequest) {
        synchronized(flushQueueLock) {
            pendingFlushQueue.addLast(request)
            if (flushWorkerJob?.isActive == true) return
            flushWorkerJob = serviceScope.launch(ioDispatcher) {
                drainFlushQueue()
            }
        }
    }

    private fun drainFlushQueue() {
        while (true) {
            val nextRequest = synchronized(flushQueueLock) {
                if (pendingFlushQueue.isEmpty()) {
                    flushWorkerJob = null
                    null
                } else {
                    pendingFlushQueue.removeFirst()
                }
            } ?: return
            val wroteOk = writeSnapshotIfDirtyOrForced(
                force = nextRequest.force,
                preCapturedSnapshot = nextRequest.preCapturedSnapshot,
            )
            if (!wroteOk) {
                synchronized(flushQueueLock) {
                    if (pendingFlushQueue.isEmpty()) {
                        flushWorkerJob = null
                    }
                }
                return
            }
        }
    }

    private fun captureLearnedBackupSnapshot(): KeyboardSettingsRepository.LearnedBackupSnapshot {
        return KeyboardSettingsRepository.LearnedBackupSnapshot(
            bigrams = bigramModel.exportLearned(),
            trigrams = trigramModel.exportLearned(),
            emojiFrequencies = emojiPredictorEngine.exportFrequencies(),
        )
    }

    private fun writeSnapshotIfDirtyOrForced(
        force: Boolean,
        preCapturedSnapshot: KeyboardSettingsRepository.LearnedBackupSnapshot? = null,
    ): Boolean {
        synchronized(persistenceIoLock) {
            val genBefore: Long
            val shouldWrite: Boolean
            synchronized(learnedStateLock) {
                shouldWrite = force || preCapturedSnapshot != null || learnedDirty
                genBefore = learnedFlushGeneration
                if (shouldWrite) {
                    dirtyLearnedEventCount = 0
                }
            }
            if (!shouldWrite) return true

            val localSnapshot = preCapturedSnapshot ?: captureLearnedBackupSnapshot()
            val expectedRev = knownBackupRevision
            when (settingsRepo.saveLearnedBackupChecked(localSnapshot, expectedRevision = expectedRev)) {
                KeyboardSettingsRepository.SaveBackupResult.SAVED -> {
                    knownBackupRevision = settingsRepo.currentLearnedBackupRevision()
                    synchronized(learnedStateLock) {
                        if (learnedFlushGeneration == genBefore) {
                            learnedDirty = false
                        }
                    }
                    return true
                }
                KeyboardSettingsRepository.SaveBackupResult.IO_ERROR -> return false
                KeyboardSettingsRepository.SaveBackupResult.STALE_REVISION -> Unit
            }

            var snapshotToPersist = localSnapshot
            for (attempt in 0 until MAX_STALE_REVISION_RETRIES) {
                val diskInfo = settingsRepo.loadLearnedBackupWithRevisionInfo()
                if (diskInfo.replaceRevision > expectedRev) {
                    if (preCapturedSnapshot == null) {
                        applyLoadedBackupSnapshot(diskInfo.snapshot, replace = true)
                        knownBackupRevision = diskInfo.revision
                        synchronized(learnedStateLock) {
                            if (learnedFlushGeneration == genBefore) {
                                learnedDirty = false
                            }
                        }
                        return true
                    }
                    snapshotToPersist = mergeBackupSnapshots(diskInfo.snapshot, localSnapshot)
                } else {
                    if (preCapturedSnapshot == null) {
                        applyLoadedBackupSnapshot(diskInfo.snapshot, replace = false, mergeMax = true)
                        snapshotToPersist = captureLearnedBackupSnapshot()
                    } else {
                        snapshotToPersist = mergeBackupSnapshots(diskInfo.snapshot, localSnapshot)
                    }
                }
                knownBackupRevision = diskInfo.revision

                when (settingsRepo.saveLearnedBackupChecked(snapshotToPersist, expectedRevision = diskInfo.revision)) {
                    KeyboardSettingsRepository.SaveBackupResult.SAVED -> {
                        knownBackupRevision = settingsRepo.currentLearnedBackupRevision()
                        synchronized(learnedStateLock) {
                            if (learnedFlushGeneration == genBefore) {
                                learnedDirty = false
                            }
                        }
                        return true
                    }
                    KeyboardSettingsRepository.SaveBackupResult.IO_ERROR -> return false
                    KeyboardSettingsRepository.SaveBackupResult.STALE_REVISION -> continue
                }
            }
            return false
        }
    }

    fun registerAsActiveCoordinator() {
        activeCoordinatorRef.set(WeakReference(this))
    }

    fun unregisterAsActiveCoordinator() {
        val current = activeCoordinatorRef.get()?.get()
        if (current === this) {
            activeCoordinatorRef.set(null)
        }
    }

    fun updateMaxSuggestions(maxSuggestions: Int) {
        suggestionEngine.updateMaxSuggestions(maxSuggestions)
    }

    fun updateLayoutStyle(style: LayoutStyle) {
        suggestionEngine.updateLayoutStyle(style)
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

        val activeIds = activePackCodesList()
        val targetPackId = when (mode) {
            AutocompleteMode.EN -> "en"
            AutocompleteMode.ES -> "es"
            AutocompleteMode.BOTH -> if (activeLanguageId in activeIds) activeLanguageId else activeIds.first()
        }
        applyLanguagePack(targetPackId)
    }

    fun applyLanguageConfig(code: LanguageCode) {
        applyLanguagePack(code.id)
    }

    fun applyLanguagePack(packId: String) {
        val normalizedId = LanguagePackManager.normalizeCode(packId) ?: "en"
        activeLanguageId = normalizedId
        updateLanguageBadge()
        val genBefore = evictionGeneration

        val cached = synchronized(snapshotCacheLock) { cachedPackSnapshots[normalizedId] }
        if (cached != null) {
            isDictionaryEvicted = false
            suggestionEngine.applySnapshot(cached)
            preloadRemainingActivePacks(excludeId = normalizedId, genBefore = genBefore)
            syncNeuralModelForLanguageAsync(normalizedId, genBefore)
            updateSuggestions()
            return
        }

        val activeCodes = activePackCodesList()
        dictionaryLoadJob?.cancel()
        dictionaryLoadJob = serviceScope.launch {
            val resolvedAndSnapshot = withContext(ioDispatcher) {
                if (!isActive || isDictionaryEvicted || evictionGeneration != genBefore) return@withContext null
                val resolved = resolveAndCacheActivePacks(activeCodes)
                val targetPack = resolved.firstOrNull { it.code == normalizedId }
                    ?: resolved.firstOrNull()
                    ?: return@withContext null
                resolved to loadSnapshotForPack(targetPack)
            } ?: return@launch
            val (resolved, snapshot) = resolvedAndSnapshot

            val committed = synchronized(snapshotCacheLock) {
                if (!isActive || isDictionaryEvicted || evictionGeneration != genBefore || activeLanguageId != normalizedId) {
                    false
                } else {
                    cachedPackSnapshots.put(normalizedId, snapshot)?.closeBinaryTrie()
                    suggestionEngine.applySnapshot(snapshot)
                    true
                }
            }
            if (!committed) {
                snapshot.closeBinaryTrie()
                return@launch
            }
            isDictionaryEvicted = false
            preloadRemainingActivePacks(excludeId = normalizedId, genBefore = genBefore, preResolvedPacks = resolved)
            syncNeuralModelForLanguageAsync(normalizedId, genBefore, preResolvedPacks = resolved)
            syncTelemetryMemoryFootprint()
            updateSuggestions()
        }
    }

    private fun preloadRemainingActivePacks(
        excludeId: String,
        genBefore: Long = evictionGeneration,
        preResolvedPacks: List<ResolvedPackResources>? = null,
    ) {
        if (currentAutocompleteMode != AutocompleteMode.BOTH) return
        val activeCodes = activePackCodesList()
        preloadPacksJob?.cancel()
        preloadPacksJob = serviceScope.launch(ioDispatcher) {
            if (!isActive || isDictionaryEvicted || evictionGeneration != genBefore) return@launch
            val resolved = preResolvedPacks ?: resolveAndCacheActivePacks(activeCodes)
            val missing = synchronized(snapshotCacheLock) {
                resolved.filter { it.code != excludeId && !cachedPackSnapshots.containsKey(it.code) }
            }
            if (missing.isEmpty()) return@launch
            for (pack in missing) {
                if (!isActive || isDictionaryEvicted || evictionGeneration != genBefore) break
                val alreadyCached = synchronized(snapshotCacheLock) { cachedPackSnapshots.containsKey(pack.code) }
                if (alreadyCached) continue
                val snap = loadSnapshotForPack(pack)
                val stored = synchronized(snapshotCacheLock) {
                    if (!isActive || isDictionaryEvicted || evictionGeneration != genBefore) {
                        false
                    } else {
                        val existing = cachedPackSnapshots.putIfAbsent(pack.code, snap)
                        existing == null
                    }
                }
                if (!stored) {
                    snap.closeBinaryTrie()
                }
            }
        }
    }

    fun updateLanguageBadge() {
        val mode = currentAutocompleteMode ?: AutocompleteMode.EN
        val badgeLabel = when (mode) {
            AutocompleteMode.BOTH -> "AUTO ${activeLanguageId.uppercase(Locale.ROOT)}"
            AutocompleteMode.EN -> "EN"
            AutocompleteMode.ES -> "ES"
        }
        onUpdateLanguageBadge(badgeLabel)
    }

    fun reloadLanguagePacks() {
        cancelDictionaryLoad()
        synchronized(snapshotCacheLock) {
            evictionGeneration += 1L
            cachedPackSnapshots.values.forEach { it.closeBinaryTrie() }
            cachedPackSnapshots.clear()
            cachedResolvedPacks = emptyList()
            isDictionaryEvicted = false
        }
        val activeIds = activePackCodesList()
        if (activeLanguageId !in activeIds) {
            activeLanguageId = activeIds.firstOrNull() ?: "en"
        }
        loadLanguageModelsFromAssets()
        applyLanguagePack(activeLanguageId)
    }

    private fun resolveAndCacheActivePacks(activeCodes: List<String> = activePackCodesList()): List<ResolvedPackResources> {
        val resolved = languagePackManager.resolveActivePacks(activeCodes)
        cachedResolvedPacks = resolved
        return resolved
    }

    fun loadLanguageModelsFromAssets() {
        val genBefore = evictionGeneration
        val activeCodes = activePackCodesList()
        languageModelsLoadJob?.cancel()
        languageModelsLoadJob = serviceScope.launch(ioDispatcher) {
            if (!isActive || isDictionaryEvicted || evictionGeneration != genBefore) return@launch
            val activePacks = resolveAndCacheActivePacks(activeCodes)
            if (!isActive || isDictionaryEvicted || evictionGeneration != genBefore) return@launch
            loadBigramModelFromPacks(activePacks, genBefore)
            loadTrigramModelFromPacks(activePacks, genBefore)
            emojiPredictorEngine.loadCatalogFromAssets(assets)
            if (!isActive || isDictionaryEvicted || evictionGeneration != genBefore) return@launch
            scheduleNeuralLoad(activeLanguageId, genBefore, preResolvedPacks = activePacks)
            syncTelemetryMemoryFootprint()
        }
    }

    private fun syncNeuralModelForLanguageAsync(
        packId: String,
        genBefore: Long,
        preResolvedPacks: List<ResolvedPackResources>? = null,
    ) {
        scheduleNeuralLoad(packId, genBefore, preResolvedPacks)
    }

    private fun scheduleNeuralLoad(
        packId: String,
        genBefore: Long,
        preResolvedPacks: List<ResolvedPackResources>? = null,
    ) {
        val reqId = neuralRequestSeq.incrementAndGet()
        synchronized(neuralJobLock) {
            val previousJob = neuralLifecycleJob
            previousJob?.cancel()
            neuralLifecycleJob = serviceScope.launch(ioDispatcher) {
                previousJob?.join()
                val shouldCancel = {
                    !isActive ||
                        isDictionaryEvicted ||
                        evictionGeneration != genBefore ||
                        activeLanguageId != packId ||
                        neuralRequestSeq.get() != reqId
                }
                if (shouldCancel()) return@launch
                val packs = preResolvedPacks ?: resolveAndCacheActivePacks()
                loadNeuralModelForPack(packId, packs, shouldCancel)
                if (!shouldCancel()) {
                    syncTelemetryMemoryFootprint()
                }
            }
        }
    }

    private fun scheduleNeuralUnloadAsync() {
        neuralRequestSeq.incrementAndGet()
        synchronized(neuralJobLock) {
            val previousJob = neuralLifecycleJob
            previousJob?.cancel()
            neuralLifecycleJob = serviceScope.launch(ioDispatcher) {
                previousJob?.join()
                neuralEngine.unload()
                syncTelemetryMemoryFootprint()
            }
        }
    }

    private fun loadNeuralModelForPack(
        packId: String,
        activePacks: List<ResolvedPackResources>,
        shouldCancel: () -> Boolean,
    ) {
        if (shouldCancel()) return
        val neuralPack = activePacks.firstOrNull {
            it.code == packId && it.neuralModelFile != null && it.neuralModelFile.isFile
        }
        val modelDir = neuralPack?.neuralModelFile?.parentFile
        if (modelDir != null) {
            if (!neuralEngine.isDirectoryLoaded(modelDir.absolutePath)) {
                neuralEngine.loadFromDirectory(
                    modelDirPath = modelDir.absolutePath,
                    expectedSha256 = neuralPack.neuralSha256,
                    shouldCancel = shouldCancel,
                )
            }
        } else if (!shouldCancel()) {
            neuralEngine.unload()
        }
    }

    fun resolveActiveInkModelFile(): File? {
        val pack = cachedResolvedPacks.firstOrNull { it.code == activeLanguageId } ?: return null
        return pack.inkModelFile?.takeIf { it.isFile }
    }

    internal fun getEmojiPredictor(): EmojiPredictorEngine = emojiPredictorEngine

    fun tryAutoCorrectOnSpace(
        inputConnection: InputConnection,
        inputProcessor: InputProcessor,
        allowCorrection: Boolean = true,
    ): Boolean {
        pendingRetroactiveApply = null
        val currentWord = extractCurrentWord()
        if (currentWord.isNullOrEmpty()) return false
        if (isProtectedTokenContext(inputConnection, currentWord)) {
            inputProcessor.clearAutoCorrectionState()
            recordCommittedWord(currentWord, isProtected = true)
            return false
        }

        val currentLower = currentWord.lowercase(Locale.ROOT)
        if (inputProcessor.ignoreAutoCorrectWord != null && inputProcessor.ignoreAutoCorrectWord == currentLower) {
            inputProcessor.ignoreAutoCorrectWord = null
            inputProcessor.clearAutoCorrectionState()
            recordCommittedWord(currentWord, isProtected = true)
            return false
        }

        val existsInOtherLanguage = if (currentAutocompleteMode == AutocompleteMode.BOTH) {
            cachedPackSnapshots.entries.any { (packId, snapshot) ->
                packId != activeLanguageId && suggestionEngine.containsInSnapshot(snapshot, currentLower)
            }
        } else {
            false
        }
        val existsExact =
            suggestionEngine.contains(currentLower) ||
                existsInOtherLanguage ||
                isWordInUserDictionary(currentLower)
        if (allowCorrection && !existsExact && currentWord.length >= InputProcessor.MIN_AUTOCORRECT_LENGTH) {
            val recentWords = extractRecentWords(limit = 3).let { words ->
                if (words.lastOrNull()?.equals(currentLower, ignoreCase = true) == true) {
                    words.dropLast(1)
                } else {
                    words
                }
            }
            suggestionEngine.updateContextScoreProvider(buildContextScoreProvider(recentWords))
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
                    var appliedCorrection = true
                    inputProcessor.runBatchEdit(inputConnection) { ic ->
                        val latestBefore = ic.getTextBeforeCursor(currentWord.length, 0)?.toString()
                        val latestAfter = ic.getTextAfterCursor(1, 0)?.toString().orEmpty()
                        if (latestBefore != currentWord || latestAfter.firstOrNull()?.isLetterOrDigit() == true) {
                            appliedCorrection = false
                            inputProcessor.clearAutoCorrectionState()
                            ic.commitText(" ", 1)
                            return@runBatchEdit
                        }
                        ic.deleteSurroundingText(currentWord.length, 0)
                        ic.commitText("$replacement ", 1)
                    }
                    val committedToken = if (appliedCorrection) replacement else currentWord
                    if (appliedCorrection) {
                        KeyboardTelemetryTracker.shared.recordAutocorrectAccepted(
                            isPrivateSession = !isLearningAllowed(),
                        )
                    }
                    val retro = if (isLearningAllowed()) {
                        retroactiveCorrector.evaluateCorrectionForPreviousToken(
                            newlyCommittedWordLower = committedToken.lowercase(Locale.ROOT),
                            ignoredWordLower = inputProcessor.ignoreAutoCorrectWord,
                        )
                    } else {
                        null
                    }
                    recordCommittedWord(committedToken, isProtected = false)
                    if (retro != null && appliedCorrection) {
                        inputProcessor.applyRetroactiveCorrection(
                            inputConnection = inputConnection,
                            originalPrevToken = retro.originalToken,
                            correctedPrevToken = retro.correctedToken,
                            currentCommittedToken = committedToken,
                            hasTrailingSpace = true,
                        )
                    }
                    return true
                }
            }
        }

        if (allowCorrection && isLearningAllowed()) {
            val retro = retroactiveCorrector.evaluateCorrectionForPreviousToken(
                newlyCommittedWordLower = currentLower,
                ignoredWordLower = inputProcessor.ignoreAutoCorrectWord,
            )
            if (retro != null) {
                pendingRetroactiveApply = PendingRetroactiveApply(
                    result = retro,
                    currentToken = currentWord,
                )
            }
        }

        recordCommittedWord(currentWord, isProtected = false)
        return false
    }

    fun clearPendingRetroactiveCorrection() {
        pendingRetroactiveApply = null
    }

    fun prepareRetroactiveCorrectionOnBoundary(
        inputConnection: InputConnection,
        inputProcessor: InputProcessor,
    ) {
        pendingRetroactiveApply = null
        if (!isLearningAllowed() || !themeManager.isAutoCorrectionEnabled) return
        val currentWord = extractCurrentWord()
        if (currentWord.isNullOrEmpty()) return
        if (isProtectedTokenContext(inputConnection, currentWord)) return
        val currentLower = currentWord.lowercase(Locale.ROOT)
        if (inputProcessor.ignoreAutoCorrectWord != null && inputProcessor.ignoreAutoCorrectWord == currentLower) {
            return
        }
        val retro = retroactiveCorrector.evaluateCorrectionForPreviousToken(
            newlyCommittedWordLower = currentLower,
            ignoredWordLower = inputProcessor.ignoreAutoCorrectWord,
        ) ?: return
        pendingRetroactiveApply = PendingRetroactiveApply(
            result = retro,
            currentToken = currentWord,
        )
    }

    fun applyPendingRetroactiveCorrection(
        inputConnection: InputConnection?,
        inputProcessor: InputProcessor,
        hasTrailingSpace: Boolean = true,
        trailingDelimiter: String = if (hasTrailingSpace) " " else "",
        onCompleted: ((Boolean) -> Unit)? = null,
    ): Boolean {
        val pending = pendingRetroactiveApply ?: run {
            onCompleted?.invoke(false)
            return false
        }
        pendingRetroactiveApply = null
        if (!isLearningAllowed() || !themeManager.isAutoCorrectionEnabled) {
            onCompleted?.invoke(false)
            return false
        }
        return inputProcessor.applyRetroactiveCorrection(
            inputConnection = inputConnection,
            originalPrevToken = pending.result.originalToken,
            correctedPrevToken = pending.result.correctedToken,
            currentCommittedToken = pending.currentToken,
            hasTrailingSpace = hasTrailingSpace,
            trailingDelimiter = trailingDelimiter,
            onCompleted = onCompleted,
        )
    }

    fun applyPendingRetroactiveCorrectionAsync(
        inputConnection: InputConnection?,
        inputProcessor: InputProcessor,
        hasTrailingSpace: Boolean = true,
        trailingDelimiter: String = if (hasTrailingSpace) " " else "",
    ): CompletableDeferred<Boolean> {
        val deferred = CompletableDeferred<Boolean>()
        applyPendingRetroactiveCorrection(
            inputConnection = inputConnection,
            inputProcessor = inputProcessor,
            hasTrailingSpace = hasTrailingSpace,
            trailingDelimiter = trailingDelimiter,
            onCompleted = { applied -> deferred.complete(applied) },
        )
        return deferred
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
        val overlayWords = personalDictionaryStore.snapshotWords()
        val overlay = overlayWords.asSequence()
        var refreshedActive = false
        synchronized(snapshotCacheLock) {
            for ((packId, existing) in cachedPackSnapshots) {
                val refreshed = suggestionEngine.buildBinarySnapshot(existing.binaryTrie, overlay)
                cachedPackSnapshots[packId] = refreshed
                if (packId == activeLanguageId) {
                    suggestionEngine.applySnapshot(refreshed)
                    refreshedActive = true
                }
            }
        }

        if (!refreshedActive && !isDictionaryEvicted) {
            val immediateOverlay = suggestionEngine.buildBinarySnapshot(null, overlayWords.asSequence())
            suggestionEngine.applySnapshot(immediateOverlay)
        }
        if (currentAutocompleteMode != null) {
            applyLanguagePack(activeLanguageId)
        } else {
            updateSuggestions()
        }
    }

    private fun resetLearnedHistory() {
        cancelScheduledLearnedDebounce()
        synchronized(flushQueueLock) {
            pendingFlushQueue.clear()
        }
        synchronized(persistenceIoLock) {
            bigramModel.clearLearned()
            trigramModel.clearLearned()
            emojiPredictorEngine.clear()
            lastCommittedWordLower = null
            previousCommittedWordLower = null
            synchronized(pendingWordCountsLock) {
                pendingWordCounts.clear()
            }
            synchronized(learnedStateLock) {
                learnedDirty = false
                dirtyLearnedEventCount = 0
                learnedFlushGeneration += 1L
            }
            if (settingsRepo.saveLearnedBackup(KeyboardSettingsRepository.LearnedBackupSnapshot())) {
                knownBackupRevision = settingsRepo.currentLearnedBackupRevision()
            }
        }
    }

    private fun isLearningAllowed(): Boolean = !isPrivateMode() && areSuggestionsEnabled()

    fun learnFromCommittedText(text: String) {
        if (!isLearningAllowed()) return
        var learnedEvents = 0
        EmojiPredictorEngine.extractEmojis(text).forEach { emoji ->
            emojiPredictorEngine.recordEmojiUsage(emoji)
            learnedEvents += 1
        }

        val words = extractNormalizedWords(text)
        if (words.isEmpty()) {
            if (learnedEvents > 0) {
                markLearnedDataDirty(learnedEvents)
            }
            return
        }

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
                learnedEvents += 1
            }
            if (!prev2.isNullOrEmpty() && !prev1.isNullOrEmpty()) {
                trigramModel.add(prev2, prev1, learned)
                learnedEvents += 1
            }
            prev2 = prev1
            prev1 = learned
        }
        previousCommittedWordLower = prev2
        lastCommittedWordLower = prev1
        if (learnedEvents > 0) {
            markLearnedDataDirty(learnedEvents)
        }
    }

    fun recordEmojiUsage(text: String) {
        if (!isLearningAllowed()) return
        val emojis = EmojiPredictorEngine.extractEmojis(text)
        if (emojis.isEmpty()) return
        emojis.forEach { emoji ->
            emojiPredictorEngine.recordEmojiUsage(emoji)
        }
        markLearnedDataDirty(emojis.size)
    }

    fun recordCommittedWord(word: String, isProtected: Boolean = false) {
        if (!isLearningAllowed()) {
            previousCommittedWordLower = null
            lastCommittedWordLower = null
            retroactiveCorrector.clear()
            return
        }
        retroactiveCorrector.recordCommittedToken(
            rawToken = word,
            isProtected = isProtected,
            timestampMs = clockMs(),
        )
        val learned = getLearnableWord(word)
        if (learned == null) {
            previousCommittedWordLower = null
            lastCommittedWordLower = null
            return
        }
        val prev = lastCommittedWordLower
        val prev2 = previousCommittedWordLower
        var learnedEvents = 0
        if (!prev.isNullOrEmpty()) {
            bigramModel.add(prev, learned)
            learnedEvents += 1
        }
        if (!prev2.isNullOrEmpty() && !prev.isNullOrEmpty()) {
            trigramModel.add(prev2, prev, learned)
            learnedEvents += 1
        }
        previousCommittedWordLower = prev
        lastCommittedWordLower = learned
        if (learnedEvents > 0) {
            markLearnedDataDirty(learnedEvents)
        }
    }

    fun updateSuggestions() {
        if (!areSuggestionsEnabled() || !themeManager.isSuggestionsEnabled) {
            clearAndRenderEmptySuggestions()
            return
        }

        if (isDictionaryEvicted && dictionaryLoadJob?.isActive != true) {
            loadLanguageModelsFromAssets()
            applyLanguagePack(activeLanguageId)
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
        suggestionUpdateRunnable?.let { removeCallbacks(it) }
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
        preloadPacksJob?.cancel()
        preloadPacksJob = null
        bigramLoadJob?.cancel()
        bigramLoadJob = null
        trigramLoadJob?.cancel()
        trigramLoadJob = null
        languageModelsLoadJob?.cancel()
        languageModelsLoadJob = null
        synchronized(neuralJobLock) {
            neuralRequestSeq.incrementAndGet()
            neuralLifecycleJob?.cancel()
        }
    }

    fun onTrimMemory() {
        val snapshotToFlush = if (synchronized(learnedStateLock) { learnedDirty } && isLearningAllowed()) {
            captureLearnedBackupSnapshot()
        } else {
            null
        }
        if (snapshotToFlush != null) {
            flushLearnedBackupAsync(force = false, preCapturedSnapshot = snapshotToFlush)
        }
        clearSuggestionScheduling()
        synchronized(snapshotCacheLock) {
            isDictionaryEvicted = true
            evictionGeneration += 1L
            cachedPackSnapshots.values.forEach { it.closeBinaryTrie() }
            cachedPackSnapshots.clear()
            cachedResolvedPacks = emptyList()
        }
        cancelDictionaryLoad()
        personalDictionaryStore.clearInMemory()
        suggestionEngine.clear()
        bigramModel.clear()
        trigramModel.clear()
        emojiPredictorEngine.clear()
        scheduleNeuralUnloadAsync()
        retroactiveCorrector.clear()
        lastCommittedWordLower = null
        previousCommittedWordLower = null
        synchronized(pendingWordCountsLock) {
            pendingWordCounts.clear()
        }
        syncTelemetryMemoryFootprint()
    }

    fun destroy() {
        flushLearnedBackupNow()
        synchronized(flushQueueLock) {
            pendingFlushQueue.clear()
            flushWorkerJob?.cancel()
            flushWorkerJob = null
        }
        clearSuggestionScheduling()
        cancelDictionaryLoad()
        suggestionEngine.clear()
        synchronized(snapshotCacheLock) {
            isDictionaryEvicted = true
            evictionGeneration += 1L
            cachedPackSnapshots.values.forEach { it.closeBinaryTrie() }
            cachedPackSnapshots.clear()
            cachedResolvedPacks = emptyList()
        }
        bigramModel.clear()
        trigramModel.clear()
        emojiPredictorEngine.clear()
        synchronized(neuralJobLock) {
            neuralLifecycleJob?.cancel()
            neuralLifecycleJob = null
        }
        neuralEngine.unload()
        retroactiveCorrector.clear()
        synchronized(pendingWordCountsLock) {
            pendingWordCounts.clear()
        }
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
        removeCallbacks(runnable)
        val now = clockMs()
        val sinceLast = now - lastSuggestionComputeAtMs
        val minDelay = if (sinceLast >= SUGGESTION_MIN_INTERVAL_MS) 0L else SUGGESTION_MIN_INTERVAL_MS - sinceLast
        isSuggestionUpdateQueued = true
        postDelayed(runnable, maxOf(SUGGESTION_DEBOUNCE_MS, minDelay))
    }

    private fun runSuggestionUpdate() {
        lastSuggestionComputeAtMs = clockMs()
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
                val matches = withContext(defaultDispatcher) {
                    val scored = LinkedHashMap<String, Double>(maxSuggestions * 3)
                    val biList = bigramModel.suggestNext(nextWordBase, maxSuggestions * 2)
                    biList.forEachIndexed { idx, word ->
                        scored[word] = (scored[word] ?: 0.0) + (1.0 / (idx + 1).toDouble()) * 0.65
                    }
                    val phraseList = phrasePredictionEngine.suggestPhrases(previousWord, nextWordBase, maxSuggestions)
                    phraseList.forEachIndexed { idx, phrase ->
                        scored[phrase] = (scored[phrase] ?: 0.0) + (0.45 / (idx + 1).toDouble())
                    }
                    if (neuralEngine.isLoaded && isLearningAllowed()) {
                        val ctxTokens = (recentWords + listOf(nextWordBase)).distinct().takeLast(4)
                        neuralEngine.scoreNextWords(ctxTokens, maxSuggestions) {
                            !coroutineContext.isActive || !isSuggestionRequestActive(requestId)
                        }.forEach { (word, prob) ->
                            scored[word] = (scored[word] ?: 0.0) + (prob.coerceIn(0.0, 1.0) * 0.35)
                        }
                    }
                    scored.entries
                        .sortedByDescending { it.value }
                        .map { it.key }
                        .take(maxSuggestions)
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

        suggestionsJob = serviceScope.launch {
            val filteredMatches = withContext(defaultDispatcher) {
                val ctx = coroutineContext
                val priorContext = currentWord?.let { cur ->
                    if (recentWords.lastOrNull()?.equals(cur, ignoreCase = true) == true) {
                        recentWords.dropLast(1)
                    } else {
                        recentWords
                    }
                } ?: recentWords
                suggestionEngine.updateContextScoreProvider(buildContextScoreProvider(priorContext))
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
        if (!isLearningAllowed()) return null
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

    private fun buildContextScoreProvider(recentWords: List<String>): ((String) -> Double)? {
        val prev1 = recentWords.lastOrNull() ?: return null
        val prev2 = recentWords.getOrNull(recentWords.lastIndex - 1)
        return { candidateLower ->
            val biScore = bigramModel.scoreTransition(prev1, candidateLower)
            val triScore = if (!prev2.isNullOrEmpty()) {
                trigramModel.scoreTransition(prev2, prev1, candidateLower)
            } else {
                0
            }
            val combined = biScore.toDouble() + (triScore.toDouble() * 1.5)
            if (combined <= 0.0) 0.0 else (kotlin.math.ln(combined + 1.0) / 14.0).coerceAtMost(0.25)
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

    private fun activePackCodesList(): List<String> =
        settingsRepo.loadActiveLanguagePacks().ifEmpty { listOf("en", "es") }

    private fun maybeSwitchDynamicLanguage() {
        if (currentAutocompleteMode != AutocompleteMode.BOTH) return
        val activeToken = extractCurrentWord()?.takeIf { it.isNotBlank() }?.lowercase(Locale.ROOT)
        val before = getInputConnection()?.getTextBeforeCursor(LANGUAGE_DETECT_LOOKBACK_CHARS, 0)?.toString().orEmpty()
        val recentWords = extractNormalizedWords(before)
        val targetToken = activeToken ?: recentWords.lastOrNull() ?: return
        val prevToken = if (activeToken != null) recentWords.dropLast(1).lastOrNull() else recentWords.getOrNull(recentWords.lastIndex - 1)

        val snapshotsCopy = synchronized(snapshotCacheLock) { HashMap(cachedPackSnapshots) }
        val activeCodes = activePackCodesList()
        if (snapshotsCopy.isNotEmpty()) {

            if (activeToken != null && activeToken.length < MIN_MIDWORD_SWITCH_LENGTH) {
                val activeSnapshot = snapshotsCopy[activeLanguageId]
                if (activeSnapshot != null && suggestionEngine.hasPrefixInSnapshot(activeSnapshot, activeToken)) {
                    return
                }
            }

            val scores = languageDetector.scoreToken(targetToken, prevToken, snapshotsCopy, bigramModel)
            val nextId = languageSwitcher.decideTokenSwitch(activeLanguageId, scores)
            if (nextId != null && nextId in activeCodes) {
                applyLanguagePack(nextId)
                return
            }
        }

        if (snapshotsCopy.size >= 2) {
            val multiDetection = languageDetector.detectAcrossSnapshots(before, snapshotsCopy, bigramModel)
            if (multiDetection != null &&
                multiDetection.confidence >= SENTENCE_SWITCH_CONFIDENCE &&
                multiDetection.languageId != activeLanguageId &&
                multiDetection.languageId in activeCodes
            ) {
                applyLanguagePack(multiDetection.languageId)
                return
            }
        }

        val detection = languageDetector.detect(before)
        val next = languageSwitcher.decideSwitch(activeLanguageCode, detection) ?: return
        if (next.id in activeCodes) {
            applyLanguagePack(next.id)
        }
    }

    private fun loadSnapshotForPack(pack: ResolvedPackResources): SuggestionEngine.Snapshot {
        var binaryTrie: BinaryTrieDictionary? = null
        val file = pack.dictFile
        if (file != null && file.isFile) {
            binaryTrie = BinaryTrieDictionary.fromFile(file)
            if (binaryTrie == null) {
                Logger.w("CustomKeyboard", "Failed to load binary dictionary file for pack: ${pack.code}")
            }
        }
        if (binaryTrie == null && !pack.builtInDictAsset.isNullOrBlank()) {
            binaryTrie = BinaryTrieDictionary.fromAsset(assets, pack.builtInDictAsset)
            if (binaryTrie == null) {
                Logger.w("CustomKeyboard", "Failed to load binary dictionary asset: ${pack.builtInDictAsset}")
            }
        }
        return suggestionEngine.buildBinarySnapshot(
            binaryTrie = binaryTrie,
            overlayWords = personalDictionaryStore.snapshotWords().asSequence(),
        )
    }

    private fun loadBigramModelFromPacks(
        packs: List<ResolvedPackResources>,
        genBefore: Long = evictionGeneration,
    ) {
        val prevJob = bigramLoadJob
        prevJob?.cancel()
        bigramLoadJob = serviceScope.launch {
            withContext(ioDispatcher) {
                prevJob?.join()
                if (!coroutineContext.isActive || isDictionaryEvicted || evictionGeneration != genBefore) {
                    return@withContext
                }
                bigramModel.clearStatic()
                packs.forEach { pack ->
                    if (!coroutineContext.isActive || isDictionaryEvicted || evictionGeneration != genBefore) return@forEach
                    val stream = when {
                        pack.bigramsFile?.isFile == true -> runCatching { pack.bigramsFile.inputStream() }.getOrNull()
                        !pack.builtInBigramAsset.isNullOrBlank() -> runCatching { assets.open(pack.builtInBigramAsset) }.getOrNull()
                        else -> null
                    } ?: return@forEach
                    try {
                        stream.bufferedReader().useLines { lines ->
                            for (line in lines) {
                                if (!coroutineContext.isActive || isDictionaryEvicted || evictionGeneration != genBefore) break
                                val trimmed = line.trim()
                                if (trimmed.isEmpty()) continue
                                val parts = trimmed.split(whitespaceRegex)
                                if (parts.size < 2) continue
                                val prev = normalizeWord(parts[0])
                                val next = normalizeWord(parts[1])
                                if (prev.isEmpty() || next.isEmpty()) continue
                                val count = parts.getOrNull(2)?.toIntOrNull() ?: 1
                                if (!coroutineContext.isActive || isDictionaryEvicted || evictionGeneration != genBefore) break
                                bigramModel.addStatic(prev, next, count)
                            }
                        }
                    } catch (error: Exception) {
                        Logger.w("CustomKeyboard", "Failed to load bigrams for pack: ${pack.code}", error)
                    }
                }
            }
        }
    }

    private fun loadTrigramModelFromPacks(
        packs: List<ResolvedPackResources>,
        genBefore: Long = evictionGeneration,
    ) {
        val prevJob = trigramLoadJob
        prevJob?.cancel()
        trigramLoadJob = serviceScope.launch {
            withContext(ioDispatcher) {
                prevJob?.join()
                if (!coroutineContext.isActive || isDictionaryEvicted || evictionGeneration != genBefore) {
                    return@withContext
                }
                trigramModel.clearStatic()
                packs.forEach { pack ->
                    if (!coroutineContext.isActive || isDictionaryEvicted || evictionGeneration != genBefore) return@forEach
                    val stream = when {
                        pack.trigramsFile?.isFile == true -> runCatching { pack.trigramsFile.inputStream() }.getOrNull()
                        !pack.builtInTrigramAsset.isNullOrBlank() -> runCatching { assets.open(pack.builtInTrigramAsset) }.getOrNull()
                        else -> null
                    } ?: return@forEach
                    try {
                        stream.bufferedReader().useLines { lines ->
                            for (line in lines) {
                                if (!coroutineContext.isActive || isDictionaryEvicted || evictionGeneration != genBefore) break
                                val trimmed = line.trim()
                                if (trimmed.isEmpty()) continue
                                val parts = trimmed.split(whitespaceRegex)
                                if (parts.size < 3) continue
                                val w1 = normalizeWord(parts[0])
                                val w2 = normalizeWord(parts[1])
                                val w3 = normalizeWord(parts[2])
                                if (w1.isEmpty() || w2.isEmpty() || w3.isEmpty()) continue
                                val count = parts.getOrNull(3)?.toIntOrNull() ?: 1
                                if (!coroutineContext.isActive || isDictionaryEvicted || evictionGeneration != genBefore) break
                                trigramModel.addStatic(w1, w2, w3, count)
                            }
                        }
                    } catch (error: Exception) {
                        Logger.w("CustomKeyboard", "Failed to load trigrams for pack: ${pack.code}", error)
                    }
                }
            }
        }
    }

    internal fun syncTelemetryMemoryFootprint() {
        KeyboardTelemetryTracker.shared.updateMemoryFootprint(
            dictionaryBytes = dictionaryMemoryBytes(),
            ngramBytes = ngramMemoryBytes(),
            neuralBytes = neuralModelMemoryBytes(),
        )
    }

    internal fun isNeuralModelLoaded(): Boolean = neuralEngine.isLoaded

    internal fun activePackCodes(): List<String> = activePackCodesList()

    internal fun dictionaryMemoryBytes(): Long =
        cachedPackSnapshots.values.sumOf { snap ->
            (snap.binaryTrie?.byteSize ?: 0L) + (snap.nodes.size.toLong() * 32L)
        }

    internal fun ngramMemoryBytes(): Long =
        ((bigramModel.staticCount() + bigramModel.learnedCount()).toLong() * 48L) +
            ((trigramModel.staticCount() + trigramModel.learnedCount()).toLong() * 64L)

    internal fun neuralModelMemoryBytes(): Long = neuralEngine.modelMemoryBytes

    internal fun hasActiveSuggestionsJob(): Boolean = suggestionsJob?.isActive == true

    internal fun hasActiveDictionaryLoadJob(): Boolean = dictionaryLoadJob?.isActive == true

    internal fun hasActivePreloadJobForTesting(): Boolean = preloadPacksJob?.isActive == true

    internal fun hasActiveLanguageModelsLoadJobForTesting(): Boolean =
        languageModelsLoadJob?.isActive == true || synchronized(neuralJobLock) { neuralLifecycleJob?.isActive == true }

    internal fun hasCachedSnapshots(): Boolean = cachedPackSnapshots.isNotEmpty()

    internal fun isDictionaryEvictedForTesting(): Boolean = isDictionaryEvicted

    internal fun staticNgramCountForTesting(): Int = bigramModel.staticCount() + trigramModel.staticCount()

    internal fun learnedNgramCountForTesting(): Int = bigramModel.learnedCount() + trigramModel.learnedCount()

    internal fun snapshotBigramPredictions(prev: String, limit: Int): List<String> =
        bigramModel.suggestNext(prev, limit)

    internal fun snapshotPhrasePredictions(prev2: String?, prev1: String, limit: Int): List<String> =
        phrasePredictionEngine.suggestPhrases(prev2, prev1, limit)

    internal fun snapshotEmojiPredictions(word: String?, limit: Int): List<String> =
        emojiPredictorEngine.predict(word, limit)

    internal fun buildSnapshotForTesting(words: Sequence<String>): SuggestionEngine.Snapshot =
        suggestionEngine.buildSnapshot(words)

    internal fun applySnapshotForTesting(code: LanguageCode, snapshot: SuggestionEngine.Snapshot) {
        applySnapshotForTesting(code.id, snapshot)
    }

    internal fun applySnapshotForTesting(packId: String, snapshot: SuggestionEngine.Snapshot) {
        val normalizedId = LanguagePackManager.normalizeCode(packId) ?: packId.lowercase(Locale.ROOT)
        cachedPackSnapshots[normalizedId] = snapshot
        isDictionaryEvicted = false
        activeLanguageId = normalizedId
        suggestionEngine.applySnapshot(snapshot)
    }

    internal fun activeLanguageIdForTesting(): String = activeLanguageId

    internal fun getLanguagePackManagerForTesting(): LanguagePackManager = languagePackManager

    internal fun dictionaryContainsForTesting(wordLower: String): Boolean =
        suggestionEngine.contains(wordLower)

    internal fun pendingWordCountsSizeForTesting(): Int = synchronized(pendingWordCountsLock) {
        pendingWordCounts.size
    }

    internal fun isLearnedDirtyForTesting(): Boolean = synchronized(learnedStateLock) {
        learnedDirty
    }

    internal fun dirtyLearnedEventCountForTesting(): Int = synchronized(learnedStateLock) {
        dirtyLearnedEventCount
    }

    private fun isProtectedTokenContext(
        inputConnection: InputConnection,
        currentWord: String,
    ): Boolean {
        val lookback = inputConnection.getTextBeforeCursor(
            currentWord.length + getSettings().autoCapLookbackChars,
            0,
        )?.toString().orEmpty()
        if (lookback.length > currentWord.length) {
            val charBeforeWord = lookback[lookback.length - currentWord.length - 1]
            if (charBeforeWord.isDigit()) return true
            if (currentWord.firstOrNull()?.isUpperCase() == true) {
                val prefixBeforeWord = lookback.substring(0, lookback.length - currentWord.length).trimEnd()
                if (prefixBeforeWord.isNotEmpty() && !getSettings().autoCapSentenceDelimiters.contains(prefixBeforeWord.last())) {
                    return true
                }
            }
        }
        return false
    }

    private fun getAutoCorrectThreshold(wordLength: Int): Double {
        val settings = getSettings()
        return when {
            wordLength <= InputProcessor.MIN_AUTOCORRECT_LENGTH -> settings.autoCorrectThresholdShort
            wordLength <= 4 -> settings.autoCorrectThresholdMedium
            else -> settings.autoCorrectThresholdLong
        }.coerceIn(0.0, 1.0)
    }

    internal companion object {
        private val activeCoordinatorRef = AtomicReference<WeakReference<KeyboardSuggestionCoordinator>?>(null)

        fun getActiveInstanceOrNull(): KeyboardSuggestionCoordinator? = activeCoordinatorRef.get()?.get()

        private const val DEFAULT_MAX_SUGGESTIONS = 3
        private const val MAX_STALE_REVISION_RETRIES = 3
        private const val SUGGESTION_DEBOUNCE_MS = 24L
        private const val SUGGESTION_MIN_INTERVAL_MS = 48L
        private const val LEARNED_FLUSH_DEBOUNCE_MS = 2_000L
        private const val LEARNED_FLUSH_BATCH_THRESHOLD = 5
        private const val MIN_LEARNABLE_WORD_LENGTH = 3
        private const val PENDING_WORD_PROMOTION_THRESHOLD = 3
        private const val MAX_PENDING_WORD_CACHE = 250
        private const val LANGUAGE_DETECT_LOOKBACK_CHARS = 100
        private const val MIN_MIDWORD_SWITCH_LENGTH = 4
        private const val SENTENCE_SWITCH_CONFIDENCE = 0.70
        private const val AUTOCOMPLETE_FILE_EN_DICT = "en.dict"
        private const val AUTOCOMPLETE_FILE_ES_DICT = "es.dict"
        private const val BIGRAM_FILE_EN = "bigrams_en.txt"
        private const val BIGRAM_FILE_ES = "bigrams_es.txt"
        private const val TRIGRAM_FILE_EN = "trigrams_en.txt"
        private const val TRIGRAM_FILE_ES = "trigrams_es.txt"
    }
}
