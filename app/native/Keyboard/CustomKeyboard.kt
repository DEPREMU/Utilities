package com.package.name.keyboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.transition.TransitionManager
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputConnection
import android.widget.Toast
import androidx.annotation.RequiresApi
import com.facebook.react.bridge.Arguments
import com.facebook.react.modules.core.DefaultHardwareBackBtnHandler
import com.package.name.R
import com.package.name.backgroundservice.BackgroundServiceModule
import com.package.name.keyboard.contracts.KeyboardCommandRepository
import com.package.name.keyboard.contracts.KeyboardListenerProvider
import com.package.name.keyboard.engine.GlideTrajectory
import com.package.name.keyboard.engine.InputBehaviorConfig
import com.package.name.keyboard.engine.InputProcessor
import com.package.name.keyboard.engine.KeyboardSuggestionCoordinator
import com.package.name.keyboard.models.GutterAction
import com.package.name.keyboard.models.KeyHitbox
import com.package.name.keyboard.models.KeyRole
import com.package.name.keyboard.models.KeyboardHitboxGrid
import com.package.name.keyboard.models.KeyboardLayoutConfig
import com.package.name.keyboard.models.LayoutStyle
import com.package.name.keyboard.models.OneHandedMode
import com.package.name.keyboard.models.SplitMode
import com.package.name.keyboard.models.TrajectoryPoint
import com.package.name.keyboard.state.ClipboardRepository
import com.package.name.keyboard.state.KeyboardCapsStateMachine
import com.package.name.keyboard.state.KeyboardTelemetryTracker
import com.package.name.keyboard.state.KeyboardDimensions
import com.package.name.keyboard.state.KeyboardRuntimeSettings
import com.package.name.keyboard.state.KeyboardSettingsRepository
import com.package.name.keyboard.ui.InlineAutofillController
import com.package.name.keyboard.ui.KeyboardDialogHost
import com.package.name.keyboard.ui.KeyboardFloatingController
import com.package.name.keyboard.ui.KeyboardLayout
import com.package.name.keyboard.ui.KeyboardPopupController
import com.package.name.keyboard.ui.KeyboardSettingsDialogs
import com.package.name.keyboard.ui.KeyboardSoundHaptics
import com.package.name.keyboard.ui.KeyboardThemeDialogs
import com.package.name.keyboard.ui.KeyboardThemeManager
import com.package.name.keyboard.ui.KeyboardTouchController
import com.package.name.keyboard.ui.RichMediaDrawerView
import com.package.name.keyboard.ui.StylusHandwritingController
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
        EDITING,
        MEDIA,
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
    private lateinit var autofillController: InlineAutofillController
    private lateinit var floatingController: KeyboardFloatingController
    private lateinit var stylusController: StylusHandwritingController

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
    private var lastGlideTrajectory: GlideTrajectory? = null

    private var isPrivateMode: Boolean = false
    private var areSuggestionsEnabled: Boolean = true
    private var isSelectionActive: Boolean = false
    private var isRebuildPending: Boolean = false
    private var isCapsVisualUpdatePending: Boolean = false
    private var lastAnnouncedCapsMode: CapsMode? = null
    private var lastAnnouncedInputMode: InputMode? = null
    internal var forceAccessibilityAnnouncementsForTesting: Boolean? = null
    internal val accessibilityAnnouncementsForTesting: MutableList<String> = mutableListOf()

    private var clipboardObserveJob: Job? = null
    private var commandObserveJob: Job? = null
    private var legacyOtpClipListener: ClipboardManager.OnPrimaryClipChangedListener? = null
    private var lastStartedEditorInfo: EditorInfo? = null
    private var lastObservedOtpClipText: String? = null
    private var lastObservedOtpClipTimeMs: Long = -1L
    private var lastObservedSystemClip: String? = null
    private var lastHandledSettingsRevision: Long = 0L
    private var lastHandledDictionaryRevision: Long = 0L
    private var lastHandledLanguagePackRevision: Long = 0L
    internal var forceLegacyOtpForTesting: Boolean? = null

    internal var inputConnectionOverrideForTesting: InputConnection? = null
    internal var windowTokenOverrideForTesting: IBinder? = null

    override fun getCurrentInputConnection(): InputConnection? {
        return inputConnectionOverrideForTesting ?: super.getCurrentInputConnection()
    }

    internal fun getSuggestionCoordinatorForTesting(): KeyboardSuggestionCoordinator = suggestionCoordinator

    internal fun getInputProcessorForTesting(): InputProcessor = inputProcessor

    internal fun getCapsStateMachineForTesting(): KeyboardCapsStateMachine = capsStateMachine

    internal fun getTouchControllerForTesting(): KeyboardTouchController = touchController

    internal fun getPopupControllerForTesting(): KeyboardPopupController = popupController

    internal fun getDialogHostForTesting(): KeyboardDialogHost = dialogHost

    internal fun getSettingsDialogsForTesting(): KeyboardSettingsDialogs = settingsDialogs

    internal fun getThemeManagerForTesting(): KeyboardThemeManager = themeManager

    internal fun getLayoutManagerForTesting(): KeyboardLayout = layoutManager

    internal fun isPrivateModeActiveForTesting(): Boolean = isPrivateMode

    internal fun areSuggestionsEnabledForTesting(): Boolean = areSuggestionsEnabled

    override fun onCreate() {
        super.onCreate()
        val initialRevisions = KeyboardCommandRepository.currentRevisions()
        lastHandledSettingsRevision = initialRevisions.settingsRevision
        lastHandledDictionaryRevision = initialRevisions.dictionaryRevision
        lastHandledLanguagePackRevision = initialRevisions.languagePackRevision
        settingsRepo = KeyboardSettingsRepository(this)
        inputProcessor = InputProcessor(this).apply {
            onAutoCorrectReverted = {
                KeyboardTelemetryTracker.shared.recordAutocorrectReverted(
                    isPrivateSession = isPrivateMode || !areSuggestionsEnabled,
                )
            }
        }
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
            onResultText = { text ->
                inputProcessor.finishOrCancelComposingSpeech(text)
                suggestionCoordinator.learnFromCommittedText(text)
            },
            onPartialText = { partial ->
                inputProcessor.setComposingText(partial)
            },
            onFinishComposing = {
                inputProcessor.finishComposingTextOnly()
            },
            onCancelComposing = {
                inputProcessor.finishOrCancelComposingSpeech(null)
            },
            onStateChanged = { state ->
                layoutManager.updateVoiceSessionState(state)
            },
        )

        popupController = KeyboardPopupController(
            context = this,
            themeManager = themeManager,
            commitKey = { key -> commitKeyWithCaps(key) },
        )

        listenerProvider = createListenerProvider()
        floatingController = KeyboardFloatingController(
            densityProvider = { resources.displayMetrics.density },
            onPositionCommitted = { normX, normY ->
                settingsRepo.saveFloatingPosition(normX, normY)
                runtimeSettings = runtimeSettings.copy(floatingX = normX, floatingY = normY)
            },
        )
        stylusController = StylusHandwritingController(
            isStylusEnabled = {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && runtimeSettings.stylusHandwritingEnabled
            },
            resolveInkModelFile = {
                suggestionCoordinator.resolveActiveInkModelFile()
            },
            onCommitRecognizedText = { recognized ->
                commitText("$recognized ")
            },
            onFallbackKeyTap = { key ->
                handleSurfaceKeyPress(key)
            },
            onFallbackGlideTrajectory = { points, grid ->
                handleGlideCompleted(points, grid)
            },
            onTrailUpdated = { points ->
                layoutManager.updateGlideTrail(points)
            },
        )
        layoutManager = KeyboardLayout(this, themeManager, listenerProvider, popupController).apply {
            floatingController = this@CustomKeyboard.floatingController
            onFloatingBoundsChanged = {
                layoutManager.floatingHostLayout?.requestApplyInsets()
            }
            onVoiceRetryClick = {
                voiceController.start()
            }
            onVoiceStopClick = {
                voiceController.stop()
            }
        }

        touchController = KeyboardTouchController(
            uiHandler = uiHandler,
            themeManager = themeManager,
            layoutManager = layoutManager,
            getDimensions = { dimensions },
            getSettings = { runtimeSettings },
            getInputConnection = { currentInputConnection },
            getCapsMode = { capsStateMachine.capsMode },
            isSelectionActive = { isSelectionActive },
            isPrivateMode = { isPrivateMode },
            getDisplayWidthPx = { resources.displayMetrics.widthPixels },
            onDeleteChar = { deleteFromInputConnection() },
            onDeleteWord = { deleteWordFromInputConnection() },
            onCommitKeyWithCaps = { key -> commitKeyWithCaps(key) },
            onSurfaceKeyPress = { key -> handleSurfaceKeyPress(key) },
            onSurfaceKeyLongPress = { key -> handleSurfaceKeyLongPress(key) },
            onGutterAction = { action -> handleGutterAction(action) },
            onGlideCompleted = { points, grid -> handleGlideCompleted(points, grid) },
        )
        layoutManager.surfaceTouchHandler = { surfaceView, event, grid ->
            touchController.handleSurfaceTouch(surfaceView, event, grid)
        }
        layoutManager.surfaceStylusTouchHandler = { event, grid ->
            stylusController.onStylusMotionEvent(event, grid)
        }
        layoutManager.surfaceAccessibilityKeyClick = { key ->
            handleSurfaceKeyPress(key)
        }
        layoutManager.surfaceAccessibilityKeyLongPress = { key ->
            if (key.hints.isNotEmpty() && key.lowerKey != "space" && key.lowerKey != "backspace") {
                layoutManager.showAccentPopupAt(key.bounds, key.hints, effectiveCapsMode())
                true
            } else {
                handleSurfaceKeyLongPress(key)
            }
        }
        layoutManager.surfaceAccessibilityGutterClick = { action ->
            handleGutterAction(action)
        }
        autofillController = InlineAutofillController(
            context = this,
            themeManager = themeManager,
            onRenderChips = { chips -> layoutManager.renderAutofillChips(chips) },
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
        suggestionCoordinator.registerAsActiveCoordinator()

        dialogHost = KeyboardDialogHost(
            context = this,
            uiHandler = uiHandler,
            getWindowToken = {
                windowTokenOverrideForTesting ?: window?.window?.decorView?.windowToken ?: window?.window?.attributes?.token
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
                suggestionCoordinator.updateLayoutStyle(selected)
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
        suggestionCoordinator.updateLayoutStyle(currentLayoutStyle)
        lettersLayoutBackup = resolveLettersLayout(currentLayoutStyle)
        reloadCustomLayoutState()

        themeManager.initPalette(isPrivateMode)
        suggestionCoordinator.loadLanguageModelsFromAssets()
        lastObservedSystemClip = readSystemPrimaryClipText()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        touchController.cancelAll()
        popupController.dismissAll()
        stylusController.finishHandwritingSession()
        refreshRuntimeSettings()
        val viewport = layoutManager.resolveFloatingViewportMetrics()
        floatingController.clampToViewport(
            displayWidthPx = viewport.widthPx,
            displayHeightPx = viewport.heightPx,
            safeTopPx = viewport.safeTopPx,
        )
        themeManager.initPalette(isPrivateMode)
        rebuildOnUiThread()
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        if (!::floatingController.isInitialized || !floatingController.isFloatingEnabled) return
        val rect = floatingController.getTouchableRegionRect() ?: return
        val windowRect = android.graphics.Rect(rect)
        val host = layoutManager.floatingHostLayout
        if (host != null) {
            val hostLoc = IntArray(2)
            host.getLocationInWindow(hostLoc)
            windowRect.offset(hostLoc[0], hostLoc[1])
        }
        val hostHeight = window?.window?.decorView?.height?.takeIf { it > 0 }
            ?: host?.height?.takeIf { it > 0 }
            ?: resources.displayMetrics.heightPixels
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        outInsets.touchableRegion.set(windowRect)
        outInsets.contentTopInsets = hostHeight
        outInsets.visibleTopInsets = hostHeight
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onPrepareStylusHandwriting() {
        super.onPrepareStylusHandwriting()
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onStartStylusHandwriting(): Boolean {
        if (!runtimeSettings.stylusHandwritingEnabled) {
            return false
        }
        return stylusController.onStylusHandwritingStarted(layoutManager.currentHitboxGrid())
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onStylusHandwritingMotionEvent(event: MotionEvent) {
        val surface = layoutManager.keyboardSurfaceView
        if (surface != null) {
            val location = IntArray(2)
            surface.getLocationInWindow(location)
            if (location[0] != 0 || location[1] != 0) {
                val localEvent = MotionEvent.obtain(event)
                localEvent.offsetLocation(-location[0].toFloat(), -location[1].toFloat())
                try {
                    stylusController.onStylusMotionEvent(localEvent, layoutManager.currentHitboxGrid())
                } finally {
                    localEvent.recycle()
                }
                return
            }
        }
        stylusController.onStylusMotionEvent(event, layoutManager.currentHitboxGrid())
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onFinishStylusHandwriting() {
        super.onFinishStylusHandwriting()
        stylusController.finishHandwritingSession()
    }

    internal fun getFloatingControllerForTesting(): KeyboardFloatingController = floatingController

    internal fun getStylusControllerForTesting(): StylusHandwritingController = stylusController

    override fun onCreateInputView(): View {
        val root = layoutManager.createRootLayout()
        val drawer = RichMediaDrawerView(
            context = this,
            themeManager = themeManager,
            emojiEngine = suggestionCoordinator.getEmojiPredictor(),
            isLearningAllowed = { !isPrivateMode && areSuggestionsEnabled },
            onEmojiSelected = { emoji -> commitText(emoji) },
            onCloseDrawer = { switchToLetters() },
            recordUsageOnSelect = false,
        )
        layoutManager.attachRichMediaDrawer(drawer)
        rebuildLayout()
        val mode = settingsRepo.getOrInitSavedAutocompleteMode(resources)
        suggestionCoordinator.applyAutocompleteMode(mode, persist = false)
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        if (::voiceController.isInitialized) {
            voiceController.stop()
        }
        super.onStartInputView(info, restarting)
        lastStartedEditorInfo = info
        touchController.cancelAll()
        popupController.dismissAll()
        autofillController.clearAutofillChips()
        inputProcessor.resetForNewInput()
        capsStateMachine.resetForNewInput()
        backspaceTapCount = 0
        lastBackspaceTapTimeMs = 0L
        isSelectionActive = false
        startObservers()
        reconcilePendingCommands()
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
                themeManager.isSuggestionsEnabled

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
        refreshLegacyOtpQuickPasteChip(info)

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
        if (oldSelStart != newSelStart || oldSelEnd != newSelEnd) {
            suggestionCoordinator.clearPendingRetroactiveCorrection()
        }
        inputProcessor.onSelectionChanged(oldSelStart, oldSelEnd, newSelStart, newSelEnd)
        capsStateMachine.onSelectionChanged(shouldAutoCapitalizeNextChar())
        updateSelectionActions()
        updateCapsVisualsOnUiThread()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        lastStartedEditorInfo = null
        voiceController.stop()
        touchController.cancelAll()
        popupController.dismissAll()
        autofillController.clearAutofillChips()
        suggestionCoordinator.clearSuggestionScheduling()
        suggestionCoordinator.flushLearnedBackupAsync()
        soundHaptics.cancel()
    }

    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return super.onCreateInlineSuggestionsRequest(uiExtras)
        }
        return autofillController.buildRequest(uiExtras)
    }

    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return super.onInlineSuggestionsResponse(response)
        }
        return autofillController.handleResponse(response)
    }

    internal fun getAutofillControllerForTesting(): InlineAutofillController = autofillController

    internal fun getVoiceControllerForTesting(): VoiceInputController = voiceController

    internal fun getRichMediaDrawerForTesting(): RichMediaDrawerView? = layoutManager.richMediaDrawerView

    override fun onWindowHidden() {
        super.onWindowHidden()
        touchController.cancelAll()
        dialogHost.dismissActiveDialog()
        popupController.dismissAll()
        autofillController.clearAutofillChips()
        suggestionCoordinator.clearSuggestionScheduling()
        suggestionCoordinator.cancelDictionaryLoad()
        suggestionCoordinator.flushLearnedBackupAsync()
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
        lastGlideTrajectory = null
    }

    override fun onDestroy() {
        super.onDestroy()
        touchController.clearRegistrations()
        dialogHost.dismissActiveDialog()
        popupController.release()
        autofillController.destroy()
        suggestionCoordinator.unregisterAsActiveCoordinator()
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
        capsStateMachine.onBackspacePressed()
        inputProcessor.handleBackspace()
        updateCapsVisualsOnUiThread()
    }

    fun sendEnter() {
        finalizeVoiceIfActive()
        val ic = currentInputConnection
        if (ic != null && areSuggestionsEnabled) {
            suggestionCoordinator.prepareRetroactiveCorrectionOnBoundary(ic, inputProcessor)
            suggestionCoordinator.applyPendingRetroactiveCorrection(
                inputConnection = ic,
                inputProcessor = inputProcessor,
                hasTrailingSpace = false,
                trailingDelimiter = "",
            )
        } else {
            suggestionCoordinator.clearPendingRetroactiveCorrection()
        }
        inputProcessor.sendEnter()
    }

    private fun deleteWordFromInputConnection() {
        capsStateMachine.onBackspacePressed()
        inputProcessor.handleDeleteWord()
        updateCapsVisualsOnUiThread()
    }

    private fun createListenerProvider(): KeyboardListenerProvider {
        return object : KeyboardListenerProvider {
            override fun getSuggestionClickListener() = suggestionClickListener
            override fun getSuggestionLongClickListener(index: Int) = View.OnLongClickListener {
                settingsDialogs.showSuggestionOptionsDialog(index)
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
        themeManager.registerWallpaperColorsListener(uiHandler) {
            themeManager.invalidatePaletteCache()
            themeManager.initPalette(isPrivateMode)
            applyPaletteToCurrentViews()
        }
        registerLegacyOtpClipListener()
    }

    private fun stopObservers() {
        clipboardObserveJob?.cancel()
        clipboardObserveJob = null
        commandObserveJob?.cancel()
        commandObserveJob = null
        themeManager.unregisterWallpaperColorsListener()
        unregisterLegacyOtpClipListener()
    }

    private fun isLegacyOtpModeEnabled(): Boolean {
        return forceLegacyOtpForTesting ?: (Build.VERSION.SDK_INT < Build.VERSION_CODES.R)
    }

    private fun registerLegacyOtpClipListener() {
        if (!isLegacyOtpModeEnabled() || legacyOtpClipListener != null) return
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val listener = ClipboardManager.OnPrimaryClipChangedListener {
            refreshLegacyOtpQuickPasteChip(
                info = lastStartedEditorInfo ?: currentInputEditorInfo,
                forceNewTimestamp = true,
            )
        }
        runCatching {
            clipboard.addPrimaryClipChangedListener(listener)
            legacyOtpClipListener = listener
        }
    }

    private fun unregisterLegacyOtpClipListener() {
        val listener = legacyOtpClipListener ?: return
        legacyOtpClipListener = null
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        runCatching {
            clipboard.removePrimaryClipChangedListener(listener)
        }
    }

    private fun refreshLegacyOtpQuickPasteChip(
        info: EditorInfo?,
        forceNewTimestamp: Boolean = false,
    ) {
        if (!::autofillController.isInitialized) return
        if (!isLegacyOtpModeEnabled()) return
        val inputType = info?.inputType ?: lastStartedEditorInfo?.inputType ?: currentInputEditorInfo?.inputType ?: InputType.TYPE_CLASS_TEXT
        if (inputType == InputType.TYPE_NULL || currentInputConnection == null) {
            autofillController.clearOtpChip()
            return
        }

        val clipboard = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: run {
            autofillController.clearOtpChip()
            return
        }
        val clip = runCatching { clipboard.primaryClip }.getOrNull()
        val rawText = if (clip != null && clip.itemCount > 0) {
            runCatching { clip.getItemAt(0).coerceToText(this)?.toString() }.getOrNull()
        } else {
            null
        }
        if (rawText.isNullOrBlank()) {
            autofillController.clearOtpChip()
            return
        }

        val nowMs = System.currentTimeMillis()
        val nativeTimestamp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            clip?.description?.timestamp?.takeIf {
                it >= MIN_EPOCH_TIMESTAMP_MS && it <= nowMs
            } ?: -1L
        } else {
            -1L
        }
        val copiedAtMs = if (nativeTimestamp > 0L) {
            nativeTimestamp
        } else {
            if (forceNewTimestamp || rawText != lastObservedOtpClipText || lastObservedOtpClipTimeMs <= 0L) {
                lastObservedOtpClipText = rawText
                lastObservedOtpClipTimeMs = nowMs
            }
            lastObservedOtpClipTimeMs
        }

        autofillController.showOtpChipIfEligible(
            rawClipboardText = rawText,
            copiedAtMs = copiedAtMs,
            isLegacyOs = isLegacyOtpModeEnabled(),
        ) { code ->
            commitOtpQuickPasteCode(code)
        }
    }

    private fun commitOtpQuickPasteCode(code: String) {
        val ic = currentInputConnection ?: return
        if (ic.commitText(code, 1)) {
            updateSelectionActions()
            capsStateMachine.invalidateCache()
            updateCapsVisualsOnUiThread()
        }
    }

    private fun reconcilePendingCommands() {
        val current = KeyboardCommandRepository.currentRevisions()
        val settingsChanged = current.settingsRevision > lastHandledSettingsRevision
        val dictionariesChanged = current.dictionaryRevision > lastHandledDictionaryRevision
        val languagePacksChanged = current.languagePackRevision > lastHandledLanguagePackRevision

        if (settingsChanged) {
            lastHandledSettingsRevision = current.settingsRevision
            reloadSettingsFromBridge(rebuildSync = true)
        }
        if (dictionariesChanged && languagePacksChanged) {
            lastHandledDictionaryRevision = current.dictionaryRevision
            lastHandledLanguagePackRevision = current.languagePackRevision
            reloadDictionariesFromBridge()
        } else if (dictionariesChanged) {
            lastHandledDictionaryRevision = current.dictionaryRevision
            reloadDictionariesOnlyFromBridge()
        } else if (languagePacksChanged) {
            lastHandledLanguagePackRevision = current.languagePackRevision
            reloadLanguagePacksFromBridge()
        }
    }

    private fun handleCommand(command: KeyboardCommandRepository.Command) {
        val currentRevisions = KeyboardCommandRepository.currentRevisions()
        when (command) {
            is KeyboardCommandRepository.Command.CommitText -> commitText(command.text)
            is KeyboardCommandRepository.Command.Delete -> deleteFromInputConnection()
            is KeyboardCommandRepository.Command.Enter -> sendEnter()
            is KeyboardCommandRepository.Command.SetLayout -> setKeyboardLayoutInstance(command.layout)
            is KeyboardCommandRepository.Command.ResetLayout -> resetKeyboardLayoutInstance()
            is KeyboardCommandRepository.Command.SetInputMode -> applyInputModeCommand(command.mode)
            is KeyboardCommandRepository.Command.ReloadSettings -> {
                lastHandledSettingsRevision = maxOf(lastHandledSettingsRevision, currentRevisions.settingsRevision)
                reloadSettingsFromBridge(rebuildSync = false)
            }
            is KeyboardCommandRepository.Command.ReloadDictionaries -> {
                lastHandledDictionaryRevision = maxOf(lastHandledDictionaryRevision, currentRevisions.dictionaryRevision)
                reloadDictionariesOnlyFromBridge()
            }
            is KeyboardCommandRepository.Command.RefreshFloatingProfile,
            is KeyboardCommandRepository.Command.RefreshSplitLayout -> {
                lastHandledSettingsRevision = maxOf(lastHandledSettingsRevision, currentRevisions.settingsRevision)
                refreshRuntimeSettings()
                rebuildOnUiThread()
            }
            is KeyboardCommandRepository.Command.ReloadLanguagePacks -> {
                lastHandledLanguagePackRevision = maxOf(lastHandledLanguagePackRevision, currentRevisions.languagePackRevision)
                reloadLanguagePacksFromBridge()
            }
        }
    }

    private fun reloadSettingsFromBridge(rebuildSync: Boolean = false) {
        val nextLayoutStyle = settingsRepo.getOrInitSavedLayoutStyle()
        currentLayoutStyle = nextLayoutStyle
        suggestionCoordinator.updateLayoutStyle(nextLayoutStyle)
        lettersLayoutBackup = resolveLettersLayout(nextLayoutStyle)
        if (capsStateMachine.currentMode == InputMode.LETTERS) {
            currentKeyboardLayout = lettersLayoutBackup
        }
        reloadCustomLayoutState()
        refreshAppearanceFromPrefsIfNeeded()
        themeManager.invalidatePaletteCache()
        themeManager.initPalette(isPrivateMode)
        val nextAutocomplete = settingsRepo.getOrInitSavedAutocompleteMode(resources)
        suggestionCoordinator.applyAutocompleteMode(nextAutocomplete, persist = false)
        if (rebuildSync && layoutManager.rootLayout != null) {
            rebuildLayout()
        } else {
            rebuildOnUiThread()
        }
    }

    private fun reloadDictionariesOnlyFromBridge() {
        suggestionCoordinator.reloadAllFromDisk()
        suggestionCoordinator.updateSuggestions()
    }

    private fun reloadLanguagePacksFromBridge() {
        suggestionCoordinator.reloadLanguagePacks()
        val nextAutocomplete = settingsRepo.getOrInitSavedAutocompleteMode(resources)
        suggestionCoordinator.applyAutocompleteMode(nextAutocomplete, persist = false)
        suggestionCoordinator.updateSuggestions()
    }

    private fun reloadDictionariesFromBridge() {
        suggestionCoordinator.reloadAllFromDisk()
        suggestionCoordinator.reloadLanguagePacks()
        val nextAutocomplete = settingsRepo.getOrInitSavedAutocompleteMode(resources)
        suggestionCoordinator.applyAutocompleteMode(nextAutocomplete, persist = false)
        suggestionCoordinator.updateSuggestions()
    }

    private fun applyInputModeCommand(modeRaw: String) {
        when (modeRaw.trim().lowercase(Locale.ROOT)) {
            "letters", "abc" -> switchToLetters()
            "symbols", "123" -> switchToSymbols()
            "special", "{&=" -> switchToSpecial()
            "editing" -> switchToEditing()
            "media", "emoji" -> switchToMedia()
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
        floatingController.updateFloatingProfile(
            enabled = loadedSettings.floatingModeEnabled,
            normalizedX = loadedSettings.floatingX,
            normalizedY = loadedSettings.floatingY,
            opacity = loadedSettings.floatingOpacity,
        )
        layoutManager.updateErgonomicSettings(
            showNumberRow = loadedSettings.showNumberRow,
            oneHandedMode = OneHandedMode.fromPref(loadedSettings.oneHandedMode),
            oneHandedWidthFactor = loadedSettings.oneHandedWidthFactor,
            splitMode = SplitMode.fromPref(loadedSettings.splitMode),
            splitGapDp = loadedSettings.splitGapDp,
            floatingModeEnabled = loadedSettings.floatingModeEnabled,
            floatingOpacity = loadedSettings.floatingOpacity,
        )
        topRowMap = settingsRepo.loadTopRowMapOverrides()
    }

    private fun refreshAppearanceFromPrefsIfNeeded() {
        themeManager.loadPreferences()
        refreshRuntimeSettings()
        val savedTheme = themeManager.getOrInitSavedThemeMode()
        val savedBackground = themeManager.getOrInitSavedBackgroundMode()

        if (savedTheme == themeManager.currentThemeMode && savedBackground == themeManager.currentBackgroundMode) {
            if (themeManager.currentThemeMode == KeyboardThemeManager.ThemeMode.SYSTEM ||
                themeManager.currentBackgroundMode == KeyboardThemeManager.BackgroundMode.SYSTEM ||
                themeManager.currentThemePreset == KeyboardThemeManager.ThemePreset.SYSTEM_DYNAMIC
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
            showNumberRow = runtimeSettings.showNumberRow,
            oneHandedMode = OneHandedMode.fromPref(runtimeSettings.oneHandedMode),
            oneHandedWidthFactor = runtimeSettings.oneHandedWidthFactor,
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
        layoutManager.setInputMode(mode, effectiveCapsMode())
        announceInputModeIfChanged(mode)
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
        val previous = effectiveCapsMode()
        capsStateMachine.onShiftPressed(
            nowMs = SystemClock.elapsedRealtime(),
            doubleTapThresholdMs = runtimeSettings.doubleTapThresholdMs,
            shouldAutoCap = shouldAutoCapitalizeNextChar(),
        )
        val next = effectiveCapsMode()
        if (next != previous) {
            announceCapsModeIfChanged(next)
        }
        updateCapsVisualsOnUiThread()
    }

    private fun setCapsMode(mode: CapsMode) {
        capsStateMachine.setCapsMode(mode)
        announceCapsModeIfChanged(effectiveCapsMode())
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
        val mode = effectiveCapsMode()
        layoutManager.updateCapsVisuals(mode)
        announceCapsModeIfChanged(mode)
    }

    private fun announceCapsModeIfChanged(mode: CapsMode) {
        if (lastAnnouncedCapsMode == mode) return
        lastAnnouncedCapsMode = mode
        val resId = when (mode) {
            CapsMode.OFF -> R.string.a11y_caps_off
            CapsMode.SINGLE -> R.string.a11y_caps_single
            CapsMode.LOCK -> R.string.a11y_caps_lock
        }
        announceAccessibilityState(getString(resId))
    }

    private fun announceInputModeIfChanged(mode: InputMode) {
        if (lastAnnouncedInputMode == mode) return
        lastAnnouncedInputMode = mode
        val resId = when (mode) {
            InputMode.LETTERS -> R.string.a11y_mode_letters
            InputMode.SYMBOLS -> R.string.a11y_mode_symbols
            InputMode.SPECIAL -> R.string.a11y_mode_special
            InputMode.EDITING -> R.string.a11y_mode_editing
            InputMode.MEDIA -> R.string.a11y_mode_media
        }
        announceAccessibilityState(getString(resId))
    }

    private fun announceAccessibilityState(text: String) {
        val am = getSystemService(ACCESSIBILITY_SERVICE) as? AccessibilityManager
        val active = forceAccessibilityAnnouncementsForTesting ?: (am?.isEnabled == true)
        if (!active) return
        accessibilityAnnouncementsForTesting.add(text)
        val anchor = layoutManager.keyboardSurfaceView ?: layoutManager.rootLayout
        anchor?.announceForAccessibility(text)
    }

    private fun isSentenceClosingPunctuation(raw: String): Boolean {
        if (raw.length != 1) return false
        val ch = raw[0]
        return runtimeSettings.autoCapSentenceDelimiters.contains(ch) ||
            runtimeSettings.autoPunctuationChars.contains(ch)
    }

    private fun finalizeVoiceIfActive() {
        if (::voiceController.isInitialized && voiceController.isSessionActive()) {
            voiceController.finalizeAndStop()
        }
    }

    private fun commitKeyWithCaps(raw: String) {
        val prevVisualMode = effectiveCapsMode()
        if (raw == " ") {
            capsStateMachine.onSpacePressed()
            if (inputProcessor.handleDoubleSpace()) {
                suggestionCoordinator.clearPendingRetroactiveCorrection()
                return
            }

            if (!areSuggestionsEnabled) {
                suggestionCoordinator.clearPendingRetroactiveCorrection()
                inputProcessor.commitText(" ")
                inputProcessor.maybeInsertAutoSpace(raw)
                if (effectiveCapsMode() != prevVisualMode) {
                    updateCapsVisualsOnUiThread()
                }
                updateSelectionActions()
                return
            }

            val inputConnection = currentInputConnection
            if (inputConnection != null &&
                suggestionCoordinator.tryAutoCorrectOnSpace(
                    inputConnection,
                    inputProcessor,
                    allowCorrection = themeManager.isAutoCorrectionEnabled,
                )
            ) {
                onTextCommitted()
                return
            }
        } else {
            inputProcessor.resetLastSpaceTap()
        }

        val inputConnectionForPunct = currentInputConnection
        val isBoundaryPunctuation = isSentenceClosingPunctuation(raw)
        if (isBoundaryPunctuation && inputConnectionForPunct != null && areSuggestionsEnabled) {
            suggestionCoordinator.prepareRetroactiveCorrectionOnBoundary(inputConnectionForPunct, inputProcessor)
        } else if (raw != " ") {
            suggestionCoordinator.clearPendingRetroactiveCorrection()
        }

        if (raw.length == 1 && runtimeSettings.autoPunctuationChars.contains(raw[0])) {
            inputProcessor.removeTrailingSpaceBeforePunctuation()
        }

        val tempAutoCap = capsStateMachine.prepareForCommit(shouldAutoCapitalizeNextChar())
        val textToCommit = capsStateMachine.prepareCasedText(raw, shouldAutoCapitalizeNextChar())
        lastGlideTrajectory = null
        inputProcessor.commitText(textToCommit)
        if (raw == " " && currentInputConnection != null) {
            suggestionCoordinator.applyPendingRetroactiveCorrection(
                inputConnection = currentInputConnection,
                inputProcessor = inputProcessor,
                hasTrailingSpace = true,
            )
        } else if (isBoundaryPunctuation && currentInputConnection != null) {
            suggestionCoordinator.applyPendingRetroactiveCorrection(
                inputConnection = currentInputConnection,
                inputProcessor = inputProcessor,
                hasTrailingSpace = false,
                trailingDelimiter = textToCommit,
            )
        }
        inputProcessor.maybeInsertAutoSpace(raw)

        capsStateMachine.onAfterCommit(tempAutoCap, shouldAutoCapitalizeNextChar())
        if (effectiveCapsMode() != prevVisualMode) {
            updateCapsVisualsOnUiThread()
        }
        updateSelectionActions()
    }

    private fun readSystemPrimaryClipText(): String? {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val clip = runCatching { clipboard.primaryClip }.getOrNull() ?: return null
        if (clip.itemCount <= 0) return null
        return runCatching { clip.getItemAt(0).coerceToText(this)?.toString()?.trim() }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }
    }

    private fun refreshClipboardSource() {
        if (!themeManager.isClipboardSuggestionsEnabled) {
            renderClipboardSuggestions()
            return
        }
        val currentClip = readSystemPrimaryClipText()
        if (currentClip != null && currentClip != lastObservedSystemClip) {
            lastObservedSystemClip = currentClip
            ClipboardRepository.prependEntry(currentClip)
            renderClipboardSuggestions()
            return
        }
        if (ClipboardRepository.clipboardItems.value.isNotEmpty()) {
            renderClipboardSuggestions()
            return
        }
        serviceScope.launch {
            val loaded = ClipboardRepository.loadSystemClipboard(this@CustomKeyboard)
            if (loaded.isNotEmpty()) {
                lastObservedSystemClip = loaded.first().content
            }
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
        runCatching {
            val params = Arguments.createMap().apply {
                putString("type", type)
                if (!id.isNullOrBlank()) putString("id", id)
                if (!text.isNullOrBlank()) putString("text", text)
            }
            BackgroundServiceModule.sendEvent("ClipboardEvent", params)
        }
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
        val normalized = text.trim()
        if (normalized.isNotEmpty()) {
            lastObservedSystemClip = normalized
            ClipboardRepository.prependEntry(normalized)
        }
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

        container.visibility = when {
            !areSuggestionsEnabled || !themeManager.isSuggestionsEnabled -> View.GONE
            layoutManager.selectionActionsContainer?.visibility == View.VISIBLE -> View.INVISIBLE
            displaySuggestions.isEmpty() -> View.INVISIBLE
            else -> View.VISIBLE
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
        val pendingGlide = inputProcessor.getPendingGlideCommitForTesting()
        val glideTrajectory = lastGlideTrajectory
        val currentWord = suggestionCoordinator.extractCurrentWord().orEmpty()
        val textToCommit = if (capitalizeFirst && suggestion.isNotEmpty()) {
            suggestion.replaceFirstChar { it.uppercaseChar() }
        } else {
            suggestion
        }

        inputProcessor.runBatchEdit(inputConnection) { ic ->
            if (currentWord.isEmpty() && pendingGlide != null) {
                val expectedGlide = if (pendingGlide.second) "${pendingGlide.first} " else pendingGlide.first
                val beforeGlide = ic.getTextBeforeCursor(expectedGlide.length, 0)?.toString().orEmpty()
                if (beforeGlide == expectedGlide) {
                    ic.deleteSurroundingText(expectedGlide.length, 0)
                }
            } else if (currentWord.isNotEmpty()) {
                ic.deleteSurroundingText(currentWord.length, 0)
            }
            ic.commitText("$textToCommit ", 1)
        }

        if (currentWord.isEmpty() && pendingGlide != null && glideTrajectory != null) {
            val firstCh = glideTrajectory.anchorKeys.firstOrNull()?.lowerKey?.firstOrNull()
            val lastCh = glideTrajectory.anchorKeys.lastOrNull()?.lowerKey?.firstOrNull()
            if (firstCh != null && lastCh != null) {
                suggestionCoordinator.recordGlideAlternativeSelection(
                    firstChar = firstCh,
                    lastChar = lastCh,
                    anchorCount = glideTrajectory.anchorKeys.size,
                    chosenWordLower = suggestion.lowercase(Locale.ROOT),
                )
            }
        }
        lastGlideTrajectory = null
        inputProcessor.clearGlideCommitState()

        suggestionCoordinator.recordEmojiUsage(textToCommit)
        suggestionCoordinator.recordCommittedWord(textToCommit)
        inputProcessor.clearAutoCorrectionState()

        suggestionCoordinator.updateSuggestions()
        updateSelectionActions()
        capsStateMachine.invalidateCache()
        updateCapsVisualsOnUiThread()
    }

    private fun handleSurfaceKeyPress(key: KeyHitbox) {
        val telemetryStartNs = System.nanoTime()
        val raw = key.rawKey
        val lower = key.lowerKey
        finalizeVoiceIfActive()
        if (lower != "backspace") {
            backspaceTapCount = 0
            lastBackspaceTapTimeMs = 0L
        }

        if (capsStateMachine.currentMode == InputMode.MEDIA) {
            when (lower) {
                "backspace" -> layoutManager.richMediaDrawerView?.backspaceSearchText()
                "enter", "abc" -> switchToLetters()
                "space" -> layoutManager.richMediaDrawerView?.appendSearchText(" ")
                "caps", "123", "{&=", "tab" -> Unit
                else -> layoutManager.richMediaDrawerView?.appendSearchText(raw.lowercase(Locale.ROOT))
            }
            layoutManager.keyboardSurfaceView?.let { soundHaptics.playKeyFeedback(it, raw) }
            return
        }

        if (key.role == KeyRole.EDIT_ACTION) {
            val action = InputProcessor.EditingAction.fromKeyLower(lower)
            if (action != null) {
                inputProcessor.performEditingAction(action) {
                    ClipboardRepository.clipboardItems.value.firstOrNull()?.content
                }
            }
            layoutManager.keyboardSurfaceView?.let { soundHaptics.playKeyFeedback(it, raw) }
            KeyboardTelemetryTracker.shared.recordKeyLatencyMs(
                latencyMs = (System.nanoTime() - telemetryStartNs) / 1_000_000.0,
                isPrivateSession = isPrivateMode || !areSuggestionsEnabled,
            )
            return
        }

        when (lower) {
            "backspace" -> handleBackspacePress()
            "enter" -> sendEnter()
            "caps" -> handleShiftPress()
            "123" -> switchToSymbols()
            "{&=" -> switchToSpecial()
            "abc" -> switchToLetters()
            "tab" -> commitText("\t")
            "space" -> commitKeyWithCaps(" ")
            else -> commitKeyWithCaps(raw)
        }
        layoutManager.keyboardSurfaceView?.let { soundHaptics.playKeyFeedback(it, raw) }
        KeyboardTelemetryTracker.shared.recordKeyLatencyMs(
            latencyMs = (System.nanoTime() - telemetryStartNs) / 1_000_000.0,
            isPrivateSession = isPrivateMode || !areSuggestionsEnabled,
        )
    }

    private fun handleSurfaceKeyLongPress(key: KeyHitbox): Boolean {
        return when (key.lowerKey) {
            "backspace" -> {
                touchController.startBackspaceRepeat()
                true
            }
            "space" -> {
                settingsDialogs.openKeyboardConfigDialog()
                true
            }
            "," -> {
                if (!themeManager.isVoiceInputEnabled) {
                    false
                } else {
                    voiceController.toggle()
                    true
                }
            }
            "caps" -> {
                setCapsMode(CapsMode.LOCK)
                true
            }
            "enter" -> {
                switchToMedia()
                true
            }
            else -> false
        }
    }

    private fun handleGlideCompleted(points: List<TrajectoryPoint>, grid: KeyboardHitboxGrid) {
        if (isPrivateMode || !themeManager.isGestureTypingEnabled) return
        val trajectory = suggestionCoordinator.decodeGlideTrajectory(points, grid, currentLayoutStyle)
        val top = trajectory.candidates.firstOrNull() ?: return
        lastGlideTrajectory = trajectory

        val shouldAutoCap = shouldAutoCapitalizeNextChar()
        val tempAutoCap = capsStateMachine.prepareForCommit(shouldAutoCap)
        val casedWord = if (capsStateMachine.effectiveCapsMode(shouldAutoCap) != CapsMode.OFF) {
            top.word.replaceFirstChar { it.uppercaseChar() }
        } else {
            top.word
        }
        val addSpace = themeManager.isAutoSpaceEnabled
        val committedText = if (addSpace) "$casedWord " else casedWord

        inputProcessor.commitText(committedText)
        inputProcessor.recordGlideCommit(casedWord, addSpace)
        suggestionCoordinator.learnFromCommittedText(committedText)
        capsStateMachine.onAfterCommit(tempAutoCap, shouldAutoCapitalizeNextChar())
        updateCapsVisualsOnUiThread()

        if (areSuggestionsEnabled && trajectory.candidates.size > 1) {
            val alternates = trajectory.candidates.drop(1).map { it.word }
            renderSuggestions(alternates, capitalizeFirst = false, rawCurrentWord = null)
        }
    }

    private fun handleGutterAction(action: GutterAction) {
        when (action) {
            GutterAction.FLIP_SIDE -> {
                val current = OneHandedMode.fromPref(runtimeSettings.oneHandedMode)
                val next = if (current == OneHandedMode.RIGHT) OneHandedMode.LEFT else OneHandedMode.RIGHT
                applyOneHandedModeChange(next)
            }
            GutterAction.EXPAND_FULL -> applyOneHandedModeChange(OneHandedMode.OFF)
            GutterAction.OPEN_EDITING -> {
                if (capsStateMachine.currentMode == InputMode.EDITING) {
                    switchToLetters()
                } else {
                    switchToEditing()
                }
            }
        }
    }

    private fun applyOneHandedModeChange(mode: OneHandedMode) {
        settingsRepo.prefs.edit().putString(
            KeyboardSettingsRepository.PREF_KEY_ONE_HANDED_MODE,
            mode.prefValue,
        ).apply()
        refreshRuntimeSettings()
        layoutManager.setInputMode(capsStateMachine.currentMode, effectiveCapsMode())
    }

    private fun handleBackspacePress() {
        finalizeVoiceIfActive()
        suggestionCoordinator.clearPendingRetroactiveCorrection()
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

        if (inputProcessor.hasPendingRevert(inputConnection)) {
            backspaceTapCount = 0
            lastBackspaceTapTimeMs = now
            deleteFromInputConnection()
            return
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
        finalizeVoiceIfActive()
        capsStateMachine.currentMode = InputMode.SYMBOLS
        updateInputModeOnly()
    }

    private fun switchToSpecial() {
        finalizeVoiceIfActive()
        capsStateMachine.currentMode = InputMode.SPECIAL
        updateInputModeOnly()
    }

    private fun switchToLetters() {
        finalizeVoiceIfActive()
        capsStateMachine.currentMode = InputMode.LETTERS
        updateInputModeOnly()
    }

    private fun switchToEditing() {
        finalizeVoiceIfActive()
        capsStateMachine.currentMode = InputMode.EDITING
        updateInputModeOnly()
    }

    private fun switchToMedia() {
        finalizeVoiceIfActive()
        capsStateMachine.currentMode = InputMode.MEDIA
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
        private const val MIN_EPOCH_TIMESTAMP_MS = 1_000_000_000_000L
        val defaultTopRowMap: Map<String, List<String>> = KeyboardLayoutConfig.defaultTopRowMap
        var topRowMap: Map<String, List<String>> = defaultTopRowMap
        private val uiHandler = Handler(Looper.getMainLooper())

        private val clipboardModuleLock = Any()
        private var lastClipboardModuleSignature: String = ""

        val defaultLayout: List<List<String>> = KeyboardLayoutConfig.defaultLayout

        fun setClipboardSuggestionsFromModule(items: List<ClipboardRepository.ClipboardEntry>) {
            val cleaned = buildList {
                val seen = HashSet<String>(minOf(items.size, ClipboardRepository.MAX_CLIPBOARD_ITEMS))
                for (item in items) {
                    val content = item.content.trim()
                    if (content.isEmpty()) continue
                    if (!seen.add(content)) continue
                    add(item.copy(content = content))
                    if (size >= ClipboardRepository.MAX_CLIPBOARD_ITEMS) break
                }
            }

            val shouldEmitShowEvent = synchronized(clipboardModuleLock) {
                val signature = cleaned.joinToString("|") { "${it.id ?: ""}:${it.content}" }
                val updated = ClipboardRepository.setClipboardItems(cleaned)
                val emit = cleaned.isNotEmpty() && (signature != lastClipboardModuleSignature || updated)
                lastClipboardModuleSignature = signature
                emit
            }

            if (shouldEmitShowEvent) {
                runCatching {
                    val params = Arguments.createMap().apply {
                        putString("type", "show")
                    }
                    BackgroundServiceModule.sendEvent("ClipboardEvent", params)
                }
            }
        }
    }
}
