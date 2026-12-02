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
import com.package.name.keyboard.models.GutterAction
import com.package.name.keyboard.models.GutterActionHitbox
import com.package.name.keyboard.models.KeyHitbox
import com.package.name.keyboard.models.KeyRole
import com.package.name.keyboard.models.KeyboardHitboxGrid
import com.package.name.keyboard.models.TrajectoryPoint
import com.package.name.keyboard.state.KeyboardDimensions
import com.package.name.keyboard.state.KeyboardRuntimeSettings
import kotlin.math.abs
import kotlin.math.hypot

internal class KeyboardTouchController(
    private val uiHandler: Handler,
    private val themeManager: KeyboardThemeManager,
    private val layoutManager: KeyboardLayout,
    private val getDimensions: () -> KeyboardDimensions,
    private val getSettings: () -> KeyboardRuntimeSettings,
    private val getInputConnection: () -> InputConnection?,
    private val getCapsMode: () -> CustomKeyboard.CapsMode,
    private val isSelectionActive: () -> Boolean,
    private val isPrivateMode: () -> Boolean,
    private val getDisplayWidthPx: () -> Int,
    private val onDeleteChar: () -> Unit,
    private val onDeleteWord: () -> Unit,
    private val onCommitKeyWithCaps: (String) -> Unit,
    private val onSurfaceKeyPress: (KeyHitbox) -> Unit,
    private val onSurfaceKeyLongPress: (KeyHitbox) -> Boolean,
    private val onGutterAction: (GutterAction) -> Unit,
    private val onGlideCompleted: (List<TrajectoryPoint>, KeyboardHitboxGrid) -> Unit = { _, _ -> },
) {
    private var isBackspaceRepeating: Boolean = false
    private var backspaceIntervalMs: Long = 260L

    private val activePointers = LinkedHashMap<Int, PointerSession>(4)
    private var pendingGutterHit: GutterActionHitbox? = null
    private var pendingGutterPointerId: Int = -1
    private val surfaceLocationOnScreen = IntArray(2)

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

    internal fun isShiftPointerHeld(): Boolean {
        return activePointers.values.any { it.key.lowerKey == "caps" }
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
        pendingGutterHit = null
        pendingGutterPointerId = -1
        val sessions = activePointers.values.toList()
        activePointers.clear()
        sessions.forEach { it.cancel() }
        layoutManager.setSurfacePressedKey(null, null)
        layoutManager.updateGlideTrail(emptyList())
        layoutManager.dismissKeyPreview()
        layoutManager.dismissAccentPopup()
    }

    fun clearRegistrations() {
        cancelAll()
    }

    fun handleSurfaceTouch(
        surfaceView: View,
        event: MotionEvent,
        grid: KeyboardHitboxGrid,
    ): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val actionIndex = event.actionIndex
                val pointerId = event.getPointerId(actionIndex)
                val x = event.getX(actionIndex)
                val y = event.getY(actionIndex)

                val gutterHit = grid.hitTestGutter(x, y)
                if (gutterHit != null) {
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        pendingGutterHit = gutterHit
                        pendingGutterPointerId = pointerId
                    }
                    return true
                }

                val key = grid.hitTestKey(x, y) ?: return false
                val session = PointerSession(
                    pointerId = pointerId,
                    key = key,
                    surfaceView = surfaceView,
                    startX = x,
                    startY = y,
                    lastX = x,
                    lastY = y,
                )
                activePointers[pointerId] = session
                session.onDown()
                updateHighlightedKey()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val gutterHit = pendingGutterHit
                if (gutterHit != null) {
                    val idx = event.findPointerIndex(pendingGutterPointerId)
                    if (idx >= 0 && !gutterHit.bounds.contains(event.getX(idx), event.getY(idx))) {
                        pendingGutterHit = null
                        pendingGutterPointerId = -1
                    }
                    return true
                }

                surfaceView.getLocationOnScreen(surfaceLocationOnScreen)
                val deltaX = if (event.pointerCount > 0) event.rawX - event.getX(0) else 0f
                val deltaY = if (event.pointerCount > 0) event.rawY - event.getY(0) else 0f
                val screenOffsetX = if (deltaX != 0f) deltaX else surfaceLocationOnScreen[0].toFloat()
                val screenOffsetY = if (deltaY != 0f) deltaY else surfaceLocationOnScreen[1].toFloat()

                var handled = false
                for (i in 0 until event.pointerCount) {
                    val pointerId = event.getPointerId(i)
                    val session = activePointers[pointerId] ?: continue
                    val pointerX = event.getX(i)
                    val pointerY = event.getY(i)
                    session.onMove(
                        x = pointerX,
                        y = pointerY,
                        rawX = pointerX + screenOffsetX,
                        rawY = pointerY + screenOffsetY,
                        screenOffsetX = screenOffsetX,
                        screenOffsetY = screenOffsetY,
                        fullEvent = event,
                        grid = grid,
                    )
                    handled = true
                }
                return handled
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val actionIndex = event.actionIndex
                val pointerId = event.getPointerId(actionIndex)

                val gutterHit = pendingGutterHit
                if (gutterHit != null && pointerId == pendingGutterPointerId) {
                    val x = event.getX(actionIndex)
                    val y = event.getY(actionIndex)
                    pendingGutterHit = null
                    pendingGutterPointerId = -1
                    if (gutterHit.bounds.contains(x, y)) {
                        surfaceView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onGutterAction(gutterHit.action)
                    }
                    return true
                }

                val session = activePointers.remove(pointerId) ?: return false
                val isCapsRelease = session.key.lowerKey == "caps"
                session.onUp(event.getX(actionIndex), event.getY(actionIndex), grid)
                if (isCapsRelease) {
                    activePointers.values
                        .filter { it.key.lowerKey == "space" }
                        .forEach { it.onExternalShiftReleased() }
                }
                updateHighlightedKey()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                cancelAll()
                return true
            }
        }
        return false
    }

    private fun updateHighlightedKey() {
        val lastSession = activePointers.values.lastOrNull()
        if (lastSession == null) {
            layoutManager.setSurfacePressedKey(null, null)
        } else {
            layoutManager.setSurfacePressedKey(lastSession.key.lowerKey, lastSession.key.bounds)
        }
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

    private inner class PointerSession(
        @Suppress("unused") val pointerId: Int,
        val key: KeyHitbox,
        private val surfaceView: View,
        private val startX: Float,
        private val startY: Float,
        private var lastX: Float,
        private var lastY: Float,
    ) {
        private var isLongPressTriggered = false
        private var isSwipeTriggered = false
        private var isAccentSelectionMode = false
        private var pendingAccentChar: String? = null
        private var hasExceededSlop = false
        private var isGlideMode = false
        private val glidePoints = ArrayList<TrajectoryPoint>(32)
        private val glideVisitedLetters = LinkedHashSet<String>().apply {
            if (key.role == KeyRole.LETTER) add(key.lowerKey)
        }

        private var spaceAccumX = 0f
        private var spaceAccumY = 0f
        private var spaceCursorMode = false
        private var isSelectionMode = false
        private var isVirtualShiftActive = false
        private var isEdgeRepeating = false
        private var edgeRepeatKeyCode = 0
        private var edgeRepeatIsWordMode = false

        private val edgeRepeatRunnable = object : Runnable {
            override fun run() {
                if (!isEdgeRepeating) return
                val performSelection = isSelectionMode || isShiftPointerHeld() || getCapsMode() == CustomKeyboard.CapsMode.LOCK
                updateVirtualShiftState(performSelection)

                val ic = getInputConnection()
                val now = SystemClock.uptimeMillis()
                val metaState = (if (performSelection) KeyEvent.META_SHIFT_ON else 0) or
                    (if (edgeRepeatIsWordMode) KeyEvent.META_CTRL_ON else 0)
                ic?.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, edgeRepeatKeyCode, 0, metaState))
                ic?.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, edgeRepeatKeyCode, 0, metaState))
                uiHandler.postDelayed(this, getSettings().edgeRepeatIntervalMs)
            }
        }

        private val swipeRepeatRunnable = Runnable {
            startBackspaceRepeat()
        }

        private val longPressRunnable = Runnable {
            isLongPressTriggered = true
            layoutManager.dismissKeyPreview()
            surfaceView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            when (key.lowerKey) {
                "space", "backspace" -> onSurfaceKeyLongPress(key)
                else -> {
                    val hints = key.hints
                    if (hints.isNotEmpty()) {
                        isAccentSelectionMode = true
                        layoutManager.showAccentPopupAt(key.bounds, hints, getCapsMode())
                    } else {
                        onSurfaceKeyLongPress(key)
                    }
                }
            }
        }

        fun onDown() {
            val settings = getSettings()
            when (key.lowerKey) {
                "space", "backspace" -> {
                    uiHandler.postDelayed(longPressRunnable, settings.longPressDelayMs)
                }
                "caps" -> Unit
                else -> {
                    if (key.role == KeyRole.LETTER || key.role == KeyRole.NUMBER || key.rawKey.length == 1) {
                        layoutManager.showKeyPreviewAt(key.bounds, key.displayLabel)
                    }
                    uiHandler.postDelayed(longPressRunnable, settings.longPressDelayMs)
                }
            }
        }

        fun onMove(
            x: Float,
            y: Float,
            rawX: Float,
            rawY: Float,
            screenOffsetX: Float,
            screenOffsetY: Float,
            fullEvent: MotionEvent,
            grid: KeyboardHitboxGrid,
        ) {
            when (key.lowerKey) {
                "space" -> onMoveSpace(x, y, rawX, rawY, screenOffsetX, screenOffsetY)
                "backspace" -> onMoveBackspace(x, y)
                "caps" -> onMoveShift(x, y)
                else -> onMoveStandard(x, y, fullEvent, grid)
            }
        }

        fun onUp(x: Float, y: Float, grid: KeyboardHitboxGrid) {
            lastX = x
            lastY = y
            uiHandler.removeCallbacks(longPressRunnable)
            uiHandler.removeCallbacks(swipeRepeatRunnable)
            isEdgeRepeating = false
            uiHandler.removeCallbacks(edgeRepeatRunnable)
            if (key.lowerKey == "backspace") {
                stopBackspaceRepeat()
            }
            if (key.lowerKey == "space") {
                updateVirtualShiftState(false)
            }
            layoutManager.dismissKeyPreview()

            if (isGlideMode) {
                val trajectorySnapshot = glidePoints.toList()
                glidePoints.clear()
                isGlideMode = false
                layoutManager.updateGlideTrail(emptyList())
                if (trajectorySnapshot.size >= 2) {
                    onGlideCompleted(trajectorySnapshot, grid)
                }
                return
            }
            glidePoints.clear()

            if (isAccentSelectionMode) {
                layoutManager.commitAccentSelection()
                layoutManager.dismissAccentPopup()
                isAccentSelectionMode = false
                return
            }

            if (!isLongPressTriggered && !isSwipeTriggered) {
                val dims = getDimensions()
                val accentToCommit = if (pendingAccentChar != null) {
                    val finalDx = lastX - startX
                    val finalDy = lastY - startY
                    if (finalDy < -dims.accentSwipeThresholdPx && abs(finalDy) >= abs(finalDx)) {
                        resolveUpwardAccentHint(finalDx, dims.accentSwipeThresholdPx) ?: pendingAccentChar
                    } else {
                        null
                    }
                } else {
                    null
                }
                pendingAccentChar = null
                if (accentToCommit != null) {
                    isSwipeTriggered = true
                    onCommitKeyWithCaps(accentToCommit)
                    layoutManager.setSurfacePressedKey(null, null)
                    surfaceView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                } else {
                    onSurfaceKeyPress(key)
                }
            }
            pendingAccentChar = null
        }

        fun cancel() {
            uiHandler.removeCallbacks(longPressRunnable)
            uiHandler.removeCallbacks(swipeRepeatRunnable)
            isEdgeRepeating = false
            uiHandler.removeCallbacks(edgeRepeatRunnable)
            isGlideMode = false
            pendingAccentChar = null
            glidePoints.clear()
            if (isVirtualShiftActive) {
                val now = SystemClock.uptimeMillis()
                getInputConnection()?.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0))
                isVirtualShiftActive = false
            }
            isAccentSelectionMode = false
        }

        fun onExternalShiftReleased() {
            if (!spaceCursorMode && !isEdgeRepeating) return
            val performSelection = isSelectionMode || isShiftPointerHeld() || getCapsMode() == CustomKeyboard.CapsMode.LOCK
            updateVirtualShiftState(performSelection)
        }

        private fun updateVirtualShiftState(performSelection: Boolean) {
            if (performSelection && !isVirtualShiftActive) {
                val now = SystemClock.uptimeMillis()
                getInputConnection()?.sendKeyEvent(
                    KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0),
                )
                isVirtualShiftActive = true
            } else if (!performSelection && isVirtualShiftActive) {
                val now = SystemClock.uptimeMillis()
                getInputConnection()?.sendKeyEvent(
                    KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0),
                )
                isVirtualShiftActive = false
            }
        }

        private fun onMoveSpace(
            x: Float,
            y: Float,
            rawX: Float,
            rawY: Float,
            screenOffsetX: Float,
            screenOffsetY: Float,
        ) {
            if (isLongPressTriggered) return
            val dims = getDimensions()
            val screenWidth = getDisplayWidthPx()
            if (!themeManager.isGestureTypingEnabled) {
                if (abs(x - startX) > dims.touchSlopPx || abs(y - startY) > dims.touchSlopPx) {
                    uiHandler.removeCallbacks(longPressRunnable)
                }
                return
            }

            val dx = x - lastX
            val dy = y - lastY
            lastX = x
            lastY = y
            val totalDx = x - startX
            val totalDy = y - startY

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

            if (!spaceCursorMode) return

            val performSelection = isSelectionMode || isShiftPointerHeld() || getCapsMode() == CustomKeyboard.CapsMode.LOCK
            updateVirtualShiftState(performSelection)

            val edgeThreshold = dims.spaceSwipeEdgeThresholdPx
            val floatingRect = layoutManager.floatingController
                ?.takeIf { it.isFloatingEnabled }
                ?.getTouchableRegionRect()
            val leftEdge = floatingRect?.left?.toFloat() ?: screenOffsetX
            val rightEdge = floatingRect?.right?.toFloat()
                ?: (screenOffsetX + (surfaceView.width.takeIf { it > 0 } ?: screenWidth).toFloat())
            val topEdge = floatingRect?.top?.toFloat() ?: screenOffsetY

            var newEdgeKey = 0
            if (rawX < leftEdge + edgeThreshold) {
                newEdgeKey = KeyEvent.KEYCODE_DPAD_LEFT
            } else if (rawX > rightEdge - edgeThreshold) {
                newEdgeKey = KeyEvent.KEYCODE_DPAD_RIGHT
            } else if (rawY < topEdge + edgeThreshold) {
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
                return
            }

            isEdgeRepeating = false
            uiHandler.removeCallbacks(edgeRepeatRunnable)

            spaceAccumX += dx
            while (abs(spaceAccumX) >= dims.spaceSwipeStepPx && dims.spaceSwipeStepPx > 0f) {
                val steps = (abs(spaceAccumX) / dims.spaceSwipeStepPx).toInt()
                val direction = if (spaceAccumX > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                repeat(steps) {
                    if (performSelection) sendDpadKeyWithShift(direction) else sendDpadKey(direction, false)
                }
                spaceAccumX -= steps * dims.spaceSwipeStepPx * (if (spaceAccumX > 0) 1 else -1)
            }

            spaceAccumY += dy
            while (abs(spaceAccumY) >= dims.spaceSwipeVerticalStepPx && dims.spaceSwipeVerticalStepPx > 0f) {
                val steps = (abs(spaceAccumY) / dims.spaceSwipeVerticalStepPx).toInt()
                val direction = if (spaceAccumY < 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
                repeat(steps) {
                    if (performSelection) sendDpadKeyWithShift(direction) else sendDpadKey(direction, false)
                }
                spaceAccumY -= steps * dims.spaceSwipeVerticalStepPx * (if (spaceAccumY > 0) 1 else -1)
            }
        }

        private fun onMoveBackspace(x: Float, y: Float) {
            if (isLongPressTriggered || isSwipeTriggered) return
            val dims = getDimensions()
            val settings = getSettings()
            val totalDx = x - startX
            val totalDy = y - startY

            if (!themeManager.isGestureTypingEnabled || !themeManager.isBackspaceSwipeEnabled) {
                if (abs(totalDx) > dims.touchSlopPx || abs(totalDy) > dims.touchSlopPx) {
                    uiHandler.removeCallbacks(longPressRunnable)
                }
                return
            }

            if (totalDx < -dims.backspaceSwipeThresholdPx && abs(totalDx) > abs(totalDy)) {
                isSwipeTriggered = true
                uiHandler.removeCallbacks(longPressRunnable)
                if (themeManager.isDeleteWordEnabled && themeManager.isBackspaceSwipeEnabled) {
                    onDeleteWord()
                } else {
                    onDeleteChar()
                }
                surfaceView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                uiHandler.postDelayed(swipeRepeatRunnable, settings.longPressDelayMs)
                return
            }

            if (abs(totalDx) > dims.touchSlopPx || abs(totalDy) > dims.touchSlopPx) {
                uiHandler.removeCallbacks(longPressRunnable)
            }
        }

        private fun onMoveShift(x: Float, y: Float) {
            val dims = getDimensions()
            val dx = x - lastX
            val dy = y - lastY
            lastX = x
            lastY = y
            val totalDx = x - startX
            val totalDy = y - startY

            if (!isSwipeTriggered &&
                (abs(totalDx) >= dims.spaceSwipeStartThresholdPx || abs(totalDy) >= dims.spaceSwipeStartThresholdPx)
            ) {
                isSwipeTriggered = true
            }

            if (isSwipeTriggered && dims.spaceSwipeStepPx > 0f) {
                spaceAccumX += dx
                spaceAccumY += dy
                while (spaceAccumX >= dims.spaceSwipeStepPx) {
                    sendDpadKeyWithShift(KeyEvent.KEYCODE_DPAD_RIGHT)
                    spaceAccumX -= dims.spaceSwipeStepPx
                }
                while (spaceAccumX <= -dims.spaceSwipeStepPx) {
                    sendDpadKeyWithShift(KeyEvent.KEYCODE_DPAD_LEFT)
                    spaceAccumX += dims.spaceSwipeStepPx
                }
                while (spaceAccumY >= dims.spaceSwipeStepPx) {
                    sendDpadKeyWithShift(KeyEvent.KEYCODE_DPAD_DOWN)
                    spaceAccumY -= dims.spaceSwipeStepPx
                }
                while (spaceAccumY <= -dims.spaceSwipeStepPx) {
                    sendDpadKeyWithShift(KeyEvent.KEYCODE_DPAD_UP)
                    spaceAccumY += dims.spaceSwipeStepPx
                }
            }
        }

        private fun onMoveStandard(x: Float, y: Float, fullEvent: MotionEvent, grid: KeyboardHitboxGrid) {
            if (isAccentSelectionMode) {
                layoutManager.handleAccentSelection(fullEvent, pointerId)
                return
            }
            if (isLongPressTriggered) return
            lastX = x
            lastY = y

            if (isGlideMode) {
                glidePoints.add(TrajectoryPoint(x, y, fullEvent.eventTime))
                layoutManager.updateGlideTrail(glidePoints)
                return
            }

            val dims = getDimensions()
            val totalDx = x - startX
            val totalDy = y - startY

            if (!hasExceededSlop && (abs(totalDx) > dims.touchSlopPx || abs(totalDy) > dims.touchSlopPx)) {
                hasExceededSlop = true
                uiHandler.removeCallbacks(longPressRunnable)
                if (pendingAccentChar == null) {
                    layoutManager.dismissKeyPreview()
                }
            }

            if (hasExceededSlop &&
                !isSwipeTriggered &&
                key.role == KeyRole.LETTER &&
                activePointers.size == 1 &&
                themeManager.isGestureTypingEnabled &&
                !isPrivateMode()
            ) {
                val hit = grid.hitTestKey(x, y)
                if (hit != null && hit.role == KeyRole.LETTER) {
                    glideVisitedLetters.add(hit.lowerKey)
                    val elapsedMs = fullEvent.eventTime - fullEvent.downTime
                    val dist = hypot(totalDx, totalDy)
                    val minGlideDistance = key.bounds.width() * 1.65f
                    if (hit.lowerKey != key.lowerKey &&
                        (glideVisitedLetters.size >= 3 || (dist >= minGlideDistance && elapsedMs >= 35L))
                    ) {
                        isGlideMode = true
                        pendingAccentChar = null
                        uiHandler.removeCallbacks(longPressRunnable)
                        layoutManager.dismissKeyPreview()
                        glidePoints.clear()
                        glidePoints.add(TrajectoryPoint(startX, startY, fullEvent.downTime))
                        glidePoints.add(TrajectoryPoint(x, y, fullEvent.eventTime))
                        layoutManager.updateGlideTrail(glidePoints)
                        return
                    }
                }
            }

            if (!isSwipeTriggered &&
                totalDy < -dims.accentSwipeThresholdPx &&
                abs(totalDy) >= abs(totalDx) &&
                key.hints.isNotEmpty()
            ) {
                val nextPending = resolveUpwardAccentHint(totalDx, dims.accentSwipeThresholdPx)
                if (nextPending != null && nextPending != pendingAccentChar) {
                    pendingAccentChar = nextPending
                    layoutManager.showKeyPreviewAt(key.bounds, nextPending)
                } else if (nextPending != null) {
                    pendingAccentChar = nextPending
                }
                uiHandler.removeCallbacks(longPressRunnable)
            } else if (pendingAccentChar != null) {
                pendingAccentChar = null
                layoutManager.dismissKeyPreview()
            }
        }

        private fun resolveUpwardAccentHint(totalDx: Float, accentThresholdPx: Float): String? {
            val hints = key.hints
            if (hints.isEmpty()) return null
            var selectedIndex = 0
            if (hints.size > 1) {
                if (totalDx < -accentThresholdPx) {
                    selectedIndex = 1
                } else if (totalDx > accentThresholdPx) {
                    selectedIndex = if (hints.size > 2) 2 else 0
                }
            }
            return hints.getOrNull(selectedIndex)
        }
    }
}
