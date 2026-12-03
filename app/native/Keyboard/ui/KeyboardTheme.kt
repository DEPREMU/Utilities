package com.package.name.keyboard.ui

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Handler
import android.util.LruCache
import android.util.TypedValue
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.AccelerateInterpolator
import android.view.animation.BounceInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.Interpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.TextView
import androidx.core.content.edit
import com.package.name.keyboard.models.KeyboardColorUtils
import java.util.Locale

class KeyboardThemeManager(private val context: Context) {

    private var lastPaletteSignature: String? = null
    private var cachedTypefaceKey: String? = null
    private var cachedTypeface: Typeface? = null
    private var cachedInterpolatorKey: String? = null
    private var cachedInterpolator: Interpolator? = null
    private var cachedStrokeWidthPx: Int = 0
    private var cachedShadowRadiusPx: Float = 0f
    private var cachedShadowDxPx: Float = 0f
    private var cachedShadowDyPx: Float = 0f
    private var wallpaperListenerHolder: Any? = null

    enum class DynamicColorSource(val prefValue: String) {
        SYSTEM("system"),
        WALLPAPER("wallpaper"),
        FALLBACK("fallback"),
    }

    var dynamicColorSource: DynamicColorSource = DynamicColorSource.FALLBACK
        private set
    var lastWallpaperSignature: Int = 0
        private set

    enum class ThemeMode(val prefValue: String) {
        DARK("dark"),
        LIGHT("light"),
        SYSTEM("system"),
    }

    enum class BackgroundMode(val prefValue: String) {
        TRANSPARENT("transparent"),
        DARK("dark"),
        LIGHT("light"),
        SYSTEM("system"),
    }

    enum class ThemePreset(val prefValue: String) {
        SYSTEM_DYNAMIC("system_dynamic"),
        AMOLED_DARK("amoled_dark"),
        MINIMAL_LIGHT("minimal_light"),
        MINIMAL_DARK("minimal_dark"),
        CUSTOM("custom"),
    }

    var currentThemeMode: ThemeMode = ThemeMode.SYSTEM
    var currentBackgroundMode: BackgroundMode = BackgroundMode.SYSTEM
    var currentThemePreset: ThemePreset = ThemePreset.SYSTEM_DYNAMIC

    var paletteTextColor: Int = Color.BLACK
    var paletteBackgroundColor: Int = Color.WHITE
    var paletteKeyBackgroundColor: Int = 0
    var paletteAccentColor: Int = 0
    var paletteCapsNeutralColor: Int = 0
    var paletteCapsMediumColor: Int = 0
    var paletteCapsStrongColor: Int = 0
    var paletteCapsStrongTextColor: Int = Color.WHITE

    var cornerRadiusPx: Int = 0

    var fontFamily: String = ""
    var fontStyle: Int = Typeface.NORMAL
    var keyTextSizeSp: Float = 15f
    var suggestionTextSizeSp: Float = 14f
    var selectionTextSizeSp: Float = 14f
    var clipboardTextSizeSp: Float = 14f
    var keyPreviewTextSizeSp: Float = 30f
    var accentTextSizeSp: Float = 22f
    var hintTextSizeFactor: Float = 0.6f

    var keyPaddingHorizontalDp: Int = 10
    var keyPaddingVerticalDp: Int = 10
    var keyMinWidthDp: Int = 36
    var keyMinHeightDp: Int = 52
    var keyMinWideWidthDp: Int = 64
    var keyRowHeightDp: Int = 56
    var suggestionBarHeightDp: Int = 56
    var selectionBarHeightDp: Int = 56
    var clipboardBarHeightDp: Int = 56

    var keyStrokeWidthDp: Int = 1
    var keyStrokeColor: Int = Color.TRANSPARENT
    var keyGradientTopBlend: Float = 0.10f
    var keyGradientBottomBlend: Float = 0.04f
    var keyElevationDp: Int = 2
    var keyShadowRadiusDp: Int = 0
    var keyShadowDxDp: Int = 0
    var keyShadowDyDp: Int = 0
    var keyShadowColor: Int = Color.TRANSPARENT

    var keyPreviewBorderWidthDp: Int = 1
    var keyPreviewPaddingDp: Int = 10

    var animationDurationMs: Long = 120L
    var animationInterpolator: String = "accelerateDecelerate"

    var customTextColor: Int = Color.WHITE
    var customCapsNeutralColor: Int = 0
    var customCapsMediumColor: Int = 0
    var customCapsStrongColor: Int = 0
    var customCapsStrongTextColor: Int = Color.WHITE

    var customThemeEnabled: Boolean = false
    var customBgColor: Int = 0
    var customKeyColor: Int = 0
    var customAccentColor: Int = 0

    var isSuggestionsEnabled: Boolean = true
    var isAutoCorrectionEnabled: Boolean = true
    var isClipboardSuggestionsEnabled: Boolean = true
    var isSoundEnabled: Boolean = true
    var isVibrationEnabled: Boolean = true
    var isGestureTypingEnabled: Boolean = true
    var isVoiceInputEnabled: Boolean = true
    var isDoubleSpaceEnabled: Boolean = true
    var isAutoSpaceEnabled: Boolean = true
    var isDeleteWordEnabled: Boolean = true
    var isBackspaceSwipeEnabled: Boolean = true
    var isBackspaceTripleTapEnabled: Boolean = true

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun getBooleanWithDefault(key: String, defaultValue: Boolean): Boolean {
        if (!prefs.contains(key)) {
            prefs.edit { putBoolean(key, defaultValue) }
        }
        return prefs.getBoolean(key, defaultValue)
    }

