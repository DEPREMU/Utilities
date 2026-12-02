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

data class HostileBehaviorConfig(
    val beforeCursorDelayMs: Long = 0L,
    val returnNullBeforeCursor: Boolean = false,
    val truncateBeforeCursorMaxChars: Int? = null,
    val midWordCursorJumpTarget: Int? = null,
    val throwOnCommit: Boolean = false,
    val failBatchTransactions: Boolean = false,
)

class FakeInputConnection(
    initialText: String = "",
    var hostileConfig: HostileBehaviorConfig = HostileBehaviorConfig(),
) : InputConnection {
    private val stateLock = Any()
    private val buffer = StringBuilder(initialText)
    private val commitHistory = mutableListOf<String>()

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
    var failedBeginBatchCalls: Int = 0
        private set

    val sentKeyEvents = mutableListOf<KeyEvent>()
    val committedContentInfos = mutableListOf<InputContentInfo>()
    var throwOnNextCommit: Boolean = false
    private var composingStart: Int = -1
    private var composingEnd: Int = -1

    val commitLog: List<String>
        get() = synchronized(stateLock) { commitHistory.toList() }

    fun currentText(): String = synchronized(stateLock) { buffer.toString() }

    fun setTextAndSelection(text: String, selStart: Int = text.length, selEnd: Int = selStart) {
        synchronized(stateLock) {
            buffer.setLength(0)
            buffer.append(text)
            selectionStart = selStart.coerceIn(0, buffer.length)
            selectionEnd = selEnd.coerceIn(0, buffer.length)
        }
    }

    fun triggerMidWordCursorJump(
        onSelectionMoved: ((oldStart: Int, oldEnd: Int, newStart: Int, newEnd: Int) -> Unit)? = null,
    ): Boolean {
        val target = hostileConfig.midWordCursorJumpTarget ?: return false
        val oldStart: Int
        val oldEnd: Int
        val newStart: Int
        val newEnd: Int
        synchronized(stateLock) {
            oldStart = selectionStart
            oldEnd = selectionEnd
            val clamped = target.coerceIn(0, buffer.length)
            selectionStart = clamped
            selectionEnd = clamped
            newStart = clamped
            newEnd = clamped
        }
        onSelectionMoved?.invoke(oldStart, oldEnd, newStart, newEnd)
        return true
    }

    override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? {
        val delay = hostileConfig.beforeCursorDelayMs
        if (delay > 0L) {
            Thread.sleep(delay)
        }
        if (hostileConfig.returnNullBeforeCursor) {
            return null
        }
        if (n <= 0) return ""
        val maxChars = hostileConfig.truncateBeforeCursorMaxChars?.coerceAtLeast(0)
        val effectiveN = if (maxChars != null) minOf(n, maxChars) else n
        if (effectiveN <= 0) return ""
        return synchronized(stateLock) {
            val cursor = minOf(selectionStart, selectionEnd)
            val start = (cursor - effectiveN).coerceAtLeast(0)
            buffer.substring(start, cursor)
        }
    }

    override fun getTextAfterCursor(n: Int, flags: Int): CharSequence {
        if (n <= 0) return ""
        return synchronized(stateLock) {
            val cursor = maxOf(selectionStart, selectionEnd)
            val end = (cursor + n).coerceAtMost(buffer.length)
            buffer.substring(cursor, end)
        }
    }

    override fun getSelectedText(flags: Int): CharSequence? {
        return synchronized(stateLock) {
            if (selectionStart == selectionEnd) return@synchronized null
            val start = minOf(selectionStart, selectionEnd)
            val end = maxOf(selectionStart, selectionEnd)
            buffer.substring(start, end)
        }
    }

    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
        if (throwOnNextCommit) {
            throwOnNextCommit = false
            throw IllegalStateException("Simulated commit failure")
        }
        if (hostileConfig.throwOnCommit) {
            throw IllegalStateException("Simulated persistent commit failure")
        }
        val content = text?.toString().orEmpty()
        synchronized(stateLock) {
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
            commitHistory.add(content)
        }
        return true
    }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        synchronized(stateLock) {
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
        }
        return true
    }

    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
        return deleteSurroundingText(beforeLength, afterLength)
    }

    override fun setSelection(start: Int, end: Int): Boolean {
        synchronized(stateLock) {
            selectionStart = start.coerceIn(0, buffer.length)
            selectionEnd = end.coerceIn(0, buffer.length)
        }
        return true
    }

    override fun beginBatchEdit(): Boolean {
        synchronized(stateLock) {
            if (hostileConfig.failBatchTransactions) {
                failedBeginBatchCalls += 1
                return false
            }
            batchDepth += 1
            totalBeginBatchCalls += 1
            if (batchDepth > maxObservedBatchDepth) {
                maxObservedBatchDepth = batchDepth
            }
        }
        return true
    }

    override fun endBatchEdit(): Boolean {
        synchronized(stateLock) {
            batchDepth = (batchDepth - 1).coerceAtLeast(0)
            totalEndBatchCalls += 1
            return batchDepth > 0
        }
    }

    override fun sendKeyEvent(event: KeyEvent): Boolean {
        synchronized(stateLock) {
            sentKeyEvents.add(event)
        }
        return true
    }

    override fun getCursorCapsMode(reqModes: Int): Int = 0
    override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText? = null
    override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
        val content = text?.toString().orEmpty()
        synchronized(stateLock) {
            val start = if (composingStart >= 0 && composingEnd >= composingStart && composingEnd <= buffer.length) {
                composingStart
            } else {
                minOf(selectionStart, selectionEnd)
            }
            val end = if (composingStart >= 0 && composingEnd >= composingStart && composingEnd <= buffer.length) {
                composingEnd
            } else {
                maxOf(selectionStart, selectionEnd)
            }
            buffer.replace(start, end, content)
            composingStart = if (content.isNotEmpty()) start else -1
            composingEnd = if (content.isNotEmpty()) start + content.length else -1
            val cursor = (start + content.length).coerceIn(0, buffer.length)
            selectionStart = cursor
            selectionEnd = cursor
        }
        return true
    }

    override fun setComposingRegion(start: Int, end: Int): Boolean {
        synchronized(stateLock) {
            composingStart = start.coerceIn(0, buffer.length)
            composingEnd = end.coerceIn(composingStart, buffer.length)
        }
        return true
    }

    override fun finishComposingText(): Boolean {
        synchronized(stateLock) {
            composingStart = -1
            composingEnd = -1
        }
        return true
    }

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
    override fun commitContent(inputContentInfo: InputContentInfo, flags: Int, opts: Bundle?): Boolean {
        synchronized(stateLock) {
            committedContentInfos.add(inputContentInfo)
        }
        return true
    }
}
