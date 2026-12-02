package com.package.name.tests

import android.app.Application
import android.os.SystemClock
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import androidx.test.core.app.ApplicationProvider
import com.package.name.keyboard.CustomKeyboard
import com.package.name.keyboard.contracts.KeyboardCommandRepository
import com.package.name.keyboard.engine.EmojiPredictorEngine
import java.io.File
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
class RichMediaDrawerTest {
    private fun resolveCatalogFile(): File {
        return listOf(
            File("app/native/autocomplete/emoji_catalog.tsv"),
            File("native/autocomplete/emoji_catalog.tsv"),
            File("../../native/autocomplete/emoji_catalog.tsv"),
            File("../../../native/autocomplete/emoji_catalog.tsv"),
        ).first { it.exists() }
    }

    private fun collectButtonTexts(view: View): List<String> {
        val out = mutableListOf<String>()
        if (view is Button) {
            out.add(view.text?.toString().orEmpty())
        } else if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                out.addAll(collectButtonTexts(view.getChildAt(i)))
            }
        }
        return out
    }

    @Test
    fun emojiCatalogParsesBilingualKeywordsCategoriesAndSkinToneVariants() {
        val engine = EmojiPredictorEngine()
        resolveCatalogFile().bufferedReader().useLines { lines ->
            engine.loadCatalogFromLines(lines)
        }
        assertTrue("Expected ~1700+ bundled emojis, got ${engine.catalogSize()}", engine.catalogSize() >= 1700)

        val enRocket = engine.search("rocket", limit = 10)
        val esCohete = engine.search("cohete", limit = 10)
        assertTrue(enRocket.any { it.unicode == "🚀" })
        assertTrue(esCohete.any { it.unicode == "🚀" })

        val waveEntry = engine.search("hola", limit = 10).first { it.unicode == "👋" }
        assertTrue(waveEntry.supportsSkinTone)
        val variants = engine.skinToneVariants(waveEntry)
        assertEquals(5, variants.size)
        assertTrue(variants.first().tonedEmoji.contains("\uD83C\uDFFB"))
    }

    @Test
    fun emojiOnlyDrawerBrowsesCategoriesSearchSkinTonesAndRecentsWithoutMediaTabs() {
        val controller = Robolectric.buildService(CustomKeyboard::class.java).create()
        val keyboard = controller.get()
        try {
            keyboard.onCreateInputView()
            val coordinator = keyboard.getSuggestionCoordinatorForTesting()
            resolveCatalogFile().bufferedReader().useLines { lines ->
                coordinator.getEmojiPredictor().loadCatalogFromLines(lines)
            }

            val ic = FakeInputConnection("")
            keyboard.inputConnectionOverrideForTesting = ic
            keyboard.onStartInputView(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, restarting = false)
            ShadowLooper.idleMainLooper()

            KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.SetInputMode("media"))
            ShadowLooper.idleMainLooper()

            val drawer = keyboard.getRichMediaDrawerForTesting()!!
            assertTrue(keyboard.getLayoutManagerForTesting().keyboardModesContainer?.getChildAt(0) === drawer)

            val buttonTexts = collectButtonTexts(drawer).map { it.lowercase() }
            assertFalse(buttonTexts.contains("images"))
            assertFalse(buttonTexts.contains("imágenes"))
            assertFalse(buttonTexts.contains("gif"))
            assertFalse(buttonTexts.contains("stickers"))

            drawer.selectCategory("retired_stickers_tab")
            assertEquals("smileys", drawer.activeCategory)
            assertTrue(drawer.currentDisplayedEmojiEntries().isNotEmpty())

            drawer.selectCategory("animals")
            assertEquals("animals", drawer.activeCategory)
            val waveEntry = coordinator.getEmojiPredictor().search("hola", limit = 10).first { it.unicode == "👋" }
            val variants = drawer.showSkinToneOptionsForEntry(waveEntry)
            assertEquals(5, variants.size)

            drawer.triggerEmojiSelection("🦄")
            ShadowLooper.idleMainLooper()
            assertEquals("🦄", ic.currentText())
            assertTrue(coordinator.getEmojiPredictor().browseCategory("recents").any { it.unicode == "🦄" })
            assertEquals(1, coordinator.getEmojiPredictor().exportFrequencies()["🦄"])

            drawer.triggerEmojiSelection("👋🏻")
            ShadowLooper.idleMainLooper()
            assertEquals(1, coordinator.getEmojiPredictor().exportFrequencies()["👋🏻"])

            val surface = keyboard.getLayoutManagerForTesting().keyboardSurfaceView!!
            val grid = keyboard.getLayoutManagerForTesting().currentHitboxGrid()!!
            for (ch in listOf("r", "o", "c", "k", "e", "t")) {
                val key = grid.findKey(ch)!!
                val t0 = SystemClock.uptimeMillis()
                val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, key.centerX, key.centerY, 0)
                val up = MotionEvent.obtain(t0, t0 + 15L, MotionEvent.ACTION_UP, key.centerX, key.centerY, 0)
                surface.dispatchTouchEvent(down)
                surface.dispatchTouchEvent(up)
                down.recycle()
                up.recycle()
            }
            ShadowLooper.idleMainLooper()
            assertEquals("rocket", drawer.searchQuery)
            assertTrue(drawer.currentDisplayedEmojiEntries().any { it.unicode == "🚀" })

            val bs = grid.findKey("backspace")!!
            val bt = SystemClock.uptimeMillis()
            val bDown = MotionEvent.obtain(bt, bt, MotionEvent.ACTION_DOWN, bs.centerX, bs.centerY, 0)
            val bUp = MotionEvent.obtain(bt, bt + 15L, MotionEvent.ACTION_UP, bs.centerX, bs.centerY, 0)
            surface.dispatchTouchEvent(bDown)
            surface.dispatchTouchEvent(bUp)
            bDown.recycle()
            bUp.recycle()
            ShadowLooper.idleMainLooper()
            assertEquals("rocke", drawer.searchQuery)

            KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.SetInputMode("letters"))
            ShadowLooper.idleMainLooper()
            assertEquals(View.VISIBLE, keyboard.getLayoutManagerForTesting().keyboardSurfaceView?.visibility)
        } finally {
            keyboard.onDestroy()
        }
    }

    @Test
    fun drawerContentScrollHeightScalesWithDisplayDensity() {
        val baseContext = ApplicationProvider.getApplicationContext<Application>()
        val highDpiConfig = android.content.res.Configuration(baseContext.resources.configuration).apply {
            densityDpi = 480
        }
        val highDpiContext = baseContext.createConfigurationContext(highDpiConfig)
        val theme = com.package.name.keyboard.ui.KeyboardThemeManager(highDpiContext).apply { loadPreferences() }
        val engine = EmojiPredictorEngine()

        val drawer = com.package.name.keyboard.ui.RichMediaDrawerView(
            context = highDpiContext,
            themeManager = theme,
            emojiEngine = engine,
            isLearningAllowed = { false },
            onEmojiSelected = {},
            onCloseDrawer = {},
        )
        val scrollChild = (0 until drawer.childCount)
            .map { drawer.getChildAt(it) }
            .first { it is android.widget.ScrollView }
        val expectedHeight = kotlin.math.round(220f * highDpiContext.resources.displayMetrics.density).toInt().coerceAtLeast(220)
        assertTrue("Expected density-scaled height >= 660 on 480dpi", expectedHeight >= 660)
        assertEquals(expectedHeight, scrollChild.layoutParams.height)
    }
}
