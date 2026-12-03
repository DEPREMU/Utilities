package com.package.name.keyboard.engine

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.inputmethod.InputConnection
import com.package.name.common.Logger as Log
import com.package.name.keyboard.CustomKeyboard
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

class InputProcessor(
    private val connectionProvider: () -> InputConnection?,
    private val onTextCommittedCallback: () -> Unit,
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    isMainThread: () -> Boolean = { Looper.myLooper() == Looper.getMainLooper() },
    postToMain: (() -> Unit) -> Unit = createMainPoster(),
    private val keyEventSender: (InputConnection, Int) -> Unit = { ic, keyCode ->
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    },
) {
    constructor(service: CustomKeyboard) : this(
        connectionProvider = { service.currentInputConnection },
        onTextCommittedCallback = { service.onTextCommitted() },
    )

    private val autoCorrectionLock = Any()

    private data class AutoCorrectionSnapshot(
        val original: String?,
        val replacement: String?,
        val ignoreWord: String?,
        val appliedAtMs: Long,
        val replacementLength: Int,
        val hasTrailingSpace: Boolean,
    )

    private data class RetroactiveRevertSnapshot(
        val originalPrevToken: String,
        val correctedPrevToken: String,
        val currentToken: String,
        val trailingSuffix: String,
        val appliedAtMs: Long,
    )

    var onAutoCorrectReverted: (() -> Unit)? = null

    private var lastAutoCorrectOriginalValue: String? = null
    private var lastAutoCorrectReplacementValue: String? = null
    private var ignoreAutoCorrectWordValue: String? = null
    private var retroactiveRevertSnapshot: RetroactiveRevertSnapshot? = null

    var lastAutoCorrectOriginal: String?
        get() = synchronized(autoCorrectionLock) { lastAutoCorrectOriginalValue }
        set(value) {
            synchronized(autoCorrectionLock) {
                lastAutoCorrectOriginalValue = value
            }
        }

    var lastAutoCorrectReplacement: String?
        get() = synchronized(autoCorrectionLock) { lastAutoCorrectReplacementValue }
        set(value) {
            synchronized(autoCorrectionLock) {
                lastAutoCorrectReplacementValue = value
            }
        }

    var ignoreAutoCorrectWord: String?
        get() = synchronized(autoCorrectionLock) { ignoreAutoCorrectWordValue }
        set(value) {
            synchronized(autoCorrectionLock) {
                ignoreAutoCorrectWordValue = value
            }
        }

    private var lastSpaceTapTimeMs: Long = UNSET_TIMESTAMP_MS
    private var doubleSpaceWindowMs: Long = DEFAULT_DOUBLE_SPACE_WINDOW_MS
    private var doubleSpaceLookbackChars: Int = DEFAULT_DOUBLE_SPACE_LOOKBACK_CHARS
    private var deleteWordLookbackChars: Int = DEFAULT_DELETE_WORD_LOOKBACK_CHARS
    private var autoPunctuationChars: String = DEFAULT_AUTO_PUNCTUATION_CHARS
    private var pasteAddsTrailingSpace: Boolean = true
    private var doubleSpaceEnabled: Boolean = true
    private var autoSpaceEnabled: Boolean = true
    private var deleteWordEnabled: Boolean = true

    private var lastAutoCorrectAppliedAtMs: Long = 0L
    private var lastAutoCorrectReplacementLength: Int = 0
    private var lastAutoCorrectHasTrailingSpace: Boolean = false
    private var autoCorrectRevertWindowMs: Long = DEFAULT_AUTO_CORRECT_REVERT_WINDOW_MS
    private var lastGlideCommittedWord: String? = null
    private var lastGlideHasTrailingSpace: Boolean = false
    private var lastGlideCommittedAtMs: Long = 0L

    private val logicHandler = InputLogicHandler(
        connectionProvider = connectionProvider,
        defaultDispatcher = dispatcher,
        isMainThread = isMainThread,
        postToMain = postToMain,
    )

    fun commitText(text: String) {
        if (text.isNotEmpty() && text.any { !it.isWhitespace() }) {
            clearAutoCorrectionState()
            clearRetroactiveRevertState()
            clearGlideCommitState()
        }
        logicHandler.enqueue(notifyMain = ::onTextCommitted) { ic ->
            ic.commitText(text, 1)
        }
    }

    fun applyRetroactiveCorrection(
        inputConnection: InputConnection?,
        originalPrevToken: String,
        correctedPrevToken: String,
        currentCommittedToken: String,
        hasTrailingSpace: Boolean = true,
        trailingDelimiter: String = if (hasTrailingSpace) " " else "",
        onCompleted: ((Boolean) -> Unit)? = null,
    ): Boolean {
        val deferred = applyRetroactiveCorrectionAsync(
            inputConnection = inputConnection,
            originalPrevToken = originalPrevToken,
            correctedPrevToken = correctedPrevToken,
            currentCommittedToken = currentCommittedToken,
            hasTrailingSpace = hasTrailingSpace,
            trailingDelimiter = trailingDelimiter,
            onResult = onCompleted,
        )
        return if (deferred.isCompleted) {
            runCatching { deferred.getCompleted() }.getOrDefault(false)
        } else {
            false
        }
    }

    fun applyRetroactiveCorrectionAsync(
        inputConnection: InputConnection?,
        originalPrevToken: String,
        correctedPrevToken: String,
        currentCommittedToken: String,
        hasTrailingSpace: Boolean = true,
        trailingDelimiter: String = if (hasTrailingSpace) " " else "",
        onResult: ((Boolean) -> Unit)? = null,
    ): CompletableDeferred<Boolean> {
        val deferred = CompletableDeferred<Boolean>()
        val ic = inputConnection ?: connectionProvider()
        if (ic == null) {
            deferred.complete(false)
            onResult?.invoke(false)
            return deferred
        }
        val expectedSuffix = "$originalPrevToken $currentCommittedToken$trailingDelimiter"
        val replacementSuffix = "$correctedPrevToken $currentCommittedToken$trailingDelimiter"
        val enqueued = logicHandler.enqueue(
            connectionOverride = ic,
            beginBatch = true,
            notifyMain = ::onTextCommitted,
            onFinally = { succeeded ->
                if (!succeeded && !deferred.isCompleted) {
                    deferred.complete(false)
                    onResult?.invoke(false)
                }
            },
        ) { conn ->
            var applied = false
            val before = conn.getTextBeforeCursor(expectedSuffix.length + 1, 0)?.toString()
            if (before != null) {
                val after = conn.getTextAfterCursor(1, 0)?.toString().orEmpty()
                val cursorMidWord = after.firstOrNull()?.isLetterOrDigit() == true
                val validBoundary = before.length == expectedSuffix.length ||
                    (before.length > expectedSuffix.length && !before[before.length - expectedSuffix.length - 1].isLetterOrDigit())
                if (!cursorMidWord && before.endsWith(expectedSuffix) && validBoundary) {
                    conn.deleteSurroundingText(expectedSuffix.length, 0)
                    conn.commitText(replacementSuffix, 1)
                    synchronized(autoCorrectionLock) {
                        retroactiveRevertSnapshot = RetroactiveRevertSnapshot(
                            originalPrevToken = originalPrevToken,
                            correctedPrevToken = correctedPrevToken,
                            currentToken = currentCommittedToken,
                            trailingSuffix = trailingDelimiter,
                            appliedAtMs = clockMs(),
                        )
                    }
                    applied = true
                }
            }
            if (!deferred.isCompleted) {
                deferred.complete(applied)
            }
            onResult?.invoke(applied)
        }
        if (!enqueued && !deferred.isCompleted) {
            deferred.complete(false)
            onResult?.invoke(false)
        }
        return deferred
    }

    fun hasPendingRevert(inputConnection: InputConnection?): Boolean {
        val ic = inputConnection ?: return false
        val retro = synchronized(autoCorrectionLock) { retroactiveRevertSnapshot }
        if (retro != null && isWithinAutoCorrectWindow(retro.appliedAtMs)) {
            val expected = "${retro.correctedPrevToken} ${retro.currentToken}${retro.trailingSuffix}"
            val before = ic.getTextBeforeCursor(expected.length, 0)?.toString().orEmpty()
            if (before == expected) return true
        }
        val auto = snapshotAutoCorrectionState()
        val replacement = auto.replacement
        val original = auto.original
        if (!replacement.isNullOrEmpty() && !original.isNullOrEmpty() && isWithinAutoCorrectWindow(auto.appliedAtMs)) {
            val expected = if (auto.hasTrailingSpace) "$replacement " else replacement
            val before = ic.getTextBeforeCursor(expected.length, 0)?.toString().orEmpty()
            if (before == expected) return true
        }
        return false
    }

    fun handleBackspace() {
        logicHandler.enqueue(beginBatch = true, notifyMain = ::onTextCommitted) { ic ->
            val selectedText = ic.getSelectedText(0)
            if (!selectedText.isNullOrEmpty()) {
                ic.commitText("", 1)
                return@enqueue
            }

            val retroState = synchronized(autoCorrectionLock) { retroactiveRevertSnapshot }
            if (retroState != null && isWithinAutoCorrectWindow(retroState.appliedAtMs)) {
                val expectedSuffix = "${retroState.correctedPrevToken} ${retroState.currentToken}${retroState.trailingSuffix}"
                val beforeRaw = ic.getTextBeforeCursor(expectedSuffix.length + 1, 0)
                if (beforeRaw == null) {
                    clearRetroactiveRevertState()
                } else {
                    val before = beforeRaw.toString()
                    val after = ic.getTextAfterCursor(1, 0)?.toString().orEmpty()
                    val cursorMidWord = after.firstOrNull()?.isLetterOrDigit() == true
                    val validBoundary = before.length == expectedSuffix.length ||
                        (before.length > expectedSuffix.length && !before[before.length - expectedSuffix.length - 1].isLetterOrDigit())
                    if (!cursorMidWord && before.endsWith(expectedSuffix) && validBoundary) {
                        val restoredSuffix = "${retroState.originalPrevToken} ${retroState.currentToken}${retroState.trailingSuffix}"
                        ic.deleteSurroundingText(expectedSuffix.length, 0)
                        ic.commitText(restoredSuffix, 1)
                        ignoreAutoCorrectWord = retroState.originalPrevToken.lowercase()
                        clearRetroactiveRevertState()
                        onAutoCorrectReverted?.invoke()
                        return@enqueue
                    } else {
                        clearRetroactiveRevertState()
                    }
                }
            } else if (retroState != null) {
                clearRetroactiveRevertState()
            }

            val autoCorrectState = snapshotAutoCorrectionState()
            val replacement = autoCorrectState.replacement
            val original = autoCorrectState.original
            if (!replacement.isNullOrEmpty() && !original.isNullOrEmpty() && isWithinAutoCorrectWindow(autoCorrectState.appliedAtMs)) {
                val expectedSuffix = if (autoCorrectState.hasTrailingSpace) "$replacement " else replacement
                val beforeRaw = ic.getTextBeforeCursor(expectedSuffix.length + 1, 0)
                if (beforeRaw == null) {
                    clearAutoCorrectionState()
                } else {
                    val before = beforeRaw.toString()
                    val after = ic.getTextAfterCursor(1, 0)?.toString().orEmpty()
                    val cursorMidWord = after.firstOrNull()?.isLetterOrDigit() == true
                    val endsWithExpected = before.endsWith(expectedSuffix)
                    val hasValidBoundary =
                        before.length == expectedSuffix.length ||
                            (before.length > expectedSuffix.length && !before[before.length - expectedSuffix.length - 1].isLetterOrDigit())
                    val hasSpaceAfter = after.startsWith(" ")
                    val matchesWithoutTrailing =
                        !autoCorrectState.hasTrailingSpace &&
                            before.endsWith(replacement) &&
                            (before.length == replacement.length ||
                                (before.length > replacement.length && !before[before.length - replacement.length - 1].isLetterOrDigit())) &&
                            (hasSpaceAfter || after.isEmpty())

                    if (!cursorMidWord && ((autoCorrectState.hasTrailingSpace && endsWithExpected && hasValidBoundary) || matchesWithoutTrailing)) {
                        val deleteCount = if (autoCorrectState.hasTrailingSpace) replacement.length + 1 else replacement.length
                        ic.deleteSurroundingText(deleteCount, 0)
                        ic.commitText(original, 1)
                        ignoreAutoCorrectWord = original.lowercase()
                        clearAutoCorrectionState()
                        onAutoCorrectReverted?.invoke()
                        return@enqueue
                    } else {
                        clearAutoCorrectionState()
                    }
                }
            }

            val (glidedToken, glideTrailingSpace, glideAtMs) = synchronized(autoCorrectionLock) {
                Triple(lastGlideCommittedWord, lastGlideHasTrailingSpace, lastGlideCommittedAtMs)
            }
            if (!glidedToken.isNullOrEmpty()) {
                if (isWithinAutoCorrectWindow(glideAtMs)) {
                    val expectedGlide = if (glideTrailingSpace) "$glidedToken " else glidedToken
                    val beforeRaw = ic.getTextBeforeCursor(expectedGlide.length + 1, 0)?.toString().orEmpty()
                    val afterRaw = ic.getTextAfterCursor(1, 0)?.toString().orEmpty()
                    val cursorMidWord = afterRaw.firstOrNull()?.isLetterOrDigit() == true
                    val validBoundary = beforeRaw.length == expectedGlide.length ||
                        (beforeRaw.length > expectedGlide.length && !beforeRaw[beforeRaw.length - expectedGlide.length - 1].isLetterOrDigit())
                    if (!cursorMidWord && beforeRaw.endsWith(expectedGlide) && validBoundary) {
                        ic.deleteSurroundingText(expectedGlide.length, 0)
                        clearGlideCommitState()
                        return@enqueue
                    }
                }
                clearGlideCommitState()
            }

            ic.deleteSurroundingText(1, 0)
        }
    }

    fun handleDeleteWord() {
        if (!deleteWordEnabled) return
        logicHandler.enqueue(beginBatch = true, notifyMain = ::onTextCommitted) { ic ->
            val selectedText = ic.getSelectedText(0)
            if (!selectedText.isNullOrEmpty()) {
                ic.commitText("", 1)
                return@enqueue
            }

            val beforeCursor = ic.getTextBeforeCursor(deleteWordLookbackChars, 0)?.toString().orEmpty()
            if (beforeCursor.isEmpty()) return@enqueue

            var toDelete = 0
            var index = beforeCursor.length - 1

            while (index >= 0 && beforeCursor[index].isWhitespace()) {
                toDelete++
                index--
            }

            while (index >= 0 && !beforeCursor[index].isWhitespace() && beforeCursor[index] != '.' && beforeCursor[index] != ',') {
                toDelete++
                index--
            }

            if (index >= 0 && (beforeCursor[index] == '.' || beforeCursor[index] == ',')) {
                toDelete++
            }

            if (toDelete > 0) {
                ic.deleteSurroundingText(toDelete, 0)
            }
        }
    }

    fun handleDoubleSpace(): Boolean {
        if (!doubleSpaceEnabled) return false
        val now = clockMs()
        val previousTap = lastSpaceTapTimeMs
        lastSpaceTapTimeMs = now
        if (previousTap < 0L) return false

        val delta = now - previousTap
        if (delta < 0L || delta > doubleSpaceWindowMs) return false

        val inputConnection = connectionProvider() ?: return false
        var converted = false
        var ranSync = false
        logicHandler.enqueue(connectionOverride = inputConnection, beginBatch = true, notifyMain = ::onTextCommitted) { ic ->
            ranSync = true
            val before = ic.getTextBeforeCursor(doubleSpaceLookbackChars, 0)?.toString().orEmpty()
            if (before.length >= 2 && before.last() == ' ' && !before[before.length - 2].isWhitespace()) {
                ic.deleteSurroundingText(1, 0)
                ic.commitText(". ", 1)
                converted = true
            }
        }
        return ranSync && converted
    }

    fun maybeInsertAutoSpace(raw: String) {
        if (!autoSpaceEnabled || raw.length != 1) return
        val ch = raw[0]
        if (!isPunctuation(ch)) return

        val inputConnection = connectionProvider() ?: return
        logicHandler.enqueue(connectionOverride = inputConnection) { ic ->
            val after = ic.getTextAfterCursor(1, 0)?.toString().orEmpty()
            if (after.isNotEmpty() && after[0].isWhitespace()) return@enqueue
            val before = ic.getTextBeforeCursor(1, 0)?.toString().orEmpty()
            if (before.isNotEmpty() && before[0].isWhitespace()) return@enqueue
            ic.commitText(" ", 1)
        }
    }

    fun removeTrailingSpaceBeforePunctuation() {
        val inputConnection = connectionProvider() ?: return
        logicHandler.enqueue(connectionOverride = inputConnection) { ic ->
            val before = ic.getTextBeforeCursor(1, 0)?.toString()
            if (before == " ") {
                ic.deleteSurroundingText(1, 0)
            }
        }
    }

    fun sendEnter() {
        logicHandler.enqueue(notifyMain = ::onTextCommitted) { ic ->
            keyEventSender(ic, KeyEvent.KEYCODE_ENTER)
        }
    }

    fun pasteText(text: String) {
        val inputConnection = connectionProvider() ?: return
        logicHandler.enqueue(connectionOverride = inputConnection, beginBatch = true, notifyMain = ::onTextCommitted) { ic ->
            val suffix = if (pasteAddsTrailingSpace) " " else ""
            ic.commitText(text + suffix, 1)
        }
    }

    fun cutSelection() {
        logicHandler.enqueue(notifyMain = ::onTextCommitted) { ic ->
            ic.commitText("", 1)
        }
    }

    @Volatile
    var isEditingSelectActive: Boolean = false
        private set

    enum class EditingAction {
        DPAD_UP,
        DPAD_DOWN,
        DPAD_LEFT,
        DPAD_RIGHT,
        SELECT,
        SELECT_ALL,
        HOME,
        END,
        DOC_START,
        DOC_END,
        UNDO,
        REDO,
        PASTE;

        companion object {
            fun fromKeyLower(lowerKey: String): EditingAction? {
                return when (lowerKey) {
                    "dpad_up" -> DPAD_UP
                    "dpad_down" -> DPAD_DOWN
                    "dpad_left" -> DPAD_LEFT
                    "dpad_right" -> DPAD_RIGHT
                    "select" -> SELECT
                    "select_all" -> SELECT_ALL
                    "home" -> HOME
                    "end" -> END
                    "doc_start" -> DOC_START
                    "doc_end" -> DOC_END
                    "undo" -> UNDO
                    "redo" -> REDO
                    "paste" -> PASTE
                    else -> null
                }
            }
        }
    }

    fun performEditingAction(
        action: EditingAction,
        clipboardTextProvider: () -> String? = { null },
    ): Boolean {
        val icSnapshot = connectionProvider() ?: return false
        if (action == EditingAction.SELECT) {
            isEditingSelectActive = !isEditingSelectActive
            return true
        }
        logicHandler.enqueue(connectionOverride = icSnapshot, beginBatch = true, notifyMain = ::onTextCommitted) { ic ->
            val shiftMeta = if (isEditingSelectActive) KeyEvent.META_SHIFT_ON else 0
            when (action) {
                EditingAction.DPAD_UP -> sendMetaKey(ic, KeyEvent.KEYCODE_DPAD_UP, shiftMeta)
                EditingAction.DPAD_DOWN -> sendMetaKey(ic, KeyEvent.KEYCODE_DPAD_DOWN, shiftMeta)
                EditingAction.DPAD_LEFT -> sendMetaKey(ic, KeyEvent.KEYCODE_DPAD_LEFT, shiftMeta)
                EditingAction.DPAD_RIGHT -> sendMetaKey(ic, KeyEvent.KEYCODE_DPAD_RIGHT, shiftMeta)
                EditingAction.HOME -> sendMetaKey(ic, KeyEvent.KEYCODE_MOVE_HOME, shiftMeta)
                EditingAction.END -> sendMetaKey(ic, KeyEvent.KEYCODE_MOVE_END, shiftMeta)
                EditingAction.DOC_START -> {
                    if (isEditingSelectActive) {
                        sendMetaKey(ic, KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON)
                    } else {
                        sendMetaKey(ic, KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.META_CTRL_ON)
                        ic.setSelection(0, 0)
                    }
                }
                EditingAction.DOC_END -> {
                    if (isEditingSelectActive) {
                        sendMetaKey(ic, KeyEvent.KEYCODE_MOVE_END, KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON)
                    } else {
                        sendMetaKey(ic, KeyEvent.KEYCODE_MOVE_END, KeyEvent.META_CTRL_ON)
                    }
                }
                EditingAction.SELECT_ALL -> ic.performContextMenuAction(android.R.id.selectAll)
                EditingAction.UNDO -> ic.performContextMenuAction(android.R.id.undo)
                EditingAction.REDO -> ic.performContextMenuAction(android.R.id.redo)
                EditingAction.PASTE -> {
                    val handled = ic.performContextMenuAction(android.R.id.paste)
                    if (!handled) {
                        val clip = clipboardTextProvider()
                        if (!clip.isNullOrEmpty()) {
                            val suffix = if (pasteAddsTrailingSpace) " " else ""
                            ic.commitText(clip + suffix, 1)
                        }
                    }
                }
                EditingAction.SELECT -> Unit
            }
        }
        return true
    }

    private fun sendMetaKey(ic: InputConnection, keyCode: Int, metaState: Int) {
        val now = clockMs()
        if ((metaState and KeyEvent.META_SHIFT_ON) != 0) {
            ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0))
        }
        ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, metaState))
        ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0, metaState))
        if ((metaState and KeyEvent.META_SHIFT_ON) != 0) {
            ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0))
        }
    }

    fun clearSelection() {
        logicHandler.enqueue { ic ->
            ic.setSelection(Int.MAX_VALUE, Int.MAX_VALUE)
        }
    }

    fun getSelectedText(): CharSequence? = connectionProvider()?.getSelectedText(0)

    fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? =
        connectionProvider()?.getTextBeforeCursor(n, flags)

    fun runBatchEdit(
        inputConnection: InputConnection?,
        notifyOnComplete: Boolean = true,
        block: (InputConnection) -> Unit,
    ) {
        val ic = inputConnection ?: return
        logicHandler.enqueue(
            connectionOverride = ic,
            beginBatch = true,
            notifyMain = if (notifyOnComplete) ::onTextCommitted else null,
            block = block,
        )
    }

    private fun onTextCommitted() {
        onTextCommittedCallback()
    }

    fun recordAutoCorrection(
        original: String,
        replacement: String,
        hasTrailingSpace: Boolean,
    ) {
        synchronized(autoCorrectionLock) {
            lastAutoCorrectOriginalValue = original
            lastAutoCorrectReplacementValue = replacement
            lastAutoCorrectReplacementLength = replacement.length
            lastAutoCorrectHasTrailingSpace = hasTrailingSpace
            lastAutoCorrectAppliedAtMs = clockMs()
        }
    }

    fun clearAutoCorrectionState() {
        synchronized(autoCorrectionLock) {
            lastAutoCorrectOriginalValue = null
            lastAutoCorrectReplacementValue = null
            lastAutoCorrectReplacementLength = 0
            lastAutoCorrectHasTrailingSpace = false
            lastAutoCorrectAppliedAtMs = 0L
        }
    }

    fun clearRetroactiveRevertState() {
        synchronized(autoCorrectionLock) {
            retroactiveRevertSnapshot = null
        }
    }

    fun getPendingGlideCommitForTesting(): Pair<String, Boolean>? {
        return synchronized(autoCorrectionLock) {
            val word = lastGlideCommittedWord ?: return@synchronized null
            word to lastGlideHasTrailingSpace
        }
    }

    fun recordGlideCommit(word: String, hasTrailingSpace: Boolean) {
        synchronized(autoCorrectionLock) {
            lastGlideCommittedWord = word
            lastGlideHasTrailingSpace = hasTrailingSpace
            lastGlideCommittedAtMs = clockMs()
        }
    }

    fun clearGlideCommitState() {
        synchronized(autoCorrectionLock) {
            lastGlideCommittedWord = null
            lastGlideHasTrailingSpace = false
            lastGlideCommittedAtMs = 0L
        }
    }

    fun setComposingText(text: String) {
        logicHandler.enqueue { ic ->
            ic.setComposingText(text, 1)
        }
    }

    fun finishComposingTextOnly() {
        logicHandler.enqueue(notifyMain = ::onTextCommitted) { ic ->
            ic.finishComposingText()
        }
    }

    fun finishOrCancelComposingSpeech(finalText: String?) {
        logicHandler.enqueue(beginBatch = true, notifyMain = if (!finalText.isNullOrEmpty()) ::onTextCommitted else null) { ic ->
            if (!finalText.isNullOrEmpty()) {
                ic.setComposingText(finalText, 1)
                ic.finishComposingText()
            } else {
                ic.setComposingText("", 1)
                ic.finishComposingText()
            }
        }
    }

    fun shouldApplyAutoCorrection(original: String, replacement: String): Boolean {
        if (original.length < MIN_AUTOCORRECT_LENGTH) return false
        if (original.equals(replacement, ignoreCase = true)) return false
        if (original.any { it.isDigit() }) return false
        val hasInternalUppercase = original.drop(1).any { it.isUpperCase() }
        if (hasInternalUppercase) return false
        return true
    }

    private fun isPunctuation(ch: Char): Boolean = autoPunctuationChars.contains(ch)

    private fun snapshotAutoCorrectionState(): AutoCorrectionSnapshot {
        return synchronized(autoCorrectionLock) {
            AutoCorrectionSnapshot(
                original = lastAutoCorrectOriginalValue,
                replacement = lastAutoCorrectReplacementValue,
                ignoreWord = ignoreAutoCorrectWordValue,
                appliedAtMs = lastAutoCorrectAppliedAtMs,
                replacementLength = lastAutoCorrectReplacementLength,
                hasTrailingSpace = lastAutoCorrectHasTrailingSpace,
            )
        }
    }

    private fun isWithinAutoCorrectWindow(appliedAtMs: Long): Boolean {
        if (appliedAtMs <= 0L) return false
        val now = clockMs()
        return now - appliedAtMs <= autoCorrectRevertWindowMs
    }

    fun resetLastSpaceTap() {
        lastSpaceTapTimeMs = UNSET_TIMESTAMP_MS
    }

    fun onSelectionChanged(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
    ) {
        if (logicHandler.isExecutingTask) return
        val ic = connectionProvider()
        val after = ic?.getTextAfterCursor(1, 0)?.toString().orEmpty()
        val cursorMovedBackOrSelected = newSelStart != newSelEnd || newSelStart < oldSelStart
        val cursorMidWord = after.firstOrNull()?.isLetterOrDigit() == true

        val retro = synchronized(autoCorrectionLock) { retroactiveRevertSnapshot }
        if (retro != null) {
            if (ic == null || cursorMovedBackOrSelected || cursorMidWord || !isWithinAutoCorrectWindow(retro.appliedAtMs)) {
                clearRetroactiveRevertState()
            } else {
                val expected = "${retro.correctedPrevToken} ${retro.currentToken}${retro.trailingSuffix}"
                val before = ic.getTextBeforeCursor(expected.length + 1, 0)?.toString()
                if (before == null || !before.endsWith(expected)) {
                    clearRetroactiveRevertState()
                }
            }
        }

        val (glideWord, glideSpace, glideAtMs) = synchronized(autoCorrectionLock) {
            Triple(lastGlideCommittedWord, lastGlideHasTrailingSpace, lastGlideCommittedAtMs)
        }
        if (!glideWord.isNullOrEmpty()) {
            if (ic == null || cursorMovedBackOrSelected || cursorMidWord || !isWithinAutoCorrectWindow(glideAtMs)) {
                clearGlideCommitState()
            } else {
                val expected = if (glideSpace) "$glideWord " else glideWord
                val before = ic.getTextBeforeCursor(expected.length + 1, 0)?.toString()
                if (before == null || !before.endsWith(expected)) {
                    clearGlideCommitState()
                }
            }
        }

        val state = snapshotAutoCorrectionState()
        val replacement = state.replacement
        if (replacement.isNullOrEmpty()) return

        if (ic == null || cursorMovedBackOrSelected || cursorMidWord || !isWithinAutoCorrectWindow(state.appliedAtMs)) {
            clearAutoCorrectionState()
            return
        }

        val expectedSuffix = if (state.hasTrailingSpace) "$replacement " else replacement
        val before = ic.getTextBeforeCursor(expectedSuffix.length + 1, 0)?.toString()
        if (before == null || !before.endsWith(expectedSuffix)) {
            clearAutoCorrectionState()
        }
    }

    fun resetForNewInput() {
        clearAutoCorrectionState()
        clearRetroactiveRevertState()
        clearGlideCommitState()
        ignoreAutoCorrectWord = null
        resetLastSpaceTap()
    }

    fun updateConfig(config: InputBehaviorConfig) {
        doubleSpaceWindowMs = config.doubleSpaceWindowMs
        doubleSpaceLookbackChars = config.doubleSpaceLookbackChars
        deleteWordLookbackChars = config.deleteWordLookbackChars
        autoPunctuationChars = config.autoPunctuationChars
        pasteAddsTrailingSpace = config.pasteAddsTrailingSpace
        doubleSpaceEnabled = config.doubleSpaceEnabled
        autoSpaceEnabled = config.autoSpaceEnabled
        deleteWordEnabled = config.deleteWordEnabled
    }

    fun destroy() {
        logicHandler.cancel()
    }

    companion object {
        private const val UNSET_TIMESTAMP_MS = -1L
        private const val DEFAULT_DOUBLE_SPACE_WINDOW_MS = 800L
        private const val DEFAULT_DOUBLE_SPACE_LOOKBACK_CHARS = 6
        private const val DEFAULT_DELETE_WORD_LOOKBACK_CHARS = 120
        private const val DEFAULT_AUTO_PUNCTUATION_CHARS = ".,;:?!)"
        private const val DEFAULT_AUTO_CORRECT_REVERT_WINDOW_MS = 2500L
        const val MIN_AUTOCORRECT_LENGTH = 3

        private fun createMainPoster(): (() -> Unit) -> Unit {
            val mainHandler = Handler(Looper.getMainLooper())
            return { runnable -> mainHandler.post(runnable) }
        }
    }
}

