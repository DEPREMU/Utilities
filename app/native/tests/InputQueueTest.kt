package com.package.name.tests

import com.package.name.keyboard.engine.InputProcessor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.asCoroutineDispatcher
import org.junit.Assert.assertEquals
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
}
