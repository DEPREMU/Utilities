package com.package.name.tests

import android.app.Application
import android.content.ComponentCallbacks2
import android.os.SystemClock
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import com.package.name.keyboard.CustomKeyboard
import com.package.name.keyboard.engine.BigramModel
import com.package.name.keyboard.engine.BinaryTrieDictionary
import com.package.name.keyboard.engine.GlideAdaptationStore
import com.package.name.keyboard.engine.GlidePathDecoder
import com.package.name.keyboard.engine.NeuralLanguageModelEngine
import com.package.name.keyboard.engine.NeuralRuntimeAdapter
import com.package.name.keyboard.engine.SuggestionEngine
import com.package.name.keyboard.models.KeyboardHitboxGrid
import com.package.name.keyboard.models.KeyboardLayoutConfig
import com.package.name.keyboard.models.LayoutStyle
import com.package.name.keyboard.models.OneHandedMode
import com.package.name.keyboard.models.TrajectoryPoint
import com.package.name.keyboard.ui.VoiceInputController
import com.package.name.keyboard.ui.VoiceSessionState
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class GlideAndVoiceTest {
    private fun resolveAutocompleteFile(fileName: String): File {
        return listOf(
            File("app/native/autocomplete/$fileName"),
            File("native/autocomplete/$fileName"),
            File("../../native/autocomplete/$fileName"),
            File("../../../native/autocomplete/$fileName"),
        ).first { it.exists() }
    }

    private fun buildGrid(rows: List<List<String>> = KeyboardLayoutConfig.qwertyLayout): KeyboardHitboxGrid {
        return KeyboardHitboxGrid.build(
            rows = rows,
            mode = CustomKeyboard.InputMode.LETTERS,
            capsMode = CustomKeyboard.CapsMode.OFF,
            oneHandedMode = OneHandedMode.OFF,
            oneHandedWidthFactor = 0.82f,
            showNumberRow = false,
            surfaceWidthPx = 1000,
            surfaceHeightPx = 600,
            keyGapPx = 4,
        )
    }

    private fun buildTrajectoryForWord(grid: KeyboardHitboxGrid, word: String): List<TrajectoryPoint> {
        val points = ArrayList<TrajectoryPoint>(word.length * 4)
        var t = 0L
        for (i in 0 until word.lastIndex) {
            val k0 = grid.findKey(word[i].toString())!!
            val k1 = grid.findKey(word[i + 1].toString())!!
            for (step in 0 until 4) {
                val ratio = step / 4f
                points.add(
                    TrajectoryPoint(
                        x = k0.centerX + (k1.centerX - k0.centerX) * ratio,
                        y = k0.centerY + (k1.centerY - k0.centerY) * ratio,
                        timestampMs = t,
                    ),
                )
                t += 12L
            }
        }
        val last = grid.findKey(word.last().toString())!!
        points.add(TrajectoryPoint(last.centerX, last.centerY, t))
        return points
    }

    @Test
    fun glidePathDecoderDecodesEnglishAndSpanishUnder10MsP95() {
        val enDict = BinaryTrieDictionary.fromFile(resolveAutocompleteFile("en.dict"))
        assertNotNull(enDict)
        val engine = SuggestionEngine(maxSuggestions = 5).apply {
            applySnapshot(buildBinarySnapshot(enDict))
        }
        val bigram = BigramModel().apply {
            addStatic("good", "morning", 400)
        }
        val decoder = GlidePathDecoder(engine, bigram)
        val grid = buildGrid(KeyboardLayoutConfig.qwertyLayout)

        val words = listOf("hello", "world", "morning", "house", "work", "time", "quick", "water")

        decoder.decode(buildTrajectoryForWord(grid, "hello"), grid, null, 3)

        val latenciesNs = ArrayList<Long>(words.size * 3)
        val hits = ArrayList<String>(words.size)
        try {
            repeat(3) { round ->
                for (w in words) {
                    val traj = buildTrajectoryForWord(grid, w)
                    val prev = if (w == "morning") "good" else null
                    val startNs = System.nanoTime()
                    val cands = decoder.decode(traj, grid, prev, 5, LayoutStyle.QWERTY)
                    latenciesNs.add(System.nanoTime() - startNs)
                    if (round == 0 && cands.any { it.word.equals(w, ignoreCase = true) }) {
                        hits.add(w)
                    }
                }
            }

            val sorted = latenciesNs.sorted()
            val p95Ms = sorted[((sorted.size - 1) * 0.95).toInt()].toDouble() / 1_000_000.0
            assertTrue("Glide decode p95 must be < 10 ms, got $p95Ms", p95Ms < 10.0)
            assertTrue("Expected majority of test words decoded accurately, got hits=$hits", hits.size >= 6)
        } finally {
            engine.clear()
        }
    }

    @Test
    fun surfaceGlideDisambiguatesAccentSwipeCommitsAutoSpaceAndRevertsOnSingleBackspace() {
        val controller = Robolectric.buildService(CustomKeyboard::class.java).create()
        val keyboard = controller.get()
        try {
            keyboard.onCreateInputView()
            val ic = FakeInputConnection("")
            keyboard.inputConnectionOverrideForTesting = ic
            keyboard.onStartInputView(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, restarting = false)
            ShadowLooper.idleMainLooper()

            val coordinator = keyboard.getSuggestionCoordinatorForTesting()
            coordinator.applySnapshotForTesting(
                com.package.name.keyboard.engine.LanguageCode.EN,
                coordinator.buildSnapshotForTesting(sequenceOf("hello 5000", "help 1200", "world 4000")),
            )

            val layout = keyboard.getLayoutManagerForTesting()
            val surface = layout.keyboardSurfaceView!!
            val grid = layout.currentHitboxGrid()!!

            val keyE = grid.findKey("e")!!
            val density = keyboard.resources.displayMetrics.density
            val accentDy = 24f * density + 12f
            val t0 = SystemClock.uptimeMillis()
            surface.dispatchTouchEvent(MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, keyE.centerX, keyE.centerY, 0))
            ShadowLooper.idleMainLooper(15L, TimeUnit.MILLISECONDS)
            surface.dispatchTouchEvent(MotionEvent.obtain(t0, t0 + 15L, MotionEvent.ACTION_MOVE, keyE.centerX, keyE.centerY - accentDy, 0))
            surface.dispatchTouchEvent(MotionEvent.obtain(t0, t0 + 25L, MotionEvent.ACTION_UP, keyE.centerX, keyE.centerY - accentDy, 0))
            ShadowLooper.idleMainLooper()
            assertEquals("3", ic.currentText())

            ic.setTextAndSelection("")
            val traj = buildTrajectoryForWord(grid, "hello")
            val gStart = SystemClock.uptimeMillis()
            surface.dispatchTouchEvent(MotionEvent.obtain(gStart, gStart, MotionEvent.ACTION_DOWN, traj.first().x, traj.first().y, 0))
            for (pt in traj.drop(1)) {
                surface.dispatchTouchEvent(MotionEvent.obtain(gStart, gStart + pt.timestampMs, MotionEvent.ACTION_MOVE, pt.x, pt.y, 0))
            }
            surface.dispatchTouchEvent(MotionEvent.obtain(gStart, gStart + traj.last().timestampMs + 10L, MotionEvent.ACTION_UP, traj.last().x, traj.last().y, 0))
            ShadowLooper.idleMainLooper()

            assertEquals("Hello ", ic.currentText())

            val backspace = grid.findKey("backspace")!!
            val bStart = SystemClock.uptimeMillis()
            surface.dispatchTouchEvent(MotionEvent.obtain(bStart, bStart, MotionEvent.ACTION_DOWN, backspace.centerX, backspace.centerY, 0))
            surface.dispatchTouchEvent(MotionEvent.obtain(bStart, bStart + 15L, MotionEvent.ACTION_UP, backspace.centerX, backspace.centerY, 0))
            ShadowLooper.idleMainLooper()
            assertEquals("", ic.currentText())
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    fun streamingVoiceUpdatesComposingTextPunctuatesAndCancelsCleanlyOnErrorOrFocusLoss() {
        val controller = Robolectric.buildService(CustomKeyboard::class.java).create()
        val keyboard = controller.get()
        try {
            keyboard.onCreateInputView()
            val ic = FakeInputConnection("")
            keyboard.inputConnectionOverrideForTesting = ic
            keyboard.onStartInputView(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, restarting = false)
            ShadowLooper.idleMainLooper()

            val voice = keyboard.getVoiceControllerForTesting()
            val layout = keyboard.getLayoutManagerForTesting()

            voice.simulateStartForTesting()
            assertTrue(voice.currentState is VoiceSessionState.Listening)
            assertEquals(View.VISIBLE, layout.voiceStatusContainer?.visibility)

            voice.simulatePartialForTesting("hello world", rmsDb = 18f)
            ShadowLooper.idleMainLooper()
            assertEquals("hello world", ic.currentText())

            voice.simulateResultsForTesting("hello world")
            ShadowLooper.idleMainLooper()
            assertEquals("Hello world. ", ic.currentText())
            assertTrue(voice.currentState is VoiceSessionState.Idle)
            assertEquals(View.GONE, layout.voiceStatusContainer?.visibility)

            ic.setTextAndSelection("")
            voice.simulateStartForTesting()
            voice.simulatePartialForTesting("draft", rmsDb = 10f)
            ShadowLooper.idleMainLooper()
            assertEquals("draft", ic.currentText())

            voice.simulateErrorForTesting(7)
            ShadowLooper.idleMainLooper()
            assertEquals("", ic.currentText())
            assertTrue(voice.currentState is VoiceSessionState.Error)

            voice.simulateStartForTesting()
            voice.simulatePartialForTesting("unsent", rmsDb = 9f)
            ShadowLooper.idleMainLooper()
            assertEquals("unsent", ic.currentText())
            keyboard.onFinishInputView(finishingInput = true)
            ShadowLooper.idleMainLooper()
            assertEquals("", ic.currentText())
            assertTrue(voice.currentState is VoiceSessionState.Idle)

            assertEquals("Test? ", VoiceInputController.applyAutoPunctuation("test?"))
            assertFalse(VoiceInputController.applyAutoPunctuation("").isNotEmpty())
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    fun neuralEngineEnforces5MbCapReleasesOnTrimMemoryAndGlideAdaptationBoostsAlternatives() {
        val tempDir = kotlin.io.path.createTempDirectory("neural_test").toFile()
        try {
            val oversizedModel = File(tempDir, NeuralLanguageModelEngine.MODEL_FILENAME)
            val vocabFile = File(tempDir, NeuralLanguageModelEngine.VOCAB_FILENAME)
            vocabFile.writeText("<pad>\n<unk>\nhello\nworld\nmorning\n", Charsets.UTF_8)

            oversizedModel.writeBytes(ByteArray((NeuralLanguageModelEngine.MAX_MODEL_SIZE_BYTES + 1024L).toInt()))
            val engine = NeuralLanguageModelEngine { _, _ ->
                object : NeuralRuntimeAdapter {
                    override fun predictTopK(
                        contextIds: IntArray,
                        maxCandidates: Int,
                        shouldCancel: () -> Boolean,
                    ) = listOf(4 to 0.92)
                    override fun close() = Unit
                }
            }
            assertFalse(engine.loadFromDirectory(tempDir.absolutePath))
            assertFalse(engine.isLoaded)

            val smallBytes = ByteArray(1024) { idx -> (idx % 127).toByte() }
            oversizedModel.writeBytes(smallBytes)
            val expectedSha = MessageDigest.getInstance("SHA-256")
                .digest(smallBytes)
                .joinToString("") { "%02x".format(it) }
            assertTrue(engine.loadFromDirectory(tempDir.absolutePath, expectedSha))
            assertTrue(engine.isLoaded)
            assertEquals(1024L, engine.modelMemoryBytes)

            val preds = engine.scoreNextWords(listOf("good"), 3)
            assertEquals("morning", preds.firstOrNull()?.first)

            engine.unload()
            assertFalse(engine.isLoaded)
            assertEquals(0L, engine.modelMemoryBytes)
            assertTrue(engine.scoreNextWords(listOf("good"), 3).isEmpty())

            val enDict = BinaryTrieDictionary.fromFile(resolveAutocompleteFile("en.dict"))
            val suggestionEngine = SuggestionEngine(maxSuggestions = 5).apply {
                applySnapshot(buildSnapshot(sequenceOf("hello 5000", "helly 4900", "help 1200")))
            }
            val adaptStore = GlideAdaptationStore(tempDir, isLearningAllowed = { true })
            val decoder = GlidePathDecoder(suggestionEngine, BigramModel(), adaptStore)
            val grid = buildGrid(KeyboardLayoutConfig.qwertyLayout)
            val traj = buildTrajectoryForWord(grid, "hello")

            val beforeScore = decoder.decode(traj, grid, null, 5).firstOrNull { it.word == "helly" }?.combinedScore ?: 0.0
            repeat(3) {
                adaptStore.recordAlternativeSelection('h', 'o', 4, "helly")
                adaptStore.recordAlternativeSelection('h', 'y', 4, "helly")
            }
            val afterScore = decoder.decode(traj, grid, null, 5).firstOrNull { it.word == "helly" }?.combinedScore ?: 0.0
            assertTrue("Expected glide adaptation boost after alternative selections", afterScore >= beforeScore)

            val controller = Robolectric.buildService(CustomKeyboard::class.java).create()
            val keyboard = controller.get()
            try {
                keyboard.onCreateInputView()
                val coord = keyboard.getSuggestionCoordinatorForTesting()
                coord.onTrimMemory()
                assertFalse(coord.getNeuralEngineForTesting().isLoaded)
            } finally {
                keyboard.onDestroy()
                enDict?.close()
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun voiceInputClearsPendingStartFinalizesAcrossEditorSwitchAndExposesRetryStopControls() {
        val controller = Robolectric.buildService(CustomKeyboard::class.java).create()
        val keyboard = controller.get()
        try {
            keyboard.onCreateInputView()
            val ic1 = FakeInputConnection("hello ")
            keyboard.inputConnectionOverrideForTesting = ic1
            keyboard.onStartInputView(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, restarting = false)
            ShadowLooper.idleMainLooper()

            val layout = keyboard.getLayoutManagerForTesting()
            val retryBtn = layout.voiceRetryButton
            val stopBtn = layout.voiceStopButton
            assertNotNull(retryBtn)
            assertNotNull(stopBtn)

            layout.updateVoiceSessionState(
                VoiceSessionState.Error(
                    errorCode = 1,
                    messageResId = com.package.name.R.string.voice_input_failed,
                ),
            )
            assertEquals(View.VISIBLE, layout.voiceStatusContainer?.visibility)
            assertEquals(View.VISIBLE, retryBtn?.visibility)
            assertEquals(View.VISIBLE, stopBtn?.visibility)

            stopBtn?.performClick()
            assertEquals(View.GONE, layout.voiceStatusContainer?.visibility)

            Shadows.shadowOf(keyboard.application).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
            val vc = keyboard.getVoiceControllerForTesting()
            vc.start()
            assertTrue(vc.hasPendingStartRunnableForTesting())
            vc.stop()
            assertFalse(vc.hasPendingStartRunnableForTesting())
            ShadowLooper.idleMainLooper()
            assertFalse(vc.isSessionActive())

            ic1.setComposingText("dictated", 1)
            val ic2 = FakeInputConnection("")
            keyboard.inputConnectionOverrideForTesting = ic2
            keyboard.onStartInputView(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, restarting = false)
            ShadowLooper.idleMainLooper()
            assertEquals("", ic2.currentText())

            vc.simulateStartForTesting()
            vc.simulatePartialForTesting("almost done")
            vc.simulateProcessingForTesting()
            assertTrue(vc.isSessionActive())
            vc.toggle()
            assertFalse(vc.isSessionActive())
            assertTrue(vc.currentState is VoiceSessionState.Idle)
        } finally {
            keyboard.onDestroy()
        }
    }
}
