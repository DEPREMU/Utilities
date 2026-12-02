package com.package.name.tests

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.Binder
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import com.package.name.keyboard.CustomKeyboard
import com.package.name.keyboard.engine.BigramEntry
import com.package.name.keyboard.engine.KeyboardSuggestionCoordinator
import com.package.name.keyboard.engine.LanguageCode
import com.package.name.keyboard.engine.NeuralLanguageModelEngine
import com.package.name.keyboard.engine.NeuralRuntimeAdapter
import com.package.name.keyboard.state.KeyboardRuntimeSettings
import com.package.name.keyboard.state.KeyboardSettingsRepository
import com.package.name.keyboard.ui.KeyboardThemeManager
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.PriorityQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowLooper

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LifecycleAndStressTest {
    private fun encodeAlphaToken(index: Int): String {
        val chars = CharArray(5)
        var value = index
        for (pos in 4 downTo 0) {
            chars[pos] = ('a'.code + (value % 26)).toChar()
            value /= 26
        }
        return "w${String(chars)}"
    }

    @Test
    fun memoryTrimAcrossSeverityLevelsWith150kDictionaryRecoversSafelyOnNextKeystroke() {
        val controller = Robolectric.buildService(CustomKeyboard::class.java).create()
        val keyboard = controller.get()
        try {
            keyboard.onCreateInputView()
            val ic = FakeInputConnection("")
            keyboard.inputConnectionOverrideForTesting = ic
            keyboard.onStartInputView(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, restarting = false)
            ShadowLooper.idleMainLooper()

            val coordinator = keyboard.getSuggestionCoordinatorForTesting()
            val words150k = sequence {
                yield("hello 5000")
                yield("help 4000")
                for (i in 0 until 149_998) {
                    yield("${encodeAlphaToken(i)} ${(i % 100) + 1}")
                }
            }
            val snapshot150k = coordinator.buildSnapshotForTesting(words150k)
            coordinator.applySnapshotForTesting(LanguageCode.EN, snapshot150k)

            assertTrue(coordinator.hasCachedSnapshots())
            assertTrue(coordinator.dictionaryContainsForTesting("hello"))

            keyboard.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE)
            assertTrue(coordinator.hasCachedSnapshots())
            assertTrue(coordinator.dictionaryContainsForTesting("hello"))

            keyboard.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_MODERATE)
            assertFalse(coordinator.hasCachedSnapshots())
            assertFalse(coordinator.dictionaryContainsForTesting("hello"))
            assertTrue(coordinator.isDictionaryEvictedForTesting())
            assertEquals(0, coordinator.staticNgramCountForTesting())

            ic.setTextAndSelection("hel")
            coordinator.updateSuggestions()
            ShadowLooper.idleMainLooper()

            keyboard.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
            assertFalse(coordinator.hasCachedSnapshots())
            assertTrue(coordinator.isDictionaryEvictedForTesting())
            assertEquals(0, coordinator.staticNgramCountForTesting())

            keyboard.commitText("a")
            ShadowLooper.idleMainLooper()
            assertEquals("hela", ic.currentText())
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    fun burstDebounceUnderVirtualTimeCancelsStaleLookupsWithZeroLeaks() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settingsRepo = KeyboardSettingsRepository(context)
        val themeManager = KeyboardThemeManager(context).apply {
            isAutoCorrectionEnabled = true
        }
        val ic = FakeInputConnection("")

        data class ScheduledTask(
            val executeAtMs: Long,
            val seq: Long,
            val runnable: Runnable,
        )

        var seqCounter = 0L
        val scheduled = PriorityQueue<ScheduledTask>(
            compareBy<ScheduledTask> { it.executeAtMs }.thenBy { it.seq },
        )

        val renderedHistory = mutableListOf<Pair<String?, List<String>>>()
        val coordinator = KeyboardSuggestionCoordinator(
            assets = context.assets,
            uiHandler = Handler(Looper.getMainLooper()),
            serviceScope = testScope,
            settingsRepo = settingsRepo,
            themeManager = themeManager,
            getSettings = { KeyboardRuntimeSettings(maxSuggestions = 3) },
            getInputConnection = { ic },
            isPrivateMode = { false },
            areSuggestionsEnabled = { true },
            shouldAutoCapitalizeNextChar = { false },
            onRenderSuggestions = { suggestions, _, rawWord ->
                renderedHistory.add(rawWord to suggestions)
            },
            onUpdateLanguageBadge = {},
            onSuggestionsUpdated = {},
            clockMs = { testScope.testScheduler.currentTime },
            defaultDispatcher = dispatcher,
            ioDispatcher = dispatcher,
            postDelayed = { runnable, delayMs ->
                scheduled.add(
                    ScheduledTask(
                        executeAtMs = testScope.testScheduler.currentTime + delayMs.coerceAtLeast(0L),
                        seq = ++seqCounter,
                        runnable = runnable,
                    ),
                )
            },
            removeCallbacks = { runnable ->
                scheduled.removeAll { it.runnable === runnable }
            },
        )

        fun drainVirtualTimeUpTo(targetTimeMs: Long) {
            while (true) {
                val next = scheduled.peek()
                if (next == null || next.executeAtMs > targetTimeMs) break
                scheduled.poll()
                val delta = next.executeAtMs - testScope.testScheduler.currentTime
                if (delta > 0L) {
                    testScope.testScheduler.advanceTimeBy(delta)
                    testScope.testScheduler.runCurrent()
                }
                next.runnable.run()
                testScope.advanceUntilIdle()
            }
            val remaining = targetTimeMs - testScope.testScheduler.currentTime
            if (remaining > 0L) {
                testScope.testScheduler.advanceTimeBy(remaining)
                testScope.testScheduler.runCurrent()
            }
        }

        try {
            val snapshot = coordinator.buildSnapshotForTesting(
                sequenceOf("apple 500", "application 400", "apricot 300", "banana 200"),
            )
            coordinator.applySnapshotForTesting(LanguageCode.EN, snapshot)

            val rapidPrefixes = listOf("a", "ap", "app", "appl")
            for ((index, prefix) in rapidPrefixes.withIndex()) {
                ic.setTextAndSelection(prefix)
                coordinator.updateSuggestions()
                if (index < rapidPrefixes.lastIndex) {
                    drainVirtualTimeUpTo(testScope.testScheduler.currentTime + 15L)
                }
            }
            drainVirtualTimeUpTo(testScope.testScheduler.currentTime + 100L)

            assertEquals("appl", renderedHistory.last().first)
            assertTrue(renderedHistory.last().second.contains("apple"))
            assertEquals(1, renderedHistory.size)

            renderedHistory.clear()
            val burst20Hz = listOf("a", "ap", "app", "appl", "apple")
            for (prefix in burst20Hz) {
                ic.setTextAndSelection(prefix)
                coordinator.updateSuggestions()
                drainVirtualTimeUpTo(testScope.testScheduler.currentTime + 50L)
            }
            drainVirtualTimeUpTo(testScope.testScheduler.currentTime + 100L)

            assertEquals("apple", renderedHistory.last().first)
            assertFalse(coordinator.hasActiveSuggestionsJob())
            assertTrue(scheduled.isEmpty())

            coordinator.clearSuggestionScheduling()
            coordinator.destroy()
            assertFalse(coordinator.hasActiveSuggestionsJob())
            assertFalse(coordinator.hasActiveDictionaryLoadJob())
            assertTrue(scheduled.isEmpty())
        } finally {
            coordinator.destroy()
        }
    }

    @Test
    fun configurationChangesAndRapidDialogLoopsLeakZeroDialogsOrPopups() {
        val controller = Robolectric.buildService(CustomKeyboard::class.java).create()
        val keyboard = controller.get()
        var destroyed = false
        try {
            keyboard.windowTokenOverrideForTesting = Binder()
            keyboard.onCreateInputView()
            keyboard.onStartInputView(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, restarting = false)
            ShadowLooper.idleMainLooper()

            val configs = listOf(
                Configuration(keyboard.resources.configuration).apply {
                    orientation = Configuration.ORIENTATION_LANDSCAPE
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
                },
                Configuration(keyboard.resources.configuration).apply {
                    orientation = Configuration.ORIENTATION_PORTRAIT
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
                },
            )
            repeat(4) { idx ->
                keyboard.onConfigurationChanged(configs[idx % configs.size])
                ShadowLooper.idleMainLooper()
            }

            val dialogs = keyboard.getSettingsDialogsForTesting()
            val host = keyboard.getDialogHostForTesting()
            repeat(6) {
                dialogs.openKeyboardConfigDialog()
                ShadowLooper.idleMainLooper()
                assertTrue("Config dialog must open cleanly", host.hasActiveDialog())
                host.dismissActiveDialog()
                ShadowLooper.idleMainLooper()
                assertFalse("Config dialog must dismiss cleanly", host.hasActiveDialog())

                dialogs.openBehaviorDialog()
                ShadowLooper.idleMainLooper()
                assertTrue("Behavior dialog must open cleanly", host.hasActiveDialog())
                host.dismissActiveDialog()
                ShadowLooper.idleMainLooper()
                assertFalse("Behavior dialog must dismiss cleanly", host.hasActiveDialog())
            }

            dialogs.openKeyboardConfigDialog()
            ShadowLooper.idleMainLooper()
            assertTrue(host.hasActiveDialog())

            keyboard.onWindowHidden()
            ShadowLooper.idleMainLooper()
            assertFalse(host.hasActiveDialog())

            dialogs.openBehaviorDialog()
            ShadowLooper.idleMainLooper()
            destroyed = true
            keyboard.onDestroy()
            ShadowLooper.idleMainLooper()

            assertFalse(host.hasActiveDialog())
            assertTrue(
                "Zero AlertDialogs may remain showing after destroy",
                ShadowAlertDialog.getShownDialogs().none { it.isShowing },
            )
            assertFalse(keyboard.getPopupControllerForTesting().isKeyPreviewShowing())
            assertFalse(keyboard.getPopupControllerForTesting().isAccentPopupShowing())
        } finally {
            if (!destroyed) {
                keyboard.onDestroy()
            }
        }
    }

    @Test
    fun abruptKillPreservesAtomicLearnedBackupAndDebouncedBatchPersistence() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val backupFile = File(context.filesDir, KeyboardSettingsRepository.LEARNED_BACKUP_FILE)
        val tmpFile = File(context.filesDir, "${KeyboardSettingsRepository.LEARNED_BACKUP_FILE}.tmp")
        backupFile.delete()
        tmpFile.delete()

        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settingsRepo = KeyboardSettingsRepository(context)
        val themeManager = KeyboardThemeManager(context)
        val ic = FakeInputConnection("")

        data class ScheduledTask(
            val executeAtMs: Long,
            val seq: Long,
            val runnable: Runnable,
        )

        var seqCounter = 0L
        val scheduled = PriorityQueue<ScheduledTask>(
            compareBy<ScheduledTask> { it.executeAtMs }.thenBy { it.seq },
        )

        fun drainVirtualTimeUpTo(targetTimeMs: Long) {
            while (true) {
                val next = scheduled.peek()
                if (next == null || next.executeAtMs > targetTimeMs) break
                scheduled.poll()
                val delta = next.executeAtMs - testScope.testScheduler.currentTime
                if (delta > 0L) {
                    testScope.testScheduler.advanceTimeBy(delta)
                    testScope.testScheduler.runCurrent()
                }
                next.runnable.run()
                testScope.advanceUntilIdle()
            }
            val remaining = targetTimeMs - testScope.testScheduler.currentTime
            if (remaining > 0L) {
                testScope.testScheduler.advanceTimeBy(remaining)
                testScope.testScheduler.runCurrent()
            }
            testScope.advanceUntilIdle()
        }

        fun createCoordinator(repo: KeyboardSettingsRepository): KeyboardSuggestionCoordinator {
            return KeyboardSuggestionCoordinator(
                assets = context.assets,
                uiHandler = Handler(Looper.getMainLooper()),
                serviceScope = testScope,
                settingsRepo = repo,
                themeManager = themeManager,
                getSettings = { KeyboardRuntimeSettings(maxSuggestions = 3) },
                getInputConnection = { ic },
                isPrivateMode = { false },
                areSuggestionsEnabled = { true },
                shouldAutoCapitalizeNextChar = { false },
                onRenderSuggestions = { _, _, _ -> },
                onUpdateLanguageBadge = {},
                onSuggestionsUpdated = {},
                clockMs = { testScope.testScheduler.currentTime },
                defaultDispatcher = dispatcher,
                ioDispatcher = dispatcher,
                postDelayed = { runnable, delayMs ->
                    scheduled.add(
                        ScheduledTask(
                            executeAtMs = testScope.testScheduler.currentTime + delayMs.coerceAtLeast(0L),
                            seq = ++seqCounter,
                            runnable = runnable,
                        ),
                    )
                },
                removeCallbacks = { runnable ->
                    scheduled.removeAll { it.runnable === runnable }
                },
            )
        }

        val vocab = (1..26).map { idx -> encodeAlphaToken(idx) }
        val coordinator = createCoordinator(settingsRepo)
        try {
            val snapshot = coordinator.buildSnapshotForTesting(vocab.asSequence().map { "$it 100" })
            coordinator.applySnapshotForTesting(LanguageCode.EN, snapshot)

            coordinator.learnFromCommittedText("${vocab[0]} ${vocab[1]} ")
            assertTrue(coordinator.isLearnedDirtyForTesting())
            drainVirtualTimeUpTo(1_900L)
            assertFalse("Must not flush before 2,000 ms idle debounce", backupFile.exists())

            drainVirtualTimeUpTo(2_050L)
            assertTrue("Debounced flush must create learned backup at 2,000 ms", backupFile.exists())
            assertFalse(tmpFile.exists())
            assertFalse(coordinator.isLearnedDirtyForTesting())
            assertEquals(1, settingsRepo.loadLearnedBackup().bigrams.size)

            val sentence = (2..23).joinToString(" ") { vocab[it] } + " 🚀 🎉"
            coordinator.learnFromCommittedText(sentence)
            testScope.advanceUntilIdle()
            assertFalse(coordinator.isLearnedDirtyForTesting())
            val afterBatch = settingsRepo.loadLearnedBackup()
            assertTrue("Expected >= 20 persisted bigrams, got ${afterBatch.bigrams.size}", afterBatch.bigrams.size >= 20)
            assertTrue("Expected >= 18 persisted trigrams, got ${afterBatch.trigrams.size}", afterBatch.trigrams.size >= 18)
            assertEquals(1, afterBatch.emojiFrequencies["🚀"])
            assertEquals(1, afterBatch.emojiFrequencies["🎉"])

            settingsRepo.tempWriteInterceptorForTesting = { temp, bytes ->
                temp.writeBytes(bytes.copyOf((bytes.size / 2).coerceAtLeast(1)))
                throw IOException("Simulated abrupt kill mid-write")
            }
            coordinator.learnFromCommittedText("${vocab[23]} ${vocab[24]} ${vocab[25]} ")
            testScope.advanceUntilIdle()

            assertFalse("Stale .tmp file must be cleaned up on failure", tmpFile.exists())
            val survived = settingsRepo.loadLearnedBackup()
            assertEquals(afterBatch.bigrams.size, survived.bigrams.size)
            assertEquals(afterBatch.trigrams.size, survived.trigrams.size)
            assertEquals(afterBatch.emojiFrequencies, survived.emojiFrequencies)

            settingsRepo.tempWriteInterceptorForTesting = null
            val restartedCoordinator = createCoordinator(KeyboardSettingsRepository(context))
            try {
                restartedCoordinator.initUserDictionary()
                val predictions = restartedCoordinator.snapshotBigramPredictions(vocab[9], 3)
                assertTrue("Restarted coordinator must predict ${vocab[10]} after ${vocab[9]}", predictions.contains(vocab[10]))
                assertTrue(restartedCoordinator.snapshotEmojiPredictions(null, 5).contains("🚀"))
            } finally {
                restartedCoordinator.destroy()
            }
        } finally {
            settingsRepo.tempWriteInterceptorForTesting = null
            coordinator.destroy()
            backupFile.delete()
            tmpFile.delete()
        }
    }

    @Test
    fun neuralEngineUnloadWaitsForActiveInferenceAndNeverClosesMidPrediction() {
        val modelDir = File(
            ApplicationProvider.getApplicationContext<Context>().filesDir,
            "neural_race_${System.nanoTime()}",
        ).apply { mkdirs() }
        try {
            File(modelDir, NeuralLanguageModelEngine.VOCAB_FILENAME).writeText(
                "<pad>\n<unk>\nhello\nworld\n",
                Charsets.UTF_8,
            )
            val weights = ByteArray(512) { idx -> (idx % 64).toByte() }
            File(modelDir, NeuralLanguageModelEngine.MODEL_FILENAME).writeBytes(weights)
            val sha = MessageDigest.getInstance("SHA-256")
                .digest(weights)
                .joinToString("") { "%02x".format(it) }

            val enteredPredict = CountDownLatch(1)
            val allowPredictFinish = CountDownLatch(1)
            val closedWhilePredicting = AtomicBoolean(false)
            val inPredict = AtomicBoolean(false)
            val closeDone = CountDownLatch(1)

            val engine = NeuralLanguageModelEngine { _, _ ->
                object : NeuralRuntimeAdapter {
                    override fun predictTopK(
                        contextIds: IntArray,
                        maxCandidates: Int,
                        shouldCancel: () -> Boolean,
                    ): List<Pair<Int, Double>> {
                        inPredict.set(true)
                        enteredPredict.countDown()
                        allowPredictFinish.await(3, TimeUnit.SECONDS)
                        inPredict.set(false)
                        return listOf(3 to 0.91)
                    }

                    override fun close() {
                        if (inPredict.get()) {
                            closedWhilePredicting.set(true)
                        }
                        closeDone.countDown()
                    }
                }
            }

            assertTrue(engine.loadFromDirectory(modelDir.absolutePath, sha))

            var preds: List<Pair<String, Double>> = emptyList()
            val inferThread = Thread {
                preds = engine.scoreNextWords(listOf("hello"), 3)
            }
            inferThread.start()
            assertTrue(enteredPredict.await(2, TimeUnit.SECONDS))

            val unloadThread = Thread {
                engine.unload()
            }
            unloadThread.start()
            Thread.sleep(60L)
            assertFalse("unload() must not close adapter while inference is active", closedWhilePredicting.get())
            assertTrue("Adapter must stay open until predictTopK exits", closeDone.count > 0L)

            allowPredictFinish.countDown()
            inferThread.join(2_000L)
            unloadThread.join(2_000L)

            assertFalse(closedWhilePredicting.get())
            assertEquals("world", preds.firstOrNull()?.first)
            assertFalse(engine.isLoaded)
            assertTrue(engine.scoreNextWords(listOf("hello"), 3).isEmpty())
        } finally {
            modelDir.deleteRecursively()
        }
    }

    @Test
    fun trimMemoryDuringInFlightLoadPreventsStaleCacheCommitAndPreservesDirtyOnIoFailure() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val settingsRepo = KeyboardSettingsRepository(context)
        val themeManager = KeyboardThemeManager(context)
        themeManager.loadPreferences()
        val ic = FakeInputConnection()
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)

        val backupFile = File(context.filesDir, KeyboardSettingsRepository.LEARNED_BACKUP_FILE)
        val tmpFile = File(context.filesDir, "${KeyboardSettingsRepository.LEARNED_BACKUP_FILE}.tmp")
        backupFile.delete()
        tmpFile.delete()

        val coordinator = KeyboardSuggestionCoordinator(
            assets = context.assets,
            uiHandler = Handler(Looper.getMainLooper()),
            serviceScope = testScope,
            settingsRepo = settingsRepo,
            themeManager = themeManager,
            getSettings = { KeyboardRuntimeSettings(maxSuggestions = 3) },
            getInputConnection = { ic },
            isPrivateMode = { false },
            areSuggestionsEnabled = { true },
            shouldAutoCapitalizeNextChar = { false },
            onRenderSuggestions = { _, _, _ -> },
            onUpdateLanguageBadge = {},
            onSuggestionsUpdated = {},
            clockMs = { testScope.testScheduler.currentTime },
            defaultDispatcher = dispatcher,
            ioDispatcher = dispatcher,
            postDelayed = { _, _ -> },
            removeCallbacks = { _ -> },
        )

        try {

            coordinator.applyAutocompleteMode(KeyboardSuggestionCoordinator.AutocompleteMode.BOTH, persist = false)
            coordinator.loadLanguageModelsFromAssets()
            coordinator.onTrimMemory()
            testScope.advanceUntilIdle()

            assertTrue(coordinator.isDictionaryEvictedForTesting())
            assertFalse("Evicted load must not commit stale cachedPackSnapshots", coordinator.hasCachedSnapshots())
            assertFalse(coordinator.hasActiveDictionaryLoadJob())
            assertFalse(coordinator.hasActivePreloadJobForTesting())
            assertFalse(coordinator.hasActiveLanguageModelsLoadJobForTesting())
            assertFalse(coordinator.isNeuralModelLoaded())

            settingsRepo.tempWriteInterceptorForTesting = { temp, bytes ->
                temp.writeBytes(bytes.copyOf(1))
                throw IOException("Injected flush failure")
            }
            val failedSnap = coordinator.buildSnapshotForTesting(sequenceOf("alpha 100", "beta 100", "gamma 100"))
            coordinator.applySnapshotForTesting(LanguageCode.EN, failedSnap)
            coordinator.learnFromCommittedText("alpha beta gamma ")
            assertTrue(coordinator.isLearnedDirtyForTesting())
            coordinator.flushLearnedBackupNow(force = false)
            assertTrue("learnedDirty must remain true when IO fails", coordinator.isLearnedDirtyForTesting())

            settingsRepo.tempWriteInterceptorForTesting = null
            settingsRepo.mergeOrReplaceLearnedBackup(
                incomingBigrams = listOf(BigramEntry(prev = "importprev", next = "importnext", count = 9)),
                incomingTrigrams = emptyList(),
                incomingEmojis = emptyMap(),
                replace = true,
            )
            coordinator.flushLearnedBackupNow(force = true)
            val diskBigrams = settingsRepo.loadLearnedBackup().bigrams
            assertTrue(diskBigrams.any { it.prev == "importprev" && it.next == "importnext" })
            assertFalse("Stale flush must not clobber newer imported bigrams", diskBigrams.any { it.prev == "alpha" })

            settingsRepo.saveUserDictionary(setOf("customnewword"))
            coordinator.reloadAllFromDisk()
            assertTrue(coordinator.dictionaryContainsForTesting("customnewword"))
        } finally {
            settingsRepo.tempWriteInterceptorForTesting = null
            coordinator.destroy()
            backupFile.delete()
            tmpFile.delete()
        }
    }

    @Test
    fun staleMergeBackupRecoversAndConcurrentNeuralOnTrimMemoryUnloadsOffMainThread() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val settingsRepo = KeyboardSettingsRepository(context)
        val themeManager = KeyboardThemeManager(context)
        themeManager.loadPreferences()
        val ic = FakeInputConnection()
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)

        val backupFile = File(context.filesDir, KeyboardSettingsRepository.LEARNED_BACKUP_FILE)
        val tmpFile = File(context.filesDir, "${KeyboardSettingsRepository.LEARNED_BACKUP_FILE}.tmp")
        backupFile.delete()
        tmpFile.delete()

        val coordinator = KeyboardSuggestionCoordinator(
            assets = context.assets,
            uiHandler = Handler(Looper.getMainLooper()),
            serviceScope = testScope,
            settingsRepo = settingsRepo,
            themeManager = themeManager,
            getSettings = { KeyboardRuntimeSettings(maxSuggestions = 3) },
            getInputConnection = { ic },
            isPrivateMode = { false },
            areSuggestionsEnabled = { true },
            shouldAutoCapitalizeNextChar = { false },
            onRenderSuggestions = { _, _, _ -> },
            onUpdateLanguageBadge = {},
            onSuggestionsUpdated = {},
            clockMs = { testScope.testScheduler.currentTime },
            defaultDispatcher = dispatcher,
            ioDispatcher = dispatcher,
            postDelayed = { _, _ -> },
            removeCallbacks = { _ -> },
        )

        try {

            val snap = coordinator.buildSnapshotForTesting(sequenceOf("locala 100", "localb 100", "diska 100", "diskb 100"))
            coordinator.applySnapshotForTesting(LanguageCode.EN, snap)
            coordinator.learnFromCommittedText("locala localb ")
            assertTrue(coordinator.isLearnedDirtyForTesting())

            settingsRepo.mergeOrReplaceLearnedBackup(
                incomingBigrams = listOf(BigramEntry(prev = "diska", next = "diskb", count = 4)),
                incomingTrigrams = emptyList(),
                incomingEmojis = emptyMap(),
                replace = false,
            )

            coordinator.flushLearnedBackupNow(force = false)
            assertFalse("STALE_REVISION merge conflict must recover and clear learnedDirty", coordinator.isLearnedDirtyForTesting())
            val persistedBigrams = settingsRepo.loadLearnedBackup().bigrams
            assertTrue(persistedBigrams.any { it.prev == "locala" && it.next == "localb" })
            assertTrue(persistedBigrams.any { it.prev == "diska" && it.next == "diskb" })

            val modelDir = File(context.filesDir, "neural_trim_test").apply { mkdirs() }
            try {
                File(modelDir, NeuralLanguageModelEngine.MODEL_FILENAME).writeBytes(byteArrayOf(1, 2, 3, 4))
                File(modelDir, NeuralLanguageModelEngine.VOCAB_FILENAME).writeText("<pad>\n<unk>\nhello\nworld\n")
                coordinator.getNeuralEngineForTesting().runtimeFactoryOverrideForTesting = { _, _ ->
                    object : NeuralRuntimeAdapter {
                        override fun predictTopK(
                            contextIds: IntArray,
                            maxCandidates: Int,
                            shouldCancel: () -> Boolean,
                        ): List<Pair<Int, Double>> = listOf(2 to 0.9)

                        override fun close() {}
                    }
                }
                assertTrue(coordinator.getNeuralEngineForTesting().loadFromDirectory(modelDir.absolutePath))
                assertTrue(coordinator.isNeuralModelLoaded())

                coordinator.onTrimMemory()

                assertTrue(coordinator.isNeuralModelLoaded())
                testScope.advanceUntilIdle()
                assertFalse("Neural model must be unloaded once ioDispatcher executes", coordinator.isNeuralModelLoaded())
            } finally {
                modelDir.deleteRecursively()
            }
        } finally {
            coordinator.destroy()
            backupFile.delete()
            tmpFile.delete()
        }
    }
}

