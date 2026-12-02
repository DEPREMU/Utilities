package com.package.name.tests

import android.app.Application
import android.app.WallpaperColors
import android.graphics.Color
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.package.name.keyboard.CustomKeyboard
import com.package.name.keyboard.contracts.KeyboardCommandRepository
import com.package.name.keyboard.engine.KeyboardSuggestionCoordinator
import com.package.name.keyboard.engine.LanguageCode
import com.package.name.keyboard.models.GutterAction
import com.package.name.keyboard.models.KeyHitbox
import com.package.name.keyboard.models.KeyboardColorUtils
import com.package.name.keyboard.models.KeyboardHitboxGrid
import com.package.name.keyboard.models.KeyboardLayoutConfig
import com.package.name.keyboard.models.OneHandedMode
import com.package.name.keyboard.models.SplitMode
import com.package.name.keyboard.state.ClipboardRepository
import com.package.name.keyboard.state.KeyboardSettingsRepository
import com.package.name.keyboard.ui.KeyboardFloatingController
import com.package.name.keyboard.ui.KeyboardSurfaceView
import com.package.name.keyboard.ui.KeyboardThemeManager
import com.package.name.keyboard.ui.VoiceSessionState
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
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
class SurfaceAndLayoutTest {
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

    private fun tapAt(surface: View, x: Float, y: Float) {
        val t0 = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, x, y, 0)
        surface.dispatchTouchEvent(down)
        down.recycle()