    fun loadPreferences() {
        currentThemeMode = getOrInitSavedThemeMode()
        currentBackgroundMode = getOrInitSavedBackgroundMode()

        val radiusDp = prefs.getInt(PREF_KEY_CORNER_RADIUS, 6)
        cornerRadiusPx = dpToPx(radiusDp)

        customThemeEnabled = prefs.getBoolean(PREF_KEY_CUSTOM_THEME_ENABLED, false)
        currentThemePreset = resolveThemePreset()
        customBgColor = prefs.getInt(PREF_KEY_CUSTOM_BG_COLOR, Color.BLACK)
        customKeyColor = prefs.getInt(PREF_KEY_CUSTOM_KEY_COLOR, Color.DKGRAY)
        customAccentColor = prefs.getInt(PREF_KEY_CUSTOM_ACCENT_COLOR, Color.BLUE)

        fontFamily = prefs.getString(PREF_KEY_FONT_FAMILY, "") ?: ""
        fontStyle = prefs.getInt(PREF_KEY_FONT_STYLE, Typeface.NORMAL)
        keyTextSizeSp = prefs.getFloat(PREF_KEY_KEY_TEXT_SIZE_SP, 15f)
        suggestionTextSizeSp = prefs.getFloat(PREF_KEY_SUGGESTION_TEXT_SIZE_SP, 14f)
        selectionTextSizeSp = prefs.getFloat(PREF_KEY_SELECTION_TEXT_SIZE_SP, 14f)
        clipboardTextSizeSp = prefs.getFloat(PREF_KEY_CLIPBOARD_TEXT_SIZE_SP, 14f)
        keyPreviewTextSizeSp = prefs.getFloat(PREF_KEY_KEY_PREVIEW_TEXT_SIZE_SP, 30f)
        accentTextSizeSp = prefs.getFloat(PREF_KEY_ACCENT_TEXT_SIZE_SP, 22f)
        hintTextSizeFactor = prefs.getFloat(PREF_KEY_HINT_TEXT_SIZE_FACTOR, 0.6f).coerceIn(0.2f, 1f)

        keyPaddingHorizontalDp = prefs.getInt(PREF_KEY_KEY_PADDING_H_DP, 10)
        keyPaddingVerticalDp = prefs.getInt(PREF_KEY_KEY_PADDING_V_DP, 10)
        keyMinWidthDp = prefs.getInt(PREF_KEY_KEY_MIN_WIDTH_DP, 36)
        keyMinHeightDp = prefs.getInt(PREF_KEY_KEY_MIN_HEIGHT_DP, 52)
        keyMinWideWidthDp = prefs.getInt(PREF_KEY_KEY_MIN_WIDE_WIDTH_DP, 64)
        keyRowHeightDp = prefs.getInt(PREF_KEY_KEY_ROW_HEIGHT_DP, 56)
        suggestionBarHeightDp = prefs.getInt(PREF_KEY_SUGGESTION_BAR_HEIGHT_DP, 56)
        selectionBarHeightDp = prefs.getInt(PREF_KEY_SELECTION_BAR_HEIGHT_DP, 56)
        clipboardBarHeightDp = prefs.getInt(PREF_KEY_CLIPBOARD_BAR_HEIGHT_DP, 56)

        keyStrokeWidthDp = prefs.getInt(PREF_KEY_KEY_STROKE_WIDTH_DP, 1)
        keyStrokeColor = prefs.getInt(PREF_KEY_KEY_STROKE_COLOR, Color.TRANSPARENT)
        keyGradientTopBlend = prefs.getFloat(PREF_KEY_KEY_GRADIENT_TOP_BLEND, 0.10f)
        keyGradientBottomBlend = prefs.getFloat(PREF_KEY_KEY_GRADIENT_BOTTOM_BLEND, 0.04f)
        keyElevationDp = prefs.getInt(PREF_KEY_KEY_ELEVATION_DP, 2)
        keyShadowRadiusDp = prefs.getInt(PREF_KEY_KEY_SHADOW_RADIUS_DP, 0)
        keyShadowDxDp = prefs.getInt(PREF_KEY_KEY_SHADOW_DX_DP, 0)
        keyShadowDyDp = prefs.getInt(PREF_KEY_KEY_SHADOW_DY_DP, 0)
        keyShadowColor = prefs.getInt(PREF_KEY_KEY_SHADOW_COLOR, Color.TRANSPARENT)

        keyPreviewBorderWidthDp = prefs.getInt(PREF_KEY_KEY_PREVIEW_BORDER_WIDTH_DP, 1)
        keyPreviewPaddingDp = prefs.getInt(PREF_KEY_KEY_PREVIEW_PADDING_DP, 10)

        animationDurationMs = prefs.getLong(PREF_KEY_ANIM_DURATION_MS, 120L)
        animationInterpolator = prefs.getString(PREF_KEY_ANIM_INTERPOLATOR, "accelerateDecelerate") ?: "accelerateDecelerate"

        customTextColor = prefs.getInt(PREF_KEY_CUSTOM_TEXT_COLOR, Color.WHITE)
        customCapsNeutralColor = prefs.getInt(PREF_KEY_CUSTOM_CAPS_NEUTRAL_COLOR, 0)
        customCapsMediumColor = prefs.getInt(PREF_KEY_CUSTOM_CAPS_MEDIUM_COLOR, 0)
        customCapsStrongColor = prefs.getInt(PREF_KEY_CUSTOM_CAPS_STRONG_COLOR, 0)
        customCapsStrongTextColor = prefs.getInt(PREF_KEY_CUSTOM_CAPS_STRONG_TEXT_COLOR, Color.WHITE)

        isSuggestionsEnabled = getBooleanWithDefault(PREF_KEY_IS_SUGGESTIONS_ENABLED, true)
        isAutoCorrectionEnabled = getBooleanWithDefault(PREF_KEY_FEATURE_AUTOCORRECT_ENABLED, true)
        isClipboardSuggestionsEnabled = getBooleanWithDefault(PREF_KEY_FEATURE_CLIPBOARD_ENABLED, true)
        isSoundEnabled = getBooleanWithDefault(PREF_KEY_FEATURE_SOUND_ENABLED, true)
        isVibrationEnabled = getBooleanWithDefault(PREF_KEY_FEATURE_VIBRATION_ENABLED, true)
        isGestureTypingEnabled = getBooleanWithDefault(PREF_KEY_FEATURE_GESTURE_ENABLED, true)
        isVoiceInputEnabled = getBooleanWithDefault(PREF_KEY_FEATURE_VOICE_ENABLED, true)
        isDoubleSpaceEnabled = getBooleanWithDefault(PREF_KEY_FEATURE_DOUBLE_SPACE_ENABLED, true)
        isAutoSpaceEnabled = getBooleanWithDefault(PREF_KEY_FEATURE_AUTO_SPACE_ENABLED, true)
        isDeleteWordEnabled = getBooleanWithDefault(PREF_KEY_FEATURE_DELETE_WORD_ENABLED, true)
        isBackspaceSwipeEnabled = getBooleanWithDefault(PREF_KEY_FEATURE_BACKSPACE_SWIPE_ENABLED, true)
        isBackspaceTripleTapEnabled = getBooleanWithDefault(PREF_KEY_FEATURE_BACKSPACE_TRIPLE_TAP_ENABLED, true)

        refreshCachedShapeMetrics()
        invalidateTypographyCache()
        invalidateInterpolatorCache()
    }