data class InputBehaviorConfig(
    val doubleSpaceWindowMs: Long,
    val doubleSpaceLookbackChars: Int,
    val deleteWordLookbackChars: Int,
    val autoPunctuationChars: String,
    val pasteAddsTrailingSpace: Boolean,
    val doubleSpaceEnabled: Boolean,
    val autoSpaceEnabled: Boolean,
    val deleteWordEnabled: Boolean,
)

private class InputLogicHandler(
    private val connectionProvider: () -> InputConnection?,
    defaultDispatcher: CoroutineDispatcher,
    private val isMainThread: () -> Boolean,
    private val postToMain: (() -> Unit) -> Unit,
) {
    private data class InputTask(
        val connectionOverride: InputConnection?,
        val beginBatch: Boolean,
        val notifyMain: (() -> Unit)?,
        val onFinally: ((Boolean) -> Unit)?,
        val block: (InputConnection) -> Unit,
    )

    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + defaultDispatcher)
    private val queue = Channel<InputTask>(Channel.UNLIMITED)
    private val pendingQueuedCount = AtomicInteger(0)
    private val executionLock = Any()
    private val executingDepth = AtomicInteger(0)

    val isExecutingTask: Boolean
        get() = executingDepth.get() > 0

    init {
        scope.launch {
            for (task in queue) {
                try {
                    synchronized(executionLock) {
                        executeTaskLocked(task)
                    }
                } catch (cancelError: CancellationException) {
                    if (!job.isActive) {
                        throw cancelError
                    }
                    Log.w("InputLogicHandler", "Input task cancelled while consumer active", cancelError)
                } finally {
                    pendingQueuedCount.decrementAndGet()
                }
            }
        }
    }

    fun enqueue(
        connectionOverride: InputConnection? = null,
        beginBatch: Boolean = false,
        notifyMain: (() -> Unit)? = null,
        onFinally: ((Boolean) -> Unit)? = null,
        block: (InputConnection) -> Unit,
    ): Boolean {
        val task = InputTask(connectionOverride, beginBatch, notifyMain, onFinally, block)
        if (isMainThread() && pendingQueuedCount.get() == 0) {
            synchronized(executionLock) {
                if (pendingQueuedCount.get() == 0) {
                    executeTaskLocked(task)
                    return true
                }
            }
        }

        pendingQueuedCount.incrementAndGet()
        val result = queue.trySend(task)
        if (result.isFailure) {
            pendingQueuedCount.decrementAndGet()
            onFinally?.invoke(false)
            return false
        }
        return true
    }

    private fun executeTaskLocked(task: InputTask) {
        val ic = task.connectionOverride ?: connectionProvider()
        if (ic == null) {
            task.onFinally?.invoke(false)
            return
        }
        var began = false
        var succeeded = false
        executingDepth.incrementAndGet()
        if (task.beginBatch) {
            began = ic.safeBeginBatch()
        }
        try {
            task.block(ic)
            succeeded = true
        } catch (cancelError: CancellationException) {
            if (!job.isActive) {
                throw cancelError
            }
            Log.w("InputLogicHandler", "Input operation threw CancellationException while active", cancelError)
        } catch (error: Exception) {
            Log.e("InputLogicHandler", "Failed to execute input operation", error)
        } finally {
            executingDepth.decrementAndGet()
            if (began) {
                ic.safeEndBatch()
            }
            runCatching { task.onFinally?.invoke(succeeded) }
            val notify = task.notifyMain
            if (succeeded && notify != null) {
                if (isMainThread()) {
                    notify.invoke()
                } else {
                    postToMain(notify)
                }
            }
        }
    }

    private fun InputConnection.safeBeginBatch(): Boolean {
        return runCatching { beginBatchEdit() }.getOrDefault(false)
    }

    private fun InputConnection.safeEndBatch() {
        runCatching { endBatchEdit() }
    }

    fun cancel() {
        queue.close()
        job.cancel()
    }
}
