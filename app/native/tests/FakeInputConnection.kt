package com.package.name.tests

import android.os.Bundle
import android.os.Handler
import android.view.KeyEvent
import android.view.inputmethod.CompletionInfo
import android.view.inputmethod.CorrectionInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo

class FakeInputConnection(initialText: String = "") : InputConnection {
    private val buffer = StringBuilder(initialText)
    var selectionStart: Int = initialText.length
        private set
    var selectionEnd: Int = initialText.length
        private set

    var batchDepth: Int = 0
        private set
    var maxObservedBatchDepth: Int = 0
        private set
    var totalBeginBatchCalls: Int = 0
        private set
    var totalEndBatchCalls: Int = 0
        private set

    val sentKeyEvents = mutableListOf<KeyEvent>()
    var throwOnNextCommit: Boolean = false

    fun currentText(): String = buffer.toString()

    fun setTextAndSelection(text: String, selStart: Int = text.length, selEnd: Int = selStart) {
        buffer.setLength(0)
        buffer.append(text)
        setSelection(selStart, selEnd)
    }

    override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence {
        if (n <= 0) return ""
        val cursor = minOf(selectionStart, selectionEnd)
        val start = (cursor - n).coerceAtLeast(0)
        return buffer.substring(start, cursor)
    }

    override fun getTextAfterCursor(n: Int, flags: Int): CharSequence {
        if (n <= 0) return ""
        val cursor = maxOf(selectionStart, selectionEnd)
        val end = (cursor + n).coerceAtMost(buffer.length)
        return buffer.substring(cursor, end)
    }

    override fun getSelectedText(flags: Int): CharSequence? {
        if (selectionStart == selectionEnd) return null
        val start = minOf(selectionStart, selectionEnd)
        val end = maxOf(selectionStart, selectionEnd)
        return buffer.substring(start, end)
    }

    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
        if (throwOnNextCommit) {
            throwOnNextCommit = false
            throw IllegalStateException("Simulated commit failure")
        }
        val content = text?.toString().orEmpty()
        val start = minOf(selectionStart, selectionEnd)
        val end = maxOf(selectionStart, selectionEnd)
        buffer.replace(start, end, content)
        val newCursor = if (newCursorPosition > 0) {
            (start + content.length + newCursorPosition - 1).coerceIn(0, buffer.length)
        } else {
            (start + newCursorPosition).coerceIn(0, buffer.length)
        }
        selectionStart = newCursor
        selectionEnd = newCursor
        return true
    }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        val selMin = minOf(selectionStart, selectionEnd)
        val selMax = maxOf(selectionStart, selectionEnd)

        val deleteAfterStart = selMax
        val deleteAfterEnd = (selMax + afterLength.coerceAtLeast(0)).coerceAtMost(buffer.length)
        if (deleteAfterEnd > deleteAfterStart) {
            buffer.delete(deleteAfterStart, deleteAfterEnd)
        }

        val deleteBeforeEnd = selMin
        val deleteBeforeStart = (selMin - beforeLength.coerceAtLeast(0)).coerceAtLeast(0)
        val deletedBefore = deleteBeforeEnd - deleteBeforeStart
        if (deletedBefore > 0) {
            buffer.delete(deleteBeforeStart, deleteBeforeEnd)
        }

        selectionStart = (selMin - deletedBefore).coerceAtLeast(0)
        selectionEnd = (selMax - deletedBefore).coerceAtLeast(selectionStart)
        return true
    }

    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
        return deleteSurroundingText(beforeLength, afterLength)
    }

    override fun setSelection(start: Int, end: Int): Boolean {
        selectionStart = start.coerceIn(0, buffer.length)
        selectionEnd = end.coerceIn(0, buffer.length)
        return true
    }

    override fun beginBatchEdit(): Boolean {
        batchDepth += 1
        totalBeginBatchCalls += 1
        if (batchDepth > maxObservedBatchDepth) {
            maxObservedBatchDepth = batchDepth
        }
        return true
    }

    override fun endBatchEdit(): Boolean {
        batchDepth = (batchDepth - 1).coerceAtLeast(0)
        totalEndBatchCalls += 1
        return batchDepth > 0
    }

    override fun sendKeyEvent(event: KeyEvent): Boolean {
        sentKeyEvents.add(event)
        return true
    }

    override fun getCursorCapsMode(reqModes: Int): Int = 0
    override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText? = null
    override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean = commitText(text, newCursorPosition)
    override fun setComposingRegion(start: Int, end: Int): Boolean = true
    override fun finishComposingText(): Boolean = true
    override fun commitCompletion(text: CompletionInfo?): Boolean = false
    override fun commitCorrection(correctionInfo: CorrectionInfo?): Boolean = false
    override fun performEditorAction(editorAction: Int): Boolean = false
    override fun performContextMenuAction(id: Int): Boolean = false
    override fun clearMetaKeyStates(states: Int): Boolean = false
    override fun reportFullscreenMode(enabled: Boolean): Boolean = false
    override fun performPrivateCommand(action: String?, data: Bundle?): Boolean = false
    override fun requestCursorUpdates(cursorUpdateMode: Int): Boolean = false
    override fun getHandler(): Handler? = null
    override fun closeConnection() {}
    override fun commitContent(inputContentInfo: InputContentInfo, flags: Int, opts: Bundle?): Boolean = false
}