    fun initPalette(isPrivateMode: Boolean) {
        val systemIsDark =
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val isDark = when (currentThemeMode) {
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
            ThemeMode.SYSTEM -> systemIsDark
        }
        val effectivePreset = if (customThemeEnabled) ThemePreset.CUSTOM else currentThemePreset
        val currentWallpaperSig = if (
            effectivePreset == ThemePreset.SYSTEM_DYNAMIC &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 &&
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S
        ) {
            resolveWallpaperColorsApi27()?.let { computeWallpaperSignatureApi27(it, isDark) } ?: 0
        } else {
            0
        }
        val paletteSignature = buildString(240) {
            append(currentThemeMode.prefValue).append('|')
            append(currentBackgroundMode.prefValue).append('|')
            append(currentThemePreset.prefValue).append('|')
            append(systemIsDark).append('|')
            append(isPrivateMode).append('|')
            append(customThemeEnabled).append('|')
            append(customBgColor).append('|')
            append(customKeyColor).append('|')
            append(customAccentColor).append('|')
            append(customTextColor).append('|')
            append(customCapsNeutralColor).append('|')
            append(customCapsMediumColor).append('|')
            append(customCapsStrongColor).append('|')
            append(customCapsStrongTextColor).append('|')
            append(cornerRadiusPx).append('|')
            append(keyStrokeWidthDp).append('|')
            append(keyStrokeColor).append('|')
            append(keyGradientTopBlend).append('|')
            append(keyGradientBottomBlend).append('|')
            append(currentWallpaperSig)
        }
        if (paletteSignature == lastPaletteSignature) {
            return
        }

        drawableCache.evictAll()

        val fallbackTextColor = if (isDark) Color.WHITE else Color.BLACK
        val fallbackBackgroundColor = if (isDark) 0xFF121212.toInt() else Color.WHITE
        val fallbackKeyBackgroundColor = if (isDark) 0xFF2A2A2A.toInt() else 0xFFE6E6E6.toInt()
        val fallbackAccentColor = if (isDark) 0xFF7AA2FF.toInt() else 0xFF2B7CFF.toInt()

        when (effectivePreset) {
            ThemePreset.CUSTOM -> {
                paletteBackgroundColor = customBgColor
                paletteKeyBackgroundColor = customKeyColor
                paletteAccentColor = customAccentColor
                paletteTextColor = customTextColor
            }
            ThemePreset.AMOLED_DARK -> {
                paletteBackgroundColor = Color.BLACK
                paletteKeyBackgroundColor = 0xFF141414.toInt()
                paletteAccentColor = 0xFF4F8CFF.toInt()
                paletteTextColor = 0xFFF5F5F5.toInt()
            }
            ThemePreset.MINIMAL_LIGHT -> {
                paletteBackgroundColor = 0xFFF2F3F5.toInt()
                paletteKeyBackgroundColor = Color.WHITE
                paletteAccentColor = 0xFF1A73E8.toInt()
                paletteTextColor = 0xFF1F2328.toInt()
            }
            ThemePreset.MINIMAL_DARK -> {
                paletteBackgroundColor = 0xFF181A1F.toInt()
                paletteKeyBackgroundColor = 0xFF272B33.toInt()
                paletteAccentColor = 0xFF8AB4F8.toInt()
                paletteTextColor = 0xFFE8EAED.toInt()
            }
            ThemePreset.SYSTEM_DYNAMIC -> {
                val dynamicColors = resolveMaterialYouPalette(
                    isDark = isDark,
                    fallbackBg = fallbackBackgroundColor,
                    fallbackKey = fallbackKeyBackgroundColor,
                    fallbackAccent = fallbackAccentColor,
                    fallbackText = fallbackTextColor,
                )
                paletteTextColor = dynamicColors[3]
                paletteKeyBackgroundColor = dynamicColors[1]
                paletteAccentColor = dynamicColors[2]
                paletteBackgroundColor = when (currentBackgroundMode) {
                    BackgroundMode.TRANSPARENT -> Color.TRANSPARENT
                    BackgroundMode.DARK -> 0xFF121212.toInt()
                    BackgroundMode.LIGHT -> Color.WHITE
                    BackgroundMode.SYSTEM -> dynamicColors[0]
                }
            }
        }

        if (isPrivateMode) {
            paletteBackgroundColor = blendColors(paletteBackgroundColor, 0xFF200020.toInt(), 0.2f)
            paletteKeyBackgroundColor = blendColors(paletteKeyBackgroundColor, 0xFF303030.toInt(), 0.1f)
        }

        paletteCapsNeutralColor = if (customCapsNeutralColor != 0) customCapsNeutralColor else paletteKeyBackgroundColor
        paletteCapsStrongColor = if (customCapsStrongColor != 0) customCapsStrongColor else paletteAccentColor
        paletteCapsMediumColor = if (customCapsMediumColor != 0) {
            customCapsMediumColor
        } else {
            blendColors(paletteKeyBackgroundColor, paletteAccentColor, 0.45f)
        }
        paletteCapsStrongTextColor = if (customCapsStrongTextColor != 0) {
            customCapsStrongTextColor
        } else if (isColorDark(paletteCapsStrongColor)) {
            Color.WHITE
        } else {
            Color.BLACK
        }
        lastPaletteSignature = paletteSignature
    }

