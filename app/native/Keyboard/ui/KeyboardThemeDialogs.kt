package com.package.name.keyboard.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.widget.CheckBox
import android.widget.EditText
import android.widget.SeekBar
import android.widget.TextView
import com.package.name.R
import com.package.name.keyboard.models.KeyboardColorUtils

class KeyboardThemeDialogs(
    private val context: Context,
    private val themeManager: KeyboardThemeManager,
    private val dialogHost: KeyboardDialogHost,
    private val onThemeChanged: () -> Unit,
    private val onRebuild: () -> Unit,
    private val onNavigate: (String) -> Unit,
) {
    private data class FeatureToggle(
        val labelResId: Int,
        val getter: () -> Boolean,
    )

    fun openVisualStylesDialog() {
        val items = arrayOf(
            context.getString(R.string.item_corner_radius),
            context.getString(R.string.item_theme_mode),
            context.getString(R.string.item_background),
            context.getString(R.string.item_custom_theme),
            context.getString(R.string.item_typography),
            context.getString(R.string.item_key_shape),
            context.getString(R.string.item_animations),
        )

        dialogHost.showDialog(context.getString(R.string.dialog_visual_style_title)) { builder ->
            builder
                .setItems(items) { dialogInterface, which ->
                    dialogInterface.dismiss()
                    when (which) {
                        0 -> openCornerRadiusDialog()
                        1 -> openThemeModeConfigDialog()
                        2 -> openBackgroundModeConfigDialog()
                        3 -> openCustomThemeDialog()
                        4 -> openTypographyDialog()
                        5 -> openKeyShapeDialog()
                        6 -> openAnimationDialog()
                    }
                }
                .setNegativeButton(context.getString(R.string.btn_close)) { _, _ ->
                    onNavigate("main")
                }
                .setOnCancelListener {
                    onNavigate("main")
                }
        }
    }

    fun openFeaturesDialog() {
        val layout = dialogHost.createFormLayout()
        val toggles = listOf(
            FeatureToggle(R.string.feature_auto_correction) { themeManager.isAutoCorrectionEnabled },
            FeatureToggle(R.string.feature_clipboard_suggestions) { themeManager.isClipboardSuggestionsEnabled },
            FeatureToggle(R.string.feature_sound_effects) { themeManager.isSoundEnabled },
            FeatureToggle(R.string.feature_vibration) { themeManager.isVibrationEnabled },
            FeatureToggle(R.string.feature_gesture_typing) { themeManager.isGestureTypingEnabled },
            FeatureToggle(R.string.feature_voice_input) { themeManager.isVoiceInputEnabled },
            FeatureToggle(R.string.feature_double_space) { themeManager.isDoubleSpaceEnabled },
            FeatureToggle(R.string.feature_auto_space) { themeManager.isAutoSpaceEnabled },
            FeatureToggle(R.string.feature_delete_word) { themeManager.isDeleteWordEnabled },
            FeatureToggle(R.string.feature_backspace_swipe) { themeManager.isBackspaceSwipeEnabled },
            FeatureToggle(R.string.feature_backspace_triple_tap) { themeManager.isBackspaceTripleTapEnabled },
        )

        val checkBoxes = ArrayList<CheckBox>(toggles.size)
        val applyChanges = {
            themeManager.saveFeatureFlags(
                autoCorrectionEnabled = checkBoxes[0].isChecked,
                clipboardSuggestionsEnabled = checkBoxes[1].isChecked,
                soundEnabled = checkBoxes[2].isChecked,
                vibrationEnabled = checkBoxes[3].isChecked,
                gestureTypingEnabled = checkBoxes[4].isChecked,
                voiceInputEnabled = checkBoxes[5].isChecked,
                doubleSpaceEnabled = checkBoxes[6].isChecked,
                autoSpaceEnabled = checkBoxes[7].isChecked,
                deleteWordEnabled = checkBoxes[8].isChecked,
                backspaceSwipeEnabled = checkBoxes[9].isChecked,
                backspaceTripleTapEnabled = checkBoxes[10].isChecked,
            )
            onRebuild()
        }

        toggles.forEach { toggle ->
            checkBoxes.add(
                dialogHost.addCheckBox(layout, toggle.labelResId, toggle.getter()) {
                    applyChanges()
                },
            )
        }

        dialogHost.showDialog(context.getString(R.string.dialog_features_title)) { builder ->
            builder
                .setView(layout)
                .setPositiveButton(context.getString(R.string.btn_close)) { _, _ ->
                    onNavigate("behavior")
                }
                .setOnCancelListener {
                    onNavigate("behavior")
                }
        }
    }

    fun openCornerRadiusDialog() {
        val layout = dialogHost.createFormLayout()
        val prefs = context.getSharedPreferences(KeyboardThemeManager.PREFS_NAME, Context.MODE_PRIVATE)
        val initialRadius = prefs.getInt(KeyboardThemeManager.PREF_KEY_CORNER_RADIUS, 6)

        dialogHost.addSeekBar(
            layout = layout,
            labelResId = R.string.label_radius_fmt,
            initialValue = initialRadius,
            minValue = 0,
            maxValue = 24,
            onChanged = { progress ->
                themeManager.saveCornerRadius(progress)
                onRebuild()
            },
        )

        val restoreInitial = {
            themeManager.saveCornerRadius(initialRadius)
            onRebuild()
            openVisualStylesDialog()
        }

        dialogHost.showDialog(context.getString(R.string.dialog_corner_radius_title)) { builder ->
            builder
                .setView(layout)
                .setPositiveButton(context.getString(R.string.btn_ok)) { _, _ ->
                    openVisualStylesDialog()
                }
                .setNegativeButton(context.getString(R.string.btn_cancel)) { _, _ ->
                    restoreInitial()
                }
                .setOnCancelListener {
                    restoreInitial()
                }
        }
    }

    fun openCustomThemeDialog() {
        val layout = dialogHost.createFormLayout()
        val prefs = context.getSharedPreferences(KeyboardThemeManager.PREFS_NAME, Context.MODE_PRIVATE)
        val initialEnabled = prefs.getBoolean(KeyboardThemeManager.PREF_KEY_CUSTOM_THEME_ENABLED, false)
        val initialBg = prefs.getInt(KeyboardThemeManager.PREF_KEY_CUSTOM_BG_COLOR, Color.BLACK)
        val initialKey = prefs.getInt(KeyboardThemeManager.PREF_KEY_CUSTOM_KEY_COLOR, Color.DKGRAY)
        val initialAccent = prefs.getInt(KeyboardThemeManager.PREF_KEY_CUSTOM_ACCENT_COLOR, Color.BLUE)
        val initialText = prefs.getInt(KeyboardThemeManager.PREF_KEY_CUSTOM_TEXT_COLOR, Color.WHITE)
        val initialCapsNeutral = prefs.getInt(KeyboardThemeManager.PREF_KEY_CUSTOM_CAPS_NEUTRAL_COLOR, 0)
        val initialCapsMedium = prefs.getInt(KeyboardThemeManager.PREF_KEY_CUSTOM_CAPS_MEDIUM_COLOR, 0)
        val initialCapsStrong = prefs.getInt(KeyboardThemeManager.PREF_KEY_CUSTOM_CAPS_STRONG_COLOR, 0)
        val initialCapsStrongText = prefs.getInt(KeyboardThemeManager.PREF_KEY_CUSTOM_CAPS_STRONG_TEXT_COLOR, Color.WHITE)

        val enabledCheck = dialogHost.addCheckBox(layout, R.string.check_enable_custom_theme, initialEnabled)
        val bgInput = dialogHost.addEditText(layout, R.string.hint_hex_bg, KeyboardColorUtils.formatHexColor(initialBg))
        val keyInput = dialogHost.addEditText(layout, R.string.hint_hex_key, KeyboardColorUtils.formatHexColor(initialKey))
        val accentInput = dialogHost.addEditText(layout, R.string.hint_hex_accent, KeyboardColorUtils.formatHexColor(initialAccent))
        val textInput = dialogHost.addEditText(layout, R.string.hint_hex_text, KeyboardColorUtils.formatHexColor(initialText))
        val capsNeutralInput = dialogHost.addEditText(layout, R.string.hint_hex_caps_neutral, KeyboardColorUtils.formatHexColor(initialCapsNeutral, emptyIfZero = true))
        val capsMediumInput = dialogHost.addEditText(layout, R.string.hint_hex_caps_medium, KeyboardColorUtils.formatHexColor(initialCapsMedium, emptyIfZero = true))
        val capsStrongInput = dialogHost.addEditText(layout, R.string.hint_hex_caps_strong, KeyboardColorUtils.formatHexColor(initialCapsStrong, emptyIfZero = true))
        val capsStrongTextInput = dialogHost.addEditText(layout, R.string.hint_hex_caps_strong_text, KeyboardColorUtils.formatHexColor(initialCapsStrongText))

        val applyInputs: (Boolean) -> Unit = { enabled ->
            val bg = KeyboardColorUtils.parseHexColorOrNull(bgInput.text.toString())
            val key = KeyboardColorUtils.parseHexColorOrNull(keyInput.text.toString())
            val accent = KeyboardColorUtils.parseHexColorOrNull(accentInput.text.toString())
            val textColor = KeyboardColorUtils.parseHexColorOrNull(
                textInput.text.toString().ifBlank { "#FFFFFF" },
            )
            val capsNeutral = parseOptionalColor(capsNeutralInput)
            val capsMedium = parseOptionalColor(capsMediumInput)
            val capsStrong = parseOptionalColor(capsStrongInput)
            val capsStrongText = KeyboardColorUtils.parseHexColorOrNull(capsStrongTextInput.text.toString())

            if (bg != null && key != null && accent != null && textColor != null &&
                capsNeutral != null && capsMedium != null && capsStrong != null && capsStrongText != null
            ) {
                themeManager.saveCustomTheme(enabled, bg, key, accent)
                themeManager.saveCustomTextAndCapsColors(textColor, capsNeutral, capsMedium, capsStrong, capsStrongText)
                onThemeChanged()
            }
        }

        val textWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                applyInputs(enabledCheck.isChecked)
            }
        }

        listOf(
            bgInput,
            keyInput,
            accentInput,
            textInput,
            capsNeutralInput,
            capsMediumInput,
            capsStrongInput,
            capsStrongTextInput,
        ).forEach { it.addTextChangedListener(textWatcher) }

        enabledCheck.setOnCheckedChangeListener { _, isChecked ->
            applyInputs(isChecked)
        }

        val restoreInitial = {
            themeManager.saveCustomTheme(initialEnabled, initialBg, initialKey, initialAccent)
            themeManager.saveCustomTextAndCapsColors(
                initialText,
                initialCapsNeutral,
                initialCapsMedium,
                initialCapsStrong,
                initialCapsStrongText,
            )
            onThemeChanged()
            openVisualStylesDialog()
        }

        dialogHost.showDialog(context.getString(R.string.dialog_custom_theme_title)) { builder ->
            builder
                .setView(layout)
                .setPositiveButton(context.getString(R.string.btn_ok)) { _, _ ->
                    openVisualStylesDialog()
                }
                .setNegativeButton(context.getString(R.string.btn_cancel)) { _, _ ->
                    restoreInitial()
                }
                .setOnCancelListener {
                    restoreInitial()
                }
        }
    }

    fun openTypographyDialog() {
        val layout = dialogHost.createFormLayout()
        val prefs = context.getSharedPreferences(KeyboardThemeManager.PREFS_NAME, Context.MODE_PRIVATE)
        val initialFamily = prefs.getString(KeyboardThemeManager.PREF_KEY_FONT_FAMILY, "") ?: ""
        val initialStyle = prefs.getInt(KeyboardThemeManager.PREF_KEY_FONT_STYLE, Typeface.NORMAL)
        val initialKey = prefs.getFloat(KeyboardThemeManager.PREF_KEY_KEY_TEXT_SIZE_SP, 15f)
        val initialSuggestion = prefs.getFloat(KeyboardThemeManager.PREF_KEY_SUGGESTION_TEXT_SIZE_SP, 14f)
        val initialSelection = prefs.getFloat(KeyboardThemeManager.PREF_KEY_SELECTION_TEXT_SIZE_SP, 14f)
        val initialClipboard = prefs.getFloat(KeyboardThemeManager.PREF_KEY_CLIPBOARD_TEXT_SIZE_SP, 14f)
        val initialPreview = prefs.getFloat(KeyboardThemeManager.PREF_KEY_KEY_PREVIEW_TEXT_SIZE_SP, 30f)
        val initialAccent = prefs.getFloat(KeyboardThemeManager.PREF_KEY_ACCENT_TEXT_SIZE_SP, 22f)
        val initialHintFactor = prefs.getFloat(KeyboardThemeManager.PREF_KEY_HINT_TEXT_SIZE_FACTOR, 0.6f).coerceIn(0.2f, 1f)

        val keySeek = dialogHost.addSeekBar(layout, R.string.label_key_text_size_fmt, initialKey.toInt(), 8, 40)
        val suggestionSeek = dialogHost.addSeekBar(layout, R.string.label_suggestion_text_size_fmt, initialSuggestion.toInt(), 8, 40)
        val selectionSeek = dialogHost.addSeekBar(layout, R.string.label_selection_text_size_fmt, initialSelection.toInt(), 8, 40)
        val clipboardSeek = dialogHost.addSeekBar(layout, R.string.label_clipboard_text_size_fmt, initialClipboard.toInt(), 8, 40)
        val previewSeek = dialogHost.addSeekBar(layout, R.string.label_preview_text_size_fmt, initialPreview.toInt(), 12, 64)
        val accentSeek = dialogHost.addSeekBar(layout, R.string.label_accent_text_size_fmt, initialAccent.toInt(), 12, 48)

        val familyInput = dialogHost.addEditText(layout, R.string.hint_font_family, initialFamily)
        val styleSeek = dialogHost.addSeekBar(layout, R.string.label_font_style_fmt, initialStyle.coerceIn(0, 3), 0, 3)
        val hintSeek = dialogHost.addSeekBar(layout, R.string.label_hint_size_factor_fmt, (initialHintFactor * 100).toInt(), 20, 100)

        val restoreInitial = {
            themeManager.saveTypography(
                initialFamily,
                initialStyle,
                initialKey,
                initialSuggestion,
                initialSelection,
                initialClipboard,
                initialPreview,
                initialAccent,
                initialHintFactor,
            )
            onRebuild()
            onThemeChanged()
            openVisualStylesDialog()
        }

        dialogHost.showDialog(context.getString(R.string.dialog_typography_title)) { builder ->
            builder
                .setView(layout)
                .setPositiveButton(context.getString(R.string.btn_ok)) { _, _ ->
                    themeManager.saveTypography(
                        family = familyInput.text.toString(),
                        style = styleSeek.progress,
                        keySizeSp = (8 + keySeek.progress).toFloat(),
                        suggestionSizeSp = (8 + suggestionSeek.progress).toFloat(),
                        selectionSizeSp = (8 + selectionSeek.progress).toFloat(),
                        clipboardSizeSp = (8 + clipboardSeek.progress).toFloat(),
                        previewSizeSp = (12 + previewSeek.progress).toFloat(),
                        accentSizeSp = (12 + accentSeek.progress).toFloat(),
                        hintFactor = (20 + hintSeek.progress) / 100f,
                    )
                    onRebuild()
                    onThemeChanged()
                    openVisualStylesDialog()
                }
                .setNegativeButton(context.getString(R.string.btn_cancel)) { _, _ ->
                    restoreInitial()
                }
                .setOnCancelListener {
                    restoreInitial()
                }
        }
    }

    fun openKeyShapeDialog() {
        val layout = dialogHost.createFormLayout()
        val prefs = context.getSharedPreferences(KeyboardThemeManager.PREFS_NAME, Context.MODE_PRIVATE)
        val initialPaddingH = prefs.getInt(KeyboardThemeManager.PREF_KEY_KEY_PADDING_H_DP, 10)
        val initialPaddingV = prefs.getInt(KeyboardThemeManager.PREF_KEY_KEY_PADDING_V_DP, 10)
        val initialMinW = prefs.getInt(KeyboardThemeManager.PREF_KEY_KEY_MIN_WIDTH_DP, 36)
        val initialMinH = prefs.getInt(KeyboardThemeManager.PREF_KEY_KEY_MIN_HEIGHT_DP, 52)
        val initialMinWideW = prefs.getInt(KeyboardThemeManager.PREF_KEY_KEY_MIN_WIDE_WIDTH_DP, 64)
        val initialRowH = prefs.getInt(KeyboardThemeManager.PREF_KEY_KEY_ROW_HEIGHT_DP, 56)
        val initialSugH = prefs.getInt(KeyboardThemeManager.PREF_KEY_SUGGESTION_BAR_HEIGHT_DP, 56)
        val initialSelH = prefs.getInt(KeyboardThemeManager.PREF_KEY_SELECTION_BAR_HEIGHT_DP, 56)
        val initialClipH = prefs.getInt(KeyboardThemeManager.PREF_KEY_CLIPBOARD_BAR_HEIGHT_DP, 56)
        val initialStrokeW = prefs.getInt(KeyboardThemeManager.PREF_KEY_KEY_STROKE_WIDTH_DP, 1)
        val initialStrokeC = prefs.getInt(KeyboardThemeManager.PREF_KEY_KEY_STROKE_COLOR, Color.TRANSPARENT)
        val initialGradTop = prefs.getFloat(KeyboardThemeManager.PREF_KEY_KEY_GRADIENT_TOP_BLEND, 0.10f)
        val initialGradBottom = prefs.getFloat(KeyboardThemeManager.PREF_KEY_KEY_GRADIENT_BOTTOM_BLEND, 0.04f)
        val initialElevation = prefs.getInt(KeyboardThemeManager.PREF_KEY_KEY_ELEVATION_DP, 2)
        val initialShadowRadius = prefs.getInt(KeyboardThemeManager.PREF_KEY_KEY_SHADOW_RADIUS_DP, 0)
        val initialShadowDx = prefs.getInt(KeyboardThemeManager.PREF_KEY_KEY_SHADOW_DX_DP, 0)
        val initialShadowDy = prefs.getInt(KeyboardThemeManager.PREF_KEY_KEY_SHADOW_DY_DP, 0)
        val initialShadowColor = prefs.getInt(KeyboardThemeManager.PREF_KEY_KEY_SHADOW_COLOR, Color.TRANSPARENT)
        val initialPreviewBorder = prefs.getInt(KeyboardThemeManager.PREF_KEY_KEY_PREVIEW_BORDER_WIDTH_DP, 1)
        val initialPreviewPadding = prefs.getInt(KeyboardThemeManager.PREF_KEY_KEY_PREVIEW_PADDING_DP, 10)

        val paddingHSeek = dialogHost.addSeekBar(layout, R.string.label_padding_h_fmt, initialPaddingH, maxValue = 40)
        val paddingVSeek = dialogHost.addSeekBar(layout, R.string.label_padding_v_fmt, initialPaddingV, maxValue = 40)
        val minWSeek = dialogHost.addSeekBar(layout, R.string.label_min_width_fmt, initialMinW, maxValue = 120)
        val minHSeek = dialogHost.addSeekBar(layout, R.string.label_min_height_fmt, initialMinH, maxValue = 120)
        val minWideWSeek = dialogHost.addSeekBar(layout, R.string.label_min_wide_width_fmt, initialMinWideW, maxValue = 160)
        val rowHSeek = dialogHost.addSeekBar(layout, R.string.label_row_height_fmt, initialRowH, maxValue = 120)
        val sugHSeek = dialogHost.addSeekBar(layout, R.string.label_suggestion_bar_height_fmt, initialSugH, maxValue = 120)
        val selHSeek = dialogHost.addSeekBar(layout, R.string.label_selection_bar_height_fmt, initialSelH, maxValue = 120)
        val clipHSeek = dialogHost.addSeekBar(layout, R.string.label_clipboard_bar_height_fmt, initialClipH, maxValue = 120)
        val strokeWSeek = dialogHost.addSeekBar(layout, R.string.label_stroke_width_fmt, initialStrokeW, maxValue = 20)
        val elevationSeek = dialogHost.addSeekBar(layout, R.string.label_elevation_fmt, initialElevation, maxValue = 20)
        val shadowRadiusSeek = dialogHost.addSeekBar(layout, R.string.label_shadow_radius_fmt, initialShadowRadius, maxValue = 20)
        val shadowDxSeek = dialogHost.addSeekBar(layout, R.string.label_shadow_dx_fmt, initialShadowDx, maxValue = 20)
        val shadowDySeek = dialogHost.addSeekBar(layout, R.string.label_shadow_dy_fmt, initialShadowDy, maxValue = 20)
        val previewBorderSeek = dialogHost.addSeekBar(layout, R.string.label_preview_border_fmt, initialPreviewBorder, maxValue = 10)
        val previewPaddingSeek = dialogHost.addSeekBar(layout, R.string.label_preview_padding_fmt, initialPreviewPadding, maxValue = 30)
        val gradTopSeek = dialogHost.addSeekBar(layout, R.string.label_gradient_top_fmt, (initialGradTop * 100).toInt(), maxValue = 100)
        val gradBottomSeek = dialogHost.addSeekBar(layout, R.string.label_gradient_bottom_fmt, (initialGradBottom * 100).toInt(), maxValue = 100)

        val strokeInput = dialogHost.addEditText(
            layout,
            R.string.hint_stroke_color,
            if (initialStrokeC == Color.TRANSPARENT) "" else KeyboardColorUtils.formatHexColor(initialStrokeC),
        )
        val shadowInput = dialogHost.addEditText(
            layout,
            R.string.hint_shadow_color,
            if (initialShadowColor == Color.TRANSPARENT) "" else KeyboardColorUtils.formatHexColor(initialShadowColor),
        )

        val restoreInitial = {
            themeManager.saveKeyShape(
                initialPaddingH,
                initialPaddingV,
                initialMinW,
                initialMinH,
                initialMinWideW,
                initialRowH,
                initialSugH,
                initialSelH,
                initialClipH,
                initialStrokeW,
                initialStrokeC,
                initialGradTop,
                initialGradBottom,
                initialElevation,
                initialShadowRadius,
                initialShadowDx,
                initialShadowDy,
                initialShadowColor,
                initialPreviewBorder,
                initialPreviewPadding,
            )
            onRebuild()
            onThemeChanged()
            openVisualStylesDialog()
        }

        dialogHost.showDialog(context.getString(R.string.dialog_key_shape_title)) { builder ->
            builder
                .setView(layout)
                .setPositiveButton(context.getString(R.string.btn_ok)) { _, _ ->
                    val strokeColor = KeyboardColorUtils.parseHexColorOrNull(strokeInput.text.toString())
                        ?: Color.TRANSPARENT
                    val shadowColor = KeyboardColorUtils.parseHexColorOrNull(shadowInput.text.toString())
                        ?: Color.TRANSPARENT
                    themeManager.saveKeyShape(
                        paddingHSeek.progress,
                        paddingVSeek.progress,
                        minWSeek.progress,
                        minHSeek.progress,
                        minWideWSeek.progress,
                        rowHSeek.progress,
                        sugHSeek.progress,
                        selHSeek.progress,
                        clipHSeek.progress,
                        strokeWSeek.progress,
                        strokeColor,
                        gradTopSeek.progress / 100f,
                        gradBottomSeek.progress / 100f,
                        elevationSeek.progress,
                        shadowRadiusSeek.progress,
                        shadowDxSeek.progress,
                        shadowDySeek.progress,
                        shadowColor,
                        previewBorderSeek.progress,
                        previewPaddingSeek.progress,
                    )
                    onRebuild()
                    onThemeChanged()
                    openVisualStylesDialog()
                }
                .setNegativeButton(context.getString(R.string.btn_cancel)) { _, _ ->
                    restoreInitial()
                }
                .setOnCancelListener {
                    restoreInitial()
                }
        }
    }

    fun openAnimationDialog() {
        val prefs = context.getSharedPreferences(KeyboardThemeManager.PREFS_NAME, Context.MODE_PRIVATE)
        val initialDuration = prefs.getLong(KeyboardThemeManager.PREF_KEY_ANIM_DURATION_MS, 120L)
        val initialInterpolator = prefs.getString(KeyboardThemeManager.PREF_KEY_ANIM_INTERPOLATOR, "accelerateDecelerate")
            ?: "accelerateDecelerate"

        val layout = dialogHost.createFormLayout()
        val durationSeek = dialogHost.addSeekBar(
            layout = layout,
            labelResId = R.string.label_duration_ms_fmt,
            initialValue = initialDuration.toInt().coerceIn(0, 1000),
            maxValue = 1000,
        )

        val interpolatorValues = arrayOf("accelerateDecelerate", "linear", "accelerate", "decelerate", "overshoot", "bounce")
        val interpolatorLabels = arrayOf(
            context.getString(R.string.interpolator_accelerate_decelerate),
            context.getString(R.string.interpolator_linear),
            context.getString(R.string.interpolator_accelerate),
            context.getString(R.string.interpolator_decelerate),
            context.getString(R.string.interpolator_overshoot),
            context.getString(R.string.interpolator_bounce),
        )
        val initialIndex = interpolatorValues.indexOf(initialInterpolator).takeIf { it >= 0 } ?: 0
        val interpolatorLabel = TextView(context).apply {
            text = context.getString(R.string.label_interpolator_fmt, interpolatorLabels[initialIndex])
        }
        layout.addView(interpolatorLabel)

        val restoreInitial = {
            themeManager.saveAnimation(initialDuration, initialInterpolator)
            onRebuild()
            onThemeChanged()
            openVisualStylesDialog()
        }

        dialogHost.showDialog(context.getString(R.string.dialog_animations_title)) { builder ->
            builder
                .setView(layout)
                .setSingleChoiceItems(interpolatorLabels, initialIndex) { dialogInterface, which ->
                    interpolatorLabel.text = context.getString(R.string.label_interpolator_fmt, interpolatorLabels[which])
                    themeManager.saveAnimation(durationSeek.progress.toLong(), interpolatorValues[which])
                    onRebuild()
                    onThemeChanged()
                    dialogInterface.dismiss()
                    openVisualStylesDialog()
                }
                .setNegativeButton(context.getString(R.string.btn_cancel)) { _, _ ->
                    restoreInitial()
                }
                .setOnCancelListener {
                    restoreInitial()
                }
        }
    }

    fun openThemeModeConfigDialog() {
        val modes = listOf(
            KeyboardThemeManager.ThemeMode.DARK to R.string.option_dark,
            KeyboardThemeManager.ThemeMode.LIGHT to R.string.option_light,
            KeyboardThemeManager.ThemeMode.SYSTEM to R.string.option_system,
        )
        val items = modes.map { (_, resId) -> context.getString(resId) }.toTypedArray()
        val checked = modes.indexOfFirst { (mode, _) -> mode == themeManager.currentThemeMode }.coerceAtLeast(0)

        dialogHost.showDialog(context.getString(R.string.dialog_theme_title)) { builder ->
            builder
                .setSingleChoiceItems(items, checked) { dialogInterface, which ->
                    val selected = modes.getOrNull(which)?.first ?: KeyboardThemeManager.ThemeMode.SYSTEM
                    themeManager.currentThemeMode = selected
                    themeManager.setSavedThemeMode(selected)
                    onThemeChanged()
                    dialogInterface.dismiss()
                    openVisualStylesDialog()
                }
                .setNegativeButton(context.getString(R.string.btn_close)) { dialogInterface, _ ->
                    dialogInterface.dismiss()
                    openVisualStylesDialog()
                }
                .setOnCancelListener {
                    openVisualStylesDialog()
                }
        }
    }

    fun openBackgroundModeConfigDialog() {
        val modes = listOf(
            KeyboardThemeManager.BackgroundMode.TRANSPARENT to R.string.option_transparent,
            KeyboardThemeManager.BackgroundMode.DARK to R.string.option_dark,
            KeyboardThemeManager.BackgroundMode.LIGHT to R.string.option_light,
            KeyboardThemeManager.BackgroundMode.SYSTEM to R.string.option_system,
        )
        val items = modes.map { (_, resId) -> context.getString(resId) }.toTypedArray()
        val checked = modes.indexOfFirst { (mode, _) -> mode == themeManager.currentBackgroundMode }.coerceAtLeast(0)

        dialogHost.showDialog(context.getString(R.string.dialog_background_title)) { builder ->
            builder
                .setSingleChoiceItems(items, checked) { dialogInterface, which ->
                    val selected = modes.getOrNull(which)?.first ?: KeyboardThemeManager.BackgroundMode.SYSTEM
                    themeManager.currentBackgroundMode = selected
                    themeManager.setSavedBackgroundMode(selected)
                    onThemeChanged()
                    dialogInterface.dismiss()
                    openVisualStylesDialog()
                }
                .setNegativeButton(context.getString(R.string.btn_close)) { dialogInterface, _ ->
                    dialogInterface.dismiss()
                    openVisualStylesDialog()
                }
                .setOnCancelListener {
                    openVisualStylesDialog()
                }
        }
    }

    private fun parseOptionalColor(input: EditText): Int? {
        val raw = input.text.toString().trim()
        if (raw.isEmpty()) return 0
        return KeyboardColorUtils.parseHexColorOrNull(raw)
    }
}
