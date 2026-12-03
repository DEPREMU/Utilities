package com.package.name.tests

import android.app.Application
import android.graphics.RectF
import android.os.SystemClock
import android.text.InputType
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import com.package.name.keyboard.CustomKeyboard
import com.package.name.keyboard.models.KeyHitbox
import com.package.name.keyboard.models.KeyboardLayoutConfig
import com.package.name.keyboard.models.TrajectoryPoint
import com.package.name.keyboard.state.KeyboardCapsStateMachine
import com.package.name.keyboard.state.KeyboardDimensions
import com.package.name.keyboard.ui.KeyboardPopupController
import com.package.name.keyboard.ui.KeyboardThemeManager
import com.package.name.keyboard.ui.StylusHandwritingController
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TouchAndGestureTest {
    data class PointerStep(
        val action: Int,
        val x: Float,
        val y: Float,
        val rawX: Float = x,
        val rawY: Float = y,
        val advanceMs: Long = 0L,
    )

    private fun dispatchPointerSteps(
        target: View,
        downTime: Long,
        steps: List<PointerStep>,
    ) {
        var eventTime = downTime
        for (step in steps) {
            if (step.advanceMs > 0L) {
                ShadowLooper.idleMainLooper(step.advanceMs, TimeUnit.MILLISECONDS)
                eventTime += step.advanceMs
            }
            val event = MotionEvent.obtain(downTime, eventTime, step.action, step.x, step.y, 0)
            event.setLocation(step.rawX, step.rawY)
            target.dispatchTouchEvent(event)
            event.recycle()
        }
    }

    private fun obtainMultiPointerEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        pointerIds: IntArray,
        coords: Array<Pair<Float, Float>>,
    ): MotionEvent {
        val props = Array(pointerIds.size) { index ->
            MotionEvent.PointerProperties().apply {
                id = pointerIds[index]
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val pointerCoords = Array(pointerIds.size) { index ->
            MotionEvent.PointerCoords().apply {
                x = coords[index].first
                y = coords[index].second
                pressure = 1f
                size = 1f
            }
        }
        return MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            pointerIds.size,
            props,
            pointerCoords,
            0,
            0,
            1f,
            1f,
            0,
            0,
            0,
            0,
        )
    }

    private fun findSurfaceAndKey(keyboard: CustomKeyboard, lower: String): Pair<View, KeyHitbox> {
        val layout = keyboard.getLayoutManagerForTesting()
        val surface = layout.keyboardSurfaceView!!
        val key = layout.currentHitboxGrid()!!.findKey(lower)!!
        return surface to key
    }

    private fun tapSurfaceKey(surface: View, key: KeyHitbox) {
        val t0 = SystemClock.uptimeMillis()
        dispatchPointerSteps(
            surface,
            t0,
            listOf(
                PointerStep(MotionEvent.ACTION_DOWN, key.centerX, key.centerY),
                PointerStep(MotionEvent.ACTION_UP, key.centerX, key.centerY, advanceMs = 20L),
            ),
        )
    }

    private fun createStartedKeyboard(initialText: String = ""): Pair<CustomKeyboard, FakeInputConnection> {
        val controller = Robolectric.buildService(CustomKeyboard::class.java).create()
        val keyboard = controller.get()
        keyboard.onCreateInputView()
        val ic = FakeInputConnection(initialText)
        keyboard.inputConnectionOverrideForTesting = ic
        keyboard.onStartInputView(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, restarting = false)
        ShadowLooper.idleMainLooper()
        return keyboard to ic
    }

    @Test
    fun fastRolloverCommitsInPressOrderWithoutLongPressOrStuckPopups() {
        val (keyboard, ic) = createStartedKeyboard("hello ")
        try {
            val (surface, keyA) = findSurfaceAndKey(keyboard, "a")
            val (_, keyB) = findSurfaceAndKey(keyboard, "b")
            val t0 = SystemClock.uptimeMillis()

            val downA = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, keyA.centerX, keyA.centerY, 0)
            surface.dispatchTouchEvent(downA)
            downA.recycle()

            ShadowLooper.idleMainLooper(45L, TimeUnit.MILLISECONDS)
            val downAB = obtainMultiPointerEvent(
                t0,
                t0 + 45L,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                intArrayOf(0, 1),
                arrayOf(keyA.centerX to keyA.centerY, keyB.centerX to keyB.centerY),
            )
            surface.dispatchTouchEvent(downAB)
            downAB.recycle()

            ShadowLooper.idleMainLooper(35L, TimeUnit.MILLISECONDS)
            val upA = obtainMultiPointerEvent(
                t0,
                t0 + 80L,
                MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                intArrayOf(0, 1),
                arrayOf(keyA.centerX to keyA.centerY, keyB.centerX to keyB.centerY),
            )
            surface.dispatchTouchEvent(upA)
            upA.recycle()

            ShadowLooper.idleMainLooper(40L, TimeUnit.MILLISECONDS)
            val upB = obtainMultiPointerEvent(
                t0 + 45L,
                t0 + 120L,
                MotionEvent.ACTION_UP,
                intArrayOf(1),
                arrayOf(keyB.centerX to keyB.centerY),
            )
            surface.dispatchTouchEvent(upB)
            upB.recycle()

            ShadowLooper.idleMainLooper(500L, TimeUnit.MILLISECONDS)

            assertEquals("hello ab", ic.currentText())
            assertFalse(keyboard.getPopupControllerForTesting().isKeyPreviewShowing())
            assertFalse(keyboard.getPopupControllerForTesting().isAccentPopupShowing())
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    fun diagonalFastTapCommitsBaseKeyWhileVerticalUpwardSwipeCommitsSecondaryGlyph() {
        val (keyboard, ic) = createStartedKeyboard("hello ")
        try {
            val (surface, keyE) = findSurfaceAndKey(keyboard, "e")
            val density = keyboard.resources.displayMetrics.density
            val accentThresholdPx = 20f * density
            val t0 = SystemClock.uptimeMillis()

            dispatchPointerSteps(
                surface,
                t0,
                listOf(
                    PointerStep(MotionEvent.ACTION_DOWN, keyE.centerX, keyE.centerY),
                    PointerStep(
                        MotionEvent.ACTION_MOVE,
                        keyE.centerX + accentThresholdPx * 2.0f,
                        keyE.centerY - accentThresholdPx * 1.1f,
                        advanceMs = 20L,
                    ),
                    PointerStep(
                        MotionEvent.ACTION_UP,
                        keyE.centerX + accentThresholdPx * 2.0f,
                        keyE.centerY - accentThresholdPx * 1.1f,
                        advanceMs = 20L,
                    ),
                ),
            )
            assertEquals("hello e", ic.currentText())

            val t1 = SystemClock.uptimeMillis()
            dispatchPointerSteps(
                surface,
                t1,
                listOf(
                    PointerStep(MotionEvent.ACTION_DOWN, keyE.centerX, keyE.centerY),
                    PointerStep(MotionEvent.ACTION_MOVE, keyE.centerX + 5f, keyE.centerY - 5f, advanceMs = 20L),
                    PointerStep(MotionEvent.ACTION_UP, keyE.centerX + 5f, keyE.centerY - 5f, advanceMs = 20L),
                ),
            )
            assertEquals("hello ee", ic.currentText())

            val expectedTopGlyph = KeyboardLayoutConfig.defaultTopRowMap.getValue("e").first()
            val t2 = SystemClock.uptimeMillis()
            dispatchPointerSteps(
                surface,
                t2,
                listOf(
                    PointerStep(MotionEvent.ACTION_DOWN, keyE.centerX, keyE.centerY),
                    PointerStep(
                        MotionEvent.ACTION_MOVE,
                        keyE.centerX + 2f,
                        keyE.centerY - accentThresholdPx - 10f,
                        advanceMs = 20L,
                    ),
                    PointerStep(
                        MotionEvent.ACTION_UP,
                        keyE.centerX + 2f,
                        keyE.centerY - accentThresholdPx - 10f,
                        advanceMs = 20L,
                    ),
                ),
            )
            assertEquals("hello ee$expectedTopGlyph", ic.currentText())
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    fun backspaceDisambiguatesTripleTapAcceleratingHoldAndSwipeLeftWordDeletion() {
        val (keyboard, ic) = createStartedKeyboard("one two three four")
        try {
            val (surface, backspace) = findSurfaceAndKey(keyboard, "backspace")

            repeat(3) { idx ->
                tapSurfaceKey(surface, backspace)
                if (idx < 2) {
                    ShadowLooper.idleMainLooper(60L, TimeUnit.MILLISECONDS)
                }
            }
            ShadowLooper.idleMainLooper()
            assertEquals("one two three ", ic.currentText())

            ic.setTextAndSelection("alpha beta gamma")
            val density = keyboard.resources.displayMetrics.density
            val swipePx = 36f * density + 20f
            val swipeStart = SystemClock.uptimeMillis()
            dispatchPointerSteps(
                surface,
                swipeStart,
                listOf(
                    PointerStep(MotionEvent.ACTION_DOWN, backspace.centerX, backspace.centerY),
                    PointerStep(MotionEvent.ACTION_MOVE, backspace.centerX - swipePx, backspace.centerY, advanceMs = 30L),
                    PointerStep(MotionEvent.ACTION_UP, backspace.centerX - swipePx, backspace.centerY, advanceMs = 30L),
                ),
            )
            ShadowLooper.idleMainLooper()
            assertEquals("alpha beta ", ic.currentText())

            ic.setTextAndSelection("w1 w2 w3 w4 w5")
            val holdStart = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(holdStart, holdStart, MotionEvent.ACTION_DOWN, backspace.centerX, backspace.centerY, 0)
            surface.dispatchTouchEvent(down)
            down.recycle()

            ShadowLooper.idleMainLooper(1200L, TimeUnit.MILLISECONDS)

            val up = MotionEvent.obtain(holdStart, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, backspace.centerX, backspace.centerY, 0)
            surface.dispatchTouchEvent(up)
            up.recycle()
            ShadowLooper.idleMainLooper()

            assertTrue(
                "Accelerating hold repeat must delete multiple words cleanly",
                ic.currentText().length < "w1 w2 w3 w4 w5".length - 5,
            )
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    fun spacebarEdgeHoldWithShiftSelectionMaintainsBalancedShiftEventsAcrossBothReleaseOrders() {
        val touchController = { kb: CustomKeyboard -> kb.getTouchControllerForTesting() }

        run {
            val (keyboard, ic) = createStartedKeyboard("hello world test")
            try {
                val (surface, shift) = findSurfaceAndKey(keyboard, "caps")
                val (_, space) = findSurfaceAndKey(keyboard, "space")
                val t0 = SystemClock.uptimeMillis()

                val shiftDown = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, shift.centerX, shift.centerY, 0)
                surface.dispatchTouchEvent(shiftDown)
                shiftDown.recycle()
                assertTrue(touchController(keyboard).isShiftPointerHeld())

                val spaceDown = obtainMultiPointerEvent(
                    t0,
                    t0 + 10L,
                    MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    intArrayOf(0, 1),
                    arrayOf(shift.centerX to shift.centerY, space.centerX to space.centerY),
                )
                surface.dispatchTouchEvent(spaceDown)
                spaceDown.recycle()

                val moveEdge = obtainMultiPointerEvent(
                    t0,
                    t0 + 30L,
                    MotionEvent.ACTION_MOVE,
                    intArrayOf(0, 1),
                    arrayOf(shift.centerX to shift.centerY, 2f to space.centerY),
                )
                surface.dispatchTouchEvent(moveEdge)
                moveEdge.recycle()

                ShadowLooper.idleMainLooper(220L, TimeUnit.MILLISECONDS)

                val shiftUp = obtainMultiPointerEvent(
                    t0,
                    SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    intArrayOf(0, 1),
                    arrayOf(shift.centerX to shift.centerY, 2f to space.centerY),
                )
                surface.dispatchTouchEvent(shiftUp)
                shiftUp.recycle()
                assertFalse(touchController(keyboard).isShiftPointerHeld())

                val shiftDownCountBeforeSpaceUp = ic.sentKeyEvents.count {
                    it.keyCode == KeyEvent.KEYCODE_SHIFT_LEFT && it.action == KeyEvent.ACTION_DOWN
                }
                val shiftUpCountBeforeSpaceUp = ic.sentKeyEvents.count {
                    it.keyCode == KeyEvent.KEYCODE_SHIFT_LEFT && it.action == KeyEvent.ACTION_UP
                }
                assertEquals(1, shiftDownCountBeforeSpaceUp)
                assertEquals(1, shiftUpCountBeforeSpaceUp)

                val spaceUp = obtainMultiPointerEvent(
                    t0,
                    SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_UP,
                    intArrayOf(1),
                    arrayOf(2f to space.centerY),
                )
                surface.dispatchTouchEvent(spaceUp)
                spaceUp.recycle()

                val finalShiftDown = ic.sentKeyEvents.count {
                    it.keyCode == KeyEvent.KEYCODE_SHIFT_LEFT && it.action == KeyEvent.ACTION_DOWN
                }
                val finalShiftUp = ic.sentKeyEvents.count {
                    it.keyCode == KeyEvent.KEYCODE_SHIFT_LEFT && it.action == KeyEvent.ACTION_UP
                }
                assertEquals(1, finalShiftDown)
                assertEquals(1, finalShiftUp)
                assertTrue(
                    ic.sentKeyEvents.any {
                        it.keyCode == KeyEvent.KEYCODE_DPAD_LEFT &&
                            (it.metaState and KeyEvent.META_SHIFT_ON) != 0
                    },
                )
            } finally {
                keyboard.onDestroy()
            }
        }

        run {
            val (keyboard, ic) = createStartedKeyboard("hello world test")
            try {
                val (surface, shift) = findSurfaceAndKey(keyboard, "caps")
                val (_, space) = findSurfaceAndKey(keyboard, "space")
                val t0 = SystemClock.uptimeMillis()

                val shiftDown = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, shift.centerX, shift.centerY, 0)
                surface.dispatchTouchEvent(shiftDown)
                shiftDown.recycle()

                val spaceDown = obtainMultiPointerEvent(
                    t0,
                    t0 + 10L,
                    MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    intArrayOf(0, 1),
                    arrayOf(shift.centerX to shift.centerY, space.centerX to space.centerY),
                )
                surface.dispatchTouchEvent(spaceDown)
                spaceDown.recycle()

                val moveEdge = obtainMultiPointerEvent(
                    t0,
                    t0 + 30L,
                    MotionEvent.ACTION_MOVE,
                    intArrayOf(0, 1),
                    arrayOf(shift.centerX to shift.centerY, 2f to space.centerY),
                )
                surface.dispatchTouchEvent(moveEdge)
                moveEdge.recycle()

                ShadowLooper.idleMainLooper(220L, TimeUnit.MILLISECONDS)

                val spaceUp = obtainMultiPointerEvent(
                    t0,
                    SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    intArrayOf(0, 1),
                    arrayOf(shift.centerX to shift.centerY, 2f to space.centerY),
                )
                surface.dispatchTouchEvent(spaceUp)
                spaceUp.recycle()

                val shiftUp = MotionEvent.obtain(t0, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, shift.centerX, shift.centerY, 0)
                surface.dispatchTouchEvent(shiftUp)
                shiftUp.recycle()

                val finalShiftDown = ic.sentKeyEvents.count {
                    it.keyCode == KeyEvent.KEYCODE_SHIFT_LEFT && it.action == KeyEvent.ACTION_DOWN
                }
                val finalShiftUp = ic.sentKeyEvents.count {
                    it.keyCode == KeyEvent.KEYCODE_SHIFT_LEFT && it.action == KeyEvent.ACTION_UP
                }
                assertEquals(1, finalShiftDown)
                assertEquals(1, finalShiftUp)
            } finally {
                keyboard.onDestroy()
            }
        }
    }

    @Test
    fun capsStateMachineHandlesSuppressionMidSentenceCursorPasteAndDoubleSpaceBackspace() {
        val sm = KeyboardCapsStateMachine()
        val delimiters = ".:;?!\n"

        val autoCapAtStart = sm.shouldAutoCapitalize("", delimiters)
        assertTrue(autoCapAtStart)
        assertEquals(CustomKeyboard.CapsMode.SINGLE, sm.effectiveCapsMode(autoCapAtStart))

        sm.onShiftPressed(nowMs = 100L, doubleTapThresholdMs = 350L, shouldAutoCap = autoCapAtStart)
        assertTrue(sm.autoCapSuppressed)
        assertEquals(CustomKeyboard.CapsMode.OFF, sm.effectiveCapsMode(autoCapAtStart))
        assertEquals("a", sm.prepareCasedText("a", autoCapAtStart))

        sm.onShiftPressed(nowMs = 600L, doubleTapThresholdMs = 350L, shouldAutoCap = autoCapAtStart)
        assertFalse(sm.autoCapSuppressed)
        assertEquals(CustomKeyboard.CapsMode.SINGLE, sm.effectiveCapsMode(autoCapAtStart))
        assertEquals("A", sm.prepareCasedText("a", autoCapAtStart))

        val midSentenceCap = sm.shouldAutoCapitalize("hello wor", delimiters)
        assertFalse(midSentenceCap)
        sm.onSelectionChanged(midSentenceCap)
        assertEquals(CustomKeyboard.CapsMode.OFF, sm.effectiveCapsMode(midSentenceCap))

        val afterPasteCap = sm.shouldAutoCapitalize("Hello. ", delimiters)
        assertTrue(afterPasteCap)
        assertEquals(CustomKeyboard.CapsMode.SINGLE, sm.effectiveCapsMode(afterPasteCap))

        val (keyboard, ic) = createStartedKeyboard("hello")
        try {
            val (surface, space) = findSurfaceAndKey(keyboard, "space")
            val (_, backspace) = findSurfaceAndKey(keyboard, "backspace")

            tapSurfaceKey(surface, space)
            ShadowLooper.idleMainLooper(120L, TimeUnit.MILLISECONDS)
            tapSurfaceKey(surface, space)
            ShadowLooper.idleMainLooper()
            assertEquals("hello. ", ic.currentText())
            assertEquals(
                CustomKeyboard.CapsMode.SINGLE,
                keyboard.getCapsStateMachineForTesting().effectiveCapsMode(
                    keyboard.getCapsStateMachineForTesting().shouldAutoCapitalize(
                        ic.getTextBeforeCursor(200, 0),
                        delimiters,
                    ),
                ),
            )

            tapSurfaceKey(surface, backspace)
            ShadowLooper.idleMainLooper()
            assertEquals("hello.", ic.currentText())
            assertEquals(
                CustomKeyboard.CapsMode.OFF,
                keyboard.getCapsStateMachineForTesting().effectiveCapsMode(
                    keyboard.getCapsStateMachineForTesting().shouldAutoCapitalize(
                        ic.getTextBeforeCursor(200, 0),
                        delimiters,
                    ),
                ),
            )

            tapSurfaceKey(surface, space)
            ShadowLooper.idleMainLooper()
            assertEquals("hello. ", ic.currentText())
            assertEquals(
                CustomKeyboard.CapsMode.SINGLE,
                keyboard.getCapsStateMachineForTesting().effectiveCapsMode(
                    keyboard.getCapsStateMachineForTesting().shouldAutoCapitalize(
                        ic.getTextBeforeCursor(200, 0),
                        delimiters,
                    ),
                ),
            )

            tapSurfaceKey(surface, backspace)
            ShadowLooper.idleMainLooper()
            tapSurfaceKey(surface, backspace)
            ShadowLooper.idleMainLooper()
            assertEquals("hello", ic.currentText())
            assertEquals(
                CustomKeyboard.CapsMode.OFF,
                keyboard.getCapsStateMachineForTesting().effectiveCapsMode(
                    keyboard.getCapsStateMachineForTesting().shouldAutoCapitalize(
                        ic.getTextBeforeCursor(200, 0),
                        delimiters,
                    ),
                ),
            )

            sm.setCapsMode(CustomKeyboard.CapsMode.LOCK)
            sm.onBackspacePressed()
            assertEquals(CustomKeyboard.CapsMode.LOCK, sm.effectiveCapsMode(true))
            sm.setCapsMode(CustomKeyboard.CapsMode.OFF)
            sm.onSpacePressed()
            assertEquals(CustomKeyboard.CapsMode.SINGLE, sm.effectiveCapsMode(true))
        } finally {
            keyboard.onDestroy()
        }
    }

    private fun obtainStylusEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x: Float,
        y: Float,
    ): MotionEvent {
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_STYLUS
            },
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                this.x = x
                this.y = y
                pressure = 0.8f
                size = 0.2f
            },
        )
        return MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            1,
            props,
            coords,
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_STYLUS,
            0,
        )
    }

    @Test
    fun stylusToolTypeRoutesToHandwritingControllerWhileFingerRolloverRemainsUnaffected() {
        val (keyboard, ic) = createStartedKeyboard("")
        try {
            val (surface, keyH) = findSurfaceAndKey(keyboard, "h")
            val (_, keyI) = findSurfaceAndKey(keyboard, "i")
            val grid = keyboard.getLayoutManagerForTesting().currentHitboxGrid()!!

            val committedTokens = mutableListOf<String>()
            val fallbackTaps = mutableListOf<String>()
            val fallbackGlides = mutableListOf<List<TrajectoryPoint>>()
            val fakeInkFile = java.io.File.createTempFile("stylus_ink", ".tflite").apply {
                writeBytes(byteArrayOf(1, 2, 3))
            }

            val stylusController = StylusHandwritingController(
                isStylusEnabled = { true },
                inkModelDecoder = { stroke, _ -> if (stroke.size >= 3) "Stylus" else null },
                resolveInkModelFile = { fakeInkFile },
                onCommitRecognizedText = { committedTokens.add(it) },
                onFallbackKeyTap = { fallbackTaps.add(it.lowerKey) },
                onFallbackGlideTrajectory = { pts, _ -> fallbackGlides.add(pts) },
            )

            val t0 = SystemClock.uptimeMillis()
            val fingerDown = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, keyH.centerX, keyH.centerY, 0)
            assertFalse(stylusController.isStylusEvent(fingerDown))
            assertFalse(stylusController.onStylusMotionEvent(fingerDown, grid))
            fingerDown.recycle()

            tapSurfaceKey(surface, keyH)
            tapSurfaceKey(surface, keyI)
            ShadowLooper.idleMainLooper()
            assertEquals("Hi", ic.currentText())

            val st0 = SystemClock.uptimeMillis() + 50L
            assertTrue(stylusController.onStylusHandwritingStarted(grid))
            val sDown = obtainStylusEvent(st0, st0, MotionEvent.ACTION_DOWN, 20f, 30f)
            val sMove = obtainStylusEvent(st0, st0 + 15L, MotionEvent.ACTION_MOVE, 60f, 45f)
            val sUp = obtainStylusEvent(st0, st0 + 30L, MotionEvent.ACTION_UP, 110f, 35f)
            assertTrue(stylusController.isStylusEvent(sDown))
            assertTrue(stylusController.onStylusMotionEvent(sDown, grid))
            assertTrue(stylusController.onStylusMotionEvent(sMove, grid))
            assertTrue(stylusController.onStylusMotionEvent(sUp, grid))
            sDown.recycle()
            sMove.recycle()
            sUp.recycle()

            assertFalse(stylusController.isHandwritingSessionActive)
            assertEquals(listOf("Stylus"), committedTokens)
            assertTrue(fallbackTaps.isEmpty())
            assertTrue(fallbackGlides.isEmpty())

            val fallbackController = StylusHandwritingController(
                isStylusEnabled = { true },
                onCommitRecognizedText = {},
                onFallbackKeyTap = { fallbackTaps.add(it.lowerKey) },
                onFallbackGlideTrajectory = { pts, _ -> fallbackGlides.add(pts) },
            )
            val ft0 = SystemClock.uptimeMillis() + 100L
            val fDown = obtainStylusEvent(ft0, ft0, MotionEvent.ACTION_DOWN, keyH.centerX, keyH.centerY)
            val fUp = obtainStylusEvent(ft0, ft0 + 20L, MotionEvent.ACTION_UP, keyH.centerX, keyH.centerY)
            assertTrue(fallbackController.onStylusMotionEvent(fDown, grid))
            assertTrue(fallbackController.onStylusMotionEvent(fUp, grid))
            fDown.recycle()
            fUp.recycle()
            assertEquals(listOf("h"), fallbackTaps)

            fakeInkFile.delete()
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    fun popupDisablesWindowClippingPreventsTopEdgeClipAndHandlesMultiPointerAccents() {
        val controller = Robolectric.buildService(CustomKeyboard::class.java).create()
        val keyboard = controller.get()
        try {
            keyboard.onCreateInputView()
            val ic = FakeInputConnection("")
            keyboard.inputConnectionOverrideForTesting = ic
            keyboard.onStartInputView(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, restarting = false)
            ShadowLooper.idleMainLooper()

            val surface = keyboard.getLayoutManagerForTesting().keyboardSurfaceView!!
            surface.layout(0, 0, 1080, 480)
            val committed = mutableListOf<String>()
            val themeManager = KeyboardThemeManager(keyboard).apply { loadPreferences(); initPalette(false) }
            val popup = KeyboardPopupController(
                context = keyboard,
                themeManager = themeManager,
                commitKey = { committed.add(it) },
            ).apply {
                dimensions = KeyboardDimensions()
            }

            popup.showKeyPreviewAt(surface, RectF(100f, 4f, 180f, 94f), "Q")
            assertTrue(popup.isKeyPreviewShowing())
            assertFalse(popup.isKeyPreviewClippingEnabled())
            assertTrue("Top-row preview should avoid negative clipped Y, got ${popup.lastPopupYForTesting}", popup.lastPopupYForTesting >= 0)

            popup.showAccentPopupAt(surface, RectF(200f, 10f, 280f, 100f), listOf("á", "à", "â"), CustomKeyboard.CapsMode.OFF)
            ShadowLooper.idleMainLooper()
            assertTrue(popup.isAccentPopupShowing())
            assertFalse(popup.isAccentPopupClippingEnabled())

            val firstChild = popup.getAccentPopupChildAt(popup.getAccentPopupChildCount() - 1)!!
            val accentContainer = firstChild.parent as? android.view.ViewGroup
            if (firstChild.width == 0 && accentContainer != null) {
                accentContainer.measure(
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.AT_MOST),
                )
                accentContainer.layout(0, 0, accentContainer.measuredWidth, accentContainer.measuredHeight)
            }
            val p0Prop = MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
            val p1Prop = MotionEvent.PointerProperties().apply {
                id = 7
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
            val loc = IntArray(2)
            firstChild.getLocationOnScreen(loc)
            val targetX = loc[0].toFloat() + ((firstChild.right - firstChild.left) / 2f).coerceAtLeast(1f)
            val p0Coord = MotionEvent.PointerCoords().apply { x = 10f; y = 300f }
        val p1Coord = MotionEvent.PointerCoords().apply { x = targetX; y = 40f }
            val now = SystemClock.uptimeMillis()
            val multiMove = MotionEvent.obtain(
                now,
                now + 10L,
                MotionEvent.ACTION_MOVE,
                2,
                arrayOf(p0Prop, p1Prop),
                arrayOf(p0Coord, p1Coord),
                0,
                0,
                1f,
                1f,
                0,
                0,
                InputDevice.SOURCE_TOUCHSCREEN,
                0,
            )

            popup.handleAccentSelection(multiMove, pointerId = 7)
            multiMove.recycle()
            popup.commitAccentSelection()
            assertEquals(listOf("â"), committed)
            popup.release()
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    fun stylusControllerTracksActivePointerIdThroughSimultaneousFingerMoveAndTranslatesWindowCoords() {
        val controller = Robolectric.buildService(CustomKeyboard::class.java).create()
        val keyboard = controller.get()
        try {
            keyboard.onCreateInputView()
            val surface = keyboard.getLayoutManagerForTesting().keyboardSurfaceView!!
            surface.layout(120, 80, 920, 480)
            val grid = keyboard.getLayoutManagerForTesting().currentHitboxGrid()!!

            val recognized = mutableListOf<String>()
            val stylus = StylusHandwritingController(
                isStylusEnabled = { true },
                inkModelDecoder = { stroke, _ -> if (stroke.size >= 3) "StylusOk" else null },
                resolveInkModelFile = {
                    java.io.File.createTempFile("ink_multi", ".tflite").apply { writeBytes(byteArrayOf(1)) }
                },
                onCommitRecognizedText = { recognized.add(it) },
                onFallbackKeyTap = {},
                onFallbackGlideTrajectory = { _, _ -> },
            )

            assertTrue(stylus.onStylusHandwritingStarted(grid))
            val fingerProp = MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
            val stylusProp = MotionEvent.PointerProperties().apply {
                id = 5
                toolType = MotionEvent.TOOL_TYPE_STYLUS
            }
            val now = SystemClock.uptimeMillis()
            val pointerDownAction = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            val pDown = MotionEvent.obtain(
                now,
                now,
                pointerDownAction,
                2,
                arrayOf(fingerProp, stylusProp),
                arrayOf(
                    MotionEvent.PointerCoords().apply { x = 10f; y = 10f },
                    MotionEvent.PointerCoords().apply { x = 40f; y = 40f },
                ),
                0,
                0,
                1f,
                1f,
                0,
                0,
                InputDevice.SOURCE_STYLUS,
                0,
            )

            val pMove = MotionEvent.obtain(
                now,
                now + 10L,
                MotionEvent.ACTION_MOVE,
                2,
                arrayOf(fingerProp, stylusProp),
                arrayOf(
                    MotionEvent.PointerCoords().apply { x = 500f; y = 500f },
                    MotionEvent.PointerCoords().apply { x = 90f; y = 55f },
                ),
                0,
                0,
                1f,
                1f,
                0,
                0,
                InputDevice.SOURCE_STYLUS,
                0,
            )
            val pointerUpAction = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            val pUp = MotionEvent.obtain(
                now,
                now + 20L,
                pointerUpAction,
                2,
                arrayOf(fingerProp, stylusProp),
                arrayOf(
                    MotionEvent.PointerCoords().apply { x = 500f; y = 500f },
                    MotionEvent.PointerCoords().apply { x = 130f; y = 60f },
                ),
                0,
                0,
                1f,
                1f,
                0,
                0,
                InputDevice.SOURCE_STYLUS,
                0,
            )

            assertTrue(stylus.onStylusMotionEvent(pDown, grid))
            assertTrue(stylus.onStylusMotionEvent(pMove, grid))
            assertTrue(stylus.onStylusMotionEvent(pUp, grid))
            pDown.recycle()
            pMove.recycle()
            pUp.recycle()
            assertEquals(listOf("StylusOk"), recognized)
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    fun popupResizesAndClampsToCardStylusLossCancelsAndSteepUpwardGlideWorks() {
        val (keyboard, ic) = createStartedKeyboard("")
        try {
            val layout = keyboard.getLayoutManagerForTesting()
            val popup = keyboard.getPopupControllerForTesting()
            val surface = layout.keyboardSurfaceView!!
            surface.layout(0, 0, 1080, 500)

            val narrowBounds = RectF(100f, 100f, 160f, 180f)
            val wideBounds = RectF(160f, 100f, 240f, 180f)
            popup.showKeyPreviewAt(surface, narrowBounds, "i")
            val widthAfterI = popup.getKeyPreviewWidthForTesting()
            popup.showKeyPreviewAt(surface, wideBounds, "WWWW")
            val widthAfterW = popup.getKeyPreviewWidthForTesting()
            assertTrue("Popup width must expand for wider label ($widthAfterW vs $widthAfterI)", widthAfterW > widthAfterI)
            popup.dismissAll()

            val hostFrame = android.widget.FrameLayout(keyboard)
            val narrowCard = android.widget.LinearLayout(keyboard)
            val modeBox = android.widget.LinearLayout(keyboard)
            val cardSurface = android.view.View(keyboard)
            hostFrame.addView(narrowCard)
            narrowCard.addView(modeBox)
            modeBox.addView(cardSurface)
            hostFrame.layout(0, 0, 1080, 800)
            narrowCard.layout(400, 100, 620, 500)
            modeBox.layout(0, 0, 220, 400)
            cardSurface.layout(0, 0, 220, 400)
            popup.showAccentPopupAt(
                cardSurface,
                RectF(10f, 10f, 50f, 60f),
                listOf("á", "à", "ä", "â", "ã", "å", "@", "!"),
                com.package.name.keyboard.CustomKeyboard.CapsMode.OFF,
            )
            assertTrue("Wide accent popup (${popup.getAccentPopupWidthForTesting()}) must clamp within 220px card", popup.getAccentPopupWidthForTesting() <= 220)
            popup.dismissAll()

            val grid = layout.currentHitboxGrid()!!
            val recognized = mutableListOf<String>()
            val stylus = StylusHandwritingController(
                isStylusEnabled = { true },
                inkModelDecoder = { _, _ -> "Stylus" },
                resolveInkModelFile = { File("/tmp/fake.tflite") },
                onCommitRecognizedText = { recognized.add(it) },
                onFallbackKeyTap = {},
                onFallbackGlideTrajectory = { _, _ -> },
            )
            val now = SystemClock.uptimeMillis()
            val stylusDown = MotionEvent.obtain(
                now,
                now,
                MotionEvent.ACTION_DOWN,
                1,
                arrayOf(MotionEvent.PointerProperties().apply { id = 5; toolType = MotionEvent.TOOL_TYPE_STYLUS }),
                arrayOf(MotionEvent.PointerCoords().apply { x = 50f; y = 50f }),
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS, 0,
            )
            val fingerUp = MotionEvent.obtain(
                now,
                now + 20L,
                MotionEvent.ACTION_UP,
                1,
                arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }),
                arrayOf(MotionEvent.PointerCoords().apply { x = 90f; y = 60f }),
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
            )
            assertTrue(stylus.onStylusMotionEvent(stylusDown, grid))
            assertTrue(stylus.isHandwritingSessionActive)
            assertFalse(stylus.onStylusMotionEvent(fingerUp, grid))
            assertFalse(stylus.isHandwritingSessionActive)
            assertTrue(recognized.isEmpty())
            stylusDown.recycle()
            fingerUp.recycle()

            val keyC = grid.findKey("c")!!
            val keyD = grid.findKey("d")!!
            val keyE = grid.findKey("e")!!
            val tGlide = SystemClock.uptimeMillis()
            dispatchPointerSteps(
                surface,
                tGlide,
                listOf(
                    PointerStep(MotionEvent.ACTION_DOWN, keyC.centerX, keyC.centerY),
                    PointerStep(MotionEvent.ACTION_MOVE, keyD.centerX, keyD.centerY, advanceMs = 20L),
                    PointerStep(MotionEvent.ACTION_MOVE, keyE.centerX, keyE.centerY, advanceMs = 25L),
                    PointerStep(MotionEvent.ACTION_UP, keyE.centerX, keyE.centerY, advanceMs = 15L),
                ),
            )
            val textAfterGlide = ic.currentText()
            assertFalse("Steep upward glide should not commit top-row accent on 'c'", textAfterGlide.contains("ç"))
        } finally {
            keyboard.onDestroy()
        }
    }
}
