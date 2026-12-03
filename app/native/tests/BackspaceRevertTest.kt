package com.package.name.tests

import com.package.name.keyboard.engine.InputProcessor
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackspaceRevertTest {
    private class FakeClock(var nowMs: Long = 10_000L)

    private fun createProcessor(
        ic: FakeInputConnection,
        clock: FakeClock,
        onCommitCount: MutableList<Unit> = mutableListOf(),
    ): InputProcessor {
        return InputProcessor(
            connectionProvider = { ic },
            onTextCommittedCallback = { onCommitCount.add(Unit) },
            clockMs = { clock.nowMs },
            dispatcher = Dispatchers.Unconfined,
            isMainThread = { true },
            postToMain = { it() },
        )
    }

    @Test
    fun revertAutoCorrectionWithTrailingSpaceWithinWindow() {
        val ic = FakeInputConnection("hello teh ")
        val clock = FakeClock(10_000L)
        val processor = createProcessor(ic, clock)

        ic.deleteSurroundingText(4, 0)
        ic.commitText("the ", 1)
        processor.recordAutoCorrection(original = "teh", replacement = "the", hasTrailingSpace = true)

        clock.nowMs += 500L
        processor.handleBackspace()

        assertEquals("hello teh", ic.currentText())
        assertEquals("teh", processor.ignoreAutoCorrectWord)
        assertNull(processor.lastAutoCorrectReplacement)
    }

    @Test
    fun revertAutoCorrectionWithoutTrailingSpaceAtEndOfText() {
        val ic = FakeInputConnection("the")
        val clock = FakeClock(10_000L)
        val processor = createProcessor(ic, clock)

        processor.recordAutoCorrection(original = "teh", replacement = "the", hasTrailingSpace = false)
        clock.nowMs += 200L
        processor.handleBackspace()

        assertEquals("teh", ic.currentText())
        assertEquals("teh", processor.ignoreAutoCorrectWord)
    }

    @Test
    fun doesNotRevertAfterRevertWindowExpires() {
        val ic = FakeInputConnection("the ")
        val clock = FakeClock(10_000L)
        val processor = createProcessor(ic, clock)

        processor.recordAutoCorrection(original = "teh", replacement = "the", hasTrailingSpace = true)
        clock.nowMs += 3_000L
        processor.handleBackspace()

        assertEquals("the", ic.currentText())
    }

    @Test
    fun backspaceDeletesSelectionFirstAndDoesNotRevert() {
        val ic = FakeInputConnection("hello the ")
        ic.setTextAndSelection("hello the ", 6, 9)
        val clock = FakeClock(10_000L)
        val processor = createProcessor(ic, clock)

        processor.recordAutoCorrection(original = "teh", replacement = "the", hasTrailingSpace = true)
        processor.handleBackspace()

        assertEquals("hello  ", ic.currentText())
    }

    @Test
    fun shouldApplyAutoCorrectionEnforcesGuards() {
        val ic = FakeInputConnection()
        val processor = createProcessor(ic, FakeClock())

        assertFalse(processor.shouldApplyAutoCorrection("ab", "cd"))
        assertFalse(processor.shouldApplyAutoCorrection("Hello", "hello"))
        assertFalse(processor.shouldApplyAutoCorrection("a1b", "abc"))
        assertFalse(processor.shouldApplyAutoCorrection("iPhone", "iphone"))
        assertTrue(processor.shouldApplyAutoCorrection("teh", "the"))
        assertTrue(processor.shouldApplyAutoCorrection("Teh", "The"))
    }

    @Test
    fun handleDeleteWordRemovesWordAndTrailingWhitespace() {
        val ic = FakeInputConnection("alpha beta  ")
        val processor = createProcessor(ic, FakeClock())

        processor.handleDeleteWord()
        assertEquals("alpha ", ic.currentText())

        processor.handleDeleteWord()
        assertEquals("", ic.currentText())
    }

    @Test
    fun handleDoubleSpaceReplacesTrailingSpaceWithPeriodSpace() {
        val ic = FakeInputConnection("hello ")
        val clock = FakeClock(1_000L)
        val processor = createProcessor(ic, clock)

        assertFalse(processor.handleDoubleSpace())
        clock.nowMs += 200L
        assertTrue(processor.handleDoubleSpace())
        assertEquals("hello. ", ic.currentText())
    }

    @Test
    fun maybeInsertAutoSpaceAndRemoveTrailingSpaceWorkCorrectly() {
        val ic = FakeInputConnection("hello")
        val processor = createProcessor(ic, FakeClock())

        processor.commitText(",")
        processor.maybeInsertAutoSpace(",")
        assertEquals("hello, ", ic.currentText())

        processor.removeTrailingSpaceBeforePunctuation()
        assertEquals("hello,", ic.currentText())
    }

    @Test
    fun retroactiveCorrectionAsyncSupportsPunctuationDelimiterAndRevert() {
        val ic = FakeInputConnection("algo mas hoy.")
        val clock = FakeClock(10_000L)
        val processor = createProcessor(ic, clock)

        val deferred = processor.applyRetroactiveCorrectionAsync(
            inputConnection = ic,
            originalPrevToken = "mas",
            correctedPrevToken = "más",
            currentCommittedToken = "hoy",
            hasTrailingSpace = false,
            trailingDelimiter = ".",
        )
        assertTrue(deferred.isCompleted)
        assertTrue(deferred.getCompleted())
        assertEquals("algo más hoy.", ic.currentText())
        assertTrue(processor.hasPendingRevert(ic))

        clock.nowMs += 250L
        processor.handleBackspace()
        assertEquals("algo mas hoy.", ic.currentText())
        assertEquals("mas", processor.ignoreAutoCorrectWord)
    }
}