        ShadowLooper.idleMainLooper(15L, TimeUnit.MILLISECONDS)
        val up = MotionEvent.obtain(t0, t0 + 15L, MotionEvent.ACTION_UP, x, y, 0)
        surface.dispatchTouchEvent(up)
        up.recycle()
        ShadowLooper.idleMainLooper()
    }

    private fun tapKey(surface: View, key: KeyHitbox) {
        tapAt(surface, key.centerX, key.centerY)
    }

    @Test
    fun keyboardSurfaceUsesSingleViewHierarchyAndMeetsUnder16MsKeyFeedbackBudget() {
        val (keyboard, ic) = createStartedKeyboard("hi ")
        try {
            val layout = keyboard.getLayoutManagerForTesting()
            val modesContainer = layout.keyboardModesContainer!!
            assertEquals(1, modesContainer.childCount)
            assertTrue(modesContainer.getChildAt(0) is KeyboardSurfaceView)

            val surface = layout.keyboardSurfaceView!!
            val grid = layout.currentHitboxGrid()!!
            val keyA = grid.findKey("a")!!

            tapKey(surface, keyA)
            val startNs = System.nanoTime()
            val t0 = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, keyA.centerX, keyA.centerY, 0)
            surface.dispatchTouchEvent(down)
            down.recycle()
            val up = MotionEvent.obtain(t0, t0 + 5L, MotionEvent.ACTION_UP, keyA.centerX, keyA.centerY, 0)
            surface.dispatchTouchEvent(up)
            up.recycle()
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
            ShadowLooper.idleMainLooper()

            assertTrue("Surface key press latency must be < 16 ms, got $elapsedMs", elapsedMs < 16.0)
            assertEquals("hi aa", ic.currentText())
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    fun themePresetsSupportMaterialYouAndAmoledAndMinimalPalettes() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val manager = KeyboardThemeManager(context)
        manager.loadPreferences()

        manager.setSavedThemePreset(KeyboardThemeManager.ThemePreset.AMOLED_DARK)
        manager.initPalette(isPrivateMode = false)
        assertEquals(Color.BLACK, manager.paletteBackgroundColor)
        assertEquals(0xFF141414.toInt(), manager.paletteKeyBackgroundColor)

        manager.setSavedThemePreset(KeyboardThemeManager.ThemePreset.MINIMAL_LIGHT)
        manager.initPalette(isPrivateMode = false)
        assertEquals(0xFFF2F3F5.toInt(), manager.paletteBackgroundColor)
        assertEquals(Color.WHITE, manager.paletteKeyBackgroundColor)

        manager.setSavedThemePreset(KeyboardThemeManager.ThemePreset.MINIMAL_DARK)
        manager.initPalette(isPrivateMode = false)
        assertEquals(0xFF181A1F.toInt(), manager.paletteBackgroundColor)

        manager.setSavedThemePreset(KeyboardThemeManager.ThemePreset.SYSTEM_DYNAMIC)
        manager.initPalette(isPrivateMode = false)
        assertNotEquals(Color.TRANSPARENT, manager.paletteAccentColor)
    }

    @Test
    fun numberRowAndOneHandedGutterAndEditingPanelWorkEndToEnd() {
        val (keyboard, ic) = createStartedKeyboard("hello world") { prefs ->
            prefs.edit {
                putBoolean(KeyboardSettingsRepository.PREF_KEY_SHOW_NUMBER_ROW, true)
                putString(KeyboardSettingsRepository.PREF_KEY_ONE_HANDED_MODE, OneHandedMode.RIGHT.prefValue)
                putFloat(KeyboardSettingsRepository.PREF_KEY_ONE_HANDED_WIDTH_FACTOR, 0.80f)
            }
        }
        try {
            val layout = keyboard.getLayoutManagerForTesting()
            val surface = layout.keyboardSurfaceView!!
            val initialGrid = layout.currentHitboxGrid()!!

            assertTrue(initialGrid.showNumberRow)
            assertEquals(OneHandedMode.RIGHT, initialGrid.oneHandedMode)
            assertNotNull(initialGrid.gutterBounds)
            assertNotNull(initialGrid.findKey("1"))
            assertNotNull(initialGrid.findKey("0"))

            tapKey(surface, initialGrid.findKey("5")!!)
            assertEquals("hello world5", ic.currentText())

            val flipHitbox = initialGrid.gutterActions.first { it.action == GutterAction.FLIP_SIDE }
            tapAt(surface, flipHitbox.bounds.centerX(), flipHitbox.bounds.centerY())
            val flippedGrid = layout.currentHitboxGrid()!!
            assertEquals(OneHandedMode.LEFT, flippedGrid.oneHandedMode)

            val editHitbox = flippedGrid.gutterActions.first { it.action == GutterAction.OPEN_EDITING }
            tapAt(surface, editHitbox.bounds.centerX(), editHitbox.bounds.centerY())
            val editingGrid = layout.currentHitboxGrid()!!
            assertEquals(CustomKeyboard.InputMode.EDITING, editingGrid.mode)
            assertNotNull(editingGrid.findKey("dpad_left"))
            assertNotNull(editingGrid.findKey("select"))

            tapKey(surface, editingGrid.findKey("select")!!)
            tapKey(surface, editingGrid.findKey("dpad_left")!!)
            assertTrue(
                ic.sentKeyEvents.any {
                    it.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && (it.metaState and KeyEvent.META_SHIFT_ON) != 0
                },
            )

            val expandHitbox = editingGrid.gutterActions.first { it.action == GutterAction.EXPAND_FULL }
            tapAt(surface, expandHitbox.bounds.centerX(), expandHitbox.bounds.centerY())
            val expandedGrid = layout.currentHitboxGrid()!!
            assertEquals(OneHandedMode.OFF, expandedGrid.oneHandedMode)
            assertNull(expandedGrid.gutterBounds)

            KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.SetInputMode("letters"))
            ShadowLooper.idleMainLooper()
            assertEquals(CustomKeyboard.InputMode.LETTERS, layout.currentHitboxGrid()!!.mode)
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    fun android11InlineAutofillBuildsRequestRendersChipsAndClearsOnFinish() {
        val (keyboard, _) = createStartedKeyboard("")
        try {
            assertTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            val request = keyboard.onCreateInlineSuggestionsRequest(Bundle())
            assertNotNull(request)
            assertTrue(request!!.maxSuggestionCount > 0)

            val chipButton = Button(keyboard).apply { text = "testuser@example.com" }
            val controller = keyboard.getAutofillControllerForTesting()
            controller.applyChipsForTesting(listOf(chipButton))

            val layout = keyboard.getLayoutManagerForTesting()
            assertTrue(controller.currentState.isVisible)
            assertEquals(View.VISIBLE, layout.autofillChipsScroll?.visibility)

            keyboard.onFinishInputView(finishingInput = true)
            ShadowLooper.idleMainLooper()
            assertEquals(View.GONE, layout.autofillChipsScroll?.visibility)
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    fun splitLayoutPartitionsRowsExcludesCenterGapAndRespectsAutoWidthThreshold() {
        assertFalse(
            KeyboardLayoutConfig.shouldUseSplitLayout(
                splitMode = SplitMode.AUTO,
                surfaceWidthPx = 900,
                density = 2f,
                isLandscape = false,
            ),
        )
        assertTrue(
            KeyboardLayoutConfig.shouldUseSplitLayout(
                splitMode = SplitMode.AUTO,
                surfaceWidthPx = 1280,
                density = 2f,
                isLandscape = false,
            ),
        )
        assertTrue(
            KeyboardLayoutConfig.shouldUseSplitLayout(
                splitMode = SplitMode.ALWAYS,
                surfaceWidthPx = 720,
                density = 2f,
                isLandscape = false,
            ),
        )

        val letterRows = KeyboardLayoutConfig.withOptionalNumberRow(KeyboardLayoutConfig.qwertyLayout, showNumberRow = true)
        val splitGrid = KeyboardHitboxGrid.build(
            rows = letterRows,
            mode = CustomKeyboard.InputMode.LETTERS,
            capsMode = CustomKeyboard.CapsMode.OFF,
            oneHandedMode = OneHandedMode.OFF,
            oneHandedWidthFactor = 0.8f,
            showNumberRow = true,
            surfaceWidthPx = 1400,
            surfaceHeightPx = 500,
            keyGapPx = 6,
            splitMode = SplitMode.ALWAYS,
            splitGapPx = 220,
        )

        val gap = splitGrid.centerGapBounds!!
        assertEquals(SplitMode.ALWAYS, splitGrid.splitMode)
        assertNull(splitGrid.hitTestKey(gap.centerX(), gap.centerY()))

        val numLeft = splitGrid.findKey("5")!!
        val numRight = splitGrid.findKey("6")!!
        assertTrue(numLeft.bounds.right <= gap.left + 0.5f)
        assertTrue(numRight.bounds.left >= gap.right - 0.5f)

        val letterLeft = splitGrid.findKey("t")!!
        val letterRight = splitGrid.findKey("y")!!
        assertTrue(letterLeft.bounds.right <= gap.left + 0.5f)
        assertTrue(letterRight.bounds.left >= gap.right - 0.5f)

        val symbolGrid = KeyboardHitboxGrid.build(
            rows = KeyboardLayoutConfig.symbolsLayout,
            mode = CustomKeyboard.InputMode.SYMBOLS,
            capsMode = CustomKeyboard.CapsMode.OFF,
            oneHandedMode = OneHandedMode.OFF,
            oneHandedWidthFactor = 0.8f,
            showNumberRow = false,
            surfaceWidthPx = 1400,
            surfaceHeightPx = 500,
            keyGapPx = 6,
            splitMode = SplitMode.ALWAYS,
            splitGapPx = 220,
        )
        val symGap = symbolGrid.centerGapBounds!!
        assertNull(symbolGrid.hitTestKey(symGap.centerX(), symGap.centerY()))
        assertTrue(symbolGrid.findKey("_")!!.bounds.right <= symGap.left + 0.5f)
        assertTrue(symbolGrid.findKey("-")!!.bounds.left >= symGap.right - 0.5f)
    }

    @Test
    fun floatingControllerSnapsWithin16DpAndClampsAcrossOrientationChanges() {
        var committedX = -1f
        var committedY = -1f
        val controller = KeyboardFloatingController(
            densityProvider = { 2.0f },
            onPositionCommitted = { x, y ->
                committedX = x
                committedY = y
            },
        )
        controller.updateFloatingProfile(
            enabled = true,
            normalizedX = 0.5f,
            normalizedY = 0.5f,
            opacity = 0.8f,
        )
        val initial = controller.updateViewportAndCardSize(
            displayWidthPx = 1200,
            displayHeightPx = 2000,
            safeTopPx = 100,
            cardWidthPx = 600,
            cardHeightPx = 400,
        )
        assertEquals(300, initial.left)
        assertEquals(0.8f, controller.opacity, 0.001f)

        controller.onDragDelta(dxPx = -280f, dyPx = -730f)
        val snapped = controller.onDragFinished()
        assertEquals(0, snapped.left)
        assertEquals(100, snapped.top)
        assertEquals(0f, committedX, 0.001f)
        assertEquals(0f, committedY, 0.001f)

        controller.updateFloatingProfile(enabled = true, normalizedX = 1f, normalizedY = 1f, opacity = 0.9f)
        controller.clampToViewport(displayWidthPx = 900, displayHeightPx = 700, safeTopPx = 50)
        val rotatedRect = controller.updateViewportAndCardSize(
            displayWidthPx = 900,
            displayHeightPx = 700,
            safeTopPx = 50,
            cardWidthPx = 600,
            cardHeightPx = 400,
        )
        assertTrue(rotatedRect.left >= 0)
        assertTrue(rotatedRect.right <= 900)
        assertTrue(rotatedRect.top >= 50)
        assertTrue(rotatedRect.bottom <= 700)
    }

    @Test
    fun inputViewInsideImeFrameLayoutMeasuresAndLaysOutWithoutClassCastException() {
        val (keyboard, _) = createStartedKeyboard("") { prefs ->
            prefs.edit(commit = true) {
                putBoolean(KeyboardSettingsRepository.PREF_KEY_FLOATING_MODE_ENABLED, false)
            }
        }
        try {
            val layout = keyboard.getLayoutManagerForTesting()
            val inputView = layout.floatingHostLayout ?: layout.createRootLayout()
            (inputView.parent as? ViewGroup)?.removeView(inputView)

            val decorFrame = FrameLayout(keyboard)
            val contentLinear = LinearLayout(keyboard).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }
            val inputFrame = FrameLayout(keyboard).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
            decorFrame.addView(contentLinear)
            contentLinear.addView(inputFrame)
            inputFrame.addView(inputView)

            val widthSpec = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
            val heightSpec = View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.AT_MOST)

            decorFrame.measure(widthSpec, heightSpec)
            decorFrame.layout(0, 0, 1080, decorFrame.measuredHeight)
            assertTrue(inputView.layoutParams is ViewGroup.MarginLayoutParams)

            layout.updateErgonomicSettings(
                showNumberRow = false,
                oneHandedMode = OneHandedMode.OFF,
                oneHandedWidthFactor = 0.82f,
                floatingModeEnabled = true,
                floatingOpacity = 0.9f,
            )
            layout.keyboardSurfaceView?.layout(0, 0, 900, 420)
            ShadowLooper.idleMainLooper()
            assertTrue(inputView.layoutParams is ViewGroup.MarginLayoutParams)

            decorFrame.measure(widthSpec, heightSpec)
            decorFrame.layout(0, 0, 1080, decorFrame.measuredHeight)
            assertTrue(inputView.layoutParams is ViewGroup.MarginLayoutParams)

            layout.updateErgonomicSettings(
                showNumberRow = false,
                oneHandedMode = OneHandedMode.OFF,
                oneHandedWidthFactor = 0.82f,
                floatingModeEnabled = false,
                floatingOpacity = 0.9f,
            )
            decorFrame.measure(widthSpec, heightSpec)
            decorFrame.layout(0, 0, 1080, decorFrame.measuredHeight)
            assertTrue(inputView.layoutParams is ViewGroup.MarginLayoutParams)
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    @Config(sdk = [29])
    fun api29WallpaperColorsDeriveDistinctHighContrastLightDarkPalettesAndFallback() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val manager = KeyboardThemeManager(context)
        manager.loadPreferences()
        manager.setSavedThemePreset(KeyboardThemeManager.ThemePreset.SYSTEM_DYNAMIC)

        var activeWallpaper: WallpaperColors? = WallpaperColors(
            Color.valueOf(0xFFC62828.toInt()),
            Color.valueOf(0xFFFF8F00.toInt()),
            Color.valueOf(0xFF00ACC1.toInt()),
        )
        KeyboardThemeManager.wallpaperColorsProviderForTesting = { activeWallpaper }
        try {
            manager.setSavedThemeMode(KeyboardThemeManager.ThemeMode.LIGHT)
            manager.loadPreferences()
            manager.initPalette(isPrivateMode = false)
            assertEquals(KeyboardThemeManager.DynamicColorSource.WALLPAPER, manager.dynamicColorSource)
            val lightBg = manager.paletteBackgroundColor
            val lightKey = manager.paletteKeyBackgroundColor
            val lightSig = manager.lastWallpaperSignature
            assertTrue(
                "Light wallpaper key contrast must be >= 4.5:1",
                KeyboardColorUtils.contrastRatio(manager.paletteTextColor, lightKey) >= 4.5,
            )

            manager.setSavedThemeMode(KeyboardThemeManager.ThemeMode.DARK)
            manager.loadPreferences()
            manager.initPalette(isPrivateMode = false)
            assertEquals(KeyboardThemeManager.DynamicColorSource.WALLPAPER, manager.dynamicColorSource)
            val darkBg = manager.paletteBackgroundColor
            val darkKey = manager.paletteKeyBackgroundColor
            assertNotEquals(lightBg, darkBg)
            assertNotEquals(lightKey, darkKey)
            assertTrue(
                "Dark wallpaper key contrast must be >= 4.5:1",
                KeyboardColorUtils.contrastRatio(manager.paletteTextColor, darkKey) >= 4.5,
            )

            activeWallpaper = WallpaperColors(
                Color.valueOf(0xFF1565C0.toInt()),
                Color.valueOf(0xFF767676.toInt()),
                Color.valueOf(0xFF26A69A.toInt()),
            )
            manager.initPalette(isPrivateMode = false)
            assertNotEquals(lightSig, manager.lastWallpaperSignature)
            assertNotEquals(darkKey, manager.paletteKeyBackgroundColor)
            assertTrue(
                "Updated wallpaper key contrast must remain >= 4.5:1",
                KeyboardColorUtils.contrastRatio(manager.paletteTextColor, manager.paletteKeyBackgroundColor) >= 4.5,
            )

            activeWallpaper = null
            manager.initPalette(isPrivateMode = false)
            assertEquals(KeyboardThemeManager.DynamicColorSource.FALLBACK, manager.dynamicColorSource)
            assertEquals(0, manager.lastWallpaperSignature)
            assertTrue(
                "Fallback key contrast must remain >= 4.5:1",
                KeyboardColorUtils.contrastRatio(manager.paletteTextColor, manager.paletteKeyBackgroundColor) >= 4.5,
            )
        } finally {
            KeyboardThemeManager.wallpaperColorsProviderForTesting = null
        }
    }

    @Test
    @Config(sdk = [30])
    fun api30WallpaperColorsSupportLiveRefreshAndListenerCleanup() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val manager = KeyboardThemeManager(context)
        manager.loadPreferences()
        manager.setSavedThemePreset(KeyboardThemeManager.ThemePreset.SYSTEM_DYNAMIC)

        val warmWallpaper = WallpaperColors(
            Color.valueOf(0xFF6A1B9A.toInt()),
            Color.valueOf(0xFFAD1457.toInt()),
            Color.valueOf(0xFFFFB300.toInt()),
        )
        KeyboardThemeManager.wallpaperColorsProviderForTesting = { warmWallpaper }
        try {
            manager.registerWallpaperColorsListener(Handler(Looper.getMainLooper())) {}
            manager.initPalette(isPrivateMode = false)
            assertEquals(KeyboardThemeManager.DynamicColorSource.WALLPAPER, manager.dynamicColorSource)
            assertTrue(
                KeyboardColorUtils.contrastRatio(manager.paletteTextColor, manager.paletteKeyBackgroundColor) >= 4.5,
            )
            manager.unregisterWallpaperColorsListener()
        } finally {
            KeyboardThemeManager.wallpaperColorsProviderForTesting = null
        }
    }

    @Test
    fun floatingInsetsPreserveFullHostHeightUpdateOnAccessoryToggleAndAvoidDuplicatePlusHighlight() {
        val (keyboard, _) = createStartedKeyboard { prefs ->
            prefs.edit(commit = true) {
                putBoolean(KeyboardSettingsRepository.PREF_KEY_FLOATING_MODE_ENABLED, true)
                putFloat(KeyboardSettingsRepository.PREF_KEY_FLOATING_X, 0.5f)
                putFloat(KeyboardSettingsRepository.PREF_KEY_FLOATING_Y, 0.5f)
            }
        }
        try {
            val layout = keyboard.getLayoutManagerForTesting()
            val inputView = layout.floatingHostLayout!!
            val widthSpec = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
            val heightSpec = View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.AT_MOST)
            inputView.measure(widthSpec, heightSpec)
            inputView.layout(0, 0, 1080, 1920)
            ShadowLooper.idleMainLooper()

            val insets = InputMethodService.Insets()
            keyboard.onComputeInsets(insets)
            assertEquals(InputMethodService.Insets.TOUCHABLE_INSETS_REGION, insets.touchableInsets)
            assertTrue("Floating contentTopInsets must equal full host window height (>0)", insets.contentTopInsets > 0)
            assertEquals(insets.visibleTopInsets, insets.contentTopInsets)

            val initialRect = keyboard.getFloatingControllerForTesting().getTouchableRegionRect()!!
            val heightBeforeAccessory = initialRect.height()
            layout.renderClipboardSuggestions(listOf(ClipboardRepository.ClipboardEntry("1", "clipped item")))
            layout.rootLayout?.let { root ->
                root.measure(
                    View.MeasureSpec.makeMeasureSpec(initialRect.width(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.AT_MOST),
                )
                root.layout(0, 0, root.measuredWidth, root.measuredHeight)
            }
            ShadowLooper.idleMainLooper()
            val heightAfterAccessory = keyboard.getFloatingControllerForTesting().getTouchableRegionRect()!!.height()
            assertTrue(
                "Accessory visibility toggle must increase floating card height ($heightAfterAccessory vs $heightBeforeAccessory)",
                heightAfterAccessory > heightBeforeAccessory,
            )

            KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.SetInputMode("symbols"))
            ShadowLooper.idleMainLooper()
            val grid = layout.currentHitboxGrid()!!
            val plusKeys = grid.keys.filter { it.lowerKey == "+" }
            assertEquals(2, plusKeys.size)
            val surface = layout.keyboardSurfaceView!!
            surface.setPressedKey(plusKeys[0].lowerKey, plusKeys[0].bounds)
            assertTrue(surface.isKeyPressedForTesting(plusKeys[0]))
            assertFalse("Second duplicate '+' key must not dual-highlight", surface.isKeyPressedForTesting(plusKeys[1]))
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    fun punctuationAndSendEnterTriggerRetroactiveCorrectionAndMidWordPrefixStaysStable() {
        val (keyboard, ic) = createStartedKeyboard("todo esta bien") { prefs ->
            prefs.edit(commit = true) {
                putString(KeyboardSettingsRepository.PREF_KEY_AUTOCOMPLETE_MODE, "BOTH")
                putBoolean(KeyboardThemeManager.PREF_KEY_FEATURE_AUTOCORRECT_ENABLED, true)
                putBoolean(KeyboardThemeManager.PREF_KEY_FEATURE_AUTO_SPACE_ENABLED, false)
            }
        }
        try {
            val coord = keyboard.getSuggestionCoordinatorForTesting()
            coord.applyAutocompleteMode(KeyboardSuggestionCoordinator.AutocompleteMode.BOTH, persist = false)
            coord.getRetroactiveCorrectorForTesting().recordCommittedToken("todo", isProtected = false, timestampMs = 1_000L)
            coord.getRetroactiveCorrectorForTesting().recordCommittedToken("esta", isProtected = false, timestampMs = 1_100L)

            val periodKey = keyboard.getLayoutManagerForTesting().currentHitboxGrid()?.findKey(".")!!
            val surface = keyboard.getLayoutManagerForTesting().keyboardSurfaceView!!
            val t0 = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, periodKey.centerX, periodKey.centerY, 0)
            val up = MotionEvent.obtain(t0, t0 + 15L, MotionEvent.ACTION_UP, periodKey.centerX, periodKey.centerY, 0)
            surface.dispatchTouchEvent(down)
            surface.dispatchTouchEvent(up)
            down.recycle()
            up.recycle()
            ShadowLooper.idleMainLooper()

            assertEquals("todo está bien.", ic.currentText())

            ic.setTextAndSelection("dijo si ayer", 12, 12)
            coord.getRetroactiveCorrectorForTesting().recordCommittedToken("dijo", isProtected = false, timestampMs = 2_000L)
            coord.getRetroactiveCorrectorForTesting().recordCommittedToken("si", isProtected = false, timestampMs = 2_100L)
            keyboard.sendEnter()
            ShadowLooper.idleMainLooper()
            assertTrue("Expected retroactive correction before/at Enter, got: ${ic.currentText()}", ic.currentText().startsWith("dijo sí ayer"))

            val enSnap = coord.buildSnapshotForTesting(sequenceOf("always 6000", "all 5500"))
            val esSnap = coord.buildSnapshotForTesting(sequenceOf("al 5500", "mañana 5000"))
            coord.applySnapshotForTesting(LanguageCode.ES, esSnap)
            coord.applySnapshotForTesting(LanguageCode.EN, enSnap)
            ic.setTextAndSelection("al", 2, 2)
            coord.updateSuggestions()
            ShadowLooper.idleMainLooper()
            assertEquals("en", coord.activeLanguageIdForTesting())

            ic.setTextAndSelection("mañana ", 7, 7)
            coord.updateSuggestions()
            ShadowLooper.idleMainLooper()
            assertEquals("es", coord.activeLanguageIdForTesting())
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    fun floatingInsetsPasswordCollapseCopySelectionAndAutocorrectMinLengthHold() {
        val (keyboard, ic) = createStartedKeyboard("") { prefs ->
            prefs.edit(commit = true) {
                putBoolean(KeyboardSettingsRepository.PREF_KEY_FLOATING_MODE_ENABLED, true)
                putFloat(KeyboardSettingsRepository.PREF_KEY_FLOATING_X, 0.5f)
                putFloat(KeyboardSettingsRepository.PREF_KEY_FLOATING_Y, 1.0f)
                putBoolean(KeyboardThemeManager.PREF_KEY_IS_SUGGESTIONS_ENABLED, true)
                putBoolean(KeyboardThemeManager.PREF_KEY_FEATURE_CLIPBOARD_ENABLED, true)
                putBoolean(KeyboardThemeManager.PREF_KEY_FEATURE_AUTOCORRECT_ENABLED, true)
            }
        }
        try {
            val layout = keyboard.getLayoutManagerForTesting()
            val host = layout.floatingHostLayout!!
            val root = layout.rootLayout!!
            host.layout(0, 0, 1080, 1200)
            root.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY),
            )
            root.layout(0, 0, 800, 500)
            layout.applyFloatingContainerLayout()
            val rect = keyboard.getFloatingControllerForTesting().getTouchableRegionRect()!!
            assertTrue("Bottom-docked floating card must not exceed host height 1200", rect.bottom <= 1200)

            ClipboardRepository.setClipboardItems(listOf(ClipboardRepository.ClipboardEntry(null, "stale")))
            ic.setTextAndSelection("freshcopy", 0, 9)
            layout.selectionActionsContainer
            keyboard.onUpdateSelection(0, 0, 0, 9, -1, -1)
            val copyBtn = (0 until (layout.selectionActionsContainer?.childCount ?: 0))
                .mapNotNull { layout.selectionActionsContainer?.getChildAt(it) as? Button }
                .firstOrNull()
            assertNotNull(copyBtn)
            copyBtn?.performClick()
            assertEquals("freshcopy", ClipboardRepository.clipboardItems.value.firstOrNull()?.content)

            val passwordInfo = EditorInfo().apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            keyboard.onStartInputView(passwordInfo, restarting = false)
            ShadowLooper.idleMainLooper()
            assertEquals(View.GONE, layout.suggestionsContainer?.visibility)

            keyboard.onStartInputView(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, restarting = false)
            val coord = keyboard.getSuggestionCoordinatorForTesting()
            val snap = coord.buildSnapshotForTesting(sequenceOf("ax 5000", "hello 5000"))
            coord.applySnapshotForTesting(LanguageCode.EN, snap)
            ic.setTextAndSelection("xz", 2, 2)
            assertFalse(
                coord.tryAutoCorrectOnSpace(
                    inputConnection = ic,
                    inputProcessor = keyboard.getInputProcessorForTesting(),
                    allowCorrection = true,
                ),
            )
        } finally {
            ClipboardRepository.setClipboardItems(emptyList())
            keyboard.onDestroy()
        }
    }
}
