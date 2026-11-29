package com.package.name.keyboard.state

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.graphics.Color
import android.util.TypedValue
import androidx.core.content.edit
import com.package.name.keyboard.engine.KeyboardSuggestionCoordinator
import com.package.name.keyboard.models.KeyboardLayoutConfig
import com.package.name.keyboard.models.LayoutStyle
import com.package.name.keyboard.ui.KeyboardThemeManager
import kotlin.math.max

data class KeyboardDimensions(
    val px1: Int = 0,
    val px4: Int = 0,
    val px6: Int = 0,
    val px8: Int = 0,
    val px10: Int = 0,
    val px36: Int = 0,
    val px44: Int = 0,
    val px52: Int = 0,
    val px56: Int = 0,
    val px64: Int = 0,
    val keyTextSizePx: Float = 0f,
    val keyGapPx: Int = 0,
    val keyMinWidthPx: Int = 0,
    val keyMinHeightPx: Int = 0,
    val keyMinWideWidthPx: Int = 0,
    val keyRowHeightPx: Int = 0,
    val suggestionBarHeightPx: Int = 0,
    val selectionBarHeightPx: Int = 0,
    val clipboardBarHeightPx: Int = 0,
    val suggestionTextSizePx: Float = 0f,
    val selectionTextSizePx: Float = 0f,
    val clipboardTextSizePx: Float = 0f,
    val keyPreviewTextSizePx: Float = 0f,
    val accentTextSizePx: Float = 0f,
    val hintTextSizeFactor: Float = 0.6f,
    val keyPaddingHorizontalPx: Int = 0,
    val keyPaddingVerticalPx: Int = 0,
    val keyPreviewPaddingPx: Int = 0,
    val keyPreviewBorderWidthPx: Int = 0,
    val keyElevationPx: Float = 0f,
    val spaceSwipeStartThresholdPx: Float = 0f,
    val spaceSwipeStepPx: Float = 0f,
    val spaceSwipeVerticalStepPx: Float = 0f,
    val backspaceSwipeThresholdPx: Float = 0f,
    val touchSlopPx: Float = 0f,
    val accentSwipeThresholdPx: Float = 0f,
    val spaceSwipeEdgeThresholdPx: Float = 0f,
)

data class KeyboardRuntimeSettings(
    val keyboardHeightFactor: Float = 1.0f,
    val longPressDelayMs: Long = 400L,
    val edgeRepeatIntervalMs: Long = 150L,
    val backspaceInitialIntervalMs: Long = 260L,
    val backspaceAccelerationMs: Long = 30L,
    val backspaceMinIntervalMs: Long = 70L,
    val doubleTapThresholdMs: Long = 350L,
    val backspaceMultiTapWindowMs: Long = 450L,
    val backspaceMultiTapCount: Int = 3,
    val doubleSpaceWindowMs: Long = 800L,
    val doubleSpaceLookbackChars: Int = 6,
    val deleteWordLookbackChars: Int = 120,
    val autoCapLookbackChars: Int = 200,
    val currentWordLookbackChars: Int = 50,
    val autoPunctuationChars: String = ".,;:?! )",
    val autoCapSentenceDelimiters: String = ".:;?!\n",
    val pasteAddsTrailingSpace: Boolean = true,
    val autoCorrectThresholdShort: Double = 0.75,
    val autoCorrectThresholdMedium: Double = 0.70,
    val autoCorrectThresholdLong: Double = 0.65,
    val maxSuggestions: Int = 3,
    val vibrationDurationMs: Int = 0,
    val soundVolume: Float = 1f,
    val soundRate: Float = 1f,
    val vibrationAmplitude: Int = -1,
    val vibrationPattern: LongArray? = null,
    val vibrationPatternRepeat: Int = -1,
)

class KeyboardSettingsRepository(context: Context) {
    val prefs: SharedPreferences =
        context.getSharedPreferences(KeyboardThemeManager.PREFS_NAME, Context.MODE_PRIVATE)

