package com.package.name.keyboard.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.TextView
import android.widget.Toast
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
        val numberRowEnabled = settingsRepo.prefs.getBoolean(
            KeyboardSettingsRepository.PREF_KEY_SHOW_NUMBER_ROW,
            false,
        )
        val oneHandedMode = KeyboardSettingsRepository.normalizeOneHandedMode(
            settingsRepo.prefs.getString(KeyboardSettingsRepository.PREF_KEY_ONE_HANDED_MODE, "off"),
        )
        val oneHandedLabelRes = when (oneHandedMode) {
            "left" -> R.string.quick_settings_one_handed_left
            "right" -> R.string.quick_settings_one_handed_right
            else -> R.string.quick_settings_one_handed_off
        }
        val items = arrayOf(
            context.getString(R.string.category_dimensions),
            context.getString(R.string.item_autocomplete),
            context.getString(R.string.item_vibration),
            "${context.getString(R.string.quick_settings_number_row)} (${if (numberRowEnabled) "ON" else "OFF"})",
            "${context.getString(R.string.quick_settings_one_handed)} (${context.getString(oneHandedLabelRes)})",
            context.getString(R.string.category_visual_style),
            context.getString(R.string.item_personal_dictionary),
            context.getString(R.string.quick_settings_more_settings),
        )

        dialogHost.showDialog(context.getString(R.string.quick_settings_title)) { builder ->
            builder
                .setItems(items) { dialogInterface, which ->
                    dialogInterface.dismiss()
                    when (which) {
                        0 -> openDimensionsDialog()
                        1 -> openAutocompleteConfigDialog(returnToBehavior = false)
                        2 -> openVibrationDialog(returnToBehavior = false)
                        3 -> {
                            settingsRepo.prefs.edit {
                                putBoolean(
                                    KeyboardSettingsRepository.PREF_KEY_SHOW_NUMBER_ROW,
                                    !numberRowEnabled,
                                )
                            }
                            onRefreshAndRebuild()
                        }
                        4 -> openOneHandedModeDialog()
                        5 -> themeDialogs.openVisualStylesDialog()
                        6 -> openPersonalDictionaryDialog(returnToBehavior = false)
                        7 -> openCompanionKeyboardSettings()
                    }
                }
                .setNegativeButton(context.getString(R.string.btn_close)) { dialogInterface, _ ->
                    dialogInterface.dismiss()
                }
        }
    }

    private fun openOneHandedModeDialog() {
        val options = listOf(
            "off" to R.string.quick_settings_one_handed_off,
            "left" to R.string.quick_settings_one_handed_left,
            "right" to R.string.quick_settings_one_handed_right,
        )
        val current = KeyboardSettingsRepository.normalizeOneHandedMode(
            settingsRepo.prefs.getString(KeyboardSettingsRepository.PREF_KEY_ONE_HANDED_MODE, "off"),
        )
        val checked = options.indexOfFirst { (mode, _) -> mode == current }.coerceAtLeast(0)
        val items = options.map { (_, resId) -> context.getString(resId) }.toTypedArray()

        dialogHost.showDialog(context.getString(R.string.quick_settings_one_handed)) { builder ->
            builder
                .setSingleChoiceItems(items, checked) { dialogInterface, which ->
                    val selected = options.getOrNull(which)?.first ?: "off"
                    settingsRepo.prefs.edit {
                        putString(KeyboardSettingsRepository.PREF_KEY_ONE_HANDED_MODE, selected)
                    }
                    onRefreshAndRebuild()
                    dialogInterface.dismiss()
                }
                .setNegativeButton(context.getString(R.string.btn_close)) { _, _ ->
                    openKeyboardConfigDialog()
                }
                .setOnCancelListener {
                    openKeyboardConfigDialog()
                }
        }
    }

    private fun openCompanionKeyboardSettings() {
        if (!launchCompanionKeyboardSettings(context)) {
            Toast.makeText(
                context,
                context.getString(R.string.quick_settings_more_settings),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    fun openBehaviorDialog() {
        val items = arrayOf(
            context.getString(R.string.item_vibration),
            context.getString(R.string.item_long_press_delay),
            context.getString(R.string.item_autocomplete),
            context.getString(R.string.item_personal_dictionary),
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
                        3 -> openPersonalDictionaryDialog(returnToBehavior = true)
                        4 -> openSwipeSettingsDialog()
                        5 -> openTypingSpeedDialog()
                        6 -> openSoundDialog()
                        7 -> openVibrationPatternDialog()
                        8 -> openInputRulesDialog()
                        9 -> themeDialogs.openFeaturesDialog()
                        10 -> openLimitsDialog()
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

    fun openPersonalDictionaryDialog(returnToBehavior: Boolean = false) {
        val words = suggestionCoordinator.getUserDictionaryWords()
        val returnToParent = {
            if (returnToBehavior) {
                openBehaviorDialog()
            } else {
                openKeyboardConfigDialog()
            }
        }

        dialogHost.showDialog(context.getString(R.string.dialog_personal_dictionary_title)) { builder ->
            if (words.isEmpty()) {
                builder.setMessage(context.getString(R.string.personal_dictionary_empty))
            } else {
                builder.setItems(words.toTypedArray()) { dialogInterface, which ->
                    dialogInterface.dismiss()
                    val selected = words.getOrNull(which)
                    if (selected != null) {
                        openAddOrEditDictionaryWordDialog(selected, returnToBehavior)
                    } else {
                        openPersonalDictionaryDialog(returnToBehavior)
                    }
                }
            }

            builder
                .setPositiveButton(context.getString(R.string.btn_add_word)) { _, _ ->
                    openAddOrEditDictionaryWordDialog(null, returnToBehavior)
                }
                .setNeutralButton(context.getString(R.string.btn_clear_all)) { _, _ ->
                    openClearPersonalDictionaryDialog(returnToBehavior)
                }
                .setNegativeButton(context.getString(R.string.btn_close)) { _, _ ->
                    returnToParent()
                }
                .setOnCancelListener {
                    returnToParent()
                }
        }
    }

    private fun openAddOrEditDictionaryWordDialog(
        existingWord: String?,
        returnToBehavior: Boolean,
    ) {
        val layout = dialogHost.createFormLayout()
        val wordInput = dialogHost.addEditText(layout, R.string.hint_dictionary_word, existingWord.orEmpty())
        if (!existingWord.isNullOrEmpty()) {
            wordInput.setSelection(existingWord.length)
        }
        val title = context.getString(
            if (existingWord != null) {
                R.string.dialog_edit_dictionary_word_title
            } else {
                R.string.dialog_add_dictionary_word_title
            },
        )

        dialogHost.showDialog(title) { builder ->
            builder
                .setView(layout)
                .setPositiveButton(context.getString(R.string.btn_save)) { _, _ ->
                    val saved = suggestionCoordinator.addOrUpdateUserDictionaryWord(
                        existingWord,
                        wordInput.text.toString(),
                    )
                    if (!saved) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.msg_invalid_dictionary_word),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    openPersonalDictionaryDialog(returnToBehavior)
                }
                .setNegativeButton(context.getString(R.string.btn_cancel)) { _, _ ->
                    openPersonalDictionaryDialog(returnToBehavior)
                }
                .setOnCancelListener {
                    openPersonalDictionaryDialog(returnToBehavior)
                }

            if (existingWord != null) {
                builder.setNeutralButton(context.getString(R.string.btn_delete)) { _, _ ->
                    suggestionCoordinator.removeUserDictionaryWord(existingWord)
                    openPersonalDictionaryDialog(returnToBehavior)
                }
            }
        }
    }

    private fun openClearPersonalDictionaryDialog(returnToBehavior: Boolean) {
        val layout = dialogHost.createFormLayout(verticalPaddingMultiplier = 2)
        val confirmMessage = TextView(context).apply {
            text = context.getString(R.string.msg_clear_dictionary_confirm)
            setPadding(0, 0, 0, dialogHost.paddingPx)
        }
        layout.addView(confirmMessage)
        val resetHistoryCheck = dialogHost.addCheckBox(
            layout,
            R.string.check_reset_learned_history,
            checked = false,
        )

        dialogHost.showDialog(context.getString(R.string.dialog_clear_dictionary_title)) { builder ->
            builder
                .setView(layout)
                .setPositiveButton(context.getString(R.string.btn_clear_all)) { _, _ ->
                    suggestionCoordinator.clearUserDictionary(clearLearnedHistory = resetHistoryCheck.isChecked)
                    openPersonalDictionaryDialog(returnToBehavior)
                }
                .setNegativeButton(context.getString(R.string.btn_cancel)) { _, _ ->
                    openPersonalDictionaryDialog(returnToBehavior)
                }
                .setOnCancelListener {
                    openPersonalDictionaryDialog(returnToBehavior)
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
            initialValue = (initialFactor * 100).toInt().coerceIn(
                (KeyboardSettingsRepository.MIN_HEIGHT_FACTOR * 100).toInt(),
                (KeyboardSettingsRepository.MAX_HEIGHT_FACTOR * 100).toInt(),
            ),
            minValue = (KeyboardSettingsRepository.MIN_HEIGHT_FACTOR * 100).toInt(),
            maxValue = (KeyboardSettingsRepository.MAX_HEIGHT_FACTOR * 100).toInt(),
            onChanged = { pct ->
                prefs.edit { putFloat(KeyboardSettingsRepository.PREF_KEY_KEYBOARD_HEIGHT_FACTOR, pct / 100f) }
                onRefreshAndRebuild()
            },
        )
        dialogHost.addSeekBar(
            layout = layout,
            labelResId = R.string.label_key_gap,
            initialValue = initialGap.coerceIn(
                KeyboardSettingsRepository.MIN_KEY_GAP_DP,
                KeyboardSettingsRepository.MAX_KEY_GAP_DP,
            ),
            minValue = KeyboardSettingsRepository.MIN_KEY_GAP_DP,
            maxValue = KeyboardSettingsRepository.MAX_KEY_GAP_DP,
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

    private fun openAutocompleteConfigDialog(returnToBehavior: Boolean = true) {
        val returnToParent = {
            if (returnToBehavior) openBehaviorDialog() else openKeyboardConfigDialog()
        }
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
                    returnToParent()
                }
                .setNegativeButton(context.getString(R.string.btn_close)) { dialogInterface, _ ->
                    dialogInterface.dismiss()
                    returnToParent()
                }
                .setOnCancelListener {
                    returnToParent()
                }
        }
    }

    private fun openSwipeSettingsDialog() {
        val prefs = settingsRepo.prefs
        val layout = dialogHost.createFormLayout(verticalPaddingMultiplier = 2)

        data class IntSeekBarSpec(
            val labelRes: Int,
            val key: String,
            val defaultValue: Int,
            val minValue: Int,
            val maxValue: Int,
        )

        val intSpecs = listOf(
            IntSeekBarSpec(
                R.string.label_swipe_start_threshold_fmt,
                KeyboardSettingsRepository.PREF_KEY_SWIPE_THRESHOLD,
                6,
                KeyboardSettingsRepository.MIN_SWIPE_THRESHOLD_DP,
                KeyboardSettingsRepository.MAX_SWIPE_THRESHOLD_DP,
            ),
            IntSeekBarSpec(
                R.string.label_swipe_horizontal_step_fmt,
                KeyboardSettingsRepository.PREF_KEY_SWIPE_H_STEP,
                12,
                KeyboardSettingsRepository.MIN_SWIPE_H_STEP_DP,
                KeyboardSettingsRepository.MAX_SWIPE_H_STEP_DP,
            ),
            IntSeekBarSpec(
                R.string.label_swipe_vertical_step_fmt,
                KeyboardSettingsRepository.PREF_KEY_SWIPE_V_STEP,
                24,
                KeyboardSettingsRepository.MIN_SWIPE_V_STEP_DP,
                KeyboardSettingsRepository.MAX_SWIPE_V_STEP_DP,
            ),
            IntSeekBarSpec(
                R.string.label_backspace_swipe_threshold_fmt,
                KeyboardSettingsRepository.PREF_KEY_BACKSPACE_SWIPE_THRESHOLD,
                36,
                KeyboardSettingsRepository.MIN_BACKSPACE_SWIPE_THRESHOLD_DP,
                KeyboardSettingsRepository.MAX_BACKSPACE_SWIPE_THRESHOLD_DP,
            ),
            IntSeekBarSpec(
                R.string.label_touch_slop_fmt,
                KeyboardSettingsRepository.PREF_KEY_TOUCH_SLOP_DP,
                10,
                KeyboardSettingsRepository.MIN_TOUCH_SLOP_DP,
                KeyboardSettingsRepository.MAX_TOUCH_SLOP_DP,
            ),
            IntSeekBarSpec(
                R.string.label_accent_swipe_threshold_fmt,
                KeyboardSettingsRepository.PREF_KEY_ACCENT_SWIPE_THRESHOLD_DP,
                20,
                KeyboardSettingsRepository.MIN_ACCENT_SWIPE_THRESHOLD_DP,
                KeyboardSettingsRepository.MAX_ACCENT_SWIPE_THRESHOLD_DP,
            ),
            IntSeekBarSpec(
                R.string.label_edge_swipe_threshold_fmt,
                KeyboardSettingsRepository.PREF_KEY_EDGE_SWIPE_THRESHOLD_DP,
                36,
                KeyboardSettingsRepository.MIN_EDGE_SWIPE_THRESHOLD_DP,
                KeyboardSettingsRepository.MAX_EDGE_SWIPE_THRESHOLD_DP,
            ),
        )

        intSpecs.forEach { spec ->
            val current = prefs.getInt(spec.key, spec.defaultValue).coerceIn(spec.minValue, spec.maxValue)
            dialogHost.addSeekBar(
                layout = layout,
                labelResId = spec.labelRes,
                initialValue = current,
                minValue = spec.minValue,
                maxValue = spec.maxValue,
                onStopTracking = { value ->
                    prefs.edit { putInt(spec.key, value.coerceIn(spec.minValue, spec.maxValue)) }
                    onRefreshSettingsOnly()
                },
            )
        }

        val edgeMin = KeyboardSettingsRepository.MIN_EDGE_REPEAT_INTERVAL_MS.toInt()
        val edgeMax = KeyboardSettingsRepository.MAX_EDGE_REPEAT_INTERVAL_MS.toInt()
        val initialEdgeRepeat = prefs.getLong(KeyboardSettingsRepository.PREF_KEY_EDGE_REPEAT_INTERVAL, 150L)
        dialogHost.addSeekBar(
            layout = layout,
            labelResId = R.string.label_edge_repeat_interval_fmt,
            initialValue = initialEdgeRepeat.toInt().coerceIn(edgeMin, edgeMax),
            minValue = edgeMin,
            maxValue = edgeMax,
            onStopTracking = { value ->
                prefs.edit { putLong(KeyboardSettingsRepository.PREF_KEY_EDGE_REPEAT_INTERVAL, value.coerceIn(edgeMin, edgeMax).toLong()) }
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

        data class LongSeekBarSpec(
            val labelRes: Int,
            val key: String,
            val defaultValue: Long,
            val minValue: Int,
            val maxValue: Int,
        )

        val specs = listOf(
            LongSeekBarSpec(
                R.string.label_backspace_initial_delay_fmt,
                KeyboardSettingsRepository.PREF_KEY_BACKSPACE_INITIAL_INTERVAL,
                260L,
                KeyboardSettingsRepository.MIN_BACKSPACE_INITIAL_INTERVAL_MS.toInt(),
                KeyboardSettingsRepository.MAX_BACKSPACE_INITIAL_INTERVAL_MS.toInt(),
            ),
            LongSeekBarSpec(
                R.string.label_backspace_acceleration_fmt,
                KeyboardSettingsRepository.PREF_KEY_BACKSPACE_ACCELERATION,
                30L,
                KeyboardSettingsRepository.MIN_BACKSPACE_ACCELERATION_MS.toInt(),
                KeyboardSettingsRepository.MAX_BACKSPACE_ACCELERATION_MS.toInt(),
            ),
            LongSeekBarSpec(
                R.string.label_backspace_min_interval_fmt,
                KeyboardSettingsRepository.PREF_KEY_BACKSPACE_MIN_INTERVAL,
                70L,
                KeyboardSettingsRepository.MIN_BACKSPACE_MIN_INTERVAL_MS.toInt(),
                KeyboardSettingsRepository.MAX_BACKSPACE_MIN_INTERVAL_MS.toInt(),
            ),
        )

        specs.forEach { spec ->
            val current = prefs.getLong(spec.key, spec.defaultValue).toInt().coerceIn(spec.minValue, spec.maxValue)
            dialogHost.addSeekBar(
                layout = layout,
                labelResId = spec.labelRes,
                initialValue = current,
                minValue = spec.minValue,
                maxValue = spec.maxValue,
                onStopTracking = { value ->
                    prefs.edit { putLong(spec.key, value.coerceIn(spec.minValue, spec.maxValue).toLong()) }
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

        val doubleSpaceMin = KeyboardSettingsRepository.MIN_DOUBLE_SPACE_WINDOW_MS.toInt()
        val doubleSpaceMax = KeyboardSettingsRepository.MAX_DOUBLE_SPACE_WINDOW_MS.toInt()
        val layout = dialogHost.createFormLayout(verticalPaddingMultiplier = 2)
        val doubleSpaceSeek = dialogHost.addSeekBar(
            layout,
            R.string.label_double_space_window_fmt,
            initialDoubleSpaceWindow.toInt().coerceIn(doubleSpaceMin, doubleSpaceMax),
            minValue = doubleSpaceMin,
            maxValue = doubleSpaceMax,
        )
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
                        putLong(KeyboardSettingsRepository.PREF_KEY_DOUBLE_SPACE_WINDOW, (doubleSpaceMin + doubleSpaceSeek.progress).toLong())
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
            initialValue = initialSuggestions.coerceIn(1, 8),
            minValue = 1,
            maxValue = 8,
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

    private fun openVibrationDialog(returnToBehavior: Boolean = true) {
        val returnToParent = {
            if (returnToBehavior) openBehaviorDialog() else openKeyboardConfigDialog()
        }
        val prefs = settingsRepo.prefs
        val initialVib = prefs.getInt(KeyboardSettingsRepository.PREF_KEY_VIBRATION_DURATION, 0)

        val vibMin = KeyboardSettingsRepository.MIN_VIBRATION_DURATION_MS
        val vibMax = KeyboardSettingsRepository.MAX_VIBRATION_DURATION_MS
        val layout = dialogHost.createFormLayout()
        dialogHost.addSeekBar(
            layout = layout,
            labelResId = R.string.label_duration_fmt,
            initialValue = initialVib.coerceIn(vibMin, vibMax),
            minValue = vibMin,
            maxValue = vibMax,
            onChanged = { value ->
                prefs.edit { putInt(KeyboardSettingsRepository.PREF_KEY_VIBRATION_DURATION, value.coerceIn(vibMin, vibMax)) }
                onRefreshSettingsOnly()
            },
        )

        val restoreInitial = {
            prefs.edit { putInt(KeyboardSettingsRepository.PREF_KEY_VIBRATION_DURATION, initialVib) }
            onRefreshSettingsOnly()
            returnToParent()
        }

        dialogHost.showDialog(context.getString(R.string.item_vibration)) { builder ->
            builder
                .setView(layout)
                .setPositiveButton(context.getString(R.string.btn_ok)) { _, _ ->
                    returnToParent()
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

        val delayMin = KeyboardSettingsRepository.MIN_LONG_PRESS_DELAY_MS.toInt()
        val delayMax = KeyboardSettingsRepository.MAX_LONG_PRESS_DELAY_MS.toInt()
        val layout = dialogHost.createFormLayout()
        dialogHost.addSeekBar(
            layout = layout,
            labelResId = R.string.label_delay_fmt,
            initialValue = initialDelay.toInt().coerceIn(delayMin, delayMax),
            minValue = delayMin,
            maxValue = delayMax,
            onChanged = { delay ->
                prefs.edit { putLong(KeyboardSettingsRepository.PREF_KEY_LONG_PRESS_DELAY, delay.coerceIn(delayMin, delayMax).toLong()) }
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

    internal companion object {
        internal fun buildCompanionSettingsDeepLinkIntent(context: Context): Intent {
            return Intent(Intent.ACTION_VIEW, Uri.parse("utilities://keyboard-settings")).apply {
                setPackage(context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        }

        internal fun buildCompanionSettingsFallbackIntent(context: Context): Intent? {
            val activityClass = runCatching { Class.forName("com.package.name.MainActivity") }.getOrNull()
                ?: runCatching { Class.forName("${context.packageName}.MainActivity") }.getOrNull()
                ?: return null
            return Intent(Intent.ACTION_VIEW, Uri.parse("utilities://keyboard-settings")).apply {
                component = ComponentName(context.packageName, activityClass.name)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        }

        internal fun launchCompanionKeyboardSettings(context: Context): Boolean {
            val deepLinkIntent = buildCompanionSettingsDeepLinkIntent(context)
            val resolvedDeepLink = runCatching {
                context.packageManager.resolveActivity(deepLinkIntent, 0) != null
            }.getOrDefault(false)
            if (resolvedDeepLink &&
                runCatching {
                    context.startActivity(deepLinkIntent)
                    true
                }.getOrDefault(false)
            ) {
                return true
            }
            val fallbackIntent = buildCompanionSettingsFallbackIntent(context) ?: return runCatching {
                context.startActivity(deepLinkIntent)
                true
            }.getOrDefault(false)
            return runCatching {
                context.startActivity(fallbackIntent)
                true
            }.getOrDefault(false)
        }
    }
}
