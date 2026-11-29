package com.package.name.keyboard.ui

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.package.name.R
import com.package.name.keyboard.CustomKeyboard
import com.package.name.keyboard.contracts.KeyboardListenerProvider
import com.package.name.keyboard.models.KeyboardLayoutConfig
import com.package.name.keyboard.state.ClipboardRepository
import com.package.name.keyboard.state.KeyboardDimensions
import java.util.Locale

class KeyboardLayout(
    private val context: Context,
    private val themeManager: KeyboardThemeManager,
    private val listenerProvider: KeyboardListenerProvider,
    private val popupController: KeyboardPopupController,
) {
    var rootLayout: LinearLayout? = null
        private set
    var suggestionsContainer: LinearLayout? = null
        private set
    private var suggestionsButtonsContainer: LinearLayout? = null
    private var languageBadgeView: TextView? = null
    var selectionActionsContainer: LinearLayout? = null
        private set
    var clipboardContainer: LinearLayout? = null
        private set
    var clipboardScroll: HorizontalScrollView? = null
        private set
    var keyboardModesContainer: LinearLayout? = null
        private set
    var lettersKeyboardContainer: LinearLayout? = null
        private set
    var symbolsKeyboardContainer: LinearLayout? = null
        private set
    var specialKeyboardContainer: LinearLayout? = null
        private set

    val suggestionButtons: MutableList<Button?> = mutableListOf()
    val suggestionSlotValues: MutableList<String?> = mutableListOf()
    private var clipboardRenderSignature: String? = null
    private var copyActionButton: Button? = null
    private var cutActionButton: Button? = null

    data class KeyButtonRef(
        val raw: String,
        val lower: String,
        val button: Button,
    )

    val keyButtonRefs: MutableList<KeyButtonRef> = mutableListOf()
    val keyHintRefs: MutableMap<Button, TextView> = mutableMapOf()
    var capsButtonRef: Button? = null

    var dimensions: KeyboardDimensions = KeyboardDimensions()
        private set

    var keyWeightOverrides: Map<String, Float> = emptyMap()

    fun updateDimensions(newDimensions: KeyboardDimensions) {
        dimensions = newDimensions
        popupController.dimensions = newDimensions
    }

    fun updateKeyWeightOverrides(overrides: Map<String, Float>) {
        keyWeightOverrides = overrides
    }

    fun createRootLayout(): LinearLayout {
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            setBackgroundColor(themeManager.paletteBackgroundColor)
            setPadding(dimensions.px8, dimensions.px8, dimensions.px8, dimensions.px8)
        }
        rootLayout = layout
        return layout
    }

    fun rebuildLayout(
        lettersLayout: List<List<String>>,
        symbolsLayout: List<List<String>>,
        specialLayout: List<List<String>>,
        capsVisualMode: CustomKeyboard.CapsMode,
    ) {
        val root = rootLayout ?: return
        root.setBackgroundColor(themeManager.paletteBackgroundColor)
        root.setPadding(dimensions.px8, dimensions.px8, dimensions.px8, dimensions.px8)
        root.removeAllViews()

        val (scroll, container) = createClipboardContainer()
        clipboardScroll = scroll
        clipboardContainer = container
        clipboardRenderSignature = null
        root.addView(scroll)

        val barContainer = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        root.addView(barContainer)

        selectionActionsContainer = createSelectionActionsContainer()
        suggestionsContainer = createSuggestionsContainer()
        copyActionButton = null
        cutActionButton = null
        suggestionButtons.clear()
        suggestionSlotValues.clear()

        barContainer.addView(suggestionsContainer)
        barContainer.addView(selectionActionsContainer)

        keyboardModesContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        root.addView(keyboardModesContainer)

        lettersKeyboardContainer = createKeyboardContainer()
        symbolsKeyboardContainer = createKeyboardContainer()
        specialKeyboardContainer = createKeyboardContainer()

        keyboardModesContainer?.addView(lettersKeyboardContainer)
        keyboardModesContainer?.addView(symbolsKeyboardContainer)
        keyboardModesContainer?.addView(specialKeyboardContainer)

        updateKeyboardModeContainers(lettersLayout, symbolsLayout, specialLayout, capsVisualMode)
    }

    private fun createKeyboardContainer(): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            visibility = View.GONE
        }
    }

    fun updateKeyboardModeContainers(
        lettersLayout: List<List<String>>,
        symbolsLayout: List<List<String>>,
        specialLayout: List<List<String>>,
        capsVisualMode: CustomKeyboard.CapsMode,
    ) {
        val letters = lettersKeyboardContainer ?: return
        val symbols = symbolsKeyboardContainer ?: return
        val special = specialKeyboardContainer ?: return

        keyButtonRefs.clear()
        keyHintRefs.clear()
        capsButtonRef = null

        updateKeyboardContainer(letters, lettersLayout, capsVisualMode, true)
        updateKeyboardContainer(symbols, symbolsLayout, capsVisualMode, false)
        updateKeyboardContainer(special, specialLayout, capsVisualMode, false)
    }

    private fun updateKeyboardContainer(
        container: LinearLayout,
        layout: List<List<String>>,
        capsVisualMode: CustomKeyboard.CapsMode,
        trackCapsKeys: Boolean,
    ) {
        if (container.childCount != layout.size) {
            container.removeAllViews()
            buildKeyboardRows(container, layout, capsVisualMode, trackCapsKeys)
            return
        }

        for (i in layout.indices) {
            val rowLayout = container.getChildAt(i) as? LinearLayout
            val rowKeys = layout[i]

            if (rowLayout == null || rowLayout.childCount != rowKeys.size) {
                container.removeAllViews()
                buildKeyboardRows(container, layout, capsVisualMode, trackCapsKeys)
                return
            }

            for (j in rowKeys.indices) {
                val keyView = rowLayout.getChildAt(j)
                val keyLabel = rowKeys[j]
                val button = if (keyView is FrameLayout) {
                    keyView.getChildAt(0) as? Button
                } else {
                    keyView as? Button
                } ?: continue

                val oldTag = button.tag as? String
                val normalized = keyLabel.trim()
                val lower = normalized.lowercase(Locale.ROOT)
                val hints = CustomKeyboard.topRowMap[lower]

                if (!hints.isNullOrEmpty() && keyView !is FrameLayout) {
                    container.removeAllViews()
                    buildKeyboardRows(container, layout, capsVisualMode, trackCapsKeys)
                    return
                }

                if (keyView is FrameLayout && !hints.isNullOrEmpty()) {
                    val hintView = keyView.getChildAt(1) as? TextView
                    if (hintView != null) {
                        keyHintRefs[button] = hintView
                        styleHintView(hintView, hints)
                    }
                } else {
                    keyHintRefs.remove(button)
                }

                if (oldTag != normalized) {
                    val oldHints = CustomKeyboard.topRowMap[oldTag?.lowercase(Locale.ROOT)]
                    if (oldHints.isNullOrEmpty() != hints.isNullOrEmpty()) {
                        container.removeAllViews()
                        buildKeyboardRows(container, layout, capsVisualMode, trackCapsKeys)
                        return
                    }
                    updateKeyButton(button, normalized, lower, capsVisualMode)
                }

                if (trackCapsKeys) {
                    if (lower == "caps") {
                        capsButtonRef = button
                        applyCapsButtonStyle(button, capsVisualMode)
                    }
                    keyButtonRefs.add(KeyButtonRef(raw = normalized, lower = lower, button = button))
                }
            }
        }
    }

    private fun updateKeyButton(
        button: Button,
        normalized: String,
        lower: String,
        capsVisualMode: CustomKeyboard.CapsMode,
    ) {
        val displayText = resolveKeyDisplayText(normalized, lower, capsVisualMode)
        button.text = displayText
        button.tag = normalized
        themeManager.applyTypography(button, dimensions.keyTextSizePx)
        button.contentDescription = resolveKeyContentDescription(lower, displayText)

        button.setOnClickListener(listenerProvider.getKeyClickListener())
        button.setOnTouchListener(listenerProvider.getKeyTouchListener(normalized))
        button.setOnLongClickListener(listenerProvider.getKeyLongClickListener(normalized))
    }

    private fun buildKeyboardRows(
        host: LinearLayout,
        layout: List<List<String>>,
        capsVisualMode: CustomKeyboard.CapsMode,
        trackCapsKeys: Boolean,
    ) {
        val rowPadding = dimensions.px4
        layout.forEach { row ->
            val weights = row.map { keyWeight(it) }
            val rowLayout = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                setPadding(rowPadding, 0, rowPadding, 0)
            }

            row.forEachIndexed { index, keyLabel ->
                rowLayout.addView(
                    createKeyButton(
                        keyLabel,
                        weights[index],
                        capsVisualMode,
                        trackCapsKeys,
                    ),
                )
            }
            host.addView(rowLayout)
        }
    }

    private fun createSuggestionsContainer(): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dimensions.suggestionBarHeightPx,
            )
            visibility = View.GONE
            setPadding(dimensions.px4, dimensions.px4, dimensions.px4, dimensions.px8)

            languageBadgeView = TextView(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    setMargins(dimensions.px1, 0, dimensions.px1, dimensions.px1)
                }
                text = context.getString(R.string.language_badge_default)
                themeManager.applyTypography(this, dimensions.suggestionTextSizePx * 0.75f)
                setTextColor(themeManager.paletteTextColor)
                alpha = 0.75f
                visibility = View.VISIBLE
            }
            addView(languageBadgeView)

            suggestionsButtonsContainer = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                )
            }
            addView(suggestionsButtonsContainer)
        }
    }

    fun updateLanguageBadge(label: String) {
        val badge = languageBadgeView ?: return
        if (badge.text?.toString() != label) {
            badge.text = label
        }
        badge.visibility = View.VISIBLE
    }

    private fun getSuggestionsButtonsHost(): LinearLayout? {
        return suggestionsButtonsContainer ?: suggestionsContainer
    }

    private fun createSelectionActionsContainer(): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dimensions.selectionBarHeightPx,
            )
            visibility = View.GONE
            setPadding(dimensions.px4, dimensions.px6, dimensions.px4, dimensions.px4)
        }
    }

    private fun createClipboardContainer(): Pair<HorizontalScrollView, LinearLayout> {
        val inner = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            visibility = View.VISIBLE
            setPadding(dimensions.px4, dimensions.px4, dimensions.px4, dimensions.px6)
        }

        val scroll = HorizontalScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dimensions.clipboardBarHeightPx,
            )
            isFillViewport = false
            isHorizontalScrollBarEnabled = false
            addView(inner)
            visibility = View.GONE
        }

        return Pair(scroll, inner)
    }

    private fun createKeyButton(
        label: String,
        weight: Float,
        capsVisualMode: CustomKeyboard.CapsMode,
        trackCapsKeys: Boolean,
    ): View {
        val normalized = label.trim()
        val lower = normalized.lowercase(Locale.ROOT)
        val displayText = resolveKeyDisplayText(normalized, lower, capsVisualMode)

        val button = Button(context).apply {
            isAllCaps = false
            text = displayText
            contentDescription = resolveKeyContentDescription(lower, displayText)
            themeManager.applyTypography(this, dimensions.keyTextSizePx)
            minHeight = dimensions.keyMinHeightPx
            minWidth = dimensions.keyMinWidthPx
            setPadding(
                dimensions.keyPaddingHorizontalPx,
                dimensions.keyPaddingVerticalPx,
                dimensions.keyPaddingHorizontalPx,
                dimensions.keyPaddingVerticalPx,
            )
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            maxLines = 1
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            themeManager.applyButtonBackground(this, themeManager.paletteKeyBackgroundColor)
            setTextColor(themeManager.paletteTextColor)
            elevation = dimensions.keyElevationPx
            if (lower == "abc" || lower == "{&=") {
                minWidth = dimensions.keyMinWideWidthPx
                ellipsize = null
            }
            tag = normalized
            setOnClickListener(listenerProvider.getKeyClickListener())
            setOnTouchListener(listenerProvider.getKeyTouchListener(normalized))
            setOnLongClickListener(listenerProvider.getKeyLongClickListener(normalized))

            if (trackCapsKeys) {
                if (lower == "caps") {
                    capsButtonRef = this
                    applyCapsButtonStyle(this, capsVisualMode)
                }
                keyButtonRefs.add(KeyButtonRef(raw = normalized, lower = lower, button = this))
            }
        }

        val hints = CustomKeyboard.topRowMap[lower]
        if (hints.isNullOrEmpty()) {
            button.layoutParams = createLayoutParams(weight)
            return button
        }

        val container = FrameLayout(context).apply {
            layoutParams = createLayoutParams(weight)
            clipChildren = false
            clipToPadding = false
        }

        button.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )

        val hintView = TextView(context).apply {
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                setMargins(0, dimensions.px4 / 2, dimensions.px4, 0)
            }
        }
        styleHintView(hintView, hints)

        container.addView(button)
        container.addView(hintView)
        keyHintRefs[button] = hintView
        return container
    }

    private fun styleHintView(hintView: TextView, hints: List<String>) {
        hintView.text = hints.take(4).joinToString(" ")
        val safeHintFactor = dimensions.hintTextSizeFactor.coerceIn(0.2f, 1f)
        themeManager.applyTypography(hintView, dimensions.keyTextSizePx * safeHintFactor)
        hintView.setTextColor(themeManager.paletteTextColor)
        hintView.alpha = 0.6f
        hintView.elevation = dimensions.keyElevationPx + 1f
        hintView.translationZ = dimensions.keyElevationPx + 1f
        hintView.bringToFront()
    }

    private fun resolveKeyDisplayText(
        normalized: String,
        lower: String,
        capsVisualMode: CustomKeyboard.CapsMode,
    ): String {
        return when (lower) {
            "backspace" -> "⌫"
            "enter" -> "⏎"
            "caps" -> "⇧"
            "123" -> "123"
            "{&=" -> "{&="
            "abc" -> "ABC"
            "tab" -> "Tab"
            "space" -> context.getString(R.string.key_space)
            else -> displayLabel(normalized, capsVisualMode)
        }
    }

    private fun resolveKeyContentDescription(lower: String, displayText: String): String {
        return when (lower) {
            "backspace" -> context.getString(R.string.key_backspace)
            "enter" -> context.getString(R.string.key_enter)
            "caps" -> context.getString(R.string.key_caps)
            "tab" -> context.getString(R.string.key_tab)
            else -> displayText
        }
    }

    private fun createLayoutParams(weight: Float): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            0,
            dimensions.keyRowHeightPx,
            weight.coerceAtLeast(1f),
        ).apply {
            val m = dimensions.keyGapPx
            setMargins(m, m, m, m)
        }
    }

    fun keyWeight(label: String): Float {
        return KeyboardLayoutConfig.defaultKeyWeight(
            label.trim().lowercase(Locale.ROOT),
            keyWeightOverrides,
        )
    }

    fun displayLabel(value: String, mode: CustomKeyboard.CapsMode): String {
        return KeyboardLayoutConfig.displayLabel(value, mode)
    }

    fun applyCapsButtonStyle(button: Button, mode: CustomKeyboard.CapsMode) {
        val (background, textColor) = when (mode) {
            CustomKeyboard.CapsMode.OFF -> themeManager.paletteCapsNeutralColor to themeManager.paletteTextColor
            CustomKeyboard.CapsMode.SINGLE -> themeManager.paletteCapsMediumColor to themeManager.paletteTextColor
            CustomKeyboard.CapsMode.LOCK -> themeManager.paletteCapsStrongColor to themeManager.paletteCapsStrongTextColor
        }

        themeManager.applyButtonBackground(button, background)
        button.setTextColor(textColor)
    }

    fun ensureSuggestionButtons(maxSuggestions: Int) {
        val container = getSuggestionsButtonsHost() ?: return

        val canReuse =
            suggestionButtons.size == maxSuggestions &&
                container.childCount == maxSuggestions &&
                suggestionButtons.none { it == null }

        if (canReuse) {
            suggestionSlotValues.clear()
            for (i in 0 until maxSuggestions) {
                val btn = suggestionButtons[i] ?: continue
                configureSuggestionButton(btn, i)
                suggestionSlotValues.add(null)
            }
            return
        }

        container.removeAllViews()
        suggestionButtons.clear()
        suggestionSlotValues.clear()

        for (i in 0 until maxSuggestions) {
            val btn = Button(context)
            configureSuggestionButton(btn, i)
            suggestionButtons.add(btn)
            suggestionSlotValues.add(null)
            container.addView(btn)
        }
    }

    private fun configureSuggestionButton(btn: Button, index: Int) {
        val existingParams = btn.layoutParams as? LinearLayout.LayoutParams
        val margin = dimensions.px1
        if (existingParams == null || existingParams.height != dimensions.keyMinHeightPx || existingParams.leftMargin != margin) {
            btn.layoutParams = LinearLayout.LayoutParams(
                0,
                dimensions.keyMinHeightPx,
                1f,
            ).apply {
                setMargins(margin, margin, margin, margin)
            }
        }
        btn.isAllCaps = false
        btn.text = ""
        btn.minHeight = dimensions.keyMinHeightPx
        btn.tag = index
        btn.visibility = View.INVISIBLE
        themeManager.applyTypography(btn, dimensions.suggestionTextSizePx)
        themeManager.applyButtonBackground(btn, themeManager.paletteKeyBackgroundColor)
        btn.setTextColor(themeManager.paletteTextColor)
        btn.setOnClickListener(listenerProvider.getSuggestionClickListener())
        btn.setOnLongClickListener(listenerProvider.getSuggestionLongClickListener(index))
    }

    fun updateSelectionActions(
        selectedText: CharSequence?,
        areSuggestionsEnabled: Boolean,
        copyLabel: String,
        cutLabel: String,
    ) {
        val container = selectionActionsContainer ?: return
        val suggestions = suggestionsContainer

        if (selectedText.isNullOrEmpty()) {
            container.visibility = View.GONE
            if (areSuggestionsEnabled && suggestionButtons.any { it?.visibility == View.VISIBLE }) {
                suggestions?.visibility = View.VISIBLE
            }
            return
        }

        container.visibility = View.VISIBLE
        suggestions?.visibility = View.INVISIBLE
        val copyButton = copyActionButton ?: createSelectionActionButton().also { copyActionButton = it }
        val cutButton = cutActionButton ?: createSelectionActionButton().also { cutActionButton = it }

        if (copyButton.parent !== container || cutButton.parent !== container) {
            container.removeAllViews()
            container.addView(copyButton)
            container.addView(cutButton)
        }

        copyButton.text = copyLabel
        cutButton.text = cutLabel
        copyButton.setOnClickListener(listenerProvider.getCopyClickListener())
        cutButton.setOnClickListener(listenerProvider.getCutClickListener())

        styleSelectionActionButton(copyButton)
        styleSelectionActionButton(cutButton)
    }

    private fun createSelectionActionButton(): Button {
        return Button(context).apply {
            isAllCaps = false
            minHeight = dimensions.keyMinHeightPx
        }
    }

    private fun styleSelectionActionButton(button: Button) {
        val existingParams = button.layoutParams as? LinearLayout.LayoutParams
        val margin = dimensions.px1
        if (existingParams == null || existingParams.height != dimensions.keyMinHeightPx || existingParams.leftMargin != margin) {
            button.layoutParams = LinearLayout.LayoutParams(
                0,
                dimensions.keyMinHeightPx,
                1f,
            ).apply {
                setMargins(margin, margin, margin, margin)
            }
        }
        button.minHeight = dimensions.keyMinHeightPx
        themeManager.applyTypography(button, dimensions.selectionTextSizePx)
        themeManager.applyButtonBackground(button, themeManager.paletteKeyBackgroundColor)
        button.setTextColor(themeManager.paletteTextColor)
    }

    fun renderClipboardSuggestions(items: List<ClipboardRepository.ClipboardEntry>) {
        val container = clipboardContainer ?: return
        val signature = buildClipboardRenderSignature(items)

        if (signature == clipboardRenderSignature && container.childCount == items.size) {
            clipboardScroll?.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
            return
        }
        clipboardRenderSignature = signature

        container.removeAllViews()

        if (items.isEmpty()) {
            clipboardScroll?.visibility = View.GONE
            return
        }

        clipboardScroll?.visibility = View.VISIBLE

        items.forEach { item ->
            val label = if (item.content.length > 10) item.content.take(10) + "..." else item.content
            val button = Button(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    dimensions.keyMinHeightPx,
                ).apply {
                    val margin = dimensions.px1
                    setMargins(margin, margin, margin, margin)
                }
                isAllCaps = false
                text = label
                themeManager.applyTypography(this, dimensions.clipboardTextSizePx)
                minHeight = dimensions.keyMinHeightPx
                minWidth = dimensions.keyMinWideWidthPx
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                maxLines = 1
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                themeManager.applyButtonBackground(this, themeManager.paletteKeyBackgroundColor)
                setTextColor(themeManager.paletteTextColor)
                setOnClickListener(listenerProvider.getClipboardItemClickListener(item))
                setOnLongClickListener(listenerProvider.getClipboardItemLongClickListener(item))
            }
            container.addView(button)
        }
    }

    private fun buildClipboardRenderSignature(items: List<ClipboardRepository.ClipboardEntry>): String {
        if (items.isEmpty()) return ""
        return buildString(items.size * 16) {
            for (item in items) {
                append(item.id ?: "").append('|').append(item.content).append(';')
            }
        }
    }

    fun applyPaletteToCurrentViews(capsMode: CustomKeyboard.CapsMode) {
        rootLayout?.setBackgroundColor(themeManager.paletteBackgroundColor)

        keyButtonRefs.forEach { ref ->
            if (ref.lower == "caps") {
                applyCapsButtonStyle(ref.button, capsMode)
            } else {
                themeManager.applyButtonBackground(ref.button, themeManager.paletteKeyBackgroundColor)
                ref.button.setTextColor(themeManager.paletteTextColor)
            }
            themeManager.applyTypography(ref.button, dimensions.keyTextSizePx)
            ref.button.elevation = dimensions.keyElevationPx

            val hintView = keyHintRefs[ref.button]
            if (hintView != null) {
                val hints = CustomKeyboard.topRowMap[ref.lower].orEmpty()
                hintView.visibility = if (hints.isEmpty()) View.GONE else View.VISIBLE
                styleHintView(hintView, hints)
            }
        }

        suggestionButtons.forEach { btn ->
            if (btn != null) {
                themeManager.applyButtonBackground(btn, themeManager.paletteKeyBackgroundColor)
                btn.setTextColor(themeManager.paletteTextColor)
                themeManager.applyTypography(btn, dimensions.suggestionTextSizePx)
            }
        }

        languageBadgeView?.let { badge ->
            themeManager.applyTypography(badge, dimensions.suggestionTextSizePx * 0.75f)
            badge.setTextColor(themeManager.paletteTextColor)
            badge.alpha = 0.75f
        }

        selectionActionsContainer?.let { selectionContainer ->
            for (i in 0 until selectionContainer.childCount) {
                val child = selectionContainer.getChildAt(i) as? Button ?: continue
                themeManager.applyButtonBackground(child, themeManager.paletteKeyBackgroundColor)
                child.setTextColor(themeManager.paletteTextColor)
                themeManager.applyTypography(child, dimensions.selectionTextSizePx)
            }
        }

        clipboardContainer?.let { clipContainer ->
            for (i in 0 until clipContainer.childCount) {
                val child = clipContainer.getChildAt(i) as? Button ?: continue
                themeManager.applyButtonBackground(child, themeManager.paletteKeyBackgroundColor)
                child.setTextColor(themeManager.paletteTextColor)
                themeManager.applyTypography(child, dimensions.clipboardTextSizePx)
            }
        }
    }

    fun updateCapsVisuals(mode: CustomKeyboard.CapsMode) {
        if (lettersKeyboardContainer?.visibility != View.VISIBLE) {
            return
        }
        capsButtonRef?.let { applyCapsButtonStyle(it, mode) }

        keyButtonRefs.forEach { ref ->
            val raw = ref.raw
            if (raw.length == 1 && raw[0].isLetter()) {
                val nextText = displayLabel(raw, mode)
                if (ref.button.text?.toString() != nextText) {
                    ref.button.text = nextText
                }
            }
        }
    }

    fun updateHintPressedState(keyView: View, isPressed: Boolean) {
        val button = keyView as? Button ?: return
        val hintView = keyHintRefs[button] ?: return
        hintView.alpha = if (isPressed) 0.45f else 0.6f
        hintView.visibility = View.VISIBLE
        hintView.translationZ = dimensions.keyElevationPx + 1f
        hintView.bringToFront()
    }

    fun showKeyPreview(key: View, label: String) = popupController.showKeyPreview(key, label)
    fun dismissKeyPreview() = popupController.dismissKeyPreview()
    fun showAccentPopup(key: View, accents: List<String>, capsMode: CustomKeyboard.CapsMode) =
        popupController.showAccentPopup(key, accents, capsMode)
    fun dismissAccentPopup() = popupController.dismissAccentPopup()
    fun handleAccentSelection(event: MotionEvent) = popupController.handleAccentSelection(event)
    fun commitAccentSelection() = popupController.commitAccentSelection()
    fun releasePopups() = popupController.release()
}
