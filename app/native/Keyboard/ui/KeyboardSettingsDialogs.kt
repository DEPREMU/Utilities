package com.package.name.keyboard.ui

import android.content.Context
import android.widget.TextView
import androidx.core.content.edit
import com.package.name.R
import com.package.name.keyboard.engine.KeyboardSuggestionCoordinator
import com.package.name.keyboard.models.KeyboardLayoutConfig
import com.package.name.keyboard.models.LayoutStyle
import com.package.name.keyboard.state.ClipboardRepository
import com.package.name.keyboard.state.KeyboardSettingsRepository

internal class KeyboardSettingsDialogs(
    private val context: Context,
    private val dialogHost: KeyboardDialogHost,
    private val settingsRepo: KeyboardSettingsRepository,
    private val themeManager: KeyboardThemeManager,
    private val themeDialogs: KeyboardThemeDialogs,
    private val suggestionCoordinator: KeyboardSuggestionCoordinator,
    private val getCurrentLayoutStyle: () -> LayoutStyle,
    private val setCurrentLayoutStyle: (LayoutStyle) -> Unit,
    private val getLettersBackup: () -> List<List<String>>,
    private val applyLayoutStyleChanges: (LayoutStyle) -> Unit,
    private val reloadCustomLayouts: () -> Unit,
    private val onRefreshSettingsOnly: () -> Unit,
    private val onRefreshAndRebuild: () -> Unit,
    private val onPasteClipboardItem: (ClipboardRepository.ClipboardEntry) -> Unit,
    private val onDeleteClipboardItem: (ClipboardRepository.ClipboardEntry) -> Unit,
    private val onApplySuggestionSlot: (Int) -> Unit,
    private val getSuggestionSlotValue: (Int) -> String?,
) {
    fun openKeyboardConfigDialog() {
        val items = arrayOf(
            context.getString(R.string.category_dimensions),
            context.getString(R.string.category_visual_style),
            context.getString(R.string.category_behavior),
            context.getString(R.string.category_layout),
        )

        dialogHost.showDialog(context.getString(R.string.dialog_settings_title)) { builder ->
            builder
                .setItems(items) { dialogInterface, which ->
                    dialogInterface.dismiss()
                    when (which) {
                        0 -> openDimensionsDialog()
                        1 -> themeDialogs.openVisualStylesDialog()
                        2 -> openBehaviorDialog()
                        3 -> openLayoutDialog()
                    }
                }
                .setNegativeButton(context.getString(R.string.btn_close)) { dialogInterface, _ ->
                    dialogInterface.dismiss()
                }
        }
    }

    fun openBehaviorDialog() {
        val items = arrayOf(
            context.getString(R.string.item_vibration),
            context.getString(R.string.item_long_press_delay),
            context.getString(R.string.item_autocomplete),
            context.getString(R.string.item_swipe_settings),
            context.getString(R.string.item_typing_speed),
            context.getString(R.string.item_sound_effects),
            context.getString(R.string.item_vibration_pattern),
            context.getString(R.string.item_input_rules),
            context.getString(R.string.item_features),
            context.getString(R.string.item_limits),
        )

        dialogHost.showDialog(context.getString(R.string.dialog_behavior_title)) { builder ->
            builder
                .setItems(items) { dialogInterface, which ->
                    dialogInterface.dismiss()
                    when (which) {
                        0 -> openVibrationDialog()
                        1 -> openLongPressDelayDialog()
                        2 -> openAutocompleteConfigDialog()
                        3 -> openSwipeSettingsDialog()
                        4 -> openTypingSpeedDialog()
                        5 -> openSoundDialog()
                        6 -> openVibrationPatternDialog()
                        7 -> openInputRulesDialog()
                        8 -> themeDialogs.openFeaturesDialog()
                        9 -> openLimitsDialog()
                    }
                }
                .setNegativeButton(context.getString(R.string.btn_close)) { _, _ ->
                    openKeyboardConfigDialog()
                }
                .setOnCancelListener {
                    openKeyboardConfigDialog()
                }
        }
    }

    fun showClipboardDialog(item: ClipboardRepository.ClipboardEntry) {
        val pasteLabel = context.getString(R.string.btn_paste)
        val deleteLabel = context.getString(R.string.btn_delete)
        val closeLabel = context.getString(R.string.btn_close)

        dialogHost.showDialog { builder ->
            builder
                .setMessage(item.content)
                .setPositiveButton(pasteLabel) { dialogInterface, _ ->
                    onPasteClipboardItem(item)
                    dialogInterface.dismiss()
                }
                .setNeutralButton(deleteLabel) { dialogInterface, _ ->
                    onDeleteClipboardItem(item)
                    dialogInterface.dismiss()
                }
                .setNegativeButton(closeLabel) { dialogInterface, _ ->
                    dialogInterface.dismiss()
                }
        }
    }

    fun showSuggestionOptionsDialog(index: Int): Boolean {
        val suggestion = getSuggestionSlotValue(index) ?: return false
        val normalized = suggestionCoordinator.normalizeWord(suggestion)
        val inDictionary = suggestionCoordinator.isWordInUserDictionary(normalized)
        val dictionaryLabel = if (inDictionary) {
            context.getString(R.string.suggestion_remove_dictionary)
        } else {
            context.getString(R.string.suggestion_save_dictionary)
        }
        val items = arrayOf(dictionaryLabel, context.getString(R.string.suggestion_place))

        dialogHost.showDialog(context.getString(R.string.suggestion_options_title)) { builder ->
            builder
                .setItems(items) { dialogInterface, which ->
                    when (which) {
                        0 -> suggestionCoordinator.toggleUserDictionaryWord(normalized)
                        1 -> onApplySuggestionSlot(index)
                    }
                    dialogInterface.dismiss()
                }
                .setNegativeButton(context.getString(R.string.btn_close)) { dialogInterface, _ ->
                    dialogInterface.dismiss()
                }
        }
        return true
    }

    private fun openLayoutDialog() {
        val styles = listOf(
            LayoutStyle.QWERTY to R.string.option_qwerty,
            LayoutStyle.QWERTZ to R.string.option_qwertz,
            LayoutStyle.AZERTY to R.string.option_azerty,
            LayoutStyle.CUSTOM to R.string.option_custom_layout,
        )
        val items = styles.map { (_, resId) -> context.getString(resId) }.toTypedArray()
        val checked = styles.indexOfFirst { (style, _) -> style == getCurrentLayoutStyle() }.coerceAtLeast(0)

        dialogHost.showDialog(context.getString(R.string.dialog_layout_style_title)) { builder ->
            builder
                .setSingleChoiceItems(items, checked) { dialogInterface, which ->
                    val selected = styles.getOrNull(which)?.first ?: LayoutStyle.QWERTY
                    setCurrentLayoutStyle(selected)
                    settingsRepo.setSavedLayoutStyle(selected)
                    applyLayoutStyleChanges(selected)
                    dialogInterface.dismiss()
                    if (selected == LayoutStyle.CUSTOM) {
                        openCustomLayoutDialog()
                    } else {
                        openKeyboardConfigDialog()
                    }
                }
                .setNegativeButton(context.getString(R.string.btn_close)) { dialogInterface, _ ->
                    dialogInterface.dismiss()
                    openKeyboardConfigDialog()
                }
                .setOnCancelListener {
                    openKeyboardConfigDialog()
                }
        }
    }

    private fun openCustomLayoutDialog() {
        val prefs = settingsRepo.prefs
        val layout = dialogHost.createFormLayout()
        val lettersInput = dialogHost.addEditText(
            layout,
            R.string.hint_letters_layout,
            prefs.getString(KeyboardSettingsRepository.PREF_KEY_LAYOUT_LETTERS, KeyboardLayoutConfig.layoutToString(getLettersBackup())) ?: "",
        )
        val symbolsInput = dialogHost.addEditText(
            layout,
            R.string.hint_symbols_layout,
            prefs.getString(KeyboardSettingsRepository.PREF_KEY_LAYOUT_SYMBOLS, KeyboardLayoutConfig.layoutToString(KeyboardLayoutConfig.symbolsLayout)) ?: "",
        )
        val specialInput = dialogHost.addEditText(
            layout,
            R.string.hint_special_layout,
            prefs.getString(KeyboardSettingsRepository.PREF_KEY_LAYOUT_SPECIAL, KeyboardLayoutConfig.layoutToString(KeyboardLayoutConfig.specialLayout)) ?: "",
        )
        val weightsInput = dialogHost.addEditText(
            layout,
            R.string.hint_key_weights,
            prefs.getString(KeyboardSettingsRepository.PREF_KEY_KEY_WEIGHTS, "") ?: "",
        )
        val topRowInput = dialogHost.addEditText(
            layout,
            R.string.hint_top_row_map,
            prefs.getString(KeyboardSettingsRepository.PREF_KEY_TOP_ROW_MAP, "") ?: "",
        )

        dialogHost.showDialog(context.getString(R.string.dialog_custom_layout_title)) { builder ->
            builder
                .setView(layout)
                .setPositiveButton(context.getString(R.string.btn_ok)) { _, _ ->
                    settingsRepo.saveCustomLayouts(
                        letters = lettersInput.text.toString(),
                        symbols = symbolsInput.text.toString(),
                        special = specialInput.text.toString(),
                        weights = weightsInput.text.toString(),
                        topRow = topRowInput.text.toString(),
                    )
                    reloadCustomLayouts()
                    openLayoutDialog()
                }
                .setNegativeButton(context.getString(R.string.btn_cancel)) { _, _ ->
                    openLayoutDialog()
                }
                .setOnCancelListener {
                    openLayoutDialog()
                }
        }
    }

    private fun openDimensionsDialog() {
        val prefs = settingsRepo.prefs
        val initialFactor = prefs.getFloat(KeyboardSettingsRepository.PREF_KEY_KEYBOARD_HEIGHT_FACTOR, 1.0f)
        val initialGap = prefs.getInt(KeyboardSettingsRepository.PREF_KEY_KEY_GAP, 1)

        val layout = dialogHost.createFormLayout()
        dialogHost.addSeekBar(
            layout = layout,
            labelResId = R.string.label_height,
            initialValue = (initialFactor * 100).toInt().coerceIn(70, 150),
            minValue = 70,
            maxValue = 150,
            onChanged = { pct ->
                prefs.edit { putFloat(KeyboardSettingsRepository.PREF_KEY_KEYBOARD_HEIGHT_FACTOR, pct / 100f) }
                onRefreshAndRebuild()
            },
        )
        dialogHost.addSeekBar(
            layout = layout,
            labelResId = R.string.label_key_gap,
            initialValue = initialGap,
            minValue = 0,
            maxValue = 6,
            onChanged = { gap ->
                prefs.edit { putInt(KeyboardSettingsRepository.PREF_KEY_KEY_GAP, gap) }
                onRefreshAndRebuild()
            },
        )

        val restoreInitial = {
            prefs.edit {
                putFloat(KeyboardSettingsRepository.PREF_KEY_KEYBOARD_HEIGHT_FACTOR, initialFactor)
                putInt(KeyboardSettingsRepository.PREF_KEY_KEY_GAP, initialGap)
            }
            onRefreshAndRebuild()
            openKeyboardConfigDialog()
        }

        dialogHost.showDialog(context.getString(R.string.dialog_dimensions_title)) { builder ->
            builder
                .setView(layout)
                .setPositiveButton(context.getString(R.string.btn_ok)) { _, _ ->
                    openKeyboardConfigDialog()
                }
                .setNegativeButton(context.getString(R.string.btn_cancel)) { _, _ ->
                    restoreInitial()
                }
                .setOnCancelListener {
                    restoreInitial()
                }
        }
    }

    private fun openAutocompleteConfigDialog() {
        val modes = listOf(
            KeyboardSuggestionCoordinator.AutocompleteMode.EN to R.string.option_en,
            KeyboardSuggestionCoordinator.AutocompleteMode.ES to R.string.option_es,
            KeyboardSuggestionCoordinator.AutocompleteMode.BOTH to R.string.option_both,
        )
        val items = modes.map { (_, resId) -> context.getString(resId) }.toTypedArray()
        val currentMode = suggestionCoordinator.currentAutocompleteMode
            ?: settingsRepo.getOrInitSavedAutocompleteMode(context.resources)
        val checked = modes.indexOfFirst { (mode, _) -> mode == currentMode }.coerceAtLeast(0)

        dialogHost.showDialog(context.getString(R.string.dialog_autocomplete_title)) { builder ->
            builder
                .setSingleChoiceItems(items, checked) { dialogInterface, which ->
                    val selected = modes.getOrNull(which)?.first ?: KeyboardSuggestionCoordinator.AutocompleteMode.EN
                    suggestionCoordinator.applyAutocompleteMode(selected, persist = true)
                    dialogInterface.dismiss()
                    openBehaviorDialog()
                }
                .setNegativeButton(context.getString(R.string.btn_close)) { dialogInterface, _ ->
                    dialogInterface.dismiss()
                    openBehaviorDialog()
                }
                .setOnCancelListener {
                    openBehaviorDialog()
                }
        }
    }

    private fun openSwipeSettingsDialog() {
        val prefs = settingsRepo.prefs
        val layout = dialogHost.createFormLayout(verticalPaddingMultiplier = 2)

        val intSpecs = listOf(
            Triple(R.string.label_swipe_start_threshold_fmt, KeyboardSettingsRepository.PREF_KEY_SWIPE_THRESHOLD, 6 to 50),
            Triple(R.string.label_swipe_horizontal_step_fmt, KeyboardSettingsRepository.PREF_KEY_SWIPE_H_STEP, 12 to 100),
            Triple(R.string.label_swipe_vertical_step_fmt, KeyboardSettingsRepository.PREF_KEY_SWIPE_V_STEP, 24 to 100),
            Triple(R.string.label_backspace_swipe_threshold_fmt, KeyboardSettingsRepository.PREF_KEY_BACKSPACE_SWIPE_THRESHOLD, 36 to 100),
            Triple(R.string.label_touch_slop_fmt, KeyboardSettingsRepository.PREF_KEY_TOUCH_SLOP_DP, 10 to 50),
            Triple(R.string.label_accent_swipe_threshold_fmt, KeyboardSettingsRepository.PREF_KEY_ACCENT_SWIPE_THRESHOLD_DP, 20 to 80),
            Triple(R.string.label_edge_swipe_threshold_fmt, KeyboardSettingsRepository.PREF_KEY_EDGE_SWIPE_THRESHOLD_DP, 36 to 80),
        )

        intSpecs.forEach { (labelRes, key, bounds) ->
            val (defaultValue, maxVal) = bounds
            dialogHost.addSeekBar(
                layout = layout,
                labelResId = labelRes,
                initialValue = prefs.getInt(key, defaultValue),
                maxValue = maxVal,
                onStopTracking = { value ->
                    prefs.edit { putInt(key, value) }
                    onRefreshSettingsOnly()
                },
            )
        }

        val initialEdgeRepeat = prefs.getLong(KeyboardSettingsRepository.PREF_KEY_EDGE_REPEAT_INTERVAL, 150L)
        dialogHost.addSeekBar(
            layout = layout,
            labelResId = R.string.label_edge_repeat_interval_fmt,
            initialValue = initialEdgeRepeat.toInt().coerceIn(50, 500),
            minValue = 50,
            maxValue = 500,
            onStopTracking = { value ->
                prefs.edit { putLong(KeyboardSettingsRepository.PREF_KEY_EDGE_REPEAT_INTERVAL, value.toLong()) }
                onRefreshSettingsOnly()
            },
        )

        dialogHost.showDialog(context.getString(R.string.dialog_swipe_settings_title)) { builder ->
            builder
                .setView(layout)
                .setPositiveButton(context.getString(R.string.btn_close)) { _, _ -> openBehaviorDialog() }
                .setOnCancelListener { openBehaviorDialog() }
        }
    }

    private fun openTypingSpeedDialog() {
        val prefs = settingsRepo.prefs
        val layout = dialogHost.createFormLayout(verticalPaddingMultiplier = 2)

        val specs = listOf(
            Triple(R.string.label_backspace_initial_delay_fmt, KeyboardSettingsRepository.PREF_KEY_BACKSPACE_INITIAL_INTERVAL, 260L to 1000),
            Triple(R.string.label_backspace_acceleration_fmt, KeyboardSettingsRepository.PREF_KEY_BACKSPACE_ACCELERATION, 30L to 200),
            Triple(R.string.label_backspace_min_interval_fmt, KeyboardSettingsRepository.PREF_KEY_BACKSPACE_MIN_INTERVAL, 70L to 200),
        )

        specs.forEach { (labelRes, key, bounds) ->
            val (defaultValue, maxVal) = bounds
            dialogHost.addSeekBar(
                layout = layout,
                labelResId = labelRes,
                initialValue = prefs.getLong(key, defaultValue).toInt(),
                maxValue = maxVal,
                onStopTracking = { value ->
                    prefs.edit { putLong(key, value.toLong()) }
                    onRefreshSettingsOnly()
                },
            )
        }

        dialogHost.showDialog(context.getString(R.string.dialog_typing_speed_title)) { builder ->
            builder
                .setView(layout)
                .setPositiveButton(context.getString(R.string.btn_close)) { _, _ -> openBehaviorDialog() }
                .setOnCancelListener { openBehaviorDialog() }
        }
    }

    private fun openSoundDialog() {
        val prefs = settingsRepo.prefs
        val initialEnabled = themeManager.isSoundEnabled
        val initialVolume = prefs.getFloat(KeyboardSettingsRepository.PREF_KEY_SOUND_VOLUME, 1f)
        val initialRate = prefs.getFloat(KeyboardSettingsRepository.PREF_KEY_SOUND_RATE, 1f)

        val layout = dialogHost.createFormLayout(verticalPaddingMultiplier = 2)
        val enabledCheck = dialogHost.addCheckBox(layout, R.string.label_enable_sounds, initialEnabled)
        val volumeSeek = dialogHost.addSeekBar(
            layout = layout,
            labelResId = R.string.label_volume_fmt,
            initialValue = (initialVolume * 100).toInt().coerceIn(0, 100),
            maxValue = 100,
        )
        val rateSeek = dialogHost.addSeekBar(
            layout = layout,
            labelResId = R.string.label_rate_fmt,
            initialValue = (initialRate * 100).toInt().coerceIn(50, 200),
            minValue = 50,
            maxValue = 200,
        )

        val applySoundEnabled = { enabled: Boolean ->
            themeManager.saveFeatureFlags(
                autoCorrectionEnabled = themeManager.isAutoCorrectionEnabled,
                clipboardSuggestionsEnabled = themeManager.isClipboardSuggestionsEnabled,
                soundEnabled = enabled,
                vibrationEnabled = themeManager.isVibrationEnabled,
                gestureTypingEnabled = themeManager.isGestureTypingEnabled,
                voiceInputEnabled = themeManager.isVoiceInputEnabled,
                doubleSpaceEnabled = themeManager.isDoubleSpaceEnabled,
                autoSpaceEnabled = themeManager.isAutoSpaceEnabled,
                deleteWordEnabled = themeManager.isDeleteWordEnabled,
                backspaceSwipeEnabled = themeManager.isBackspaceSwipeEnabled,
                backspaceTripleTapEnabled = themeManager.isBackspaceTripleTapEnabled,
            )
        }

        val restoreInitial = {
            prefs.edit {
                putFloat(KeyboardSettingsRepository.PREF_KEY_SOUND_VOLUME, initialVolume)
                putFloat(KeyboardSettingsRepository.PREF_KEY_SOUND_RATE, initialRate)
            }
            applySoundEnabled(initialEnabled)
            onRefreshSettingsOnly()
            openBehaviorDialog()
        }

        dialogHost.showDialog(context.getString(R.string.dialog_sound_effects_title)) { builder ->
            builder
                .setView(layout)
                .setPositiveButton(context.getString(R.string.btn_ok)) { _, _ ->
                    prefs.edit {
                        putFloat(KeyboardSettingsRepository.PREF_KEY_SOUND_VOLUME, volumeSeek.progress / 100f)
                        putFloat(KeyboardSettingsRepository.PREF_KEY_SOUND_RATE, (50 + rateSeek.progress) / 100f)
                    }
                    applySoundEnabled(enabledCheck.isChecked)
                    onRefreshSettingsOnly()
                    openBehaviorDialog()
                }
                .setNegativeButton(context.getString(R.string.btn_cancel)) { _, _ ->
                    restoreInitial()
                }
                .setOnCancelListener {
                    restoreInitial()
                }
        }
    }

    private fun openVibrationPatternDialog() {
        val prefs = settingsRepo.prefs
        val initialPattern = prefs.getString(KeyboardSettingsRepository.PREF_KEY_VIBRATION_PATTERN, "") ?: ""
        val initialRepeat = prefs.getInt(KeyboardSettingsRepository.PREF_KEY_VIBRATION_PATTERN_REPEAT, -1)
        val initialAmplitude = prefs.getInt(KeyboardSettingsRepository.PREF_KEY_VIBRATION_AMPLITUDE, -1)

        val layout = dialogHost.createFormLayout(verticalPaddingMultiplier = 2)
        val patternInput = dialogHost.addEditText(layout, R.string.hint_vibration_pattern, initialPattern)
        val repeatSeek = dialogHost.addSeekBar(
            layout = layout,
            labelResId = R.string.label_repeat_index_fmt,
            initialValue = initialRepeat.coerceIn(-1, 9),
            minValue = -1,
            maxValue = 9,
        )
        val amplitudeLabel = TextView(context).apply {
            text = context.getString(R.string.label_amplitude_fmt, initialAmplitude)
        }
        val amplitudeSeek = android.widget.SeekBar(context).apply {
            max = 255
            progress = if (initialAmplitude < 0) 0 else initialAmplitude
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                    val value = if (progress == 0) -1 else progress
                    amplitudeLabel.text = context.getString(R.string.label_amplitude_fmt, value)
                }
                override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {}
            })
        }
        layout.addView(amplitudeLabel)
        layout.addView(amplitudeSeek)

        val restoreInitial = {
            prefs.edit {
                putString(KeyboardSettingsRepository.PREF_KEY_VIBRATION_PATTERN, initialPattern)
                putInt(KeyboardSettingsRepository.PREF_KEY_VIBRATION_PATTERN_REPEAT, initialRepeat)
                putInt(KeyboardSettingsRepository.PREF_KEY_VIBRATION_AMPLITUDE, initialAmplitude)
            }
            onRefreshSettingsOnly()
            openBehaviorDialog()
        }

        dialogHost.showDialog(context.getString(R.string.dialog_vibration_pattern_title)) { builder ->
            builder
                .setView(layout)
                .setPositiveButton(context.getString(R.string.btn_ok)) { _, _ ->
                    val repeat = -1 + repeatSeek.progress
                    val amplitude = if (amplitudeSeek.progress == 0) -1 else amplitudeSeek.progress
                    prefs.edit {
                        putString(KeyboardSettingsRepository.PREF_KEY_VIBRATION_PATTERN, patternInput.text.toString())
                        putInt(KeyboardSettingsRepository.PREF_KEY_VIBRATION_PATTERN_REPEAT, repeat)
                        putInt(KeyboardSettingsRepository.PREF_KEY_VIBRATION_AMPLITUDE, amplitude)
                    }
                    onRefreshSettingsOnly()
                    openBehaviorDialog()
                }
                .setNegativeButton(context.getString(R.string.btn_cancel)) { _, _ ->
                    restoreInitial()
                }
                .setOnCancelListener {
                    restoreInitial()
                }
        }
    }

    private fun openInputRulesDialog() {
        val prefs = settingsRepo.prefs
        val initialDoubleSpaceWindow = prefs.getLong(KeyboardSettingsRepository.PREF_KEY_DOUBLE_SPACE_WINDOW, 800L)
        val initialDoubleSpaceLookback = prefs.getInt(KeyboardSettingsRepository.PREF_KEY_DOUBLE_SPACE_LOOKBACK, 6)
        val initialDeleteWordLookback = prefs.getInt(KeyboardSettingsRepository.PREF_KEY_DELETE_WORD_LOOKBACK, 120)
        val initialAutoCapLookback = prefs.getInt(KeyboardSettingsRepository.PREF_KEY_AUTOCAP_LOOKBACK, 200)
        val initialCurrentWordLookback = prefs.getInt(KeyboardSettingsRepository.PREF_KEY_CURRENT_WORD_LOOKBACK, 50)
        val initialAutoPunctuation = prefs.getString(KeyboardSettingsRepository.PREF_KEY_AUTO_PUNCTUATION_CHARS, ".,;:?!)") ?: ".,;:?!)"
        val initialAutoCapDelims = prefs.getString(KeyboardSettingsRepository.PREF_KEY_AUTOCAP_DELIMITERS, ".:;?!\n") ?: ".:;?!\n"
        val initialPasteSpace = prefs.getBoolean(KeyboardSettingsRepository.PREF_KEY_PASTE_ADD_SPACE, true)

        val layout = dialogHost.createFormLayout(verticalPaddingMultiplier = 2)
        val doubleSpaceSeek = dialogHost.addSeekBar(layout, R.string.label_double_space_window_fmt, initialDoubleSpaceWindow.toInt().coerceIn(0, 1500), maxValue = 1500)
        val doubleSpaceLookbackSeek = dialogHost.addSeekBar(layout, R.string.label_double_space_lookback_fmt, initialDoubleSpaceLookback.coerceIn(1, 20), minValue = 1, maxValue = 20)
        val deleteWordSeek = dialogHost.addSeekBar(layout, R.string.label_delete_word_lookback_fmt, initialDeleteWordLookback.coerceIn(20, 300), minValue = 20, maxValue = 300)
        val autoCapSeek = dialogHost.addSeekBar(layout, R.string.label_autocap_lookback_fmt, initialAutoCapLookback.coerceIn(50, 400), minValue = 50, maxValue = 400)
        val currentWordSeek = dialogHost.addSeekBar(layout, R.string.label_current_word_lookback_fmt, initialCurrentWordLookback.coerceIn(10, 200), minValue = 10, maxValue = 200)
        val autoPunctuationInput = dialogHost.addEditText(layout, R.string.hint_auto_punctuation_chars, initialAutoPunctuation)
        val autoCapInput = dialogHost.addEditText(layout, R.string.hint_autocap_delimiters, initialAutoCapDelims)
        val pasteCheck = dialogHost.addCheckBox(layout, R.string.label_paste_add_space, initialPasteSpace)

        val restoreInitial = {
            prefs.edit {
                putLong(KeyboardSettingsRepository.PREF_KEY_DOUBLE_SPACE_WINDOW, initialDoubleSpaceWindow)
                putInt(KeyboardSettingsRepository.PREF_KEY_DOUBLE_SPACE_LOOKBACK, initialDoubleSpaceLookback)
                putInt(KeyboardSettingsRepository.PREF_KEY_DELETE_WORD_LOOKBACK, initialDeleteWordLookback)
                putInt(KeyboardSettingsRepository.PREF_KEY_AUTOCAP_LOOKBACK, initialAutoCapLookback)
                putInt(KeyboardSettingsRepository.PREF_KEY_CURRENT_WORD_LOOKBACK, initialCurrentWordLookback)
                putString(KeyboardSettingsRepository.PREF_KEY_AUTO_PUNCTUATION_CHARS, initialAutoPunctuation)
                putString(KeyboardSettingsRepository.PREF_KEY_AUTOCAP_DELIMITERS, initialAutoCapDelims)
                putBoolean(KeyboardSettingsRepository.PREF_KEY_PASTE_ADD_SPACE, initialPasteSpace)
            }
            onRefreshSettingsOnly()
            openBehaviorDialog()
        }

        dialogHost.showDialog(context.getString(R.string.dialog_input_rules_title)) { builder ->
            builder
                .setView(layout)
                .setPositiveButton(context.getString(R.string.btn_ok)) { _, _ ->
                    prefs.edit {
                        putLong(KeyboardSettingsRepository.PREF_KEY_DOUBLE_SPACE_WINDOW, doubleSpaceSeek.progress.toLong())
                        putInt(KeyboardSettingsRepository.PREF_KEY_DOUBLE_SPACE_LOOKBACK, 1 + doubleSpaceLookbackSeek.progress)
                        putInt(KeyboardSettingsRepository.PREF_KEY_DELETE_WORD_LOOKBACK, 20 + deleteWordSeek.progress)
                        putInt(KeyboardSettingsRepository.PREF_KEY_AUTOCAP_LOOKBACK, 50 + autoCapSeek.progress)
                        putInt(KeyboardSettingsRepository.PREF_KEY_CURRENT_WORD_LOOKBACK, 10 + currentWordSeek.progress)
                        putString(KeyboardSettingsRepository.PREF_KEY_AUTO_PUNCTUATION_CHARS, autoPunctuationInput.text.toString())
                        putString(KeyboardSettingsRepository.PREF_KEY_AUTOCAP_DELIMITERS, autoCapInput.text.toString())
                        putBoolean(KeyboardSettingsRepository.PREF_KEY_PASTE_ADD_SPACE, pasteCheck.isChecked)
                    }
                    onRefreshSettingsOnly()
                    openBehaviorDialog()
                }
                .setNegativeButton(context.getString(R.string.btn_cancel)) { _, _ ->
                    restoreInitial()
                }
                .setOnCancelListener {
                    restoreInitial()
                }
        }
    }

    private fun openLimitsDialog() {
        val prefs = settingsRepo.prefs
        val initialSuggestions = prefs.getInt(KeyboardSettingsRepository.PREF_KEY_MAX_SUGGESTIONS, 3)

        val layout = dialogHost.createFormLayout(verticalPaddingMultiplier = 2)
        val suggestionSeek = dialogHost.addSeekBar(
            layout = layout,
            labelResId = R.string.label_max_suggestions_fmt,
            initialValue = initialSuggestions.coerceIn(1, 10),
            minValue = 1,
            maxValue = 10,
        )

        val restoreInitial = {
            prefs.edit { putInt(KeyboardSettingsRepository.PREF_KEY_MAX_SUGGESTIONS, initialSuggestions) }
            onRefreshAndRebuild()
            openBehaviorDialog()
        }

        dialogHost.showDialog(context.getString(R.string.dialog_limits_title)) { builder ->
            builder
                .setView(layout)
                .setPositiveButton(context.getString(R.string.btn_ok)) { _, _ ->
                    prefs.edit { putInt(KeyboardSettingsRepository.PREF_KEY_MAX_SUGGESTIONS, 1 + suggestionSeek.progress) }
                    onRefreshAndRebuild()
                    openBehaviorDialog()
                }
                .setNegativeButton(context.getString(R.string.btn_cancel)) { _, _ ->
                    restoreInitial()
                }
                .setOnCancelListener {
                    restoreInitial()
                }
        }
    }

    private fun openVibrationDialog() {
        val prefs = settingsRepo.prefs
        val initialVib = prefs.getInt(KeyboardSettingsRepository.PREF_KEY_VIBRATION_DURATION, 0)

        val layout = dialogHost.createFormLayout()
        dialogHost.addSeekBar(
            layout = layout,
            labelResId = R.string.label_duration_fmt,
            initialValue = initialVib,
            maxValue = 100,
            onChanged = { value ->
                prefs.edit { putInt(KeyboardSettingsRepository.PREF_KEY_VIBRATION_DURATION, value) }
                onRefreshSettingsOnly()
            },
        )

        val restoreInitial = {
            prefs.edit { putInt(KeyboardSettingsRepository.PREF_KEY_VIBRATION_DURATION, initialVib) }
            onRefreshSettingsOnly()
            openBehaviorDialog()
        }

        dialogHost.showDialog(context.getString(R.string.item_vibration)) { builder ->
            builder
                .setView(layout)
                .setPositiveButton(context.getString(R.string.btn_ok)) { _, _ ->
                    openBehaviorDialog()
                }
                .setNegativeButton(context.getString(R.string.btn_cancel)) { _, _ ->
                    restoreInitial()
                }
                .setOnCancelListener {
                    restoreInitial()
                }
        }
    }

    private fun openLongPressDelayDialog() {
        val prefs = settingsRepo.prefs
        val initialDelay = prefs.getLong(KeyboardSettingsRepository.PREF_KEY_LONG_PRESS_DELAY, 400L)

        val layout = dialogHost.createFormLayout()
        dialogHost.addSeekBar(
            layout = layout,
            labelResId = R.string.label_delay_fmt,
            initialValue = initialDelay.toInt().coerceIn(200, 1000),
            minValue = 200,
            maxValue = 1000,
            onChanged = { delay ->
                prefs.edit { putLong(KeyboardSettingsRepository.PREF_KEY_LONG_PRESS_DELAY, delay.toLong()) }
                onRefreshSettingsOnly()
            },
        )

        val restoreInitial = {
            prefs.edit { putLong(KeyboardSettingsRepository.PREF_KEY_LONG_PRESS_DELAY, initialDelay) }
            onRefreshSettingsOnly()
            openBehaviorDialog()
        }

        dialogHost.showDialog(context.getString(R.string.dialog_long_press_delay_title)) { builder ->
            builder
                .setView(layout)
                .setPositiveButton(context.getString(R.string.btn_ok)) { _, _ ->
                    openBehaviorDialog()
                }
                .setNegativeButton(context.getString(R.string.btn_cancel)) { _, _ ->
                    restoreInitial()
                }
                .setOnCancelListener {
                    restoreInitial()
                }
        }
    }
}