    fun loadRuntimeSettings(themeManager: KeyboardThemeManager): KeyboardRuntimeSettings {
        val radiusDp = prefs.getInt(KeyboardThemeManager.PREF_KEY_CORNER_RADIUS, 6)
        val dm = themeManager
        dm.customThemeEnabled = prefs.getBoolean(KeyboardThemeManager.PREF_KEY_CUSTOM_THEME_ENABLED, false)
        dm.customBgColor = prefs.getInt(KeyboardThemeManager.PREF_KEY_CUSTOM_BG_COLOR, Color.BLACK)
        dm.customKeyColor = prefs.getInt(KeyboardThemeManager.PREF_KEY_CUSTOM_KEY_COLOR, Color.DKGRAY)
        dm.customAccentColor = prefs.getInt(KeyboardThemeManager.PREF_KEY_CUSTOM_ACCENT_COLOR, Color.BLUE)
        dm.customTextColor = prefs.getInt(KeyboardThemeManager.PREF_KEY_CUSTOM_TEXT_COLOR, Color.WHITE)
        dm.customCapsNeutralColor = prefs.getInt(KeyboardThemeManager.PREF_KEY_CUSTOM_CAPS_NEUTRAL_COLOR, 0)
        dm.customCapsMediumColor = prefs.getInt(KeyboardThemeManager.PREF_KEY_CUSTOM_CAPS_MEDIUM_COLOR, 0)
        dm.customCapsStrongColor = prefs.getInt(KeyboardThemeManager.PREF_KEY_CUSTOM_CAPS_STRONG_COLOR, 0)
        dm.customCapsStrongTextColor = prefs.getInt(KeyboardThemeManager.PREF_KEY_CUSTOM_CAPS_STRONG_TEXT_COLOR, Color.WHITE)

        val patternStr = prefs.getString(PREF_KEY_VIBRATION_PATTERN, null)

        return KeyboardRuntimeSettings(
            keyboardHeightFactor = prefs.getFloat(PREF_KEY_KEYBOARD_HEIGHT_FACTOR, 1.0f),
            longPressDelayMs = prefs.getLong(PREF_KEY_LONG_PRESS_DELAY, 400L),
            edgeRepeatIntervalMs = prefs.getLong(PREF_KEY_EDGE_REPEAT_INTERVAL, 150L),
            backspaceInitialIntervalMs = prefs.getLong(PREF_KEY_BACKSPACE_INITIAL_INTERVAL, 260L),
            backspaceAccelerationMs = prefs.getLong(PREF_KEY_BACKSPACE_ACCELERATION, 30L),
            backspaceMinIntervalMs = prefs.getLong(PREF_KEY_BACKSPACE_MIN_INTERVAL, 70L),
            doubleTapThresholdMs = prefs.getLong(PREF_KEY_DOUBLE_TAP_THRESHOLD, 350L),
            backspaceMultiTapWindowMs = prefs.getLong(PREF_KEY_BACKSPACE_MULTI_TAP_WINDOW, 450L),
            backspaceMultiTapCount = prefs.getInt(PREF_KEY_BACKSPACE_MULTI_TAP_COUNT, 3),
            doubleSpaceWindowMs = prefs.getLong(PREF_KEY_DOUBLE_SPACE_WINDOW, 800L),
            doubleSpaceLookbackChars = prefs.getInt(PREF_KEY_DOUBLE_SPACE_LOOKBACK, 6),
            deleteWordLookbackChars = prefs.getInt(PREF_KEY_DELETE_WORD_LOOKBACK, 120),
            autoCapLookbackChars = prefs.getInt(PREF_KEY_AUTOCAP_LOOKBACK, 200),
            currentWordLookbackChars = prefs.getInt(PREF_KEY_CURRENT_WORD_LOOKBACK, 50),
            autoPunctuationChars = prefs.getString(PREF_KEY_AUTO_PUNCTUATION_CHARS, ".,;:?!)") ?: ".,;:?!)",
            autoCapSentenceDelimiters = prefs.getString(PREF_KEY_AUTOCAP_DELIMITERS, ".:;?!\n") ?: ".:;?!\n",
            pasteAddsTrailingSpace = prefs.getBoolean(PREF_KEY_PASTE_ADD_SPACE, true),
            autoCorrectThresholdShort = prefs.getFloat(PREF_KEY_AUTOCORRECT_THRESHOLD_SHORT, 0.75f).toDouble().coerceIn(0.0, 1.0),
            autoCorrectThresholdMedium = prefs.getFloat(PREF_KEY_AUTOCORRECT_THRESHOLD_MEDIUM, 0.70f).toDouble().coerceIn(0.0, 1.0),
            autoCorrectThresholdLong = prefs.getFloat(PREF_KEY_AUTOCORRECT_THRESHOLD_LONG, 0.65f).toDouble().coerceIn(0.0, 1.0),
            maxSuggestions = prefs.getInt(PREF_KEY_MAX_SUGGESTIONS, 3).coerceAtLeast(1),
            vibrationDurationMs = prefs.getInt(PREF_KEY_VIBRATION_DURATION, 0),
            soundVolume = prefs.getFloat(PREF_KEY_SOUND_VOLUME, 1f),
            soundRate = prefs.getFloat(PREF_KEY_SOUND_RATE, 1f),
            vibrationAmplitude = prefs.getInt(PREF_KEY_VIBRATION_AMPLITUDE, -1),
            vibrationPattern = parseVibrationPattern(patternStr),
            vibrationPatternRepeat = prefs.getInt(PREF_KEY_VIBRATION_PATTERN_REPEAT, -1),
        ).also {
            // Keep cornerRadiusPx aligned with current prefs when dimensions are refreshed.
            dm.cornerRadiusPx = (TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                radiusDp.toFloat(),
                Resources.getSystem().displayMetrics,
            )).toInt()
        }
    }

    fun loadDimensions(
        resources: Resources,
        themeManager: KeyboardThemeManager,
        settings: KeyboardRuntimeSettings,
    ): KeyboardDimensions {
        fun dp(value: Int): Int = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics,
        ).toInt()

        fun sp(value: Float): Float = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            value,
            resources.displayMetrics,
        )

        val radiusDp = prefs.getInt(KeyboardThemeManager.PREF_KEY_CORNER_RADIUS, 6)
        themeManager.cornerRadiusPx = dp(radiusDp)

        val heightFactor = settings.keyboardHeightFactor
        val keyGapPx = dp(prefs.getInt(PREF_KEY_KEY_GAP, 1))
        val px1 = keyGapPx
        val px4 = dp(prefs.getInt(PREF_KEY_SPACING_4_DP, 4))
        val px6 = dp(prefs.getInt(PREF_KEY_SPACING_6_DP, 6))
        val px8 = dp(prefs.getInt(PREF_KEY_SPACING_8_DP, 8))
        val px10 = dp(prefs.getInt(PREF_KEY_SPACING_10_DP, 10))
        val px36 = dp(prefs.getInt(PREF_KEY_SPACING_36_DP, 36))

        val keyMinWidthPx = dp(themeManager.keyMinWidthDp)
        val keyMinWideWidthPx = dp(themeManager.keyMinWideWidthDp)
        val keyMinHeightPx = (dp(themeManager.keyMinHeightDp) * heightFactor).toInt()
        val keyRowHeightPx = (dp(themeManager.keyRowHeightDp) * heightFactor).toInt()

        val requestedSuggestionBarHeightPx = (dp(themeManager.suggestionBarHeightDp) * heightFactor).toInt()
        val requestedSelectionBarHeightPx = (dp(themeManager.selectionBarHeightDp) * heightFactor).toInt()
        val requestedClipboardBarHeightPx = (dp(themeManager.clipboardBarHeightDp) * heightFactor).toInt()

        val suggestionBarHeightPx = max(requestedSuggestionBarHeightPx, keyMinHeightPx + px4 + px8 + px10 + (px1 * 2))
        val selectionBarHeightPx = max(requestedSelectionBarHeightPx, keyMinHeightPx + px6 + px4 + (px1 * 2))
        val clipboardBarHeightPx = max(requestedClipboardBarHeightPx, keyMinHeightPx + px4 + px6 + (px1 * 2))

        return KeyboardDimensions(
            px1 = px1,
            px4 = px4,
            px6 = px6,
            px8 = px8,
            px10 = px10,
            px36 = px36,
            px44 = keyMinHeightPx,
            px52 = (dp(52) * heightFactor).toInt(),
            px56 = keyRowHeightPx,
            px64 = keyMinWideWidthPx,
            keyTextSizePx = sp(themeManager.keyTextSizeSp) * heightFactor,
            keyGapPx = keyGapPx,
            keyMinWidthPx = keyMinWidthPx,
            keyMinHeightPx = keyMinHeightPx,
            keyMinWideWidthPx = keyMinWideWidthPx,
            keyRowHeightPx = keyRowHeightPx,
            suggestionBarHeightPx = suggestionBarHeightPx,
            selectionBarHeightPx = selectionBarHeightPx,
            clipboardBarHeightPx = clipboardBarHeightPx,
            suggestionTextSizePx = sp(themeManager.suggestionTextSizeSp) * heightFactor,
            selectionTextSizePx = sp(themeManager.selectionTextSizeSp) * heightFactor,
            clipboardTextSizePx = sp(themeManager.clipboardTextSizeSp) * heightFactor,
            keyPreviewTextSizePx = sp(themeManager.keyPreviewTextSizeSp) * heightFactor,
            accentTextSizePx = sp(themeManager.accentTextSizeSp) * heightFactor,
            hintTextSizeFactor = themeManager.hintTextSizeFactor.coerceIn(0.2f, 1f),
            keyPaddingHorizontalPx = dp(themeManager.keyPaddingHorizontalDp),
            keyPaddingVerticalPx = dp(themeManager.keyPaddingVerticalDp),
            keyPreviewPaddingPx = dp(themeManager.keyPreviewPaddingDp),
            keyPreviewBorderWidthPx = dp(themeManager.keyPreviewBorderWidthDp),
            keyElevationPx = dp(themeManager.keyElevationDp).toFloat(),
            spaceSwipeStartThresholdPx = dp(prefs.getInt(PREF_KEY_SWIPE_THRESHOLD, 6)).toFloat(),
            spaceSwipeStepPx = dp(prefs.getInt(PREF_KEY_SWIPE_H_STEP, 12)).toFloat(),
            spaceSwipeVerticalStepPx = dp(prefs.getInt(PREF_KEY_SWIPE_V_STEP, 24)).toFloat(),
            backspaceSwipeThresholdPx = dp(prefs.getInt(PREF_KEY_BACKSPACE_SWIPE_THRESHOLD, 36)).toFloat(),
            touchSlopPx = dp(prefs.getInt(PREF_KEY_TOUCH_SLOP_DP, 10)).toFloat(),
            accentSwipeThresholdPx = dp(prefs.getInt(PREF_KEY_ACCENT_SWIPE_THRESHOLD_DP, 20)).toFloat(),
            spaceSwipeEdgeThresholdPx = dp(prefs.getInt(PREF_KEY_EDGE_SWIPE_THRESHOLD_DP, 36)).toFloat(),
        )
    }

    internal fun getOrInitSavedLayoutStyle(): LayoutStyle {
        val raw = prefs.getString(PREF_KEY_LAYOUT_STYLE, null)
        if (!raw.isNullOrBlank()) {
            return LayoutStyle.entries.firstOrNull { it.prefValue == raw } ?: LayoutStyle.QWERTY
        }
        prefs.edit { putString(PREF_KEY_LAYOUT_STYLE, LayoutStyle.QWERTY.prefValue) }
        return LayoutStyle.QWERTY
    }

    internal fun setSavedLayoutStyle(style: LayoutStyle) {
        prefs.edit { putString(PREF_KEY_LAYOUT_STYLE, style.prefValue) }
    }

    fun loadLayoutFromPrefs(key: String): List<List<String>>? {
        return KeyboardLayoutConfig.parseLayoutString(prefs.getString(key, null))
    }

    fun loadKeyWeightOverrides(): Map<String, Float> {
        return KeyboardLayoutConfig.parseKeyWeights(prefs.getString(PREF_KEY_KEY_WEIGHTS, ""))
    }

    fun loadTopRowMapOverrides(): Map<String, List<String>> {
        return KeyboardLayoutConfig.parseTopRowMap(prefs.getString(PREF_KEY_TOP_ROW_MAP, ""))
            ?: KeyboardLayoutConfig.defaultTopRowMap
    }

    fun saveCustomLayouts(
        letters: String,
        symbols: String,
        special: String,
        weights: String,
        topRow: String,
    ) {
        prefs.edit {
            putString(PREF_KEY_LAYOUT_LETTERS, letters)
            putString(PREF_KEY_LAYOUT_SYMBOLS, symbols)
            putString(PREF_KEY_LAYOUT_SPECIAL, special)
            putString(PREF_KEY_KEY_WEIGHTS, weights)
            putString(PREF_KEY_TOP_ROW_MAP, topRow)
        }
    }

    fun loadUserDictionary(): MutableSet<String> {
        val saved = prefs.getStringSet(PREF_KEY_USER_DICTIONARY, emptySet())
        return saved?.toMutableSet() ?: mutableSetOf()
    }

    fun saveUserDictionary(words: Set<String>) {
        prefs.edit { putStringSet(PREF_KEY_USER_DICTIONARY, words.toSet()) }
    }

    internal fun getOrInitSavedAutocompleteMode(resources: Resources): KeyboardSuggestionCoordinator.AutocompleteMode {
        val raw = prefs.getString(PREF_KEY_AUTOCOMPLETE_MODE, null)
        if (!raw.isNullOrBlank()) {
            return runCatching { KeyboardSuggestionCoordinator.AutocompleteMode.valueOf(raw) }
                .getOrElse { KeyboardSuggestionCoordinator.AutocompleteMode.EN }
        }

        val languageCode = resources.configuration.locales[0]?.language ?: "en"
        val initial = if (languageCode.startsWith("es", ignoreCase = true)) {
            KeyboardSuggestionCoordinator.AutocompleteMode.ES
        } else {
            KeyboardSuggestionCoordinator.AutocompleteMode.EN
        }
        prefs.edit { putString(PREF_KEY_AUTOCOMPLETE_MODE, initial.name) }
        return initial
    }

    internal fun setSavedAutocompleteMode(mode: KeyboardSuggestionCoordinator.AutocompleteMode) {
        prefs.edit { putString(PREF_KEY_AUTOCOMPLETE_MODE, mode.name) }
    }

    companion object {
        const val PREF_KEY_AUTOCOMPLETE_MODE = "autocomplete_mode"
        const val PREF_KEY_LAYOUT_STYLE = "layout_style"
        const val PREF_KEY_KEYBOARD_HEIGHT_FACTOR = "keyboard_height_factor"
        const val PREF_KEY_KEY_GAP = "key_gap"
        const val PREF_KEY_VIBRATION_DURATION = "vibration_duration"
        const val PREF_KEY_LONG_PRESS_DELAY = "long_press_delay"
        const val PREF_KEY_SWIPE_THRESHOLD = "swipe_threshold"
        const val PREF_KEY_SWIPE_H_STEP = "swipe_h_step"
        const val PREF_KEY_SWIPE_V_STEP = "swipe_v_step"
        const val PREF_KEY_BACKSPACE_SWIPE_THRESHOLD = "backspace_swipe_threshold"
        const val PREF_KEY_BACKSPACE_INITIAL_INTERVAL = "backspace_initial_interval"
        const val PREF_KEY_BACKSPACE_ACCELERATION = "backspace_acceleration"
        const val PREF_KEY_BACKSPACE_MIN_INTERVAL = "backspace_min_interval"
        const val PREF_KEY_DOUBLE_TAP_THRESHOLD = "double_tap_threshold"
        const val PREF_KEY_BACKSPACE_MULTI_TAP_WINDOW = "backspace_multi_tap_window"
        const val PREF_KEY_BACKSPACE_MULTI_TAP_COUNT = "backspace_multi_tap_count"
        const val PREF_KEY_DOUBLE_SPACE_WINDOW = "double_space_window"
        const val PREF_KEY_DOUBLE_SPACE_LOOKBACK = "double_space_lookback"
        const val PREF_KEY_DELETE_WORD_LOOKBACK = "delete_word_lookback"
        const val PREF_KEY_AUTOCAP_LOOKBACK = "autocap_lookback"
        const val PREF_KEY_CURRENT_WORD_LOOKBACK = "current_word_lookback"
        const val PREF_KEY_AUTO_PUNCTUATION_CHARS = "auto_punctuation_chars"
        const val PREF_KEY_AUTOCAP_DELIMITERS = "autocap_delimiters"
        const val PREF_KEY_PASTE_ADD_SPACE = "paste_add_space"
        const val PREF_KEY_AUTOCORRECT_THRESHOLD_SHORT = "autocorrect_threshold_short"
        const val PREF_KEY_AUTOCORRECT_THRESHOLD_MEDIUM = "autocorrect_threshold_medium"
        const val PREF_KEY_AUTOCORRECT_THRESHOLD_LONG = "autocorrect_threshold_long"
        const val PREF_KEY_SOUND_VOLUME = "sound_volume"
        const val PREF_KEY_SOUND_RATE = "sound_rate"
        const val PREF_KEY_VIBRATION_PATTERN = "vibration_pattern"
        const val PREF_KEY_VIBRATION_PATTERN_REPEAT = "vibration_pattern_repeat"
        const val PREF_KEY_VIBRATION_AMPLITUDE = "vibration_amplitude"
        const val PREF_KEY_MAX_SUGGESTIONS = "max_suggestions"
        const val PREF_KEY_LAYOUT_LETTERS = "layout_letters"
        const val PREF_KEY_LAYOUT_SYMBOLS = "layout_symbols"
        const val PREF_KEY_LAYOUT_SPECIAL = "layout_special"
        const val PREF_KEY_KEY_WEIGHTS = "key_weights"
        const val PREF_KEY_TOP_ROW_MAP = "top_row_map"
        const val PREF_KEY_TOUCH_SLOP_DP = "touch_slop_dp"
        const val PREF_KEY_ACCENT_SWIPE_THRESHOLD_DP = "accent_swipe_threshold_dp"
        const val PREF_KEY_EDGE_SWIPE_THRESHOLD_DP = "edge_swipe_threshold_dp"
        const val PREF_KEY_EDGE_REPEAT_INTERVAL = "edge_repeat_interval"
        const val PREF_KEY_SPACING_4_DP = "spacing_4_dp"
        const val PREF_KEY_SPACING_6_DP = "spacing_6_dp"
        const val PREF_KEY_SPACING_8_DP = "spacing_8_dp"
        const val PREF_KEY_SPACING_10_DP = "spacing_10_dp"
        const val PREF_KEY_SPACING_36_DP = "spacing_36_dp"
        const val PREF_KEY_USER_DICTIONARY = "user_dictionary"

        fun parseVibrationPattern(raw: String?): LongArray? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split(",", ";", " ", "\n").mapNotNull { it.trim().toLongOrNull() }
            return parts.takeIf { it.isNotEmpty() }?.toLongArray()
        }
    }
}