    private val drawableCache = LruCache<Int, Drawable.ConstantState>(100)

    fun applyButtonBackground(button: Button, baseColor: Int) {
        val cachedState = drawableCache.get(baseColor)
        if (cachedState != null) {
            button.background = cachedState.newDrawable()
        } else {
            val drawable = createKeyBackgroundStateList(baseColor)
            drawable.constantState?.let { drawableCache.put(baseColor, it) }
            button.background = drawable
        }
    }

    fun createKeyBackgroundStateList(baseColor: Int): StateListDrawable {
        return StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_pressed),
                createKeyBackground(baseColor, pressed = true),
            )
            addState(intArrayOf(), createKeyBackground(baseColor, pressed = false))
        }
    }

    fun createKeyBackground(baseColor: Int, pressed: Boolean): GradientDrawable {
        val pressedTop = (keyGradientTopBlend + 0.12f).coerceIn(0f, 1f)
        val pressedBottom = (keyGradientBottomBlend + 0.10f).coerceIn(0f, 1f)
        val topBlend = if (pressed) pressedTop else keyGradientTopBlend
        val bottomBlend = if (pressed) pressedBottom else keyGradientBottomBlend

        val top = blendColors(baseColor, paletteAccentColor, topBlend)
        val bottom = blendColors(baseColor, paletteAccentColor, bottomBlend)

        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(top, bottom),
        ).apply {
            cornerRadius = cornerRadiusPx.toFloat()
            if (cachedStrokeWidthPx > 0) {
                setStroke(cachedStrokeWidthPx, keyStrokeColor)
            }
        }
    }

    fun applyTypography(textView: TextView, sizePx: Float? = null) {
        textView.typeface = resolveTypeface()
        if (sizePx != null) {
            textView.setTextSize(TypedValue.COMPLEX_UNIT_PX, sizePx)
        }
        if (cachedShadowRadiusPx > 0f) {
            textView.setShadowLayer(cachedShadowRadiusPx, cachedShadowDxPx, cachedShadowDyPx, keyShadowColor)
        } else {
            textView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
    }

    fun getInterpolator(): Interpolator {
        val key = animationInterpolator.lowercase(Locale.ROOT)
        val existing = cachedInterpolator
        if (key == cachedInterpolatorKey && existing != null) {
            return existing
        }
        val created = when (key) {
            "linear" -> LinearInterpolator()
            "accelerate" -> AccelerateInterpolator()
            "decelerate" -> DecelerateInterpolator()
            "overshoot" -> OvershootInterpolator()
            "bounce" -> BounceInterpolator()
            else -> AccelerateDecelerateInterpolator()
        }
        cachedInterpolatorKey = key
        cachedInterpolator = created
        return created
    }

    fun resolveThemeColor(attr: Int, fallback: Int): Int {
        val tv = TypedValue()
        val resolved = context.theme.resolveAttribute(attr, tv, true)
        if (!resolved) return fallback
        return if (tv.resourceId != 0) {
            runCatching { context.resources.getColor(tv.resourceId, context.theme) }.getOrElse { fallback }
        } else {
            tv.data
        }
    }

    fun blendColors(a: Int, b: Int, t: Float): Int = KeyboardColorUtils.blendColors(a, b, t)

    fun isColorDark(color: Int): Boolean = KeyboardColorUtils.isColorDark(color)

    private fun resolveTypeface(): Typeface {
        val key = "$fontFamily|$fontStyle"
        val existing = cachedTypeface
        if (key == cachedTypefaceKey && existing != null) {
            return existing
        }
        val created = if (fontFamily.isBlank()) {
            Typeface.defaultFromStyle(fontStyle)
        } else {
            Typeface.create(fontFamily, fontStyle)
        }
        cachedTypefaceKey = key
        cachedTypeface = created
        return created
    }

    private fun refreshCachedShapeMetrics() {
        cachedStrokeWidthPx = dpToPx(keyStrokeWidthDp)
        cachedShadowRadiusPx = dpToPx(keyShadowRadiusDp).toFloat()
        cachedShadowDxPx = dpToPx(keyShadowDxDp).toFloat()
        cachedShadowDyPx = dpToPx(keyShadowDyDp).toFloat()
    }

    private fun invalidateTypographyCache() {
        cachedTypefaceKey = null
        cachedTypeface = null
    }

    private fun invalidateInterpolatorCache() {
        cachedInterpolatorKey = null
        cachedInterpolator = null
    }

    private fun dpToPx(dp: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            context.resources.displayMetrics,
        ).toInt()

    fun getOrInitSavedThemeMode(): ThemeMode {
        val raw = prefs.getString(PREF_KEY_THEME_MODE, null)
        if (!raw.isNullOrBlank()) {
            return ThemeMode.entries.firstOrNull { it.prefValue == raw } ?: ThemeMode.SYSTEM
        }

        prefs.edit { putString(PREF_KEY_THEME_MODE, ThemeMode.SYSTEM.prefValue) }
        return ThemeMode.SYSTEM
    }

    fun setSavedThemeMode(mode: ThemeMode) {
        prefs.edit { putString(PREF_KEY_THEME_MODE, mode.prefValue) }
    }

    fun getOrInitSavedBackgroundMode(): BackgroundMode {
        val raw = prefs.getString(PREF_KEY_BACKGROUND_MODE, null)
        if (!raw.isNullOrBlank()) {
            return BackgroundMode.entries.firstOrNull { it.prefValue == raw }
                ?: BackgroundMode.SYSTEM
        }

        prefs.edit { putString(PREF_KEY_BACKGROUND_MODE, BackgroundMode.SYSTEM.prefValue) }
        return BackgroundMode.SYSTEM
    }

    fun setSavedBackgroundMode(mode: BackgroundMode) {
        prefs.edit { putString(PREF_KEY_BACKGROUND_MODE, mode.prefValue) }
    }

    fun resolveThemePreset(): ThemePreset {
        val raw = prefs.getString(PREF_KEY_THEME_PRESET, null)
        if (!raw.isNullOrBlank()) {
            return ThemePreset.entries.firstOrNull { it.prefValue == raw }
                ?: ThemePreset.SYSTEM_DYNAMIC
        }
        return when {
            customThemeEnabled -> ThemePreset.CUSTOM
            currentThemeMode == ThemeMode.DARK -> ThemePreset.MINIMAL_DARK
            currentThemeMode == ThemeMode.LIGHT -> ThemePreset.MINIMAL_LIGHT
            else -> ThemePreset.SYSTEM_DYNAMIC
        }
    }

    fun setSavedThemePreset(preset: ThemePreset) {
        prefs.edit { putString(PREF_KEY_THEME_PRESET, preset.prefValue) }
        currentThemePreset = preset
        lastPaletteSignature = null
    }

    fun saveCornerRadius(radius: Int) {
        prefs.edit { putInt(PREF_KEY_CORNER_RADIUS, radius) }
        cornerRadiusPx = dpToPx(radius)
        drawableCache.evictAll()
        lastPaletteSignature = null
    }

    fun saveCustomTheme(enabled: Boolean, bg: Int, key: Int, accent: Int) {
        prefs.edit {
            putBoolean(PREF_KEY_CUSTOM_THEME_ENABLED, enabled)
            putInt(PREF_KEY_CUSTOM_BG_COLOR, bg)
            putInt(PREF_KEY_CUSTOM_KEY_COLOR, key)
            putInt(PREF_KEY_CUSTOM_ACCENT_COLOR, accent)
        }
        customThemeEnabled = enabled
        customBgColor = bg
        customKeyColor = key
        customAccentColor = accent
        if (enabled) {
            setSavedThemePreset(ThemePreset.CUSTOM)
        }
    }

    fun invalidatePaletteCache() {
        lastPaletteSignature = null
        drawableCache.evictAll()
    }

    fun resolveDeviceDynamicColorSource(): DynamicColorSource {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return DynamicColorSource.SYSTEM
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            return if (resolveWallpaperColorsApi27() != null) {
                DynamicColorSource.WALLPAPER
            } else {
                DynamicColorSource.FALLBACK
            }
        }
        return DynamicColorSource.FALLBACK
    }

    fun registerWallpaperColorsListener(handler: Handler, onColorsChanged: () -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return
        registerWallpaperColorsListenerApi27(handler, onColorsChanged)
    }

    fun unregisterWallpaperColorsListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return
        unregisterWallpaperColorsListenerApi27()
    }

    @RequiresApi(Build.VERSION_CODES.O_MR1)
    private fun registerWallpaperColorsListenerApi27(handler: Handler, onColorsChanged: () -> Unit) {
        unregisterWallpaperColorsListenerApi27()
        val manager = runCatching { WallpaperManager.getInstance(context) }.getOrNull() ?: return
        val listener = WallpaperManager.OnColorsChangedListener { _, which ->
            if ((which and WallpaperManager.FLAG_SYSTEM) != 0) {
                invalidatePaletteCache()
                onColorsChanged()
            }
        }
        runCatching {
            manager.addOnColorsChangedListener(listener, handler)
            wallpaperListenerHolder = listener
        }
    }

    @RequiresApi(Build.VERSION_CODES.O_MR1)
    private fun unregisterWallpaperColorsListenerApi27() {
        val listener = wallpaperListenerHolder as? WallpaperManager.OnColorsChangedListener ?: return
        wallpaperListenerHolder = null
        val manager = runCatching { WallpaperManager.getInstance(context) }.getOrNull() ?: return
        runCatching {
            manager.removeOnColorsChangedListener(listener)
        }
    }

    @RequiresApi(Build.VERSION_CODES.O_MR1)
    private fun resolveWallpaperColorsApi27(): WallpaperColors? {
        wallpaperColorsProviderForTesting?.let { provider ->
            return provider(context) as? WallpaperColors
        }
        return runCatching {
            WallpaperManager.getInstance(context)?.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
        }.getOrNull()
    }

    @RequiresApi(Build.VERSION_CODES.O_MR1)
    private fun computeWallpaperSignatureApi27(colors: WallpaperColors, isDark: Boolean): Int {
        var result = colors.primaryColor.toArgb()
        result = 31 * result + (colors.secondaryColor?.toArgb() ?: 0)
        result = 31 * result + (colors.tertiaryColor?.toArgb() ?: 0)
        result = 31 * result + colors.colorHints
        result = 31 * result + if (isDark) 1 else 0
        return result
    }

    private fun resolveMaterialYouPalette(
        isDark: Boolean,
        fallbackBg: Int,
        fallbackKey: Int,
        fallbackAccent: Int,
        fallbackText: Int,
    ): IntArray {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val dynamicResolved = runCatching {
                val bgRes = if (isDark) android.R.color.system_neutral1_900 else android.R.color.system_neutral1_100
                val keyRes = if (isDark) android.R.color.system_neutral2_800 else android.R.color.system_neutral1_0
                val accentRes = if (isDark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600
                val textRes = if (isDark) android.R.color.system_neutral1_50 else android.R.color.system_neutral1_900
                intArrayOf(
                    ContextCompat.getColor(context, bgRes),
                    ContextCompat.getColor(context, keyRes),
                    ContextCompat.getColor(context, accentRes),
                    ContextCompat.getColor(context, textRes),
                )
            }.getOrNull()
            if (dynamicResolved != null) {
                dynamicColorSource = DynamicColorSource.SYSTEM
                lastWallpaperSignature = 0
                return dynamicResolved
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val wallpaperColors = resolveWallpaperColorsApi27()
            if (wallpaperColors != null) {
                dynamicColorSource = DynamicColorSource.WALLPAPER
                lastWallpaperSignature = computeWallpaperSignatureApi27(wallpaperColors, isDark)
                return KeyboardColorUtils.deriveWallpaperPalette(
                    primaryColor = wallpaperColors.primaryColor.toArgb(),
                    secondaryColor = wallpaperColors.secondaryColor?.toArgb(),
                    tertiaryColor = wallpaperColors.tertiaryColor?.toArgb(),
                    isDark = isDark,
                    fallbackBg = fallbackBg,
                    fallbackKey = fallbackKey,
                    fallbackAccent = fallbackAccent,
                    fallbackText = fallbackText,
                )
            }
        }

        dynamicColorSource = DynamicColorSource.FALLBACK
        lastWallpaperSignature = 0
        val useThemeAttrs = currentThemeMode == ThemeMode.SYSTEM
        val bg = if (useThemeAttrs) resolveThemeColor(android.R.attr.colorBackground, fallbackBg) else fallbackBg
        val key = if (useThemeAttrs) resolveThemeColor(android.R.attr.colorButtonNormal, fallbackKey) else fallbackKey
        val accent = if (useThemeAttrs) resolveThemeColor(android.R.attr.colorAccent, fallbackAccent) else fallbackAccent
        val rawText = if (useThemeAttrs) resolveThemeColor(android.R.attr.textColorPrimary, fallbackText) else fallbackText
        val text = KeyboardColorUtils.ensureMinimumContrast(rawText, key, minContrast = 4.5)
        return intArrayOf(bg, key, accent, text)
    }

    fun saveTypography(
        family: String,
        style: Int,
        keySizeSp: Float,
        suggestionSizeSp: Float,
        selectionSizeSp: Float,
        clipboardSizeSp: Float,
        previewSizeSp: Float,
        accentSizeSp: Float,
        hintFactor: Float,
    ) {
        val safeHintFactor = hintFactor.coerceIn(0.2f, 1f)

        prefs.edit {
            putString(PREF_KEY_FONT_FAMILY, family)
            putInt(PREF_KEY_FONT_STYLE, style)
            putFloat(PREF_KEY_KEY_TEXT_SIZE_SP, keySizeSp)
            putFloat(PREF_KEY_SUGGESTION_TEXT_SIZE_SP, suggestionSizeSp)
            putFloat(PREF_KEY_SELECTION_TEXT_SIZE_SP, selectionSizeSp)
            putFloat(PREF_KEY_CLIPBOARD_TEXT_SIZE_SP, clipboardSizeSp)
            putFloat(PREF_KEY_KEY_PREVIEW_TEXT_SIZE_SP, previewSizeSp)
            putFloat(PREF_KEY_ACCENT_TEXT_SIZE_SP, accentSizeSp)
            putFloat(PREF_KEY_HINT_TEXT_SIZE_FACTOR, safeHintFactor)
        }
        fontFamily = family
        fontStyle = style
        keyTextSizeSp = keySizeSp
        suggestionTextSizeSp = suggestionSizeSp
        selectionTextSizeSp = selectionSizeSp
        clipboardTextSizeSp = clipboardSizeSp
        keyPreviewTextSizeSp = previewSizeSp
        accentTextSizeSp = accentSizeSp
        hintTextSizeFactor = safeHintFactor
        invalidateTypographyCache()
    }

    fun saveKeyShape(
        paddingH: Int,
        paddingV: Int,
        minWidth: Int,
        minHeight: Int,
        minWideWidth: Int,
        rowHeight: Int,
        suggestionHeight: Int,
        selectionHeight: Int,
        clipboardHeight: Int,
        strokeWidth: Int,
        strokeColor: Int,
        gradientTop: Float,
        gradientBottom: Float,
        elevation: Int,
        shadowRadius: Int,
        shadowDx: Int,
        shadowDy: Int,
        shadowColor: Int,
        previewBorder: Int,
        previewPadding: Int,
    ) {
        prefs.edit {
            putInt(PREF_KEY_KEY_PADDING_H_DP, paddingH)
            putInt(PREF_KEY_KEY_PADDING_V_DP, paddingV)
            putInt(PREF_KEY_KEY_MIN_WIDTH_DP, minWidth)
            putInt(PREF_KEY_KEY_MIN_HEIGHT_DP, minHeight)
            putInt(PREF_KEY_KEY_MIN_WIDE_WIDTH_DP, minWideWidth)
            putInt(PREF_KEY_KEY_ROW_HEIGHT_DP, rowHeight)
            putInt(PREF_KEY_SUGGESTION_BAR_HEIGHT_DP, suggestionHeight)
            putInt(PREF_KEY_SELECTION_BAR_HEIGHT_DP, selectionHeight)
            putInt(PREF_KEY_CLIPBOARD_BAR_HEIGHT_DP, clipboardHeight)
            putInt(PREF_KEY_KEY_STROKE_WIDTH_DP, strokeWidth)
            putInt(PREF_KEY_KEY_STROKE_COLOR, strokeColor)
            putFloat(PREF_KEY_KEY_GRADIENT_TOP_BLEND, gradientTop)
            putFloat(PREF_KEY_KEY_GRADIENT_BOTTOM_BLEND, gradientBottom)
            putInt(PREF_KEY_KEY_ELEVATION_DP, elevation)
            putInt(PREF_KEY_KEY_SHADOW_RADIUS_DP, shadowRadius)
            putInt(PREF_KEY_KEY_SHADOW_DX_DP, shadowDx)
            putInt(PREF_KEY_KEY_SHADOW_DY_DP, shadowDy)
            putInt(PREF_KEY_KEY_SHADOW_COLOR, shadowColor)
            putInt(PREF_KEY_KEY_PREVIEW_BORDER_WIDTH_DP, previewBorder)
            putInt(PREF_KEY_KEY_PREVIEW_PADDING_DP, previewPadding)
        }
        keyPaddingHorizontalDp = paddingH
        keyPaddingVerticalDp = paddingV
        keyMinWidthDp = minWidth
        keyMinHeightDp = minHeight
        keyMinWideWidthDp = minWideWidth
        keyRowHeightDp = rowHeight
        suggestionBarHeightDp = suggestionHeight
        selectionBarHeightDp = selectionHeight
        clipboardBarHeightDp = clipboardHeight
        keyStrokeWidthDp = strokeWidth
        keyStrokeColor = strokeColor
        keyGradientTopBlend = gradientTop
        keyGradientBottomBlend = gradientBottom
        keyElevationDp = elevation
        keyShadowRadiusDp = shadowRadius
        keyShadowDxDp = shadowDx
        keyShadowDyDp = shadowDy
        keyShadowColor = shadowColor
        keyPreviewBorderWidthDp = previewBorder
        keyPreviewPaddingDp = previewPadding
        refreshCachedShapeMetrics()
        drawableCache.evictAll()
        lastPaletteSignature = null
    }

    fun saveAnimation(durationMs: Long, interpolator: String) {
        prefs.edit {
            putLong(PREF_KEY_ANIM_DURATION_MS, durationMs)
            putString(PREF_KEY_ANIM_INTERPOLATOR, interpolator)
        }
        animationDurationMs = durationMs
        animationInterpolator = interpolator
        invalidateInterpolatorCache()
    }

    fun saveCustomTextAndCapsColors(
        textColor: Int,
        capsNeutral: Int,
        capsMedium: Int,
        capsStrong: Int,
        capsStrongText: Int,
    ) {
        prefs.edit {
            putInt(PREF_KEY_CUSTOM_TEXT_COLOR, textColor)
            putInt(PREF_KEY_CUSTOM_CAPS_NEUTRAL_COLOR, capsNeutral)
            putInt(PREF_KEY_CUSTOM_CAPS_MEDIUM_COLOR, capsMedium)
            putInt(PREF_KEY_CUSTOM_CAPS_STRONG_COLOR, capsStrong)
            putInt(PREF_KEY_CUSTOM_CAPS_STRONG_TEXT_COLOR, capsStrongText)
        }
        customTextColor = textColor
        customCapsNeutralColor = capsNeutral
        customCapsMediumColor = capsMedium
        customCapsStrongColor = capsStrong
        customCapsStrongTextColor = capsStrongText
    }

    fun saveFeatureFlags(
        autoCorrectionEnabled: Boolean,
        clipboardSuggestionsEnabled: Boolean,
        soundEnabled: Boolean,
        vibrationEnabled: Boolean,
        gestureTypingEnabled: Boolean,
        voiceInputEnabled: Boolean,
        doubleSpaceEnabled: Boolean,
        autoSpaceEnabled: Boolean,
        deleteWordEnabled: Boolean,
        backspaceSwipeEnabled: Boolean,
        backspaceTripleTapEnabled: Boolean,
    ) {
        prefs.edit {
            putBoolean(PREF_KEY_FEATURE_AUTOCORRECT_ENABLED, autoCorrectionEnabled)
            putBoolean(PREF_KEY_FEATURE_CLIPBOARD_ENABLED, clipboardSuggestionsEnabled)
            putBoolean(PREF_KEY_FEATURE_SOUND_ENABLED, soundEnabled)
            putBoolean(PREF_KEY_FEATURE_VIBRATION_ENABLED, vibrationEnabled)
            putBoolean(PREF_KEY_FEATURE_GESTURE_ENABLED, gestureTypingEnabled)
            putBoolean(PREF_KEY_FEATURE_VOICE_ENABLED, voiceInputEnabled)
            putBoolean(PREF_KEY_FEATURE_DOUBLE_SPACE_ENABLED, doubleSpaceEnabled)
            putBoolean(PREF_KEY_FEATURE_AUTO_SPACE_ENABLED, autoSpaceEnabled)
            putBoolean(PREF_KEY_FEATURE_DELETE_WORD_ENABLED, deleteWordEnabled)
            putBoolean(PREF_KEY_FEATURE_BACKSPACE_SWIPE_ENABLED, backspaceSwipeEnabled)
            putBoolean(PREF_KEY_FEATURE_BACKSPACE_TRIPLE_TAP_ENABLED, backspaceTripleTapEnabled)
        }
        isAutoCorrectionEnabled = autoCorrectionEnabled
        isClipboardSuggestionsEnabled = clipboardSuggestionsEnabled
        isSoundEnabled = soundEnabled
        isVibrationEnabled = vibrationEnabled
        isGestureTypingEnabled = gestureTypingEnabled
        isVoiceInputEnabled = voiceInputEnabled
        isDoubleSpaceEnabled = doubleSpaceEnabled
        isAutoSpaceEnabled = autoSpaceEnabled
        isDeleteWordEnabled = deleteWordEnabled
        isBackspaceSwipeEnabled = backspaceSwipeEnabled
        isBackspaceTripleTapEnabled = backspaceTripleTapEnabled
    }

    companion object {
        @Volatile
        internal var wallpaperColorsProviderForTesting: ((Context) -> Any?)? = null

        const val PREFS_NAME = "custom_keyboard_prefs"
        const val PREF_KEY_THEME_MODE = "theme_mode"
        const val PREF_KEY_THEME_PRESET = "theme_preset"
        const val PREF_KEY_BACKGROUND_MODE = "background_mode"
        const val PREF_KEY_IS_SUGGESTIONS_ENABLED = "is_suggestions_enabled"
        const val PREF_KEY_CORNER_RADIUS = "corner_radius"
        const val PREF_KEY_CUSTOM_THEME_ENABLED = "custom_theme_enabled"
        const val PREF_KEY_CUSTOM_BG_COLOR = "custom_bg_color"
        const val PREF_KEY_CUSTOM_KEY_COLOR = "custom_key_color"
        const val PREF_KEY_CUSTOM_ACCENT_COLOR = "custom_accent_color"
        const val PREF_KEY_CUSTOM_TEXT_COLOR = "custom_text_color"
        const val PREF_KEY_CUSTOM_CAPS_NEUTRAL_COLOR = "custom_caps_neutral_color"
        const val PREF_KEY_CUSTOM_CAPS_MEDIUM_COLOR = "custom_caps_medium_color"
        const val PREF_KEY_CUSTOM_CAPS_STRONG_COLOR = "custom_caps_strong_color"
        const val PREF_KEY_CUSTOM_CAPS_STRONG_TEXT_COLOR = "custom_caps_strong_text_color"

        const val PREF_KEY_FONT_FAMILY = "font_family"
        const val PREF_KEY_FONT_STYLE = "font_style"
        const val PREF_KEY_KEY_TEXT_SIZE_SP = "key_text_size_sp"
        const val PREF_KEY_SUGGESTION_TEXT_SIZE_SP = "suggestion_text_size_sp"
        const val PREF_KEY_SELECTION_TEXT_SIZE_SP = "selection_text_size_sp"
        const val PREF_KEY_CLIPBOARD_TEXT_SIZE_SP = "clipboard_text_size_sp"
        const val PREF_KEY_KEY_PREVIEW_TEXT_SIZE_SP = "key_preview_text_size_sp"
        const val PREF_KEY_ACCENT_TEXT_SIZE_SP = "accent_text_size_sp"
        const val PREF_KEY_HINT_TEXT_SIZE_FACTOR = "hint_text_size_factor"

        const val PREF_KEY_KEY_PADDING_H_DP = "key_padding_h_dp"
        const val PREF_KEY_KEY_PADDING_V_DP = "key_padding_v_dp"
        const val PREF_KEY_KEY_MIN_WIDTH_DP = "key_min_width_dp"
        const val PREF_KEY_KEY_MIN_HEIGHT_DP = "key_min_height_dp"
        const val PREF_KEY_KEY_MIN_WIDE_WIDTH_DP = "key_min_wide_width_dp"
        const val PREF_KEY_KEY_ROW_HEIGHT_DP = "key_row_height_dp"
        const val PREF_KEY_SUGGESTION_BAR_HEIGHT_DP = "suggestion_bar_height_dp"
        const val PREF_KEY_SELECTION_BAR_HEIGHT_DP = "selection_bar_height_dp"
        const val PREF_KEY_CLIPBOARD_BAR_HEIGHT_DP = "clipboard_bar_height_dp"

        const val PREF_KEY_KEY_STROKE_WIDTH_DP = "key_stroke_width_dp"
        const val PREF_KEY_KEY_STROKE_COLOR = "key_stroke_color"
        const val PREF_KEY_KEY_GRADIENT_TOP_BLEND = "key_gradient_top_blend"
        const val PREF_KEY_KEY_GRADIENT_BOTTOM_BLEND = "key_gradient_bottom_blend"
        const val PREF_KEY_KEY_ELEVATION_DP = "key_elevation_dp"
        const val PREF_KEY_KEY_SHADOW_RADIUS_DP = "key_shadow_radius_dp"
        const val PREF_KEY_KEY_SHADOW_DX_DP = "key_shadow_dx_dp"
        const val PREF_KEY_KEY_SHADOW_DY_DP = "key_shadow_dy_dp"
        const val PREF_KEY_KEY_SHADOW_COLOR = "key_shadow_color"

        const val PREF_KEY_KEY_PREVIEW_BORDER_WIDTH_DP = "key_preview_border_width_dp"
        const val PREF_KEY_KEY_PREVIEW_PADDING_DP = "key_preview_padding_dp"

        const val PREF_KEY_ANIM_DURATION_MS = "anim_duration_ms"
        const val PREF_KEY_ANIM_INTERPOLATOR = "anim_interpolator"

        const val PREF_KEY_FEATURE_AUTOCORRECT_ENABLED = "feature_autocorrect_enabled"
        const val PREF_KEY_FEATURE_CLIPBOARD_ENABLED = "feature_clipboard_enabled"
        const val PREF_KEY_FEATURE_SOUND_ENABLED = "sound_enabled"
        const val PREF_KEY_FEATURE_VIBRATION_ENABLED = "feature_vibration_enabled"
        const val PREF_KEY_FEATURE_GESTURE_ENABLED = "feature_gesture_enabled"
        const val PREF_KEY_FEATURE_VOICE_ENABLED = "feature_voice_enabled"
        const val PREF_KEY_FEATURE_DOUBLE_SPACE_ENABLED = "feature_double_space_enabled"
        const val PREF_KEY_FEATURE_AUTO_SPACE_ENABLED = "feature_auto_space_enabled"
        const val PREF_KEY_FEATURE_DELETE_WORD_ENABLED = "feature_delete_word_enabled"
        const val PREF_KEY_FEATURE_BACKSPACE_SWIPE_ENABLED = "feature_backspace_swipe_enabled"
        const val PREF_KEY_FEATURE_BACKSPACE_TRIPLE_TAP_ENABLED = "feature_backspace_triple_tap_enabled"
    }
}
