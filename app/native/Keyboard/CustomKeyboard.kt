package com.package.name.keyboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.transition.TransitionManager
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import com.facebook.react.bridge.Arguments
import com.facebook.react.modules.core.DefaultHardwareBackBtnHandler
import com.package.name.R
import com.package.name.backgroundservice.BackgroundServiceModule
import com.package.name.keyboard.contracts.KeyboardCommandRepository
import com.package.name.keyboard.contracts.KeyboardListenerProvider
import com.package.name.keyboard.engine.InputBehaviorConfig
import com.package.name.keyboard.engine.InputProcessor
import com.package.name.keyboard.engine.KeyboardSuggestionCoordinator
import com.package.name.keyboard.models.KeyboardLayoutConfig
import com.package.name.keyboard.models.LayoutStyle
import com.package.name.keyboard.state.ClipboardRepository
import com.package.name.keyboard.state.KeyboardCapsStateMachine
import com.package.name.keyboard.state.KeyboardDimensions
import com.package.name.keyboard.state.KeyboardRuntimeSettings
import com.package.name.keyboard.state.KeyboardSettingsRepository
import com.package.name.keyboard.ui.KeyboardDialogHost
import com.package.name.keyboard.ui.KeyboardLayout
import com.package.name.keyboard.ui.KeyboardPopupController
import com.package.name.keyboard.ui.KeyboardSettingsDialogs
import com.package.name.keyboard.ui.KeyboardSoundHaptics
import com.package.name.keyboard.ui.KeyboardThemeDialogs
import com.package.name.keyboard.ui.KeyboardThemeManager
import com.package.name.keyboard.ui.KeyboardTouchController
import com.package.name.keyboard.ui.VoiceInputController
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class CustomKeyboard :
    InputMethodService(),
    DefaultHardwareBackBtnHandler {

    enum class InputMode {
        LETTERS,
        SYMBOLS,
        SPECIAL,
    }

    enum class CapsMode {
        OFF,
        SINGLE,
        LOCK,
    }

    private lateinit var settingsRepo: KeyboardSettingsRepository
    private lateinit var themeManager: KeyboardThemeManager
    private lateinit var dialogHost: KeyboardDialogHost
    private lateinit var themeDialogs: KeyboardThemeDialogs
    private lateinit var settingsDialogs: KeyboardSettingsDialogs
    private lateinit var popupController: KeyboardPopupController
    private lateinit var layoutManager: KeyboardLayout
    private lateinit var listenerProvider: KeyboardListenerProvider
    private lateinit var soundHaptics: KeyboardSoundHaptics
    private lateinit var voiceController: VoiceInputController
    private lateinit var touchController: KeyboardTouchController
    private lateinit var suggestionCoordinator: KeyboardSuggestionCoordinator
    private lateinit var inputProcessor: InputProcessor

    private val capsStateMachine = KeyboardCapsStateMachine()
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(serviceJob + Dispatchers.Main.immediate)

    private var runtimeSettings = KeyboardRuntimeSettings()
    private var dimensions = KeyboardDimensions()

    private var currentKeyboardLayout: List<List<String>> = KeyboardLayoutConfig.defaultLayout
    private var lettersLayoutBackup: List<List<String>> = KeyboardLayoutConfig.defaultLayout
    private var symbolsLayoutOverride: List<List<String>>? = null
    private var specialLayoutOverride: List<List<String>>? = null
    private var currentLayoutStyle: LayoutStyle = LayoutStyle.QWERTY

    private var backspaceTapCount: Int = 0
    private var lastBackspaceTapTimeMs: Long = 0L

    private val suggestionSlotUseRawCase: MutableList<Boolean> = mutableListOf()
    private var suggestionSlotsCapitalizeFirst: Boolean = false

    private var isPrivateMode: Boolean = false
    private var areSuggestionsEnabled: Boolean = true
    private var isSelectionActive: Boolean = false
    private var isRebuildPending: Boolean = false
    private var isCapsVisualUpdatePending: Boolean = false

    private var clipboardObserveJob: Job? = null
    private var commandObserveJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        settingsRepo = KeyboardSettingsRepository(this)
        inputProcessor = InputProcessor(this)
        themeManager = KeyboardThemeManager(this)
        themeManager.loadPreferences()

        soundHaptics = KeyboardSoundHaptics(
            context = this,
            coroutineScope = serviceScope,
            themeManager = themeManager,
            uiHandler = uiHandler,
        )
        soundHaptics.init()

        voiceController = VoiceInputController(
            context = this,
            uiHandler = uiHandler,
            isVoiceEnabled = { themeManager.isVoiceInputEnabled },
            onResultText = { text -> commitText(text) },
        )

        popupController = KeyboardPopupController(
            context = this,
            themeManager = themeManager,
            commitKey = { key -> commitKeyWithCaps(key) },
        )

        listenerProvider = createListenerProvider()
        layoutManager = KeyboardLayout(this, themeManager, listenerProvider, popupController)

        touchController = KeyboardTouchController(
            uiHandler = uiHandler,
            themeManager = themeManager,
            layoutManager = layoutManager,
            getDimensions = { dimensions },
            getSettings = { runtimeSettings },
            getInputConnection = { currentInputConnection },
            getCapsMode = { capsStateMachine.capsMode },
            isSelectionActive = { isSelectionActive },
            getDisplayWidthPx = { resources.displayMetrics.widthPixels },
            onDeleteChar = { deleteFromInputConnection() },
            onDeleteWord = { deleteWordFromInputConnection() },
            onCommitKeyWithCaps = { key -> commitKeyWithCaps(key) },
            onSetKeyPressedState = { view, pressed -> setKeyPressedState(view, pressed) },
        )

        suggestionCoordinator = KeyboardSuggestionCoordinator(
            assets = assets,
            uiHandler = uiHandler,
            serviceScope = serviceScope,
            settingsRepo = settingsRepo,
            themeManager = themeManager,
            getSettings = { runtimeSettings },
            getInputConnection = { currentInputConnection },
            isPrivateMode = { isPrivateMode },
            areSuggestionsEnabled = { areSuggestionsEnabled },
            shouldAutoCapitalizeNextChar = { shouldAutoCapitalizeNextChar() },
            onRenderSuggestions = { suggestions, capitalizeFirst, rawWord ->
                renderSuggestions(suggestions, capitalizeFirst, rawWord)
            },
            onUpdateLanguageBadge = { label -> layoutManager.updateLanguageBadge(label) },
            onSuggestionsUpdated = { renderClipboardSuggestions() },
        )
        suggestionCoordinator.initUserDictionary()

        dialogHost = KeyboardDialogHost(
            context = this,
            uiHandler = uiHandler,
            getWindowToken = {
                window?.window?.decorView?.windowToken ?: window?.window?.attributes?.token
            },
        )

        themeDialogs = KeyboardThemeDialogs(
            context = this,
            themeManager = themeManager,
            dialogHost = dialogHost,
            onThemeChanged = {
                themeManager.initPalette(isPrivateMode)
                applyPaletteToCurrentViews()
            },
            onRebuild = {
                refreshRuntimeSettings()
                rebuildOnUiThread()
            },
            onNavigate = { screen ->
                when (screen) {
                    "main" -> settingsDialogs.openKeyboardConfigDialog()
                    "behavior" -> settingsDialogs.openBehaviorDialog()
                }
            },
        )

        settingsDialogs = KeyboardSettingsDialogs(
            context = this,
            dialogHost = dialogHost,
            settingsRepo = settingsRepo,
            themeManager = themeManager,
            themeDialogs = themeDialogs,
            suggestionCoordinator = suggestionCoordinator,
            getCurrentLayoutStyle = { currentLayoutStyle },
            setCurrentLayoutStyle = { style -> currentLayoutStyle = style },
            getLettersBackup = { lettersLayoutBackup },
            applyLayoutStyleChanges = { selected ->
                lettersLayoutBackup = resolveLettersLayout(selected)
                reloadCustomLayoutState()
                rebuildOnUiThread()
            },
            reloadCustomLayouts = {
                lettersLayoutBackup = settingsRepo.loadLayoutFromPrefs(KeyboardSettingsRepository.PREF_KEY_LAYOUT_LETTERS)
                    ?: KeyboardLayoutConfig.qwertyLayout
                reloadCustomLayoutState()
                rebuildOnUiThread()
            },
            onRefreshSettingsOnly = { refreshRuntimeSettings() },
            onRefreshAndRebuild = {
                refreshRuntimeSettings()
                rebuildOnUiThread()
            },
            onPasteClipboardItem = { item -> pasteClipboardItem(item) },
            onDeleteClipboardItem = { item -> deleteClipboardItem(item) },
            onApplySuggestionSlot = { index -> applySuggestionAtIndex(index) },
            getSuggestionSlotValue = { index -> layoutManager.suggestionSlotValues.getOrNull(index) },
        )

        startObservers()
        refreshRuntimeSettings()
        currentLayoutStyle = settingsRepo.getOrInitSavedLayoutStyle()
        lettersLayoutBackup = resolveLettersLayout(currentLayoutStyle)
        reloadCustomLayoutState()

        themeManager.initPalette(isPrivateMode)
        suggestionCoordinator.loadLanguageModelsFromAssets()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshRuntimeSettings()
        themeManager.initPalette(isPrivateMode)
        rebuildOnUiThread()
    }

    override fun onCreateInputView(): View {
        val root = layoutManager.createRootLayout()
        rebuildLayout()
        val mode = settingsRepo.getOrInitSavedAutocompleteMode(resources)
        suggestionCoordinator.applyAutocompleteMode(mode, persist = false)
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        startObservers()
        refreshAppearanceFromPrefsIfNeeded()
        sendClipboardEvent("show")

        val inputType = info?.inputType ?: 0
        val newPrivateMode = isPasswordInputType(inputType)

        if (isPrivateMode != newPrivateMode) {
            isPrivateMode = newPrivateMode
            themeManager.initPalette(isPrivateMode)
            applyPaletteToCurrentViews()
        } else {
            isPrivateMode = newPrivateMode
        }

        areSuggestionsEnabled =
            !isPrivateMode &&
                !hasNoSuggestionsFlag(inputType) &&
                themeManager.isAutoCorrectionEnabled

        if (isNumericOrPhoneInputType(inputType)) {
            switchToSymbols()
        } else {
            switchToLetters()
        }

        if (!areSuggestionsEnabled) {
            clearAndRenderEmptySuggestions(hideContainer = true)
        }

        refreshClipboardSource()
        if (areSuggestionsEnabled) {
            suggestionCoordinator.updateSuggestions()
        }

        updateSelectionActions()
        capsStateMachine.invalidateCache()
        updateCapsVisualsOnUiThread()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(
            oldSelStart,
            oldSelEnd,
            newSelStart,
            newSelEnd,
            candidatesStart,
            candidatesEnd,
        )
        isSelectionActive = newSelStart != newSelEnd
        updateSelectionActions()
        capsStateMachine.invalidateCache()
        updateCapsVisualsOnUiThread()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        touchController.cancelAll()
        popupController.dismissAll()
        suggestionCoordinator.clearSuggestionScheduling()
        soundHaptics.cancel()
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        touchController.cancelAll()
        dialogHost.dismissActiveDialog()
        popupController.dismissAll()
        suggestionCoordinator.clearSuggestionScheduling()
        suggestionCoordinator.cancelDictionaryLoad()
        soundHaptics.cancel()
        stopObservers()
        voiceController.destroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_MODERATE) {
            suggestionCoordinator.onTrimMemory()
            popupController.release()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        touchController.clearRegistrations()
        dialogHost.dismissActiveDialog()
        popupController.release()
        suggestionCoordinator.destroy()
        soundHaptics.cancel()
        if (::inputProcessor.isInitialized) {
            inputProcessor.destroy()
        }
        stopObservers()
        uiHandler.removeCallbacksAndMessages(null)
        serviceScope.cancel()
        voiceController.destroy()
        soundHaptics.release()
    }

    override fun invokeDefaultOnBackPressed() {}

    fun onTextCommitted() {
        suggestionCoordinator.updateSuggestions()
        updateSelectionActions()
        capsStateMachine.invalidateCache()
        updateCapsVisualsOnUiThread()
    }

    fun commitText(text: String) {
        suggestionCoordinator.learnFromCommittedText(text)
        inputProcessor.commitText(text)
    }

    fun deleteFromInputConnection() {
        inputProcessor.handleBackspace()
    }

    fun sendEnter() {
        inputProcessor.sendEnter()
    }

    private fun deleteWordFromInputConnection() {
        inputProcessor.handleDeleteWord()
    }

    private fun createListenerProvider(): KeyboardListenerProvider {
        return object : KeyboardListenerProvider {
            override fun getKeyClickListener() = keyClickListener
            override fun getSuggestionClickListener() = suggestionClickListener
            override fun getSuggestionLongClickListener(index: Int) = View.OnLongClickListener {
                settingsDialogs.showSuggestionOptionsDialog(index)
            }

            override fun getKeyTouchListener(key: String): View.OnTouchListener {
                return touchController.createTouchListener(key, key.lowercase(Locale.ROOT))
            }

            override fun getKeyLongClickListener(key: String): View.OnLongClickListener? {
                return when (key.lowercase(Locale.ROOT)) {
                    "backspace" -> View.OnLongClickListener {
                        touchController.startBackspaceRepeat()
                        true
                    }
                    "space" -> View.OnLongClickListener {
                        settingsDialogs.openKeyboardConfigDialog()
                        true
                    }
                    "," -> View.OnLongClickListener {
                        voiceController.toggle()
                        true
                    }
                    "caps" -> View.OnLongClickListener {
                        setCapsMode(CapsMode.LOCK)
                        true
                    }
                    else -> null
                }
            }

            override fun getCopyClickListener() = View.OnClickListener {
                val text = currentInputConnection?.getSelectedText(0)
                if (text != null) copySelection(text.toString())
            }

            override fun getCutClickListener() = View.OnClickListener {
                val text = currentInputConnection?.getSelectedText(0)
                if (text != null) cutSelection(text.toString())
            }

            override fun getClipboardItemClickListener(item: ClipboardRepository.ClipboardEntry) =
                View.OnClickListener { pasteClipboardItem(item) }

            override fun getClipboardItemLongClickListener(item: ClipboardRepository.ClipboardEntry) =
                View.OnLongClickListener {
                    settingsDialogs.showClipboardDialog(item)
                    true
                }

            override fun commitKey(key: String) {
                commitKeyWithCaps(key)
            }
        }
    }

    private fun startObservers() {
        if (clipboardObserveJob?.isActive != true) {
            clipboardObserveJob = serviceScope.launch {
                ClipboardRepository.clipboardItems.collect {
                    renderClipboardSuggestions()
                }
            }
        }
        if (commandObserveJob?.isActive != true) {
            commandObserveJob = serviceScope.launch {
                KeyboardCommandRepository.commands.collect { command ->
                    handleCommand(command)
                }
            }
        }
    }

    private fun stopObservers() {
        clipboardObserveJob?.cancel()
        clipboardObserveJob = null
        commandObserveJob?.cancel()
        commandObserveJob = null
    }

    private fun handleCommand(command: KeyboardCommandRepository.Command) {
        when (command) {
            is KeyboardCommandRepository.Command.CommitText -> commitText(command.text)
            is KeyboardCommandRepository.Command.Delete -> deleteFromInputConnection()
            is KeyboardCommandRepository.Command.Enter -> sendEnter()
            is KeyboardCommandRepository.Command.SetLayout -> setKeyboardLayoutInstance(command.layout)
            is KeyboardCommandRepository.Command.ResetLayout -> resetKeyboardLayoutInstance()
            is KeyboardCommandRepository.Command.SetInputMode -> applyInputModeCommand(command.mode)
        }
    }

    private fun applyInputModeCommand(modeRaw: String) {
        when (modeRaw.trim().lowercase(Locale.ROOT)) {
            "letters", "abc" -> switchToLetters()
            "symbols", "123" -> switchToSymbols()
            "special", "{&=" -> switchToSpecial()
        }
    }

    private fun setKeyboardLayoutInstance(layout: List<List<String>>) {
        currentKeyboardLayout = layout
        rebuildOnUiThread()
    }

    private fun resetKeyboardLayoutInstance() {
        currentKeyboardLayout = lettersLayoutBackup
        rebuildOnUiThread()
    }

    private fun resolveLettersLayout(style: LayoutStyle): List<List<String>> {
        return when (style) {
            LayoutStyle.QWERTY -> KeyboardLayoutConfig.qwertyLayout
            LayoutStyle.QWERTZ -> KeyboardLayoutConfig.qwertzLayout
            LayoutStyle.AZERTY -> KeyboardLayoutConfig.azertyLayout
            LayoutStyle.CUSTOM -> settingsRepo.loadLayoutFromPrefs(KeyboardSettingsRepository.PREF_KEY_LAYOUT_LETTERS)
                ?: KeyboardLayoutConfig.qwertyLayout
        }
    }

    private fun reloadCustomLayoutState() {
        symbolsLayoutOverride = settingsRepo.loadLayoutFromPrefs(KeyboardSettingsRepository.PREF_KEY_LAYOUT_SYMBOLS)
        specialLayoutOverride = settingsRepo.loadLayoutFromPrefs(KeyboardSettingsRepository.PREF_KEY_LAYOUT_SPECIAL)
        layoutManager.updateKeyWeightOverrides(settingsRepo.loadKeyWeightOverrides())
        topRowMap = settingsRepo.loadTopRowMapOverrides()
    }

    private fun refreshRuntimeSettings() {
        val loadedSettings = settingsRepo.loadRuntimeSettings(themeManager)
        runtimeSettings = loadedSettings
        dimensions = settingsRepo.loadDimensions(resources, themeManager, loadedSettings)

        suggestionCoordinator.updateMaxSuggestions(loadedSettings.maxSuggestions)
        ClipboardRepository.setClipboardItems(ClipboardRepository.clipboardItems.value)

        soundHaptics.vibrationDurationMs = loadedSettings.vibrationDurationMs
        soundHaptics.soundEnabled = themeManager.isSoundEnabled
        soundHaptics.soundVolume = loadedSettings.soundVolume
        soundHaptics.soundRate = loadedSettings.soundRate
        soundHaptics.vibrationAmplitude = loadedSettings.vibrationAmplitude
        soundHaptics.vibrationPattern = loadedSettings.vibrationPattern
        soundHaptics.vibrationPatternRepeat = loadedSettings.vibrationPatternRepeat

        inputProcessor.updateConfig(
            InputBehaviorConfig(
                doubleSpaceWindowMs = loadedSettings.doubleSpaceWindowMs,
                doubleSpaceLookbackChars = loadedSettings.doubleSpaceLookbackChars,
                deleteWordLookbackChars = loadedSettings.deleteWordLookbackChars,
                autoPunctuationChars = loadedSettings.autoPunctuationChars,
                pasteAddsTrailingSpace = loadedSettings.pasteAddsTrailingSpace,
                doubleSpaceEnabled = themeManager.isDoubleSpaceEnabled,
                autoSpaceEnabled = themeManager.isAutoSpaceEnabled,
                deleteWordEnabled = themeManager.isDeleteWordEnabled,
            ),
        )

        layoutManager.updateDimensions(dimensions)
        layoutManager.updateKeyWeightOverrides(settingsRepo.loadKeyWeightOverrides())
        topRowMap = settingsRepo.loadTopRowMapOverrides()
    }

    private fun refreshAppearanceFromPrefsIfNeeded() {
        themeManager.loadPreferences()
        refreshRuntimeSettings()
        val savedTheme = themeManager.getOrInitSavedThemeMode()
        val savedBackground = themeManager.getOrInitSavedBackgroundMode()

        if (savedTheme == themeManager.currentThemeMode && savedBackground == themeManager.currentBackgroundMode) {
            if (themeManager.currentThemeMode == KeyboardThemeManager.ThemeMode.SYSTEM ||
                themeManager.currentBackgroundMode == KeyboardThemeManager.BackgroundMode.SYSTEM
            ) {
                themeManager.initPalette(isPrivateMode)
                applyPaletteToCurrentViews()
            }
            return
        }

        themeManager.currentThemeMode = savedTheme
        themeManager.currentBackgroundMode = savedBackground
        themeManager.initPalette(isPrivateMode)
        applyPaletteToCurrentViews()
    }

    private fun applyPaletteToCurrentViews() {
        layoutManager.applyPaletteToCurrentViews(effectiveCapsMode())
    }

    private fun rebuildLayout() {
        touchController.clearRegistrations()
        val letters = if (capsStateMachine.currentMode == InputMode.LETTERS) {
            currentKeyboardLayout
        } else {
            lettersLayoutBackup
        }
        layoutManager.rebuildLayout(
            lettersLayout = letters.ifEmpty { KeyboardLayoutConfig.defaultLayout },
            symbolsLayout = symbolsLayoutOverride ?: KeyboardLayoutConfig.symbolsLayout,
            specialLayout = specialLayoutOverride ?: KeyboardLayoutConfig.specialLayout,
            capsVisualMode = effectiveCapsMode(),
        )
        layoutManager.ensureSuggestionButtons(runtimeSettings.maxSuggestions)

        refreshClipboardSource()
        suggestionCoordinator.updateSuggestions()
        updateSelectionActions()
        renderClipboardSuggestions()
        capsStateMachine.invalidateCache()
        updateCapsVisuals()
        setInputMode(capsStateMachine.currentMode)
    }

    private fun setInputMode(mode: InputMode) {
        layoutManager.lettersKeyboardContainer?.visibility =
            if (mode == InputMode.LETTERS) View.VISIBLE else View.GONE
        layoutManager.symbolsKeyboardContainer?.visibility =
            if (mode == InputMode.SYMBOLS) View.VISIBLE else View.GONE
        layoutManager.specialKeyboardContainer?.visibility =
            if (mode == InputMode.SPECIAL) View.VISIBLE else View.GONE

        if (mode == InputMode.LETTERS) {
            capsStateMachine.invalidateCache()
            updateCapsVisualsOnUiThread()
        }
    }

    private fun shouldAutoCapitalizeNextChar(): Boolean {
        val ic = currentInputConnection ?: return capsStateMachine.fallbackAutoCapitalize()
        val beforeCursor = ic.getTextBeforeCursor(runtimeSettings.autoCapLookbackChars, 0)
        return capsStateMachine.shouldAutoCapitalize(beforeCursor, runtimeSettings.autoCapSentenceDelimiters)
    }

    private fun effectiveCapsMode(): CapsMode {
        return capsStateMachine.effectiveCapsMode(shouldAutoCapitalizeNextChar())
    }

    private fun handleShiftPress() {
        capsStateMachine.onShiftPressed(
            nowMs = SystemClock.elapsedRealtime(),
            doubleTapThresholdMs = runtimeSettings.doubleTapThresholdMs,
            shouldAutoCap = shouldAutoCapitalizeNextChar(),
        )
        updateCapsVisualsOnUiThread()
    }

    private fun setCapsMode(mode: CapsMode) {
        capsStateMachine.setCapsMode(mode)
        updateCapsVisualsOnUiThread()
    }

    private fun rebuildOnUiThread() {
        if (isRebuildPending) return
        isRebuildPending = true
        uiHandler.post {
            isRebuildPending = false
            if (layoutManager.rootLayout != null) {
                rebuildLayout()
            }
        }
    }

    private fun updateCapsVisualsOnUiThread() {
        if (isCapsVisualUpdatePending) return
        isCapsVisualUpdatePending = true
        uiHandler.post {
            isCapsVisualUpdatePending = false
            if (layoutManager.rootLayout != null) {
                updateCapsVisuals()
            }
        }
    }

    private fun updateCapsVisuals() {
        layoutManager.updateCapsVisuals(effectiveCapsMode())
    }

    private fun commitKeyWithCaps(raw: String) {
        if (raw == " ") {
            if (inputProcessor.handleDoubleSpace()) return

            if (!areSuggestionsEnabled) {
                inputProcessor.commitText(" ")
                inputProcessor.maybeInsertAutoSpace(raw)
                updateSelectionActions()
                return
            }

            val inputConnection = currentInputConnection
            if (inputConnection != null && suggestionCoordinator.tryAutoCorrectOnSpace(inputConnection, inputProcessor)) {
                onTextCommitted()
                return
            }
        } else {
            inputProcessor.resetLastSpaceTap()
        }

        if (raw.length == 1 && runtimeSettings.autoPunctuationChars.contains(raw[0])) {
            inputProcessor.removeTrailingSpaceBeforePunctuation()
        }

        val tempAutoCap = capsStateMachine.prepareForCommit(shouldAutoCapitalizeNextChar())
        val prevVisualMode = effectiveCapsMode()
        val textToCommit = capsStateMachine.prepareCasedText(raw, shouldAutoCapitalizeNextChar())
        inputProcessor.commitText(textToCommit)
        inputProcessor.maybeInsertAutoSpace(raw)

        capsStateMachine.onAfterCommit(tempAutoCap, shouldAutoCapitalizeNextChar())
        if (effectiveCapsMode() != prevVisualMode) {
            updateCapsVisualsOnUiThread()
        }
        updateSelectionActions()
    }

    private fun refreshClipboardSource() {
        if (!themeManager.isClipboardSuggestionsEnabled) {
            renderClipboardSuggestions()
            return
        }
        if (ClipboardRepository.clipboardItems.value.isNotEmpty()) {
            renderClipboardSuggestions()
            return
        }
        serviceScope.launch {
            val loaded = ClipboardRepository.loadSystemClipboard(this@CustomKeyboard)
            ClipboardRepository.setClipboardItems(loaded)
        }
    }

    private fun renderClipboardSuggestions() {
        if (!::layoutManager.isInitialized) return
        if (!themeManager.isClipboardSuggestionsEnabled) {
            layoutManager.renderClipboardSuggestions(emptyList())
            return
        }
        layoutManager.renderClipboardSuggestions(ClipboardRepository.clipboardItems.value)
    }

    private fun pasteClipboardItem(item: ClipboardRepository.ClipboardEntry) {
        inputProcessor.pasteText(item.content)
    }

    private fun deleteClipboardItem(item: ClipboardRepository.ClipboardEntry) {
        ClipboardRepository.removeEntry(item.id, item.content)
        renderClipboardSuggestions()
        sendClipboardEvent("delete", text = item.content, id = item.id)
    }

    private fun sendClipboardEvent(type: String, text: String? = null, id: String? = null) {
        val params = Arguments.createMap().apply {
            putString("type", type)
            if (!id.isNullOrBlank()) putString("id", id)
            if (!text.isNullOrBlank()) putString("text", text)
        }
        BackgroundServiceModule.sendEvent("ClipboardEvent", params)
    }

    private fun clearAndRenderEmptySuggestions(hideContainer: Boolean = false) {
        suggestionCoordinator.clearSuggestionScheduling()
        if (hideContainer) {
            layoutManager.suggestionsContainer?.visibility = View.GONE
        }
        renderSuggestions(emptyList(), capitalizeFirst = false, rawCurrentWord = null)
    }

    private fun updateSelectionActions() {
        val selectedText = currentInputConnection?.getSelectedText(0)
        val container = layoutManager.selectionActionsContainer
        val parent = container?.parent as? ViewGroup
        if (parent != null) {
            TransitionManager.beginDelayedTransition(parent)
        }

        layoutManager.updateSelectionActions(
            selectedText,
            areSuggestionsEnabled,
            getString(R.string.btn_copy),
            getString(R.string.btn_cut),
        )
    }

    private fun copySelection(text: String, isCut: Boolean = false) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("selected_text", text))
        refreshClipboardSource()
        renderClipboardSuggestions()
        if (!isCut) {
            Toast.makeText(this, getString(R.string.msg_copied), Toast.LENGTH_SHORT).show()
        }
        clearSelection()
    }

    private fun cutSelection(text: String) {
        copySelection(text, isCut = true)
        inputProcessor.cutSelection()
        Toast.makeText(this, getString(R.string.msg_cut), Toast.LENGTH_SHORT).show()
        clearSelection()
        updateSelectionActions()
        suggestionCoordinator.updateSuggestions()
        refreshClipboardSource()
        renderClipboardSuggestions()
    }

    private fun clearSelection() {
        inputProcessor.clearSelection()
        layoutManager.selectionActionsContainer?.visibility = View.GONE
    }

    private fun renderSuggestions(
        suggestions: List<String>,
        capitalizeFirst: Boolean,
        rawCurrentWord: String?,
    ) {
        val container = layoutManager.suggestionsContainer ?: return
        val parent = container.parent as? ViewGroup
        if (parent != null) {
            TransitionManager.beginDelayedTransition(parent)
        }

        suggestionSlotsCapitalizeFirst = capitalizeFirst
        val maxSuggestions = runtimeSettings.maxSuggestions
        val firstWord = rawCurrentWord?.takeIf { word -> word.isNotBlank() && word.any { it.isLetter() } }
        val useRawFirstSlot = firstWord != null
        val displaySuggestions = ArrayList<String>(maxSuggestions)
        val seen = HashSet<String>(maxSuggestions * 2)

        if (firstWord != null) {
            displaySuggestions.add(firstWord)
            seen.add(firstWord.lowercase(Locale.ROOT))
        }

        for (suggestion in suggestions) {
            val lower = suggestion.lowercase(Locale.ROOT)
            if (!seen.add(lower)) continue
            displaySuggestions.add(suggestion)
            if (displaySuggestions.size >= maxSuggestions) break
        }

        ensureSuggestionSlotFlags(maxSuggestions)

        for (i in 0 until maxSuggestions) {
            val button = layoutManager.suggestionButtons.getOrNull(i) ?: continue
            val suggestion = displaySuggestions.getOrNull(i)
            suggestionSlotUseRawCase[i] = useRawFirstSlot && i == 0
            if (layoutManager.suggestionSlotValues.size > i) {
                layoutManager.suggestionSlotValues[i] = suggestion
            }

            if (suggestion.isNullOrEmpty()) {
                button.visibility = View.INVISIBLE
                if (button.text?.isNotEmpty() == true) {
                    button.text = ""
                }
                continue
            }

            val displayText = if (suggestionSlotUseRawCase[i] || !capitalizeFirst) {
                suggestion
            } else {
                suggestion.replaceFirstChar { it.uppercaseChar() }
            }

            if (button.text?.toString() != displayText) {
                button.text = displayText
            }
            button.visibility = View.VISIBLE
        }

        if (layoutManager.selectionActionsContainer?.visibility == View.VISIBLE) {
            container.visibility = View.INVISIBLE
        } else {
            container.visibility = if (displaySuggestions.isEmpty()) View.INVISIBLE else View.VISIBLE
        }
    }

    private fun ensureSuggestionSlotFlags(maxSuggestions: Int) {
        if (suggestionSlotUseRawCase.size == maxSuggestions) return
        suggestionSlotUseRawCase.clear()
        repeat(maxSuggestions) { suggestionSlotUseRawCase.add(false) }
    }

    private val suggestionClickListener = View.OnClickListener { v ->
        val index = v.tag as? Int ?: return@OnClickListener
        applySuggestionAtIndex(index)
    }

    private fun applySuggestionAtIndex(index: Int) {
        val suggestion = layoutManager.suggestionSlotValues.getOrNull(index) ?: return
        val useRawCase = suggestionSlotUseRawCase.getOrNull(index) == true
        val capitalize = if (useRawCase) false else suggestionSlotsCapitalizeFirst
        applySuggestion(suggestion, capitalize)
    }

    private fun applySuggestion(suggestion: String, capitalizeFirst: Boolean) {
        val inputConnection = currentInputConnection ?: return
        val currentWord = suggestionCoordinator.extractCurrentWord().orEmpty()
        val textToCommit = if (capitalizeFirst && suggestion.isNotEmpty()) {
            suggestion.replaceFirstChar { it.uppercaseChar() }
        } else {
            suggestion
        }

        inputProcessor.runBatchEdit(inputConnection) { ic ->
            if (currentWord.isNotEmpty()) {
                ic.deleteSurroundingText(currentWord.length, 0)
            }
            ic.commitText("$textToCommit ", 1)
        }

        suggestionCoordinator.recordEmojiUsage(textToCommit)
        suggestionCoordinator.recordCommittedWord(textToCommit)
        inputProcessor.clearAutoCorrectionState()

        suggestionCoordinator.updateSuggestions()
        updateSelectionActions()
        capsStateMachine.invalidateCache()
        updateCapsVisualsOnUiThread()
    }

    private val keyClickListener = View.OnClickListener { v ->
        val key = v.tag as? String ?: return@OnClickListener
        if (key != "backspace") {
            backspaceTapCount = 0
            lastBackspaceTapTimeMs = 0L
        }

        when (key) {
            "backspace" -> handleBackspacePress()
            "enter" -> sendEnter()
            "caps" -> handleShiftPress()
            "123" -> switchToSymbols()
            "{&=" -> switchToSpecial()
            "abc" -> switchToLetters()
            "tab" -> commitText("\t")
            "space" -> commitKeyWithCaps(" ")
            else -> commitKeyWithCaps(key)
        }
        soundHaptics.playKeyFeedback(v, key)
    }

    private fun setKeyPressedState(view: View, isPressed: Boolean) {
        view.isPressed = isPressed
        layoutManager.updateHintPressedState(view, isPressed)
    }

    private fun handleBackspacePress() {
        inputProcessor.resetLastSpaceTap()
        val inputConnection = currentInputConnection ?: return
        val now = SystemClock.elapsedRealtime()

        val selectedText = inputConnection.getSelectedText(0)
        if (!selectedText.isNullOrEmpty()) {
            backspaceTapCount = 0
            lastBackspaceTapTimeMs = now
            deleteFromInputConnection()
            return
        }

        val replacement = inputProcessor.lastAutoCorrectReplacement
        val original = inputProcessor.lastAutoCorrectOriginal
        if (!replacement.isNullOrEmpty() && !original.isNullOrEmpty()) {
            val replacementWithSpace = "$replacement "
            val before = inputConnection.getTextBeforeCursor(replacementWithSpace.length, 0)?.toString().orEmpty()
            if (before == replacementWithSpace) {
                backspaceTapCount = 0
                lastBackspaceTapTimeMs = now
                deleteFromInputConnection()
                return
            }
        }

        val withinWindow = now - lastBackspaceTapTimeMs <= runtimeSettings.backspaceMultiTapWindowMs
        backspaceTapCount = if (withinWindow) (backspaceTapCount + 1) else 1
        lastBackspaceTapTimeMs = now

        if (backspaceTapCount >= runtimeSettings.backspaceMultiTapCount &&
            themeManager.isDeleteWordEnabled &&
            themeManager.isBackspaceTripleTapEnabled
        ) {
            deleteWordFromInputConnection()
        } else {
            deleteFromInputConnection()
        }
    }

    private fun updateInputModeOnly() {
        refreshClipboardSource()
        suggestionCoordinator.updateSuggestions()
        updateSelectionActions()
        renderClipboardSuggestions()
        updateCapsVisuals()
        setInputMode(capsStateMachine.currentMode)
    }

    private fun switchToSymbols() {
        capsStateMachine.currentMode = InputMode.SYMBOLS
        updateInputModeOnly()
    }

    private fun switchToSpecial() {
        capsStateMachine.currentMode = InputMode.SPECIAL
        updateInputModeOnly()
    }

    private fun switchToLetters() {
        capsStateMachine.currentMode = InputMode.LETTERS
        updateInputModeOnly()
    }

    private fun isNumericOrPhoneInputType(inputType: Int): Boolean {
        val klass = inputType and InputType.TYPE_MASK_CLASS
        return klass == InputType.TYPE_CLASS_NUMBER || klass == InputType.TYPE_CLASS_PHONE
    }

    private fun hasNoSuggestionsFlag(inputType: Int): Boolean {
        val flags = inputType and InputType.TYPE_MASK_FLAGS
        return (flags and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0
    }

    private fun isPasswordInputType(inputType: Int): Boolean {
        val klass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION

        if (klass == InputType.TYPE_CLASS_TEXT) {
            return variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        }

        if (klass == InputType.TYPE_CLASS_NUMBER) {
            return variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }

        return false
    }

    companion object {
        val defaultTopRowMap: Map<String, List<String>> = KeyboardLayoutConfig.defaultTopRowMap
        var topRowMap: Map<String, List<String>> = defaultTopRowMap
        private val uiHandler = Handler(Looper.getMainLooper())

        private var lastClipboardModuleSignature: String = ""

        val defaultLayout: List<List<String>> = KeyboardLayoutConfig.defaultLayout

        fun setClipboardSuggestionsFromModule(items: List<ClipboardRepository.ClipboardEntry>) {
            val cleaned = items.mapNotNull { item ->
                val content = item.content.trim()
                if (content.isEmpty()) null else item.copy(content = content)
            }
            val signature = cleaned.joinToString("|") { "${it.id ?: ""}:${it.content}" }

            val shouldUpdateRepository = ClipboardRepository.clipboardItems.value != cleaned
            if (shouldUpdateRepository) {
                ClipboardRepository.setClipboardItems(cleaned)
            }

            val shouldEmitShowEvent =
                cleaned.isNotEmpty() &&
                    (signature != lastClipboardModuleSignature || shouldUpdateRepository)

            lastClipboardModuleSignature = signature

            if (shouldEmitShowEvent) {
                val params = Arguments.createMap().apply {
                    putString("type", "show")
                }
                BackgroundServiceModule.sendEvent("ClipboardEvent", params)
            }
        }
    }
}
