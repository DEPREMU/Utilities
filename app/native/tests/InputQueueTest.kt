package com.package.name.tests

import com.package.name.keyboard.engine.InputBehaviorConfig
import com.package.name.keyboard.engine.InputProcessor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InputQueueTest {
    @Test
    fun testInputQueueOrderingFromBackgroundDispatcher() {
        val executor = Executors.newSingleThreadExecutor()
        val dispatcher = executor.asCoroutineDispatcher()
        val ic = FakeInputConnection()
        val expectedCount = 50
        val latch = CountDownLatch(expectedCount)
        val mainPosts = mutableListOf<Int>()

        val processor = InputProcessor(
            connectionProvider = { ic },
            onTextCommittedCallback = {
                mainPosts.add(1)
                latch.countDown()
            },
            clockMs = { 5_000L },
            dispatcher = dispatcher,
            isMainThread = { false },
            postToMain = { runnable -> runnable() },
        )

        try {
            for (i in 0 until expectedCount) {
                processor.commitText("${i % 10}")
            }
            assertTrue("Timed out waiting for queued commits", latch.await(5, TimeUnit.SECONDS))
            val expectedText = (0 until expectedCount).joinToString("") { (it % 10).toString() }
            assertEquals(expectedText, ic.currentText())
            assertEquals(expectedCount, mainPosts.size)
        } finally {
            processor.destroy()
            executor.shutdownNow()
        }
    }

    @Test
    fun testBatchEditBalancesOnSuccessAndException() {
        val ic = FakeInputConnection("abc")
        var commits = 0
        val processor = InputProcessor(
            connectionProvider = { ic },
            onTextCommittedCallback = { commits += 1 },
            clockMs = { 5_000L },
            dispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            isMainThread = { true },
            postToMain = { it() },
        )

        processor.runBatchEdit(ic) { conn ->
            conn.deleteSurroundingText(1, 0)
            conn.commitText("z", 1)
        }
        assertEquals("abz", ic.currentText())
        assertEquals(0, ic.batchDepth)
        assertEquals(1, ic.totalBeginBatchCalls)
        assertEquals(1, ic.totalEndBatchCalls)
        assertEquals(1, commits)

        ic.throwOnNextCommit = true
        processor.runBatchEdit(ic) { conn ->
            conn.commitText("fail", 1)
        }
        assertEquals(0, ic.batchDepth)
        assertEquals(2, ic.totalBeginBatchCalls)
        assertEquals(2, ic.totalEndBatchCalls)
        processor.destroy()
    }

    @Test
    fun testSendEnterDispatchesEnterKeyEvent() {
        val ic = FakeInputConnection()
        val recordedKeys = mutableListOf<Int>()
        val processor = InputProcessor(
            connectionProvider = { ic },
            onTextCommittedCallback = {},
            clockMs = { 5_000L },
            dispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            isMainThread = { true },
            postToMain = { it() },
            keyEventSender = { _, code -> recordedKeys.add(code) },
        )

        processor.sendEnter()
        assertEquals(listOf(android.view.KeyEvent.KEYCODE_ENTER), recordedKeys)
        processor.destroy()
    }

    @Test
    fun performEditingActionAndDoubleSpaceUseSerializedQueueAndSurviveTaskCancellation() {
        val ic = FakeInputConnection("hello ")
        var clockMs = 1_000L
        var commitCallbacks = 0
        val processor = InputProcessor(
            connectionProvider = { ic },
            onTextCommittedCallback = { commitCallbacks += 1 },
            clockMs = { clockMs },
            dispatcher = Dispatchers.Unconfined,
            isMainThread = { true },
            postToMain = { it() },
        )

        processor.updateConfig(
            InputBehaviorConfig(
                doubleSpaceWindowMs = 800L,
                doubleSpaceLookbackChars = 6,
                deleteWordLookbackChars = 120,
                autoPunctuationChars = ".,;:?!)",
                pasteAddsTrailingSpace = true,
                doubleSpaceEnabled = true,
                autoSpaceEnabled = true,
                deleteWordEnabled = true,
            ),
        )

        assertFalse(processor.handleDoubleSpace())
        clockMs += 200L
        assertTrue(processor.handleDoubleSpace())
        assertEquals("hello. ", ic.currentText())
        assertEquals(0, ic.batchDepth)

        val beginBeforePaste = ic.totalBeginBatchCalls
        processor.performEditingAction(InputProcessor.EditingAction.PASTE) { "world" }
        assertTrue(ic.totalBeginBatchCalls > beginBeforePaste)
        assertEquals(0, ic.batchDepth)
        assertEquals("hello. world ", ic.currentText())

        val commitsBeforeFailure = commitCallbacks
        processor.runBatchEdit(ic) {
            throw CancellationException("single-task cancel")
        }
        assertEquals(0, ic.batchDepth)
        assertEquals(commitsBeforeFailure, commitCallbacks)

        processor.commitText("!")
        assertEquals("hello. world !", ic.currentText())
        assertEquals(commitsBeforeFailure + 1, commitCallbacks)
        processor.destroy()
    }

    @Test
    fun selectionChangeClearsRevertStateAndGlideRevertExpiresAfter2500Ms() {
        val ic = FakeInputConnection("glide ")
        var clockMs = 1_000L
        val processor = InputProcessor(
            connectionProvider = { ic },
            onTextCommittedCallback = {},
            clockMs = { clockMs },
            dispatcher = Dispatchers.Unconfined,
            isMainThread = { true },
            postToMain = { it() },
        )

        processor.recordGlideCommit(word = "glide", hasTrailingSpace = true)
        clockMs += 2_600L
        processor.handleBackspace()
        assertEquals("glide", ic.currentText())

        val ic2 = FakeInputConnection("algo mas hoy ")
        val p2 = InputProcessor(
            connectionProvider = { ic2 },
            onTextCommittedCallback = {},
            clockMs = { clockMs },
            dispatcher = Dispatchers.Unconfined,
            isMainThread = { true },
            postToMain = { it() },
        )
        p2.recordAutoCorrection("teh", "the", hasTrailingSpace = true)
        p2.onSelectionChanged(0, 0, 4, 4)
        assertNull(p2.lastAutoCorrectReplacement)

        val deferred = p2.applyRetroactiveCorrectionAsync(
            inputConnection = ic2,
            originalPrevToken = "mas",
            correctedPrevToken = "más",
            currentCommittedToken = "hoy",
            hasTrailingSpace = true,
        )
        assertTrue(deferred.getCompleted())
        assertTrue(p2.hasPendingRevert(ic2))
        ic2.setTextAndSelection(ic2.currentText(), 2, 2)
        p2.onSelectionChanged(13, 13, 2, 2)
        assertFalse("Selection change must clear retroactive revert snapshot", p2.hasPendingRevert(ic2))
        p2.destroy()
        processor.destroy()
    }
}
