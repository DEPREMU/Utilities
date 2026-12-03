package com.package.name.keyboard.state

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.graphics.Color
import android.os.Build
import android.util.TypedValue
import androidx.core.content.edit
import com.package.name.keyboard.engine.BigramEntry
import com.package.name.keyboard.engine.KeyboardSuggestionCoordinator
import com.package.name.keyboard.engine.TrigramEntry
import com.package.name.keyboard.models.KeyboardColorUtils
import com.package.name.keyboard.models.KeyboardLayoutConfig
import com.package.name.keyboard.models.LayoutStyle
import com.package.name.keyboard.ui.KeyboardThemeManager
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import com.package.name.common.Logger
import org.json.JSONArray
import org.json.JSONObject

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
    val autoPunctuationChars: String = ".,;:?!)",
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
    val showNumberRow: Boolean = false,
    val oneHandedMode: String = "off",
    val oneHandedWidthFactor: Float = 0.82f,
    val floatingModeEnabled: Boolean = false,
    val floatingX: Float = 0.5f,
    val floatingY: Float = 0.75f,
    val floatingOpacity: Float = 0.95f,
    val splitMode: String = "auto",
    val splitGapDp: Int = 88,
    val stylusHandwritingEnabled: Boolean = true,
    val activeLanguagePacks: List<String> = listOf("en", "es"),
    val languagePackManifestUrl: String = KeyboardSettingsRepository.DEFAULT_LANGUAGE_PACK_MANIFEST_URL,
)

class KeyboardSettingsRepository(context: Context) {
    private val appResources: Resources = context.resources
    internal val appFilesDir: File = context.applicationContext?.filesDir ?: context.filesDir
    val prefs: SharedPreferences =
        context.getSharedPreferences(KeyboardThemeManager.PREFS_NAME, Context.MODE_PRIVATE)
    internal var tempWriteInterceptorForTesting: ((File, ByteArray) -> Unit)? = null

    internal enum class SaveBackupResult {
        SAVED,
        STALE_REVISION,
        IO_ERROR,
    }

    internal data class LearnedBackupSnapshot(
        val bigrams: List<BigramEntry> = emptyList(),
        val trigrams: List<TrigramEntry> = emptyList(),
        val emojiFrequencies: Map<String, Int> = emptyMap(),
    )

