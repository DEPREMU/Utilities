package com.package.name.keyboard.ui

import android.os.Handler
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import com.package.name.keyboard.CustomKeyboard
import com.package.name.keyboard.state.KeyboardDimensions
import com.package.name.keyboard.state.KeyboardRuntimeSettings
import kotlin.math.abs

internal class KeyboardTouchController(
    private val uiHandler: Handler,
    private val themeManager: KeyboardThemeManager,
    private val layoutManager: KeyboardLayout,
    private val getDimensions: () -> KeyboardDimensions,
    private val getSettings: () -> KeyboardRuntimeSettings,
    private val getInputConnection: () -> InputConnection?,
    private val getCapsMode: () -> CustomKeyboard.CapsMode,
    private val isSelectionActive: () -> Boolean,
    private val getDisplayWidthPx: () -> Int,
    private val onDeleteChar: () -> Unit,
    private val onDeleteWord: () -> Unit,
    private val onCommitKeyWithCaps: (String) -> Unit,
    private val onSetKeyPressedState: (View, Boolean) -> Unit,
) {
    private var isBackspaceRepeating: Boolean = false
    private var backspaceIntervalMs: Long = 260L

    private val activeCancelables = mutableListOf<() -> Unit>()

    private val backspaceRepeatTickRunnable = object : Runnable {
        override fun run() {
            if (!isBackspaceRepeating) return
            onDeleteWord()
            val settings = getSettings()
            backspaceIntervalMs = (backspaceIntervalMs - settings.backspaceAccelerationMs)
                .coerceAtLeast(settings.backspaceMinIntervalMs)
            uiHandler.postDelayed(this, backspaceIntervalMs)
        }
    }

    fun createTouchListener(key: String, lower: String): View.OnTouchListener {
        return when (lower) {
            "space" -> SpaceTouchListener().also { registerCancelable { it.cancel() } }
            "backspace" -> BackspaceTouchListener().also { registerCancelable { it.cancel() } }
            "caps" -> ShiftTouchListener()
            else -> StandardKeyTouchListener(key, lower).also { registerCancelable { it.cancel() } }
        }
    }

    fun startBackspaceRepeat() {
        stopBackspaceRepeat()
        backspaceIntervalMs = getSettings().backspaceInitialIntervalMs
        isBackspaceRepeating = true
        onDeleteWord()
        uiHandler.postDelayed(backspaceRepeatTickRunnable, backspaceIntervalMs)
    }

    fun stopBackspaceRepeat() {
        isBackspaceRepeating = false
        uiHandler.removeCallbacks(backspaceRepeatTickRunnable)
    }

    fun cancelAll() {
        stopBackspaceRepeat()
        activeCancelables.forEach { it.invoke() }
        layoutManager.dismissKeyPreview()
        layoutManager.dismissAccentPopup()
    }

    fun clearRegistrations() {
        cancelAll()
        activeCancelables.clear()
    }

    private fun registerCancelable(cancelAction: () -> Unit) {
        if (activeCancelables.size >= MAX_REGISTERED_LISTENERS) {
            activeCancelables.clear()
        }
        activeCancelables.add(cancelAction)
    }

    private fun sendDpadKey(keyCode: Int, isSelection: Boolean = false) {
        val inputConnection = getInputConnection() ?: return
        val now = SystemClock.uptimeMillis()
        val metaState = if (isSelection) KeyEvent.META_SHIFT_ON else 0

        if (isSelection) {
            inputConnection.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0))
        }
        inputConnection.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, metaState))
        inputConnection.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0, metaState))
        if (isSelection) {
            inputConnection.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0))
        }
    }

    private fun sendDpadKeyWithShift(keyCode: Int) {
        val inputConnection = getInputConnection() ?: return
        val now = SystemClock.uptimeMillis()
        inputConnection.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, KeyEvent.META_SHIFT_ON))
        inputConnection.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0, KeyEvent.META_SHIFT_ON))
    }

    private inner class SpaceTouchListener : View.OnTouchListener {
        private var startX = 0f
        private var startY = 0f
        private var lastX = 0f
        private var lastY = 0f
        private var isLongPressTriggered = false
        private var isSwipeTriggered = false
        private var spaceAccumX = 0f
        private var spaceAccumY = 0f
        private var spaceCursorMode = false
        private var isSelectionMode = false
        private var isVirtualShiftActive = false
        private var currentView: View? = null

        private var isEdgeRepeating = false
        private var edgeRepeatKeyCode = 0
        private var edgeRepeatIsWordMode = false

        private val edgeRepeatRunnable = object : Runnable {
            override fun run() {
                if (!isEdgeRepeating) return
                if (isSelectionMode) {
                    val ic = getInputConnection()
                    val now = SystemClock.uptimeMillis()
                    if (!isVirtualShiftActive) {
                        ic?.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0))
                    }
                    val metaState = KeyEvent.META_SHIFT_ON or (if (edgeRepeatIsWordMode) KeyEvent.META_CTRL_ON else 0)
                    ic?.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, edgeRepeatKeyCode, 0, metaState))
                    ic?.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, edgeRepeatKeyCode, 0, metaState))
                    if (!isVirtualShiftActive) {
                        ic?.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0))
                    }
                } else {
                    sendDpadKey(edgeRepeatKeyCode)
                }
                uiHandler.postDelayed(this, getSettings().edgeRepeatIntervalMs)
            }
        }

        private val longPressRunnable = Runnable {
            isLongPressTriggered = true
            val view = currentView ?: return@Runnable
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            view.performLongClick()
        }

        fun cancel() {
            uiHandler.removeCallbacks(longPressRunnable)
            isEdgeRepeating = false
            uiHandler.removeCallbacks(edgeRepeatRunnable)
            if (isVirtualShiftActive) {
                val now = SystemClock.uptimeMillis()
                getInputConnection()?.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0))
                isVirtualShiftActive = false
            }
            currentView?.let { onSetKeyPressedState(it, false) }
            currentView = null
        }

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            currentView = v
            val dims = getDimensions()
            val settings = getSettings()
            val screenWidth = getDisplayWidthPx()

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    lastX = event.x
                    lastY = event.y
                    isLongPressTriggered = false
                    isSwipeTriggered = false
                    spaceAccumX = 0f
                    spaceAccumY = 0f
                    spaceCursorMode = false
                    isSelectionMode = false
                    isVirtualShiftActive = false
                    onSetKeyPressedState(v, true)
                    uiHandler.postDelayed(longPressRunnable, settings.longPressDelayMs)
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (isLongPressTriggered) return true
                    if (!themeManager.isGestureTypingEnabled) {
                        if (abs(event.x - startX) > dims.touchSlopPx || abs(event.y - startY) > dims.touchSlopPx) {
                            uiHandler.removeCallbacks(longPressRunnable)
                        }
                        return true
                    }

                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    lastX = event.x
                    lastY = event.y
                    val totalDx = event.x - startX
                    val totalDy = event.y - startY

                    if (!spaceCursorMode &&
                        (abs(totalDx) >= dims.spaceSwipeStartThresholdPx || abs(totalDy) >= dims.spaceSwipeStartThresholdPx)
                    ) {
                        spaceCursorMode = true
                        uiHandler.removeCallbacks(longPressRunnable)
                        isSwipeTriggered = true
                        val ic = getInputConnection()
                        val extracted = ic?.getExtractedText(ExtractedTextRequest(), 0)
                        isSelectionMode = isSelectionActive() ||
                            !ic?.getSelectedText(0).isNullOrEmpty() ||
                            (extracted != null && extracted.selectionStart != extracted.selectionEnd)
                    }

                    if (spaceCursorMode) {
                        val isShiftPressed = layoutManager.capsButtonRef?.isPressed == true
                        val isCapsLocked = getCapsMode() == CustomKeyboard.CapsMode.LOCK
                        val performSelection = isSelectionMode || isShiftPressed || isCapsLocked

                        if (performSelection && !isVirtualShiftActive) {
                            val now = SystemClock.uptimeMillis()
                            getInputConnection()?.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0))
                            isVirtualShiftActive = true
                        } else if (!performSelection && isVirtualShiftActive) {
                            val now = SystemClock.uptimeMillis()
                            getInputConnection()?.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0))
                            isVirtualShiftActive = false
                        }

                        val rawX = event.rawX
                        val rawY = event.rawY
                        val edgeThreshold = dims.spaceSwipeEdgeThresholdPx
                        var newEdgeKey = 0
                        if (rawX < edgeThreshold) {
                            newEdgeKey = KeyEvent.KEYCODE_DPAD_LEFT
                        } else if (rawX > screenWidth - edgeThreshold) {
                            newEdgeKey = KeyEvent.KEYCODE_DPAD_RIGHT
                        } else if (rawY < edgeThreshold) {
                            newEdgeKey = KeyEvent.KEYCODE_DPAD_UP
                        }

                        if (newEdgeKey != 0) {
                            if (!isEdgeRepeating || edgeRepeatKeyCode != newEdgeKey) {
                                edgeRepeatKeyCode = newEdgeKey
                                isEdgeRepeating = true
                                edgeRepeatIsWordMode = true
                                uiHandler.removeCallbacks(edgeRepeatRunnable)
                                uiHandler.post(edgeRepeatRunnable)
                            }
                        } else {
                            isEdgeRepeating = false
                            uiHandler.removeCallbacks(edgeRepeatRunnable)

                            spaceAccumX += dx
                            while (abs(spaceAccumX) >= dims.spaceSwipeStepPx && dims.spaceSwipeStepPx > 0f) {
                                val steps = (abs(spaceAccumX) / dims.spaceSwipeStepPx).toInt()
                                val direction = if (spaceAccumX > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                                repeat(steps) { sendDpadKey(direction, performSelection) }
                                spaceAccumX -= steps * dims.spaceSwipeStepPx * (if (spaceAccumX > 0) 1 else -1)
                            }

                            spaceAccumY += dy
                            while (abs(spaceAccumY) >= dims.spaceSwipeVerticalStepPx && dims.spaceSwipeVerticalStepPx > 0f) {
                                val steps = (abs(spaceAccumY) / dims.spaceSwipeVerticalStepPx).toInt()
                                val direction = if (spaceAccumY < 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
                                repeat(steps) { sendDpadKey(direction, performSelection) }
                                spaceAccumY -= steps * dims.spaceSwipeVerticalStepPx * (if (spaceAccumY > 0) 1 else -1)
                            }
                        }
                    }
                    return true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    uiHandler.removeCallbacks(longPressRunnable)
                    isEdgeRepeating = false
                    uiHandler.removeCallbacks(edgeRepeatRunnable)
                    onSetKeyPressedState(v, false)

                    if (isVirtualShiftActive) {
                        val now = SystemClock.uptimeMillis()
                        getInputConnection()?.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0))
                        isVirtualShiftActive = false
                    }

                    if (!isLongPressTriggered && !isSwipeTriggered) {
                        v.performClick()
                    }
                    return true
                }
            }
            return false
        }
    }

    private inner class BackspaceTouchListener : View.OnTouchListener {
        private var startX = 0f
        private var startY = 0f
        private var isSwipeTriggered = false
        private var isLongPressTriggered = false
        private var currentView: View? = null

        private val longPressRunnable = Runnable {
            isLongPressTriggered = true
            val view = currentView ?: return@Runnable
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            view.performLongClick()
        }

        private val swipeRepeatRunnable = Runnable {
            startBackspaceRepeat()
        }

        fun cancel() {
            uiHandler.removeCallbacks(longPressRunnable)
            uiHandler.removeCallbacks(swipeRepeatRunnable)
            stopBackspaceRepeat()
            currentView?.let { onSetKeyPressedState(it, false) }
            currentView = null
        }

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            currentView = v
            val dims = getDimensions()
            val settings = getSettings()

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    isSwipeTriggered = false
                    isLongPressTriggered = false
                    onSetKeyPressedState(v, true)
                    uiHandler.postDelayed(longPressRunnable, settings.longPressDelayMs)
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (isLongPressTriggered || isSwipeTriggered) return true

                    val totalDx = event.x - startX
                    val totalDy = event.y - startY

                    if (!themeManager.isGestureTypingEnabled || !themeManager.isBackspaceSwipeEnabled) {
                        if (abs(totalDx) > dims.touchSlopPx || abs(totalDy) > dims.touchSlopPx) {
                            uiHandler.removeCallbacks(longPressRunnable)
                        }
                        return true
                    }

                    if (totalDx < -dims.backspaceSwipeThresholdPx && abs(totalDx) > abs(totalDy)) {
                        isSwipeTriggered = true
                        uiHandler.removeCallbacks(longPressRunnable)
                        if (themeManager.isDeleteWordEnabled && themeManager.isBackspaceSwipeEnabled) {
                            onDeleteWord()
                        } else {
                            onDeleteChar()
                        }
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        uiHandler.postDelayed(swipeRepeatRunnable, settings.longPressDelayMs)
                        return true
                    }

                    if (abs(totalDx) > dims.touchSlopPx || abs(totalDy) > dims.touchSlopPx) {
                        uiHandler.removeCallbacks(longPressRunnable)
                    }
                    return true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    uiHandler.removeCallbacks(longPressRunnable)
                    uiHandler.removeCallbacks(swipeRepeatRunnable)
                    onSetKeyPressedState(v, false)
                    stopBackspaceRepeat()

                    if (!isSwipeTriggered && !isLongPressTriggered) {
                        v.performClick()
                    }
                    return true
                }
            }
            return false
        }
    }

    private inner class ShiftTouchListener : View.OnTouchListener {
        private var startX = 0f
        private var startY = 0f
        private var lastX = 0f
        private var lastY = 0f
        private var isSwipeTriggered = false
        private var accumX = 0f
        private var accumY = 0f

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            val dims = getDimensions()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    lastX = event.x
                    lastY = event.y
                    isSwipeTriggered = false
                    accumX = 0f
                    accumY = 0f
                    onSetKeyPressedState(v, true)
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    lastX = event.x
                    lastY = event.y
                    val totalDx = event.x - startX
                    val totalDy = event.y - startY

                    if (!isSwipeTriggered &&
                        (abs(totalDx) >= dims.spaceSwipeStartThresholdPx || abs(totalDy) >= dims.spaceSwipeStartThresholdPx)
                    ) {
                        isSwipeTriggered = true
                    }

                    if (isSwipeTriggered && dims.spaceSwipeStepPx > 0f) {
                        accumX += dx
                        accumY += dy
                        while (accumX >= dims.spaceSwipeStepPx) {
                            sendDpadKeyWithShift(KeyEvent.KEYCODE_DPAD_RIGHT)
                            accumX -= dims.spaceSwipeStepPx
                        }
                        while (accumX <= -dims.spaceSwipeStepPx) {
                            sendDpadKeyWithShift(KeyEvent.KEYCODE_DPAD_LEFT)
                            accumX += dims.spaceSwipeStepPx
                        }
                        while (accumY >= dims.spaceSwipeStepPx) {
                            sendDpadKeyWithShift(KeyEvent.KEYCODE_DPAD_DOWN)
                            accumY -= dims.spaceSwipeStepPx
                        }
                        while (accumY <= -dims.spaceSwipeStepPx) {
                            sendDpadKeyWithShift(KeyEvent.KEYCODE_DPAD_UP)
                            accumY += dims.spaceSwipeStepPx
                        }
                    }
                    return true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    onSetKeyPressedState(v, false)
                    if (!isSwipeTriggered) {
                        v.performClick()
                    }
                    return true
                }
            }
            return false
        }
    }

    private inner class StandardKeyTouchListener(
        private val label: String,
        private val lower: String,
    ) : View.OnTouchListener {
        private var startX = 0f
        private var startY = 0f
        private var isLongPressTriggered = false
        private var isSwipeTriggered = false
        private var currentView: View? = null
        private var isAccentSelectionMode = false
        private var hasExceededSlop = false

        private val longPressRunnable = Runnable {
            isLongPressTriggered = true
            layoutManager.dismissKeyPreview()
            val view = currentView ?: return@Runnable
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)

            val hints = CustomKeyboard.topRowMap[lower]
            if (!hints.isNullOrEmpty()) {
                isAccentSelectionMode = true
                layoutManager.showAccentPopup(view, hints, getCapsMode())
            } else {
                view.performLongClick()
            }
        }

        fun cancel() {
            uiHandler.removeCallbacks(longPressRunnable)
            isAccentSelectionMode = false
            currentView?.let { onSetKeyPressedState(it, false) }
            currentView = null
        }

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            currentView = v
            val dims = getDimensions()
            val settings = getSettings()

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    isLongPressTriggered = false
                    isSwipeTriggered = false
                    isAccentSelectionMode = false
                    hasExceededSlop = false
                    onSetKeyPressedState(v, true)

                    if (label.length == 1) {
                        layoutManager.showKeyPreview(v, label)
                    }
                    uiHandler.postDelayed(longPressRunnable, settings.longPressDelayMs)
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (isAccentSelectionMode) {
                        layoutManager.handleAccentSelection(event)
                        return true
                    }
                    if (isLongPressTriggered) return true

                    val totalDx = event.x - startX
                    val totalDy = event.y - startY

                    if (!isSwipeTriggered && totalDy < -dims.accentSwipeThresholdPx) {
                        val hints = CustomKeyboard.topRowMap[lower]
                        if (!hints.isNullOrEmpty()) {
                            var selectedIndex = 0
                            if (hints.size > 1) {
                                if (totalDx < -dims.accentSwipeThresholdPx) {
                                    selectedIndex = 1
                                } else if (totalDx > dims.accentSwipeThresholdPx) {
                                    selectedIndex = if (hints.size > 2) 2 else 0
                                }
                            }
                            if (selectedIndex in hints.indices) {
                                val charToCommit = hints[selectedIndex]
                                layoutManager.showKeyPreview(v, charToCommit)
                                isSwipeTriggered = true
                                uiHandler.removeCallbacks(longPressRunnable)
                                onCommitKeyWithCaps(charToCommit)
                                onSetKeyPressedState(v, false)
                                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                return true
                            }
                        }
                    }

                    if (!hasExceededSlop && (abs(totalDx) > dims.touchSlopPx || abs(totalDy) > dims.touchSlopPx)) {
                        hasExceededSlop = true
                        uiHandler.removeCallbacks(longPressRunnable)
                        layoutManager.dismissKeyPreview()
                    }
                    return true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    uiHandler.removeCallbacks(longPressRunnable)
                    onSetKeyPressedState(v, false)
                    layoutManager.dismissKeyPreview()

                    if (isAccentSelectionMode) {
                        layoutManager.commitAccentSelection()
                        layoutManager.dismissAccentPopup()
                        isAccentSelectionMode = false
                        return true
                    }

                    if (!isLongPressTriggered && !isSwipeTriggered) {
                        v.performClick()
                    }
                    return true
                }
            }
            return false
        }
    }

    private companion object {
        private const val MAX_REGISTERED_LISTENERS = 128
    }
}
