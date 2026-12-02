package com.package.name.tests

import android.app.Application
import android.content.res.Configuration
import android.graphics.Rect
import android.os.SystemClock
import android.text.InputType
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.test.core.app.ApplicationProvider
import com.package.name.R
import com.package.name.keyboard.CustomKeyboard
import com.package.name.keyboard.contracts.KeyboardCommandRepository
import com.package.name.keyboard.models.OneHandedMode
import com.package.name.keyboard.state.KeyboardSettingsRepository
import com.package.name.keyboard.ui.KeyboardAccessibilityHelper
import com.package.name.keyboard.ui.KeyboardThemeManager
import java.util.Locale
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AccessibilitySurfaceTest {
    private fun createStartedKeyboard(
        initialText: String = "",
        prefsSetup: ((android.content.SharedPreferences) -> Unit)? = null,
    ): Pair<CustomKeyboard, FakeInputConnection> {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val prefs = context.getSharedPreferences(KeyboardThemeManager.PREFS_NAME, android.content.Context.MODE_PRIVATE)
        prefs.edit(commit = true) { clear() }
        prefsSetup?.let { it(prefs) }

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
    fun virtualNodesCoverKeysNumberRowEditingAndGutterWithFastHitTesting() {
        val (keyboard, ic) = createStartedKeyboard("hello ") { prefs ->
            prefs.edit {
                putBoolean(KeyboardSettingsRepository.PREF_KEY_SHOW_NUMBER_ROW, true)
                putString(KeyboardSettingsRepository.PREF_KEY_ONE_HANDED_MODE, OneHandedMode.RIGHT.prefValue)
            }
        }
        try {
            val layout = keyboard.getLayoutManagerForTesting()
            val surface = layout.keyboardSurfaceView!!
            val grid = layout.currentHitboxGrid()!!
            val helper = surface.accessibilityHelper

            val visibleIds = mutableListOf<Int>()
            helper.getVisibleVirtualViews(visibleIds)
            assertEquals(grid.keys.size + grid.gutterActions.size, visibleIds.size)
            assertTrue(visibleIds.any { it >= KeyboardAccessibilityHelper.GUTTER_ID_BASE })

            val digitIdx = grid.keys.indexOfFirst { it.lowerKey == "5" }
            assertTrue(digitIdx >= 0)
            val digitNode = AccessibilityNodeInfoCompat.obtain()
            helper.onPopulateNodeForVirtualView(digitIdx, digitNode)
            val digitRect = Rect()
            @Suppress("DEPRECATION")
            digitNode.getBoundsInParent(digitRect)
            assertFalse(digitRect.isEmpty)
            assertEquals("5", digitNode.contentDescription?.toString())
            digitNode.recycle()

            val eIdx = grid.keys.indexOfFirst { it.lowerKey == "e" }
            assertTrue(eIdx >= 0)
            val eNode = AccessibilityNodeInfoCompat.obtain()
            helper.onPopulateNodeForVirtualView(eIdx, eNode)
            assertTrue(eNode.contentDescription.toString().contains("accents available", ignoreCase = true))
            assertTrue(eNode.isLongClickable)
            eNode.recycle()

            val capsIdx = grid.keys.indexOfFirst { it.lowerKey == "caps" }
            assertTrue(capsIdx >= 0)
            val capsNode = AccessibilityNodeInfoCompat.obtain()
            helper.onPopulateNodeForVirtualView(capsIdx, capsNode)
            assertTrue(capsNode.isCheckable)
            assertFalse(capsNode.isChecked)
            capsNode.recycle()

            assertTrue(helper.onPerformActionForVirtualView(digitIdx, AccessibilityNodeInfoCompat.ACTION_CLICK, null))
            ShadowLooper.idleMainLooper()
            assertEquals("hello 5", ic.currentText())

            val keyA = grid.findKey("a")!!
            helper.getVirtualViewAt(keyA.centerX, keyA.centerY)
            val startNs = System.nanoTime()
            repeat(1000) { idx ->
                val target = grid.keys[idx % grid.keys.size]
                val hitId = helper.getVirtualViewAt(target.centerX, target.centerY)
                assertTrue(hitId >= 0)
            }
            val avgMs = (System.nanoTime() - startNs).toDouble() / 1_000_000.0 / 1000.0
            assertTrue("Expected virtual hit-test < 2 ms, got $avgMs ms", avgMs < 2.0)

            val editGutterId = KeyboardAccessibilityHelper.GUTTER_ID_BASE +
                grid.gutterActions.indexOfFirst { it.action == com.package.name.keyboard.models.GutterAction.OPEN_EDITING }
            assertTrue(helper.onPerformActionForVirtualView(editGutterId, AccessibilityNodeInfoCompat.ACTION_CLICK, null))
            ShadowLooper.idleMainLooper()
            val editingGrid = layout.currentHitboxGrid()!!
            assertEquals(CustomKeyboard.InputMode.EDITING, editingGrid.mode)
            val dpadLeftIdx = editingGrid.keys.indexOfFirst { it.lowerKey == "dpad_left" }
            assertTrue(dpadLeftIdx >= 0)
            val dpadNode = AccessibilityNodeInfoCompat.obtain()
            helper.onPopulateNodeForVirtualView(dpadLeftIdx, dpadNode)
            assertTrue(dpadNode.contentDescription.toString().contains("left", ignoreCase = true))
            dpadNode.recycle()
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    fun stateAnnouncementsAndTouchableAccentPopupWorkWhenTouchExplorationEnabled() {
        val (keyboard, ic) = createStartedKeyboard("hi ")
        try {
            keyboard.forceAccessibilityAnnouncementsForTesting = true
            val popup = keyboard.getPopupControllerForTesting()
            popup.forceTouchExplorationForTesting = true

            val layout = keyboard.getLayoutManagerForTesting()
            val surface = layout.keyboardSurfaceView!!
            surface.forceTouchExplorationForTesting = true
            val grid = layout.currentHitboxGrid()!!

            val capsIdx = grid.keys.indexOfFirst { it.lowerKey == "caps" }
            assertTrue(surface.accessibilityHelper.onPerformActionForVirtualView(capsIdx, AccessibilityNodeInfoCompat.ACTION_CLICK, null))
            ShadowLooper.idleMainLooper()
            assertTrue(
                keyboard.accessibilityAnnouncementsForTesting.any {
                    it.contains("Shift", ignoreCase = true)
                },
            )

            KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.SetInputMode("symbols"))
            ShadowLooper.idleMainLooper()
            assertTrue(
                keyboard.accessibilityAnnouncementsForTesting.any {
                    it.contains("Symbols", ignoreCase = true)
                },
            )
            KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.SetInputMode("letters"))
            ShadowLooper.idleMainLooper()

            val lettersGrid = layout.currentHitboxGrid()!!
            val eIdx = lettersGrid.keys.indexOfFirst { it.lowerKey == "e" }
            assertTrue(
                surface.accessibilityHelper.onPerformActionForVirtualView(
                    eIdx,
                    AccessibilityNodeInfoCompat.ACTION_LONG_CLICK,
                    null,
                ),
            )
            ShadowLooper.idleMainLooper()

            assertTrue(popup.isAccentPopupShowing())
            assertTrue(popup.isAccentPopupTouchable())
            assertTrue(popup.getAccentPopupChildCount() > 0)
            assertNotNull(popup.lastAccessibilityAnnouncementForTesting)

            val firstAccent = popup.getAccentPopupChildAt(0)!!
            assertTrue(firstAccent.isClickable)
            assertTrue(firstAccent.performClick())
            ShadowLooper.idleMainLooper()
            assertFalse(popup.isAccentPopupShowing())
            assertTrue(ic.currentText().length > "hi ".length)
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    fun hoverShortCircuitsAndTouchLatencyRemainsUnaffectedWhenTouchExplorationDisabled() {
        val (keyboard, ic) = createStartedKeyboard("")
        try {
            val layout = keyboard.getLayoutManagerForTesting()
            val surface = layout.keyboardSurfaceView!!
            surface.forceTouchExplorationForTesting = false
            val grid = layout.currentHitboxGrid()!!
            val keyA = grid.findKey("a")!!

            val t0 = SystemClock.uptimeMillis()
            val hover = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_HOVER_MOVE, keyA.centerX, keyA.centerY, 0)
            assertFalse(surface.dispatchHoverEventForTesting(hover))
            hover.recycle()

            val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, keyA.centerX, keyA.centerY, 0)
            assertTrue(surface.dispatchTouchEvent(down))
            down.recycle()
            ShadowLooper.idleMainLooper(15L, TimeUnit.MILLISECONDS)
            val up = MotionEvent.obtain(t0, t0 + 15L, MotionEvent.ACTION_UP, keyA.centerX, keyA.centerY, 0)
            assertTrue(surface.dispatchTouchEvent(up))
            up.recycle()
            ShadowLooper.idleMainLooper()

            assertEquals("A", ic.currentText())
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    fun accessibilityRoleDescriptionsUseLocalizedResourcesInsteadOfHardcodedEnglish() {
        val baseContext = ApplicationProvider.getApplicationContext<Application>()
        val esConfig = Configuration(baseContext.resources.configuration).apply {
            setLocale(Locale("es"))
        }
        val esContext = baseContext.createConfigurationContext(esConfig)
        val expectedEsKeyRole = esContext.getString(R.string.a11y_role_key)
        assertEquals("Tecla", expectedEsKeyRole)

        val (keyboard, _) = createStartedKeyboard("")
        try {
            val surface = keyboard.getLayoutManagerForTesting().keyboardSurfaceView!!
            val helper = surface.accessibilityHelper
            val grid = keyboard.getLayoutManagerForTesting().currentHitboxGrid()!!
            val aIdx = grid.keys.indexOfFirst { it.lowerKey == "a" }
            assertTrue(aIdx >= 0)

            val node = AccessibilityNodeInfoCompat.obtain()
            helper.onPopulateNodeForVirtualView(aIdx, node)
            assertEquals(keyboard.getString(R.string.a11y_role_key), node.roleDescription?.toString())
            node.recycle()
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    fun surfaceFocusabilityModeSwitchAndVoiceGatedCommaLongClickContract() {
        val (keyboard, _) = createStartedKeyboard("") { prefs ->
            prefs.edit(commit = true) {
                putBoolean(KeyboardThemeManager.PREF_KEY_FEATURE_VOICE_ENABLED, false)
            }
        }
        try {
            val layout = keyboard.getLayoutManagerForTesting()
            val surface = layout.keyboardSurfaceView!!
            assertTrue("KeyboardSurfaceView must be focusable for Switch Access / D-pad", surface.isFocusable)

            val helper = surface.accessibilityHelper
            val grid = layout.currentHitboxGrid()!!
            val modeIdx = grid.keys.indexOfFirst { it.lowerKey == "123" }
            val commaIdx = grid.keys.indexOfFirst { it.lowerKey == "," }
            assertTrue(modeIdx >= 0 && commaIdx >= 0)

            val modeNode = AccessibilityNodeInfoCompat.obtain()
            helper.onPopulateNodeForVirtualView(modeIdx, modeNode)
            assertFalse("MODE_SWITCH keys must not advertise long click", modeNode.isLongClickable)
            assertFalse(
                modeNode.actionList.any { it.id == AccessibilityNodeInfoCompat.ACTION_LONG_CLICK },
            )
            modeNode.recycle()

            val commaNodeDisabled = AccessibilityNodeInfoCompat.obtain()
            helper.onPopulateNodeForVirtualView(commaIdx, commaNodeDisabled)
            assertFalse("Comma must not advertise long click when voice input is disabled", commaNodeDisabled.isLongClickable)
            commaNodeDisabled.recycle()

            keyboard.getThemeManagerForTesting().isVoiceInputEnabled = true
            val commaNodeEnabled = AccessibilityNodeInfoCompat.obtain()
            helper.onPopulateNodeForVirtualView(commaIdx, commaNodeEnabled)
            assertTrue("Comma must advertise long click when voice input is enabled", commaNodeEnabled.isLongClickable)
            commaNodeEnabled.recycle()
        } finally {
            keyboard.onDestroy()
        }
    }
}