    fun loadRuntimeSettings(themeManager: KeyboardThemeManager): KeyboardRuntimeSettings {
        val radiusDp = prefs.getInt(KeyboardThemeManager.PREF_KEY_CORNER_RADIUS, 6)
            .coerceIn(MIN_CORNER_RADIUS_DP, MAX_CORNER_RADIUS_DP)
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
            keyboardHeightFactor = prefs.getFloat(PREF_KEY_KEYBOARD_HEIGHT_FACTOR, 1.0f)
                .takeIf { it.isFinite() }?.coerceIn(MIN_HEIGHT_FACTOR, MAX_HEIGHT_FACTOR) ?: 1.0f,
            longPressDelayMs = prefs.getLong(PREF_KEY_LONG_PRESS_DELAY, 400L)
                .coerceIn(MIN_LONG_PRESS_DELAY_MS, MAX_LONG_PRESS_DELAY_MS),
            edgeRepeatIntervalMs = prefs.getLong(PREF_KEY_EDGE_REPEAT_INTERVAL, 150L)
                .coerceIn(MIN_EDGE_REPEAT_INTERVAL_MS, MAX_EDGE_REPEAT_INTERVAL_MS),
            backspaceInitialIntervalMs = prefs.getLong(PREF_KEY_BACKSPACE_INITIAL_INTERVAL, 260L)
                .coerceIn(MIN_BACKSPACE_INITIAL_INTERVAL_MS, MAX_BACKSPACE_INITIAL_INTERVAL_MS),
            backspaceAccelerationMs = prefs.getLong(PREF_KEY_BACKSPACE_ACCELERATION, 30L)
                .coerceIn(MIN_BACKSPACE_ACCELERATION_MS, MAX_BACKSPACE_ACCELERATION_MS),
            backspaceMinIntervalMs = prefs.getLong(PREF_KEY_BACKSPACE_MIN_INTERVAL, 70L)
                .coerceIn(MIN_BACKSPACE_MIN_INTERVAL_MS, MAX_BACKSPACE_MIN_INTERVAL_MS),
            doubleTapThresholdMs = prefs.getLong(PREF_KEY_DOUBLE_TAP_THRESHOLD, 350L)
                .coerceIn(MIN_DOUBLE_TAP_THRESHOLD_MS, MAX_DOUBLE_TAP_THRESHOLD_MS),
            backspaceMultiTapWindowMs = prefs.getLong(PREF_KEY_BACKSPACE_MULTI_TAP_WINDOW, 450L)
                .coerceIn(MIN_BACKSPACE_MULTI_TAP_WINDOW_MS, MAX_BACKSPACE_MULTI_TAP_WINDOW_MS),
            backspaceMultiTapCount = prefs.getInt(PREF_KEY_BACKSPACE_MULTI_TAP_COUNT, 3)
                .coerceIn(MIN_BACKSPACE_MULTI_TAP_COUNT, MAX_BACKSPACE_MULTI_TAP_COUNT),
            doubleSpaceWindowMs = prefs.getLong(PREF_KEY_DOUBLE_SPACE_WINDOW, 800L)
                .coerceIn(MIN_DOUBLE_SPACE_WINDOW_MS, MAX_DOUBLE_SPACE_WINDOW_MS),
            doubleSpaceLookbackChars = prefs.getInt(PREF_KEY_DOUBLE_SPACE_LOOKBACK, 6)
                .coerceIn(MIN_DOUBLE_SPACE_LOOKBACK_CHARS, MAX_DOUBLE_SPACE_LOOKBACK_CHARS),
            deleteWordLookbackChars = prefs.getInt(PREF_KEY_DELETE_WORD_LOOKBACK, 120)
                .coerceIn(MIN_DELETE_WORD_LOOKBACK_CHARS, MAX_DELETE_WORD_LOOKBACK_CHARS),
            autoCapLookbackChars = prefs.getInt(PREF_KEY_AUTOCAP_LOOKBACK, 200)
                .coerceIn(MIN_AUTOCAP_LOOKBACK_CHARS, MAX_AUTOCAP_LOOKBACK_CHARS),
            currentWordLookbackChars = prefs.getInt(PREF_KEY_CURRENT_WORD_LOOKBACK, 50)
                .coerceIn(MIN_CURRENT_WORD_LOOKBACK_CHARS, MAX_CURRENT_WORD_LOOKBACK_CHARS),
            autoPunctuationChars = (prefs.getString(PREF_KEY_AUTO_PUNCTUATION_CHARS, ".,;:?!)") ?: ".,;:?!)")
                .take(MAX_DELIMITERS_LENGTH),
            autoCapSentenceDelimiters = (prefs.getString(PREF_KEY_AUTOCAP_DELIMITERS, ".:;?!\n") ?: ".:;?!\n")
                .take(MAX_DELIMITERS_LENGTH),
            pasteAddsTrailingSpace = prefs.getBoolean(PREF_KEY_PASTE_ADD_SPACE, true),
            autoCorrectThresholdShort = prefs.getFloat(PREF_KEY_AUTOCORRECT_THRESHOLD_SHORT, 0.75f).toDouble().coerceIn(0.0, 1.0),
            autoCorrectThresholdMedium = prefs.getFloat(PREF_KEY_AUTOCORRECT_THRESHOLD_MEDIUM, 0.70f).toDouble().coerceIn(0.0, 1.0),
            autoCorrectThresholdLong = prefs.getFloat(PREF_KEY_AUTOCORRECT_THRESHOLD_LONG, 0.65f).toDouble().coerceIn(0.0, 1.0),
            maxSuggestions = prefs.getInt(PREF_KEY_MAX_SUGGESTIONS, 3)
                .coerceIn(MIN_MAX_SUGGESTIONS, MAX_MAX_SUGGESTIONS),
            vibrationDurationMs = prefs.getInt(PREF_KEY_VIBRATION_DURATION, 0)
                .coerceIn(MIN_VIBRATION_DURATION_MS, MAX_VIBRATION_DURATION_MS),
            soundVolume = prefs.getFloat(PREF_KEY_SOUND_VOLUME, 1f)
                .takeIf { it.isFinite() }?.coerceIn(MIN_SOUND_VOLUME, MAX_SOUND_VOLUME) ?: 1f,
            soundRate = prefs.getFloat(PREF_KEY_SOUND_RATE, 1f)
                .takeIf { it.isFinite() }?.coerceIn(MIN_SOUND_RATE, MAX_SOUND_RATE) ?: 1f,
            vibrationAmplitude = prefs.getInt(PREF_KEY_VIBRATION_AMPLITUDE, -1)
                .coerceIn(MIN_VIBRATION_AMPLITUDE, MAX_VIBRATION_AMPLITUDE),
            vibrationPattern = parseVibrationPattern(patternStr),
            vibrationPatternRepeat = prefs.getInt(PREF_KEY_VIBRATION_PATTERN_REPEAT, -1)
                .coerceIn(MIN_VIBRATION_PATTERN_REPEAT, MAX_VIBRATION_PATTERN_REPEAT),
            showNumberRow = prefs.getBoolean(PREF_KEY_SHOW_NUMBER_ROW, false),
            oneHandedMode = normalizeOneHandedMode(prefs.getString(PREF_KEY_ONE_HANDED_MODE, "off")),
            oneHandedWidthFactor = prefs.getFloat(PREF_KEY_ONE_HANDED_WIDTH_FACTOR, 0.82f)
                .takeIf { it.isFinite() }?.coerceIn(0.65f, 0.95f) ?: 0.82f,
            floatingModeEnabled = prefs.getBoolean(PREF_KEY_FLOATING_MODE_ENABLED, false),
            floatingX = prefs.getFloat(PREF_KEY_FLOATING_X, 0.5f).takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.5f,
            floatingY = prefs.getFloat(PREF_KEY_FLOATING_Y, 0.75f).takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.75f,
            floatingOpacity = prefs.getFloat(PREF_KEY_FLOATING_OPACITY, 0.95f)
                .takeIf { it.isFinite() }?.coerceIn(0.40f, 1.0f) ?: 0.95f,
            splitMode = normalizeSplitMode(prefs.getString(PREF_KEY_SPLIT_MODE, "auto")),
            splitGapDp = prefs.getInt(PREF_KEY_SPLIT_GAP_DP, 88).coerceIn(40, 160),
            stylusHandwritingEnabled = prefs.getBoolean(PREF_KEY_STYLUS_HANDWRITING_ENABLED, true),
            activeLanguagePacks = loadActiveLanguagePacks(),
            languagePackManifestUrl = (prefs.getString(PREF_KEY_LANGUAGE_PACK_MANIFEST_URL, DEFAULT_LANGUAGE_PACK_MANIFEST_URL) ?: DEFAULT_LANGUAGE_PACK_MANIFEST_URL).take(MAX_MANIFEST_URL_LENGTH),
        ).also {

            dm.cornerRadiusPx = (TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                radiusDp.toFloat(),
                appResources.displayMetrics,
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
            .coerceIn(MIN_CORNER_RADIUS_DP, MAX_CORNER_RADIUS_DP)
        themeManager.cornerRadiusPx = dp(radiusDp)

        val heightFactor = settings.keyboardHeightFactor
        val keyGapPx = dp(prefs.getInt(PREF_KEY_KEY_GAP, 1).coerceIn(MIN_KEY_GAP_DP, MAX_KEY_GAP_DP))
        val px1 = keyGapPx
        val px4 = dp(prefs.getInt(PREF_KEY_SPACING_4_DP, 4).coerceIn(0, 32))
        val px6 = dp(prefs.getInt(PREF_KEY_SPACING_6_DP, 6).coerceIn(0, 32))
        val px8 = dp(prefs.getInt(PREF_KEY_SPACING_8_DP, 8).coerceIn(0, 32))
        val px10 = dp(prefs.getInt(PREF_KEY_SPACING_10_DP, 10).coerceIn(0, 32))
        val px36 = dp(prefs.getInt(PREF_KEY_SPACING_36_DP, 36).coerceIn(0, 96))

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
            spaceSwipeStartThresholdPx = dp(prefs.getInt(PREF_KEY_SWIPE_THRESHOLD, 6).coerceIn(MIN_SWIPE_THRESHOLD_DP, MAX_SWIPE_THRESHOLD_DP)).toFloat(),
            spaceSwipeStepPx = dp(prefs.getInt(PREF_KEY_SWIPE_H_STEP, 12).coerceIn(MIN_SWIPE_H_STEP_DP, MAX_SWIPE_H_STEP_DP)).toFloat(),
            spaceSwipeVerticalStepPx = dp(prefs.getInt(PREF_KEY_SWIPE_V_STEP, 24).coerceIn(MIN_SWIPE_V_STEP_DP, MAX_SWIPE_V_STEP_DP)).toFloat(),
            backspaceSwipeThresholdPx = dp(prefs.getInt(PREF_KEY_BACKSPACE_SWIPE_THRESHOLD, 36).coerceIn(MIN_BACKSPACE_SWIPE_THRESHOLD_DP, MAX_BACKSPACE_SWIPE_THRESHOLD_DP)).toFloat(),
            touchSlopPx = dp(prefs.getInt(PREF_KEY_TOUCH_SLOP_DP, 10).coerceIn(MIN_TOUCH_SLOP_DP, MAX_TOUCH_SLOP_DP)).toFloat(),
            accentSwipeThresholdPx = dp(prefs.getInt(PREF_KEY_ACCENT_SWIPE_THRESHOLD_DP, 20).coerceIn(MIN_ACCENT_SWIPE_THRESHOLD_DP, MAX_ACCENT_SWIPE_THRESHOLD_DP)).toFloat(),
            spaceSwipeEdgeThresholdPx = dp(prefs.getInt(PREF_KEY_EDGE_SWIPE_THRESHOLD_DP, 36).coerceIn(MIN_EDGE_SWIPE_THRESHOLD_DP, MAX_EDGE_SWIPE_THRESHOLD_DP)).toFloat(),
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

    fun loadActiveLanguagePacks(): List<String> {
        val raw = prefs.getString(PREF_KEY_ACTIVE_LANGUAGE_PACKS, null) ?: return DEFAULT_ACTIVE_LANGUAGE_PACKS
        return runCatching {
            val array = JSONArray(raw)
            normalizeLanguagePackList(
                buildList(array.length()) {
                    for (i in 0 until array.length()) {
                        add(array.optString(i, ""))
                    }
                },
            )
        }.getOrElse { DEFAULT_ACTIVE_LANGUAGE_PACKS }
    }

    fun saveActiveLanguagePacks(codes: List<String>) {
        val normalized = normalizeLanguagePackList(codes)
        val array = JSONArray()
        normalized.forEach { array.put(it) }
        prefs.edit { putString(PREF_KEY_ACTIVE_LANGUAGE_PACKS, array.toString()) }
    }

    fun saveFloatingPosition(normalizedX: Float, normalizedY: Float) {
        prefs.edit {
            putFloat(PREF_KEY_FLOATING_X, normalizedX.coerceIn(0f, 1f))
            putFloat(PREF_KEY_FLOATING_Y, normalizedY.coerceIn(0f, 1f))
        }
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

    internal data class LearnedBackupLoadInfo(
        val snapshot: LearnedBackupSnapshot,
        val revision: Long,
        val replaceRevision: Long,
    )

    internal fun currentLearnedBackupRevision(): Long = sharedLearnedBackupRevision.get()

    internal fun loadLearnedBackup(): LearnedBackupSnapshot = loadLearnedBackupWithRevision().first

    internal fun loadLearnedBackupWithRevision(): Pair<LearnedBackupSnapshot, Long> {
        return synchronized(sharedLearnedBackupLock) {
            loadLearnedBackupLocked() to sharedLearnedBackupRevision.get()
        }
    }

    internal fun loadLearnedBackupWithRevisionInfo(): LearnedBackupLoadInfo {
        return synchronized(sharedLearnedBackupLock) {
            LearnedBackupLoadInfo(
                snapshot = loadLearnedBackupLocked(),
                revision = sharedLearnedBackupRevision.get(),
                replaceRevision = sharedLearnedBackupReplaceRevision.get(),
            )
        }
    }

    private fun loadLearnedBackupLocked(): LearnedBackupSnapshot {
        val file = File(appFilesDir, LEARNED_BACKUP_FILE)
        if (!file.exists()) return LearnedBackupSnapshot()
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val bigramsArray = root.optJSONArray("learnedBigrams") ?: JSONArray()
            val bigrams = buildList(bigramsArray.length()) {
                for (i in 0 until bigramsArray.length()) {
                    val obj = bigramsArray.optJSONObject(i) ?: continue
                    val prev = obj.optString("prev").trim().lowercase(Locale.ROOT)
                    val next = obj.optString("next").trim().lowercase(Locale.ROOT)
                    val count = obj.optInt("count", 0)
                    if (prev.isNotEmpty() && next.isNotEmpty() && count > 0) {
                        add(BigramEntry(prev = prev, next = next, count = count))
                    }
                }
            }
            val trigramsArray = root.optJSONArray("learnedTrigrams") ?: JSONArray()
            val trigrams = buildList(trigramsArray.length()) {
                for (i in 0 until trigramsArray.length()) {
                    val obj = trigramsArray.optJSONObject(i) ?: continue
                    val w1 = obj.optString("w1").trim().lowercase(Locale.ROOT)
                    val w2 = obj.optString("w2").trim().lowercase(Locale.ROOT)
                    val w3 = obj.optString("w3").trim().lowercase(Locale.ROOT)
                    val count = obj.optInt("count", 0)
                    if (w1.isNotEmpty() && w2.isNotEmpty() && w3.isNotEmpty() && count > 0) {
                        add(TrigramEntry(w1 = w1, w2 = w2, w3 = w3, count = count))
                    }
                }
            }
            val emojisArray = root.optJSONArray("emojiFrequencies") ?: JSONArray()
            val emojis = LinkedHashMap<String, Int>(emojisArray.length())
            for (i in 0 until emojisArray.length()) {
                val obj = emojisArray.optJSONObject(i) ?: continue
                val emoji = obj.optString("emoji").trim()
                val count = obj.optInt("count", 0)
                if (emoji.isNotEmpty() && count > 0) {
                    emojis[emoji] = count
                }
            }
            LearnedBackupSnapshot(
                bigrams = bigrams,
                trigrams = trigrams,
                emojiFrequencies = emojis,
            )
        }.getOrElse { LearnedBackupSnapshot() }
    }

    private fun serializeLearnedBackup(snapshot: LearnedBackupSnapshot): ByteArray {
        val root = JSONObject().apply {
            put(
                "learnedBigrams",
                JSONArray().apply {
                    snapshot.bigrams.take(MAX_PERSISTED_BIGRAMS).forEach { entry ->
                        put(
                            JSONObject().apply {
                                put("prev", entry.prev)
                                put("next", entry.next)
                                put("count", entry.count)
                            },
                        )
                    }
                },
            )
            put(
                "learnedTrigrams",
                JSONArray().apply {
                    snapshot.trigrams.take(MAX_PERSISTED_TRIGRAMS).forEach { entry ->
                        put(
                            JSONObject().apply {
                                put("w1", entry.w1)
                                put("w2", entry.w2)
                                put("w3", entry.w3)
                                put("count", entry.count)
                            },
                        )
                    }
                },
            )
            put(
                "emojiFrequencies",
                JSONArray().apply {
                    snapshot.emojiFrequencies.entries.take(MAX_PERSISTED_EMOJIS).forEach { (emoji, count) ->
                        put(
                            JSONObject().apply {
                                put("emoji", emoji)
                                put("count", count)
                            },
                        )
                    }
                },
            )
        }
        return root.toString().toByteArray(Charsets.UTF_8)
    }

    internal fun saveLearnedBackup(snapshot: LearnedBackupSnapshot): Boolean {
        return saveLearnedBackupChecked(snapshot, expectedRevision = null) == SaveBackupResult.SAVED
    }

    internal fun saveLearnedBackupChecked(
        snapshot: LearnedBackupSnapshot,
        expectedRevision: Long?,
    ): SaveBackupResult {
        val payloadBytes = serializeLearnedBackup(snapshot)
        return synchronized(sharedLearnedBackupLock) {
            if (expectedRevision != null && sharedLearnedBackupRevision.get() != expectedRevision) {
                return@synchronized SaveBackupResult.STALE_REVISION
            }
            val wrote = writeLearnedBackupAtomicallyLocked(payloadBytes)
            if (!wrote) {
                return@synchronized SaveBackupResult.IO_ERROR
            }
            sharedLearnedBackupRevision.incrementAndGet()
            SaveBackupResult.SAVED
        }
    }

    private fun writeLearnedBackupAtomicallyLocked(payloadBytes: ByteArray): Boolean {
        return runCatching {
            if (!appFilesDir.exists() && !appFilesDir.mkdirs()) {
                throw IOException("Failed to create backup directory: ${appFilesDir.absolutePath}")
            }
            val target = File(appFilesDir, LEARNED_BACKUP_FILE)
            val tempFile = File(appFilesDir, "$LEARNED_BACKUP_FILE.tmp")
            try {
                val interceptor = tempWriteInterceptorForTesting
                if (interceptor != null) {
                    interceptor(tempFile, payloadBytes)
                } else {
                    FileOutputStream(tempFile).use { fos ->
                        fos.write(payloadBytes)
                        fos.flush()
                        fos.fd.sync()
                    }
                }
                replaceFileAtomically(tempFile, target)
            } finally {
                if (tempFile.exists()) {
                    tempFile.delete()
                }
            }
            true
        }.getOrElse { error ->
            Logger.w("KeyboardSettingsRepository", "Failed to atomically write learned backup", error)
            false
        }
    }

    private fun replaceFileAtomically(tempFile: File, target: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val movedAtomically = runCatching {
                Files.move(
                    tempFile.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
                true
            }.getOrDefault(false)
            if (movedAtomically) return

            val movedReplace = runCatching {
                Files.move(
                    tempFile.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
                true
            }.getOrDefault(false)
            if (movedReplace) return
        }

        if (!target.exists()) {
            if (!tempFile.renameTo(target)) {
                throw IOException("Failed to rename ${tempFile.name} to ${target.name}")
            }
            return
        }

        val backup = File(appFilesDir, "$LEARNED_BACKUP_FILE.bak")
        if (backup.exists()) backup.delete()
        val backedUp = target.renameTo(backup)
        if (tempFile.renameTo(target)) {
            if (backedUp) backup.delete()
        } else {
            if (backedUp && !target.exists()) {
                backup.renameTo(target)
            }
            throw IOException("Failed to atomically replace ${target.name}")
        }
    }

    internal fun mergeOrReplaceLearnedBackup(
        incomingBigrams: List<BigramEntry>,
        incomingTrigrams: List<TrigramEntry>,
        incomingEmojis: Map<String, Int>,
        replace: Boolean,
    ): Triple<Int, Int, Int> {
        return synchronized(sharedLearnedBackupLock) {
            val existing = if (replace) LearnedBackupSnapshot() else loadLearnedBackupLocked()

            val bigramMap = LinkedHashMap<Pair<String, String>, Int>()
            if (!replace) {
                existing.bigrams.forEach { bigramMap[it.prev to it.next] = it.count }
            }
            var appliedBigrams = 0
            for (entry in incomingBigrams) {
                val prev = entry.prev.trim().lowercase(Locale.ROOT)
                val next = entry.next.trim().lowercase(Locale.ROOT)
                if (prev.isEmpty() || next.isEmpty() || entry.count <= 0) continue
                val key = prev to next
                val current = bigramMap[key] ?: 0
                bigramMap[key] = if (replace) entry.count else maxOf(current, entry.count)
                appliedBigrams += 1
            }

            val trigramMap = LinkedHashMap<Triple<String, String, String>, Int>()
            if (!replace) {
                existing.trigrams.forEach { trigramMap[Triple(it.w1, it.w2, it.w3)] = it.count }
            }
            var appliedTrigrams = 0
            for (entry in incomingTrigrams) {
                val w1 = entry.w1.trim().lowercase(Locale.ROOT)
                val w2 = entry.w2.trim().lowercase(Locale.ROOT)
                val w3 = entry.w3.trim().lowercase(Locale.ROOT)
                if (w1.isEmpty() || w2.isEmpty() || w3.isEmpty() || entry.count <= 0) continue
                val key = Triple(w1, w2, w3)
                val current = trigramMap[key] ?: 0
                trigramMap[key] = if (replace) entry.count else maxOf(current, entry.count)
                appliedTrigrams += 1
            }

            val emojiMap = LinkedHashMap<String, Int>()
            if (!replace) {
                emojiMap.putAll(existing.emojiFrequencies)
            }
            var appliedEmojis = 0
            for ((emojiRaw, count) in incomingEmojis) {
                val emoji = emojiRaw.trim()
                if (emoji.isEmpty() || count <= 0) continue
                val existingCount = emojiMap[emoji] ?: 0
                emojiMap[emoji] = if (replace) count else (existingCount + count)
                appliedEmojis += 1
            }

            val mergedSnapshot = LearnedBackupSnapshot(
                bigrams = bigramMap.entries.map { (k, c) -> BigramEntry(k.first, k.second, c) },
                trigrams = trigramMap.entries.map { (k, c) -> TrigramEntry(k.first, k.second, k.third, c) },
                emojiFrequencies = emojiMap,
            )
            val payloadBytes = serializeLearnedBackup(mergedSnapshot)
            if (!writeLearnedBackupAtomicallyLocked(payloadBytes)) {
                throw IOException("Failed to persist learned backup")
            }
            val newRev = sharedLearnedBackupRevision.incrementAndGet()
            if (replace) {
                sharedLearnedBackupReplaceRevision.set(newRev)
            }
            Triple(appliedBigrams, appliedTrigrams, appliedEmojis)
        }
    }

    internal fun exportSettingsSnapshot(themeManager: KeyboardThemeManager): Map<String, Any> {
        themeManager.loadPreferences()
        val runtime = loadRuntimeSettings(themeManager)
        val rawAutocomplete = prefs.getString(PREF_KEY_AUTOCOMPLETE_MODE, null)?.uppercase(Locale.ROOT)
        val autocompleteMode = if (rawAutocomplete in setOf("EN", "ES", "BOTH")) rawAutocomplete!! else "EN"
        val rawLayoutStyle = prefs.getString(PREF_KEY_LAYOUT_STYLE, LayoutStyle.QWERTY.prefValue) ?: LayoutStyle.QWERTY.prefValue
        val layoutStyle = LayoutStyle.entries.firstOrNull { it.prefValue == rawLayoutStyle }?.prefValue ?: LayoutStyle.QWERTY.prefValue

        return linkedMapOf(
            "autocompleteMode" to autocompleteMode,
            "layoutStyle" to layoutStyle,
            "showNumberRow" to runtime.showNumberRow,
            "oneHandedMode" to runtime.oneHandedMode,
            "oneHandedWidthFactor" to runtime.oneHandedWidthFactor.toDouble(),
            "keyboardHeightFactor" to runtime.keyboardHeightFactor.toDouble(),
            "keyGapDp" to prefs.getInt(PREF_KEY_KEY_GAP, 1),
            "cornerRadiusDp" to prefs.getInt(KeyboardThemeManager.PREF_KEY_CORNER_RADIUS, 6),
            "themePreset" to themeManager.resolveThemePreset().prefValue,
            "backgroundMode" to themeManager.currentBackgroundMode.prefValue,
            "customThemeEnabled" to themeManager.customThemeEnabled,
            "customBgColor" to formatColorForBridge(themeManager.customBgColor),
            "customKeyColor" to formatColorForBridge(themeManager.customKeyColor),
            "customAccentColor" to formatColorForBridge(themeManager.customAccentColor),
            "customTextColor" to formatColorForBridge(themeManager.customTextColor),
            "customCapsNeutralColor" to formatColorForBridge(themeManager.customCapsNeutralColor),
            "customCapsMediumColor" to formatColorForBridge(themeManager.customCapsMediumColor),
            "customCapsStrongColor" to formatColorForBridge(themeManager.customCapsStrongColor),
            "customCapsStrongTextColor" to formatColorForBridge(themeManager.customCapsStrongTextColor),
            "fontFamily" to themeManager.fontFamily,
            "fontStyle" to themeManager.fontStyle,
            "keyTextSizeSp" to themeManager.keyTextSizeSp.toDouble(),
            "suggestionTextSizeSp" to themeManager.suggestionTextSizeSp.toDouble(),
            "selectionTextSizeSp" to themeManager.selectionTextSizeSp.toDouble(),
            "clipboardTextSizeSp" to themeManager.clipboardTextSizeSp.toDouble(),
            "keyPreviewTextSizeSp" to themeManager.keyPreviewTextSizeSp.toDouble(),
            "accentTextSizeSp" to themeManager.accentTextSizeSp.toDouble(),
            "hintTextSizeFactor" to themeManager.hintTextSizeFactor.toDouble(),
            "keyPaddingHDp" to themeManager.keyPaddingHorizontalDp,
            "keyPaddingVDp" to themeManager.keyPaddingVerticalDp,
            "keyMinWidthDp" to themeManager.keyMinWidthDp,
            "keyMinHeightDp" to themeManager.keyMinHeightDp,
            "keyMinWideWidthDp" to themeManager.keyMinWideWidthDp,
            "keyRowHeightDp" to themeManager.keyRowHeightDp,
            "suggestionBarHeightDp" to themeManager.suggestionBarHeightDp,
            "selectionBarHeightDp" to themeManager.selectionBarHeightDp,
            "clipboardBarHeightDp" to themeManager.clipboardBarHeightDp,
            "keyStrokeWidthDp" to themeManager.keyStrokeWidthDp,
            "keyStrokeColor" to formatColorForBridge(themeManager.keyStrokeColor),
            "keyGradientTopBlend" to themeManager.keyGradientTopBlend.toDouble(),
            "keyGradientBottomBlend" to themeManager.keyGradientBottomBlend.toDouble(),
            "keyElevationDp" to themeManager.keyElevationDp,
            "keyShadowRadiusDp" to themeManager.keyShadowRadiusDp,
            "keyShadowDxDp" to themeManager.keyShadowDxDp,
            "keyShadowDyDp" to themeManager.keyShadowDyDp,
            "keyShadowColor" to formatColorForBridge(themeManager.keyShadowColor),
            "keyPreviewBorderWidthDp" to themeManager.keyPreviewBorderWidthDp,
            "keyPreviewPaddingDp" to themeManager.keyPreviewPaddingDp,
            "animationDurationMs" to themeManager.animationDurationMs.toDouble(),
            "animationInterpolator" to themeManager.animationInterpolator,
            "longPressDelayMs" to runtime.longPressDelayMs.toDouble(),
            "edgeRepeatIntervalMs" to runtime.edgeRepeatIntervalMs.toDouble(),
            "backspaceInitialIntervalMs" to runtime.backspaceInitialIntervalMs.toDouble(),
            "backspaceAccelerationMs" to runtime.backspaceAccelerationMs.toDouble(),
            "backspaceMinIntervalMs" to runtime.backspaceMinIntervalMs.toDouble(),
            "doubleTapThresholdMs" to runtime.doubleTapThresholdMs.toDouble(),
            "backspaceMultiTapWindowMs" to runtime.backspaceMultiTapWindowMs.toDouble(),
            "backspaceMultiTapCount" to runtime.backspaceMultiTapCount,
            "doubleSpaceWindowMs" to runtime.doubleSpaceWindowMs.toDouble(),
            "doubleSpaceLookbackChars" to runtime.doubleSpaceLookbackChars,
            "deleteWordLookbackChars" to runtime.deleteWordLookbackChars,
            "autoCapLookbackChars" to runtime.autoCapLookbackChars,
            "currentWordLookbackChars" to runtime.currentWordLookbackChars,
            "swipeThresholdDp" to prefs.getInt(PREF_KEY_SWIPE_THRESHOLD, 6),
            "swipeHStepDp" to prefs.getInt(PREF_KEY_SWIPE_H_STEP, 12),
            "swipeVStepDp" to prefs.getInt(PREF_KEY_SWIPE_V_STEP, 24),
            "backspaceSwipeThresholdDp" to prefs.getInt(PREF_KEY_BACKSPACE_SWIPE_THRESHOLD, 36),
            "touchSlopDp" to prefs.getInt(PREF_KEY_TOUCH_SLOP_DP, 10),
            "accentSwipeThresholdDp" to prefs.getInt(PREF_KEY_ACCENT_SWIPE_THRESHOLD_DP, 20),
            "edgeSwipeThresholdDp" to prefs.getInt(PREF_KEY_EDGE_SWIPE_THRESHOLD_DP, 36),
            "autoPunctuationChars" to runtime.autoPunctuationChars,
            "autoCapDelimiters" to runtime.autoCapSentenceDelimiters,
            "pasteAddsTrailingSpace" to runtime.pasteAddsTrailingSpace,
            "autoCorrectThresholdShort" to runtime.autoCorrectThresholdShort,
            "autoCorrectThresholdMedium" to runtime.autoCorrectThresholdMedium,
            "autoCorrectThresholdLong" to runtime.autoCorrectThresholdLong,
            "maxSuggestions" to runtime.maxSuggestions,
            "vibrationDurationMs" to runtime.vibrationDurationMs,
            "vibrationAmplitude" to runtime.vibrationAmplitude,
            "vibrationPattern" to (prefs.getString(PREF_KEY_VIBRATION_PATTERN, "") ?: ""),
            "vibrationPatternRepeat" to runtime.vibrationPatternRepeat,
            "soundVolume" to runtime.soundVolume.toDouble(),
            "soundRate" to runtime.soundRate.toDouble(),
            "lettersLayoutCustom" to (prefs.getString(PREF_KEY_LAYOUT_LETTERS, "") ?: ""),
            "symbolsLayoutCustom" to (prefs.getString(PREF_KEY_LAYOUT_SYMBOLS, "") ?: ""),
            "specialLayoutCustom" to (prefs.getString(PREF_KEY_LAYOUT_SPECIAL, "") ?: ""),
            "keyWeightsCustom" to (prefs.getString(PREF_KEY_KEY_WEIGHTS, "") ?: ""),
            "topRowMapCustom" to (prefs.getString(PREF_KEY_TOP_ROW_MAP, "") ?: ""),
            "isSuggestionsEnabled" to themeManager.isSuggestionsEnabled,
            "isAutoCorrectionEnabled" to themeManager.isAutoCorrectionEnabled,
            "isClipboardSuggestionsEnabled" to themeManager.isClipboardSuggestionsEnabled,
            "isSoundEnabled" to themeManager.isSoundEnabled,
            "isVibrationEnabled" to themeManager.isVibrationEnabled,
            "isGestureTypingEnabled" to themeManager.isGestureTypingEnabled,
            "isVoiceInputEnabled" to themeManager.isVoiceInputEnabled,
            "isDoubleSpaceEnabled" to themeManager.isDoubleSpaceEnabled,
            "isAutoSpaceEnabled" to themeManager.isAutoSpaceEnabled,
            "isDeleteWordEnabled" to themeManager.isDeleteWordEnabled,
            "isBackspaceSwipeEnabled" to themeManager.isBackspaceSwipeEnabled,
            "isBackspaceTripleTapEnabled" to themeManager.isBackspaceTripleTapEnabled,
            "floatingModeEnabled" to runtime.floatingModeEnabled,
            "floatingX" to runtime.floatingX.toDouble(),
            "floatingY" to runtime.floatingY.toDouble(),
            "floatingOpacity" to runtime.floatingOpacity.toDouble(),
            "splitMode" to runtime.splitMode,
            "splitGapDp" to runtime.splitGapDp,
            "stylusHandwritingEnabled" to runtime.stylusHandwritingEnabled,
            "activeLanguagePacks" to runtime.activeLanguagePacks,
            "languagePackManifestUrl" to runtime.languagePackManifestUrl,
        )
    }

    internal fun applySettingsPatch(
        patch: Map<String, Any?>,
        themeManager: KeyboardThemeManager,
        replaceMode: Boolean = false,
    ) {
        if (replaceMode) {
            resetSettingsPreservingDictionary()
        }

        prefs.edit {
            fun requireStringValue(patchKey: String): String? {
                val raw = patch[patchKey] ?: return null
                return raw as? String ?: throw IllegalArgumentException("Expected string for $patchKey")
            }

            fun putColorKey(patchKey: String, prefKey: String) {
                val raw = requireStringValue(patchKey) ?: return
                val parsed = KeyboardColorUtils.parseHexColorOrNull(raw)
                    ?: throw IllegalArgumentException("Invalid color for $patchKey: $raw")
                putInt(prefKey, parsed)
            }

            fun putFloatRange(patchKey: String, prefKey: String, min: Float, max: Float) {
                val raw = patch[patchKey] ?: return
                val num = raw as? Number ?: throw IllegalArgumentException("Expected number for $patchKey")
                val d = num.toDouble()
                val f = num.toFloat()
                if (!d.isFinite() || !f.isFinite()) {
                    throw IllegalArgumentException("Invalid non-finite float for $patchKey")
                }
                putFloat(prefKey, f.coerceIn(min, max))
            }

            fun putIntRange(patchKey: String, prefKey: String, min: Int, max: Int) {
                val raw = patch[patchKey] ?: return
                val num = raw as? Number ?: throw IllegalArgumentException("Expected number for $patchKey")
                if (!num.toDouble().isFinite()) {
                    throw IllegalArgumentException("Invalid non-finite integer for $patchKey")
                }
                putInt(prefKey, num.toInt().coerceIn(min, max))
            }

            fun putLongRange(patchKey: String, prefKey: String, min: Long, max: Long) {
                val raw = patch[patchKey] ?: return
                val num = raw as? Number ?: throw IllegalArgumentException("Expected number for $patchKey")
                if (!num.toDouble().isFinite()) {
                    throw IllegalArgumentException("Invalid non-finite long for $patchKey")
                }
                putLong(prefKey, num.toLong().coerceIn(min, max))
            }

            fun putBoolKey(patchKey: String, prefKey: String) {
                val raw = patch[patchKey] ?: return
                val value = raw as? Boolean ?: throw IllegalArgumentException("Expected boolean for $patchKey")
                putBoolean(prefKey, value)
            }

            fun putStringKey(
                patchKey: String,
                prefKey: String,
                maxLength: Int = MAX_SHORT_STRING_LENGTH,
                validator: ((String) -> String)? = null,
            ) {
                val value = requireStringValue(patchKey) ?: return
                if (value.length > maxLength) {
                    throw IllegalArgumentException("String value for $patchKey exceeds maximum length of $maxLength")
                }
                val validated = validator?.invoke(value) ?: value
                putString(prefKey, validated)
            }

            requireStringValue("autocompleteMode")?.let { raw ->
                val normalized = raw.trim().uppercase(Locale.ROOT)
                if (normalized !in setOf("EN", "ES", "BOTH")) {
                    throw IllegalArgumentException("Invalid autocompleteMode: $raw")
                }
                putString(PREF_KEY_AUTOCOMPLETE_MODE, normalized)
            }

            requireStringValue("layoutStyle")?.let { raw ->
                val normalized = raw.trim().lowercase(Locale.ROOT)
                val style = LayoutStyle.entries.firstOrNull { it.prefValue == normalized }
                    ?: throw IllegalArgumentException("Invalid layoutStyle: $raw")
                putString(PREF_KEY_LAYOUT_STYLE, style.prefValue)
            }

            putBoolKey("showNumberRow", PREF_KEY_SHOW_NUMBER_ROW)

            requireStringValue("oneHandedMode")?.let { raw ->
                val normalized = raw.trim().lowercase(Locale.ROOT)
                if (normalized !in setOf("off", "left", "right")) {
                    throw IllegalArgumentException("Invalid oneHandedMode: $raw")
                }
                putString(PREF_KEY_ONE_HANDED_MODE, normalized)
            }

            putFloatRange("oneHandedWidthFactor", PREF_KEY_ONE_HANDED_WIDTH_FACTOR, 0.65f, 0.95f)
            putFloatRange("keyboardHeightFactor", PREF_KEY_KEYBOARD_HEIGHT_FACTOR, MIN_HEIGHT_FACTOR, MAX_HEIGHT_FACTOR)
            putIntRange("keyGapDp", PREF_KEY_KEY_GAP, MIN_KEY_GAP_DP, MAX_KEY_GAP_DP)
            putIntRange("cornerRadiusDp", KeyboardThemeManager.PREF_KEY_CORNER_RADIUS, MIN_CORNER_RADIUS_DP, MAX_CORNER_RADIUS_DP)

            requireStringValue("themePreset")?.let { raw ->
                val normalized = raw.trim().lowercase(Locale.ROOT)
                val preset = KeyboardThemeManager.ThemePreset.entries.firstOrNull { it.prefValue == normalized }
                    ?: throw IllegalArgumentException("Invalid themePreset: $raw")
                putString(KeyboardThemeManager.PREF_KEY_THEME_PRESET, preset.prefValue)
                if (!patch.containsKey("customThemeEnabled")) {
                    putBoolean(
                        KeyboardThemeManager.PREF_KEY_CUSTOM_THEME_ENABLED,
                        preset == KeyboardThemeManager.ThemePreset.CUSTOM,
                    )
                }
                val derivedThemeMode = when (preset) {
                    KeyboardThemeManager.ThemePreset.AMOLED_DARK,
                    KeyboardThemeManager.ThemePreset.MINIMAL_DARK -> KeyboardThemeManager.ThemeMode.DARK.prefValue
                    KeyboardThemeManager.ThemePreset.MINIMAL_LIGHT -> KeyboardThemeManager.ThemeMode.LIGHT.prefValue
                    KeyboardThemeManager.ThemePreset.SYSTEM_DYNAMIC -> KeyboardThemeManager.ThemeMode.SYSTEM.prefValue
                    KeyboardThemeManager.ThemePreset.CUSTOM -> null
                }
                if (derivedThemeMode != null) {
                    putString(KeyboardThemeManager.PREF_KEY_THEME_MODE, derivedThemeMode)
                }
            }

            requireStringValue("backgroundMode")?.let { raw ->
                val normalized = raw.trim().lowercase(Locale.ROOT)
                val mode = KeyboardThemeManager.BackgroundMode.entries.firstOrNull { it.prefValue == normalized }
                    ?: throw IllegalArgumentException("Invalid backgroundMode: $raw")
                putString(KeyboardThemeManager.PREF_KEY_BACKGROUND_MODE, mode.prefValue)
            }

            putBoolKey("customThemeEnabled", KeyboardThemeManager.PREF_KEY_CUSTOM_THEME_ENABLED)
            val patchedCustomThemeEnabled = patch["customThemeEnabled"] as? Boolean
            if (patchedCustomThemeEnabled != null && !patch.containsKey("themePreset")) {
                if (patchedCustomThemeEnabled) {
                    putString(
                        KeyboardThemeManager.PREF_KEY_THEME_PRESET,
                        KeyboardThemeManager.ThemePreset.CUSTOM.prefValue,
                    )
                } else if (prefs.getString(KeyboardThemeManager.PREF_KEY_THEME_PRESET, null) ==
                    KeyboardThemeManager.ThemePreset.CUSTOM.prefValue
                ) {
                    val fallbackPreset = when (prefs.getString(KeyboardThemeManager.PREF_KEY_THEME_MODE, null)) {
                        KeyboardThemeManager.ThemeMode.DARK.prefValue -> KeyboardThemeManager.ThemePreset.MINIMAL_DARK.prefValue
                        KeyboardThemeManager.ThemeMode.LIGHT.prefValue -> KeyboardThemeManager.ThemePreset.MINIMAL_LIGHT.prefValue
                        else -> KeyboardThemeManager.ThemePreset.SYSTEM_DYNAMIC.prefValue
                    }
                    putString(KeyboardThemeManager.PREF_KEY_THEME_PRESET, fallbackPreset)
                }
            }
            putColorKey("customBgColor", KeyboardThemeManager.PREF_KEY_CUSTOM_BG_COLOR)
            putColorKey("customKeyColor", KeyboardThemeManager.PREF_KEY_CUSTOM_KEY_COLOR)
            putColorKey("customAccentColor", KeyboardThemeManager.PREF_KEY_CUSTOM_ACCENT_COLOR)
            putColorKey("customTextColor", KeyboardThemeManager.PREF_KEY_CUSTOM_TEXT_COLOR)
            putColorKey("customCapsNeutralColor", KeyboardThemeManager.PREF_KEY_CUSTOM_CAPS_NEUTRAL_COLOR)
            putColorKey("customCapsMediumColor", KeyboardThemeManager.PREF_KEY_CUSTOM_CAPS_MEDIUM_COLOR)
            putColorKey("customCapsStrongColor", KeyboardThemeManager.PREF_KEY_CUSTOM_CAPS_STRONG_COLOR)
            putColorKey("customCapsStrongTextColor", KeyboardThemeManager.PREF_KEY_CUSTOM_CAPS_STRONG_TEXT_COLOR)

            putStringKey("fontFamily", KeyboardThemeManager.PREF_KEY_FONT_FAMILY, maxLength = MAX_FONT_FAMILY_LENGTH) { raw ->
                if (raw.any { it == '\u0000' || it == '\n' || it == '\r' }) {
                    throw IllegalArgumentException("Invalid control characters in fontFamily")
                }
                raw.trim()
            }
            putIntRange("fontStyle", KeyboardThemeManager.PREF_KEY_FONT_STYLE, 0, 3)
            putFloatRange("keyTextSizeSp", KeyboardThemeManager.PREF_KEY_KEY_TEXT_SIZE_SP, 8f, 32f)
            putFloatRange("suggestionTextSizeSp", KeyboardThemeManager.PREF_KEY_SUGGESTION_TEXT_SIZE_SP, 8f, 28f)
            putFloatRange("selectionTextSizeSp", KeyboardThemeManager.PREF_KEY_SELECTION_TEXT_SIZE_SP, 8f, 28f)
            putFloatRange("clipboardTextSizeSp", KeyboardThemeManager.PREF_KEY_CLIPBOARD_TEXT_SIZE_SP, 8f, 28f)
            putFloatRange("keyPreviewTextSizeSp", KeyboardThemeManager.PREF_KEY_KEY_PREVIEW_TEXT_SIZE_SP, 12f, 56f)
            putFloatRange("accentTextSizeSp", KeyboardThemeManager.PREF_KEY_ACCENT_TEXT_SIZE_SP, 10f, 40f)
            putFloatRange("hintTextSizeFactor", KeyboardThemeManager.PREF_KEY_HINT_TEXT_SIZE_FACTOR, 0.2f, 1.0f)

            putIntRange("keyPaddingHDp", KeyboardThemeManager.PREF_KEY_KEY_PADDING_H_DP, 0, 32)
            putIntRange("keyPaddingVDp", KeyboardThemeManager.PREF_KEY_KEY_PADDING_V_DP, 0, 32)
            putIntRange("keyMinWidthDp", KeyboardThemeManager.PREF_KEY_KEY_MIN_WIDTH_DP, 20, 80)
            putIntRange("keyMinHeightDp", KeyboardThemeManager.PREF_KEY_KEY_MIN_HEIGHT_DP, 28, 100)
            putIntRange("keyMinWideWidthDp", KeyboardThemeManager.PREF_KEY_KEY_MIN_WIDE_WIDTH_DP, 36, 140)
            putIntRange("keyRowHeightDp", KeyboardThemeManager.PREF_KEY_KEY_ROW_HEIGHT_DP, 36, 96)
            putIntRange("suggestionBarHeightDp", KeyboardThemeManager.PREF_KEY_SUGGESTION_BAR_HEIGHT_DP, 32, 96)
            putIntRange("selectionBarHeightDp", KeyboardThemeManager.PREF_KEY_SELECTION_BAR_HEIGHT_DP, 32, 96)
            putIntRange("clipboardBarHeightDp", KeyboardThemeManager.PREF_KEY_CLIPBOARD_BAR_HEIGHT_DP, 32, 96)

            putIntRange("keyStrokeWidthDp", KeyboardThemeManager.PREF_KEY_KEY_STROKE_WIDTH_DP, 0, 8)
            putColorKey("keyStrokeColor", KeyboardThemeManager.PREF_KEY_KEY_STROKE_COLOR)
            putFloatRange("keyGradientTopBlend", KeyboardThemeManager.PREF_KEY_KEY_GRADIENT_TOP_BLEND, 0f, 1f)
            putFloatRange("keyGradientBottomBlend", KeyboardThemeManager.PREF_KEY_KEY_GRADIENT_BOTTOM_BLEND, 0f, 1f)
            putIntRange("keyElevationDp", KeyboardThemeManager.PREF_KEY_KEY_ELEVATION_DP, 0, 24)
            putIntRange("keyShadowRadiusDp", KeyboardThemeManager.PREF_KEY_KEY_SHADOW_RADIUS_DP, 0, 24)
            putIntRange("keyShadowDxDp", KeyboardThemeManager.PREF_KEY_KEY_SHADOW_DX_DP, -20, 20)
            putIntRange("keyShadowDyDp", KeyboardThemeManager.PREF_KEY_KEY_SHADOW_DY_DP, -20, 20)
            putColorKey("keyShadowColor", KeyboardThemeManager.PREF_KEY_KEY_SHADOW_COLOR)

            putIntRange("keyPreviewBorderWidthDp", KeyboardThemeManager.PREF_KEY_KEY_PREVIEW_BORDER_WIDTH_DP, 0, 8)
            putIntRange("keyPreviewPaddingDp", KeyboardThemeManager.PREF_KEY_KEY_PREVIEW_PADDING_DP, 0, 32)
            putLongRange("animationDurationMs", KeyboardThemeManager.PREF_KEY_ANIM_DURATION_MS, 0L, 1000L)
            putStringKey("animationInterpolator", KeyboardThemeManager.PREF_KEY_ANIM_INTERPOLATOR, maxLength = 64) { raw ->
                normalizeInterpolatorOrThrow(raw)
            }

            putLongRange("longPressDelayMs", PREF_KEY_LONG_PRESS_DELAY, MIN_LONG_PRESS_DELAY_MS, MAX_LONG_PRESS_DELAY_MS)
            putLongRange("edgeRepeatIntervalMs", PREF_KEY_EDGE_REPEAT_INTERVAL, MIN_EDGE_REPEAT_INTERVAL_MS, MAX_EDGE_REPEAT_INTERVAL_MS)
            putLongRange("backspaceInitialIntervalMs", PREF_KEY_BACKSPACE_INITIAL_INTERVAL, MIN_BACKSPACE_INITIAL_INTERVAL_MS, MAX_BACKSPACE_INITIAL_INTERVAL_MS)
            putLongRange("backspaceAccelerationMs", PREF_KEY_BACKSPACE_ACCELERATION, MIN_BACKSPACE_ACCELERATION_MS, MAX_BACKSPACE_ACCELERATION_MS)
            putLongRange("backspaceMinIntervalMs", PREF_KEY_BACKSPACE_MIN_INTERVAL, MIN_BACKSPACE_MIN_INTERVAL_MS, MAX_BACKSPACE_MIN_INTERVAL_MS)
            putLongRange("doubleTapThresholdMs", PREF_KEY_DOUBLE_TAP_THRESHOLD, MIN_DOUBLE_TAP_THRESHOLD_MS, MAX_DOUBLE_TAP_THRESHOLD_MS)
            putLongRange("backspaceMultiTapWindowMs", PREF_KEY_BACKSPACE_MULTI_TAP_WINDOW, MIN_BACKSPACE_MULTI_TAP_WINDOW_MS, MAX_BACKSPACE_MULTI_TAP_WINDOW_MS)
            putIntRange("backspaceMultiTapCount", PREF_KEY_BACKSPACE_MULTI_TAP_COUNT, MIN_BACKSPACE_MULTI_TAP_COUNT, MAX_BACKSPACE_MULTI_TAP_COUNT)
            putLongRange("doubleSpaceWindowMs", PREF_KEY_DOUBLE_SPACE_WINDOW, MIN_DOUBLE_SPACE_WINDOW_MS, MAX_DOUBLE_SPACE_WINDOW_MS)
            putIntRange("doubleSpaceLookbackChars", PREF_KEY_DOUBLE_SPACE_LOOKBACK, MIN_DOUBLE_SPACE_LOOKBACK_CHARS, MAX_DOUBLE_SPACE_LOOKBACK_CHARS)
            putIntRange("deleteWordLookbackChars", PREF_KEY_DELETE_WORD_LOOKBACK, MIN_DELETE_WORD_LOOKBACK_CHARS, MAX_DELETE_WORD_LOOKBACK_CHARS)
            putIntRange("autoCapLookbackChars", PREF_KEY_AUTOCAP_LOOKBACK, MIN_AUTOCAP_LOOKBACK_CHARS, MAX_AUTOCAP_LOOKBACK_CHARS)
            putIntRange("currentWordLookbackChars", PREF_KEY_CURRENT_WORD_LOOKBACK, MIN_CURRENT_WORD_LOOKBACK_CHARS, MAX_CURRENT_WORD_LOOKBACK_CHARS)

            putIntRange("swipeThresholdDp", PREF_KEY_SWIPE_THRESHOLD, MIN_SWIPE_THRESHOLD_DP, MAX_SWIPE_THRESHOLD_DP)
            putIntRange("swipeHStepDp", PREF_KEY_SWIPE_H_STEP, MIN_SWIPE_H_STEP_DP, MAX_SWIPE_H_STEP_DP)
            putIntRange("swipeVStepDp", PREF_KEY_SWIPE_V_STEP, MIN_SWIPE_V_STEP_DP, MAX_SWIPE_V_STEP_DP)
            putIntRange("backspaceSwipeThresholdDp", PREF_KEY_BACKSPACE_SWIPE_THRESHOLD, MIN_BACKSPACE_SWIPE_THRESHOLD_DP, MAX_BACKSPACE_SWIPE_THRESHOLD_DP)
            putIntRange("touchSlopDp", PREF_KEY_TOUCH_SLOP_DP, MIN_TOUCH_SLOP_DP, MAX_TOUCH_SLOP_DP)
            putIntRange("accentSwipeThresholdDp", PREF_KEY_ACCENT_SWIPE_THRESHOLD_DP, MIN_ACCENT_SWIPE_THRESHOLD_DP, MAX_ACCENT_SWIPE_THRESHOLD_DP)
            putIntRange("edgeSwipeThresholdDp", PREF_KEY_EDGE_SWIPE_THRESHOLD_DP, MIN_EDGE_SWIPE_THRESHOLD_DP, MAX_EDGE_SWIPE_THRESHOLD_DP)

            putStringKey("autoPunctuationChars", PREF_KEY_AUTO_PUNCTUATION_CHARS, maxLength = MAX_DELIMITERS_LENGTH)
            putStringKey("autoCapDelimiters", PREF_KEY_AUTOCAP_DELIMITERS, maxLength = MAX_DELIMITERS_LENGTH)
            putBoolKey("pasteAddsTrailingSpace", PREF_KEY_PASTE_ADD_SPACE)
            putFloatRange("autoCorrectThresholdShort", PREF_KEY_AUTOCORRECT_THRESHOLD_SHORT, 0f, 1f)
            putFloatRange("autoCorrectThresholdMedium", PREF_KEY_AUTOCORRECT_THRESHOLD_MEDIUM, 0f, 1f)
            putFloatRange("autoCorrectThresholdLong", PREF_KEY_AUTOCORRECT_THRESHOLD_LONG, 0f, 1f)
            putIntRange("maxSuggestions", PREF_KEY_MAX_SUGGESTIONS, MIN_MAX_SUGGESTIONS, MAX_MAX_SUGGESTIONS)

            putIntRange("vibrationDurationMs", PREF_KEY_VIBRATION_DURATION, MIN_VIBRATION_DURATION_MS, MAX_VIBRATION_DURATION_MS)
            putIntRange("vibrationAmplitude", PREF_KEY_VIBRATION_AMPLITUDE, MIN_VIBRATION_AMPLITUDE, MAX_VIBRATION_AMPLITUDE)
            putStringKey("vibrationPattern", PREF_KEY_VIBRATION_PATTERN, maxLength = MAX_SHORT_STRING_LENGTH) { raw ->
                validateVibrationPatternOrThrow(raw)
            }
            putIntRange("vibrationPatternRepeat", PREF_KEY_VIBRATION_PATTERN_REPEAT, MIN_VIBRATION_PATTERN_REPEAT, MAX_VIBRATION_PATTERN_REPEAT)
            putFloatRange("soundVolume", PREF_KEY_SOUND_VOLUME, MIN_SOUND_VOLUME, MAX_SOUND_VOLUME)
            putFloatRange("soundRate", PREF_KEY_SOUND_RATE, MIN_SOUND_RATE, MAX_SOUND_RATE)

            putStringKey("lettersLayoutCustom", PREF_KEY_LAYOUT_LETTERS, maxLength = MAX_LAYOUT_STRING_LENGTH) { raw ->
                validateLayoutStringOrThrow("lettersLayoutCustom", raw)
            }
            putStringKey("symbolsLayoutCustom", PREF_KEY_LAYOUT_SYMBOLS, maxLength = MAX_LAYOUT_STRING_LENGTH) { raw ->
                validateLayoutStringOrThrow("symbolsLayoutCustom", raw)
            }
            putStringKey("specialLayoutCustom", PREF_KEY_LAYOUT_SPECIAL, maxLength = MAX_LAYOUT_STRING_LENGTH) { raw ->
                validateLayoutStringOrThrow("specialLayoutCustom", raw)
            }
            putStringKey("keyWeightsCustom", PREF_KEY_KEY_WEIGHTS, maxLength = MAX_WEIGHTS_STRING_LENGTH) { raw ->
                validateKeyWeightsOrThrow(raw)
            }
            putStringKey("topRowMapCustom", PREF_KEY_TOP_ROW_MAP, maxLength = MAX_LAYOUT_STRING_LENGTH) { raw ->
                validateTopRowMapOrThrow(raw)
            }

            putBoolKey("isSuggestionsEnabled", KeyboardThemeManager.PREF_KEY_IS_SUGGESTIONS_ENABLED)
            putBoolKey("isAutoCorrectionEnabled", KeyboardThemeManager.PREF_KEY_FEATURE_AUTOCORRECT_ENABLED)
            putBoolKey("isClipboardSuggestionsEnabled", KeyboardThemeManager.PREF_KEY_FEATURE_CLIPBOARD_ENABLED)
            putBoolKey("isSoundEnabled", KeyboardThemeManager.PREF_KEY_FEATURE_SOUND_ENABLED)
            putBoolKey("isVibrationEnabled", KeyboardThemeManager.PREF_KEY_FEATURE_VIBRATION_ENABLED)
            putBoolKey("isGestureTypingEnabled", KeyboardThemeManager.PREF_KEY_FEATURE_GESTURE_ENABLED)
            putBoolKey("isVoiceInputEnabled", KeyboardThemeManager.PREF_KEY_FEATURE_VOICE_ENABLED)
            putBoolKey("isDoubleSpaceEnabled", KeyboardThemeManager.PREF_KEY_FEATURE_DOUBLE_SPACE_ENABLED)
            putBoolKey("isAutoSpaceEnabled", KeyboardThemeManager.PREF_KEY_FEATURE_AUTO_SPACE_ENABLED)
            putBoolKey("isDeleteWordEnabled", KeyboardThemeManager.PREF_KEY_FEATURE_DELETE_WORD_ENABLED)
            putBoolKey("isBackspaceSwipeEnabled", KeyboardThemeManager.PREF_KEY_FEATURE_BACKSPACE_SWIPE_ENABLED)
            putBoolKey("isBackspaceTripleTapEnabled", KeyboardThemeManager.PREF_KEY_FEATURE_BACKSPACE_TRIPLE_TAP_ENABLED)

            putBoolKey("floatingModeEnabled", PREF_KEY_FLOATING_MODE_ENABLED)
            putFloatRange("floatingX", PREF_KEY_FLOATING_X, 0f, 1f)
            putFloatRange("floatingY", PREF_KEY_FLOATING_Y, 0f, 1f)
            putFloatRange("floatingOpacity", PREF_KEY_FLOATING_OPACITY, 0.40f, 1.0f)

            requireStringValue("splitMode")?.let { raw ->
                val normalized = raw.trim().lowercase(Locale.ROOT)
                if (normalized !in setOf("off", "auto", "always")) {
                    throw IllegalArgumentException("Invalid splitMode: $raw")
                }
                putString(PREF_KEY_SPLIT_MODE, normalized)
            }
            putIntRange("splitGapDp", PREF_KEY_SPLIT_GAP_DP, 40, 160)
            putBoolKey("stylusHandwritingEnabled", PREF_KEY_STYLUS_HANDWRITING_ENABLED)

            patch["activeLanguagePacks"]?.let { rawAny ->
                val rawList = rawAny as? List<*>
                    ?: throw IllegalArgumentException("Expected list for activeLanguagePacks")
                val rawStrings = rawList.map { item ->
                    item as? String ?: throw IllegalArgumentException("Expected string entries in activeLanguagePacks")
                }
                val codes = normalizeLanguagePackList(rawStrings)
                val array = JSONArray()
                codes.forEach { array.put(it) }
                putString(PREF_KEY_ACTIVE_LANGUAGE_PACKS, array.toString())
            }

            requireStringValue("languagePackManifestUrl")?.let { rawUrl ->
                val trimmed = rawUrl.trim()
                if (trimmed.length > MAX_MANIFEST_URL_LENGTH) {
                    throw IllegalArgumentException("languagePackManifestUrl exceeds maximum length of $MAX_MANIFEST_URL_LENGTH")
                }
                if (trimmed.isNotEmpty() && !trimmed.startsWith("https://", ignoreCase = true)) {
                    throw IllegalArgumentException("Invalid languagePackManifestUrl: must use https://")
                }
                putString(PREF_KEY_LANGUAGE_PACK_MANIFEST_URL, trimmed)
            }
        }
        themeManager.loadPreferences()
    }

    internal fun resetSettingsPreservingDictionary() {
        val preservedDict = prefs.getStringSet(PREF_KEY_USER_DICTIONARY, null)?.toSet()
        prefs.edit {
            clear()
            if (preservedDict != null) {
                putStringSet(PREF_KEY_USER_DICTIONARY, preservedDict)
            }
        }
    }

    private fun formatColorForBridge(color: Int): String {
        val alpha = (color ushr 24) and 0xFF
        return if (alpha == 0xFF) {
            KeyboardColorUtils.formatHexColor(color)
        } else {
            String.format(Locale.ROOT, "#%08X", color)
        }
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
        const val PREF_KEY_SHOW_NUMBER_ROW = "show_number_row"
        const val PREF_KEY_ONE_HANDED_MODE = "one_handed_mode"
        const val PREF_KEY_ONE_HANDED_WIDTH_FACTOR = "one_handed_width_factor"
        const val PREF_KEY_FLOATING_MODE_ENABLED = "floating_mode_enabled"
        const val PREF_KEY_FLOATING_X = "floating_x"
        const val PREF_KEY_FLOATING_Y = "floating_y"
        const val PREF_KEY_FLOATING_OPACITY = "floating_opacity"
        const val PREF_KEY_SPLIT_MODE = "split_mode"
        const val PREF_KEY_SPLIT_GAP_DP = "split_gap_dp"
        const val PREF_KEY_STYLUS_HANDWRITING_ENABLED = "stylus_handwriting_enabled"
        const val PREF_KEY_ACTIVE_LANGUAGE_PACKS = "active_language_packs"
        const val PREF_KEY_LANGUAGE_PACK_MANIFEST_URL = "language_pack_manifest_url"
        const val MIN_HEIGHT_FACTOR = 0.6f
        const val MAX_HEIGHT_FACTOR = 1.6f
        const val MIN_KEY_GAP_DP = 0
        const val MAX_KEY_GAP_DP = 16
        const val MIN_CORNER_RADIUS_DP = 0
        const val MAX_CORNER_RADIUS_DP = 24
        const val MIN_LONG_PRESS_DELAY_MS = 100L
        const val MAX_LONG_PRESS_DELAY_MS = 1200L
        const val MIN_EDGE_REPEAT_INTERVAL_MS = 30L
        const val MAX_EDGE_REPEAT_INTERVAL_MS = 1000L
        const val MIN_BACKSPACE_INITIAL_INTERVAL_MS = 50L
        const val MAX_BACKSPACE_INITIAL_INTERVAL_MS = 1000L
        const val MIN_BACKSPACE_ACCELERATION_MS = 0L
        const val MAX_BACKSPACE_ACCELERATION_MS = 200L
        const val MIN_BACKSPACE_MIN_INTERVAL_MS = 20L
        const val MAX_BACKSPACE_MIN_INTERVAL_MS = 500L
        const val MIN_DOUBLE_TAP_THRESHOLD_MS = 100L
        const val MAX_DOUBLE_TAP_THRESHOLD_MS = 1000L
        const val MIN_BACKSPACE_MULTI_TAP_WINDOW_MS = 100L
        const val MAX_BACKSPACE_MULTI_TAP_WINDOW_MS = 1500L
        const val MIN_BACKSPACE_MULTI_TAP_COUNT = 2
        const val MAX_BACKSPACE_MULTI_TAP_COUNT = 10
        const val MIN_DOUBLE_SPACE_WINDOW_MS = 150L
        const val MAX_DOUBLE_SPACE_WINDOW_MS = 2000L
        const val MIN_DOUBLE_SPACE_LOOKBACK_CHARS = 1
        const val MAX_DOUBLE_SPACE_LOOKBACK_CHARS = 50
        const val MIN_DELETE_WORD_LOOKBACK_CHARS = 10
        const val MAX_DELETE_WORD_LOOKBACK_CHARS = 500
        const val MIN_AUTOCAP_LOOKBACK_CHARS = 10
        const val MAX_AUTOCAP_LOOKBACK_CHARS = 500
        const val MIN_CURRENT_WORD_LOOKBACK_CHARS = 10
        const val MAX_CURRENT_WORD_LOOKBACK_CHARS = 200
        const val MIN_SWIPE_THRESHOLD_DP = 2
        const val MAX_SWIPE_THRESHOLD_DP = 80
        const val MIN_SWIPE_H_STEP_DP = 2
        const val MAX_SWIPE_H_STEP_DP = 100
        const val MIN_SWIPE_V_STEP_DP = 4
        const val MAX_SWIPE_V_STEP_DP = 120
        const val MIN_BACKSPACE_SWIPE_THRESHOLD_DP = 10
        const val MAX_BACKSPACE_SWIPE_THRESHOLD_DP = 120
        const val MIN_TOUCH_SLOP_DP = 2
        const val MAX_TOUCH_SLOP_DP = 60
        const val MIN_ACCENT_SWIPE_THRESHOLD_DP = 5
        const val MAX_ACCENT_SWIPE_THRESHOLD_DP = 100
        const val MIN_EDGE_SWIPE_THRESHOLD_DP = 5
        const val MAX_EDGE_SWIPE_THRESHOLD_DP = 120
        const val MIN_MAX_SUGGESTIONS = 1
        const val MAX_MAX_SUGGESTIONS = 8
        const val MIN_VIBRATION_DURATION_MS = 0
        const val MAX_VIBRATION_DURATION_MS = 150
        const val MIN_VIBRATION_AMPLITUDE = -1
        const val MAX_VIBRATION_AMPLITUDE = 255
        const val MIN_VIBRATION_PATTERN_REPEAT = -1
        const val MAX_VIBRATION_PATTERN_REPEAT = 10
        const val MIN_SOUND_VOLUME = 0f
        const val MAX_SOUND_VOLUME = 1f
        const val MIN_SOUND_RATE = 0.5f
        const val MAX_SOUND_RATE = 2f
        const val DEFAULT_LANGUAGE_PACK_MANIFEST_URL = ""
        private const val MAX_MANIFEST_URL_LENGTH = 512
        private const val MAX_FONT_FAMILY_LENGTH = 128
        private const val MAX_DELIMITERS_LENGTH = 64
        private const val MAX_SHORT_STRING_LENGTH = 512
        private const val MAX_WEIGHTS_STRING_LENGTH = 2048
        private const val MAX_LAYOUT_STRING_LENGTH = 4096
        private const val MAX_VIBRATION_PATTERN_SEGMENTS = 64
        private const val MAX_LAYOUT_ROWS = 8
        private const val MAX_LAYOUT_KEYS_PER_ROW = 24
        private val VALID_INTERPOLATORS = mapOf(
            "acceleratedecelerate" to "accelerateDecelerate",
            "linear" to "linear",
            "accelerate" to "accelerate",
            "decelerate" to "decelerate",
            "overshoot" to "overshoot",
            "bounce" to "bounce",
        )
        private val sharedLearnedBackupLock = Any()
        private val sharedLearnedBackupRevision = AtomicLong(0L)
        private val sharedLearnedBackupReplaceRevision = AtomicLong(0L)
        private val DEFAULT_ACTIVE_LANGUAGE_PACKS = listOf("en", "es")
        private val LANGUAGE_CODE_REGEX = Regex("^[a-z]{2,8}(-[a-z0-9]{2,8})?$")
        const val LEARNED_BACKUP_FILE = "keyboard_learned_backup.json"
        private const val MAX_PERSISTED_BIGRAMS = 20_000
        private const val MAX_PERSISTED_TRIGRAMS = 50_000
        private const val MAX_PERSISTED_EMOJIS = 50

        fun normalizeOneHandedMode(raw: String?): String {
            return when (raw?.lowercase()) {
                "left", "right", "off" -> raw.lowercase()
                else -> "off"
            }
        }

        fun normalizeSplitMode(raw: String?): String {
            return when (raw?.trim()?.lowercase(Locale.ROOT)) {
                "off", "auto", "always" -> raw.trim().lowercase(Locale.ROOT)
                else -> "auto"
            }
        }

        fun normalizeLanguagePackList(codes: List<String>): List<String> {
            val cleaned = codes
                .map { it.trim().lowercase(Locale.ROOT) }
                .filter { LANGUAGE_CODE_REGEX.matches(it) }
                .distinct()
            return if (cleaned.isEmpty()) DEFAULT_ACTIVE_LANGUAGE_PACKS else cleaned
        }

        fun parseVibrationPattern(raw: String?): LongArray? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split(",", ";", " ", "\n").mapNotNull { it.trim().toLongOrNull() }
            return parts.takeIf { it.isNotEmpty() }?.toLongArray()
        }

        private fun normalizeInterpolatorOrThrow(raw: String): String {
            val normalized = raw.trim().lowercase(Locale.ROOT)
            return VALID_INTERPOLATORS[normalized]
                ?: throw IllegalArgumentException("Invalid animationInterpolator: $raw")
        }

        private fun validateVibrationPatternOrThrow(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            val tokens = trimmed.split(",", ";", " ", "\n")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (tokens.isEmpty() || tokens.size > MAX_VIBRATION_PATTERN_SEGMENTS) {
                throw IllegalArgumentException("Invalid vibrationPattern segment count")
            }
            for (token in tokens) {
                val parsed = token.toLongOrNull()
                    ?: throw IllegalArgumentException("Invalid vibrationPattern token: $token")
                if (parsed < 0L || parsed > 60_000L) {
                    throw IllegalArgumentException("Out-of-range vibrationPattern duration: $parsed")
                }
            }
            return trimmed
        }

        private fun validateLayoutStringOrThrow(fieldName: String, raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            val parsed = KeyboardLayoutConfig.parseLayoutString(trimmed)
                ?: throw IllegalArgumentException("Invalid layout syntax for $fieldName")
            if (parsed.size > MAX_LAYOUT_ROWS || parsed.any { it.size > MAX_LAYOUT_KEYS_PER_ROW }) {
                throw IllegalArgumentException("Layout dimensions exceed limits for $fieldName")
            }
            return trimmed
        }

        private fun validateKeyWeightsOrThrow(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            val entries = trimmed.split(";", "\n").map { it.trim() }.filter { it.isNotEmpty() }
            if (entries.isEmpty()) {
                throw IllegalArgumentException("Invalid keyWeightsCustom")
            }
            for (entry in entries) {
                val parts = entry.split("=").map { it.trim() }
                val value = parts.getOrNull(1)?.toFloatOrNull()
                if (parts.size != 2 || parts[0].isEmpty() || value == null || !value.isFinite() || value <= 0f) {
                    throw IllegalArgumentException("Invalid key weight entry: $entry")
                }
            }
            return trimmed
        }

        private fun validateTopRowMapOrThrow(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            val entries = trimmed.split(";", "\n").map { it.trim() }.filter { it.isNotEmpty() }
            if (entries.isEmpty()) {
                throw IllegalArgumentException("Invalid topRowMapCustom")
            }
            for (entry in entries) {
                val parts = entry.split("=")
                if (parts.size != 2 || parts[0].trim().isEmpty()) {
                    throw IllegalArgumentException("Invalid topRowMapCustom entry: $entry")
                }
                val values = parts[1].split(",").map { it.trim() }.filter { it.isNotEmpty() }
                if (values.isEmpty()) {
                    throw IllegalArgumentException("Empty hint list in topRowMapCustom entry: $entry")
                }
            }
            return trimmed
        }
    }
}
