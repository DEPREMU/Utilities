package com.package.name.tests

import android.app.Application
import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.package.name.keyboard.CustomKeyboard
import com.package.name.keyboard.engine.InputProcessor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HostileInputConnectionTest {
    private class FakeClock(var nowMs: Long = 10_000L)

    @Test
    fun rapidBurstUnderDelayedBeforeCursorPreservesFifoOrderAndPairsBatchEdits() {
        val ic = FakeInputConnection(
            hostileConfig = HostileBehaviorConfig(beforeCursorDelayMs = 60L),
        )
        val clock = FakeClock(10_000L)
        val commitsLatch = CountDownLatch(12)
        val processor = InputProcessor(
            connectionProvider = { ic },
            onTextCommittedCallback = { commitsLatch.countDown() },
            clockMs = { clock.nowMs },
            dispatcher = Dispatchers.Default,
            isMainThread = { false },
            postToMain = { it() },
        )

        try {
            val burst = listOf("a", "b", "c", "d", "e", "f", "g", "h", "i", "j")
            for (ch in burst) {
                processor.commitText(ch)
            }
            processor.handleBackspace()
            processor.commitText("z")

            assertTrue(
                "All queued edits must drain within timeout",
                commitsLatch.await(10, TimeUnit.SECONDS),
            )
            assertEquals("abcdefghiz", ic.currentText())
            assertEquals(
                listOf("a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "z"),
                ic.commitLog,
            )
            assertEquals(ic.totalBeginBatchCalls, ic.totalEndBatchCalls)
            assertEquals(0, ic.batchDepth)
        } finally {
            processor.destroy()
        }
    }

    @Test
    fun nullTruncatedAndFailingEditorResponsesKeepBatchEditsBalanced() {
        val nullIc = FakeInputConnection(
            initialText = "hello ",
            hostileConfig = HostileBehaviorConfig(returnNullBeforeCursor = true),
        )
        val clock = FakeClock(20_000L)
        val processorNull = InputProcessor(
            connectionProvider = { nullIc },
            onTextCommittedCallback = {},
            clockMs = { clock.nowMs },
            dispatcher = Dispatchers.Unconfined,
            isMainThread = { true },
            postToMain = { it() },
        )
        try {
            processorNull.recordAutoCorrection("teh", "the", hasTrailingSpace = true)
            processorNull.handleBackspace()
            processorNull.handleDeleteWord()
            assertFalse(processorNull.handleDoubleSpace())
            processorNull.maybeInsertAutoSpace(",")
            processorNull.removeTrailingSpaceBeforePunctuation()
            assertEquals(nullIc.totalBeginBatchCalls, nullIc.totalEndBatchCalls)
            assertEquals(0, nullIc.batchDepth)
        } finally {
            processorNull.destroy()
        }

        val truncIc = FakeInputConnection(
            initialText = "hello the ",
            hostileConfig = HostileBehaviorConfig(truncateBeforeCursorMaxChars = 2),
        )
        val processorTrunc = InputProcessor(
            connectionProvider = { truncIc },
            onTextCommittedCallback = {},
            clockMs = { clock.nowMs },
            dispatcher = Dispatchers.Unconfined,
            isMainThread = { true },
            postToMain = { it() },
        )
        try {
            processorTrunc.recordAutoCorrection("teh", "the", hasTrailingSpace = true)
            processorTrunc.handleBackspace()
            assertEquals("hello the", truncIc.currentText())
            assertNull(processorTrunc.lastAutoCorrectReplacement)
            assertEquals(truncIc.totalBeginBatchCalls, truncIc.totalEndBatchCalls)
            assertEquals(0, truncIc.batchDepth)
        } finally {
            processorTrunc.destroy()
        }

        val failingIc = FakeInputConnection(
            initialText = "abc",
            hostileConfig = HostileBehaviorConfig(throwOnCommit = true, failBatchTransactions = true),
        )
        val processorFail = InputProcessor(
            connectionProvider = { failingIc },
            onTextCommittedCallback = {},
            clockMs = { clock.nowMs },
            dispatcher = Dispatchers.Unconfined,
            isMainThread = { true },
            postToMain = { it() },
        )
        try {
            processorFail.commitText("x")
            processorFail.handleBackspace()
            processorFail.handleDeleteWord()
            assertEquals(failingIc.totalBeginBatchCalls, failingIc.totalEndBatchCalls)
            assertEquals(0, failingIc.batchDepth)
            assertTrue(failingIc.failedBeginBatchCalls >= 1)
        } finally {
            processorFail.destroy()
        }
    }

    @Test
    fun midWordCursorJumpInsideRevertWindowAndBeforeAutoCorrectPreventsCorruption() {
        val ic = FakeInputConnection(
            initialText = "hello the ",
            hostileConfig = HostileBehaviorConfig(midWordCursorJumpTarget = 7),
        )
        val clock = FakeClock(30_000L)
        val processor = InputProcessor(
            connectionProvider = { ic },
            onTextCommittedCallback = {},
            clockMs = { clock.nowMs },
            dispatcher = Dispatchers.Unconfined,
            isMainThread = { true },
            postToMain = { it() },
        )

        try {
            processor.recordAutoCorrection("teh", "the", hasTrailingSpace = true)
            clock.nowMs += 300L
            assertTrue(
                ic.triggerMidWordCursorJump { oldStart, oldEnd, newStart, newEnd ->
                    processor.onSelectionChanged(oldStart, oldEnd, newStart, newEnd)
                },
            )
            processor.handleBackspace()
            assertEquals("hello he ", ic.currentText())
            assertNull(processor.lastAutoCorrectReplacement)

            ic.setTextAndSelection("alpha bathe ", 12, 12)
            processor.recordAutoCorrection("teh", "the", hasTrailingSpace = true)
            clock.nowMs += 200L
            processor.handleBackspace()
            assertEquals("alpha bathe", ic.currentText())
        } finally {
            processor.destroy()
        }
    }

    @Test
    fun abruptEditorInfoSwitchesWithoutWindowHiddenResetStateCleanly() {
        val controller = Robolectric.buildService(CustomKeyboard::class.java).create()
        val keyboard = controller.get()
        try {
            keyboard.onCreateInputView()
            val ic = FakeInputConnection("hello teh")
            keyboard.inputConnectionOverrideForTesting = ic

            val textInfo = EditorInfo().apply {
                inputType = InputType.TYPE_CLASS_TEXT
            }
            keyboard.onStartInputView(textInfo, restarting = false)
            ShadowLooper.idleMainLooper()

            assertFalse(keyboard.isPrivateModeActiveForTesting())
            assertTrue(keyboard.areSuggestionsEnabledForTesting())
            assertEquals(CustomKeyboard.InputMode.LETTERS, keyboard.getCapsStateMachineForTesting().currentMode)

            keyboard.getInputProcessorForTesting().recordAutoCorrection("teh", "the", hasTrailingSpace = true)
            keyboard.getCapsStateMachineForTesting().setCapsMode(CustomKeyboard.CapsMode.LOCK)

            val numberInfo = EditorInfo().apply {
                inputType = InputType.TYPE_CLASS_NUMBER
            }
            keyboard.onStartInputView(numberInfo, restarting = false)
            ShadowLooper.idleMainLooper()

            assertEquals(CustomKeyboard.InputMode.SYMBOLS, keyboard.getCapsStateMachineForTesting().currentMode)
            assertEquals(CustomKeyboard.CapsMode.OFF, keyboard.getCapsStateMachineForTesting().capsMode)
            assertNull(keyboard.getInputProcessorForTesting().lastAutoCorrectReplacement)

            val phoneInfo = EditorInfo().apply {
                inputType = InputType.TYPE_CLASS_PHONE
            }
            keyboard.onStartInputView(phoneInfo, restarting = false)
            ShadowLooper.idleMainLooper()
            assertEquals(CustomKeyboard.InputMode.SYMBOLS, keyboard.getCapsStateMachineForTesting().currentMode)

            val passwordInfo = EditorInfo().apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            keyboard.onStartInputView(passwordInfo, restarting = false)
            ShadowLooper.idleMainLooper()
            assertTrue(keyboard.isPrivateModeActiveForTesting())
            assertFalse(keyboard.areSuggestionsEnabledForTesting())
            assertEquals(CustomKeyboard.InputMode.LETTERS, keyboard.getCapsStateMachineForTesting().currentMode)
            assertEquals(CustomKeyboard.CapsMode.OFF, keyboard.getCapsStateMachineForTesting().capsMode)

            keyboard.onStartInputView(textInfo, restarting = false)
            ShadowLooper.idleMainLooper()
            assertFalse(keyboard.isPrivateModeActiveForTesting())
            assertTrue(keyboard.areSuggestionsEnabledForTesting())
            assertEquals(CustomKeyboard.InputMode.LETTERS, keyboard.getCapsStateMachineForTesting().currentMode)
        } finally {
            keyboard.onDestroy()
        }
    }
}

