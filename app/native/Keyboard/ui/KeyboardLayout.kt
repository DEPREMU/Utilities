package com.package.name.keyboard.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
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
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.package.name.R
import com.package.name.keyboard.CustomKeyboard
import com.package.name.keyboard.contracts.KeyboardListenerProvider
import com.package.name.keyboard.models.GutterAction
import com.package.name.keyboard.models.KeyHitbox
import com.package.name.keyboard.models.KeyboardHitboxGrid
import com.package.name.keyboard.models.KeyboardLayoutConfig
import com.package.name.keyboard.models.OneHandedMode
import com.package.name.keyboard.models.SplitMode
import com.package.name.keyboard.models.TrajectoryPoint
import com.package.name.keyboard.state.ClipboardRepository
import com.package.name.keyboard.state.KeyboardDimensions
import java.util.Locale
import kotlin.math.roundToInt

class KeyboardLayout(
    private val context: Context,
    private val themeManager: KeyboardThemeManager,
    private val listenerProvider: KeyboardListenerProvider,
    private val popupController: KeyboardPopupController,
) {
    var floatingHostLayout: FrameLayout? = null
        private set
    var floatingDragHandle: TextView? = null
        private set
    var rootLayout: LinearLayout? = null
        private set
    var suggestionsContainer: LinearLayout? = null
        private set
    private var suggestionsButtonsContainer: LinearLayout? = null
    private var languageBadgeView: TextView? = null
    var selectionActionsContainer: LinearLayout? = null
        private set
    var autofillChipsScroll: HorizontalScrollView? = null
        private set
    private var autofillChipsContainer: LinearLayout? = null
    var voiceStatusContainer: LinearLayout? = null
        private set
    private var voiceStatusText: TextView? = null
    var voiceRetryButton: Button? = null
        private set
    var voiceStopButton: Button? = null
        private set
    var clipboardContainer: LinearLayout? = null
        private set
    var clipboardScroll: HorizontalScrollView? = null
        private set
    var keyboardModesContainer: LinearLayout? = null
        private set
    internal var keyboardSurfaceView: KeyboardSurfaceView? = null
        private set
    internal var richMediaDrawerView: RichMediaDrawerView? = null
        private set

    val suggestionButtons: MutableList<Button?> = mutableListOf()
    val suggestionSlotValues: MutableList<String?> = mutableListOf()
    private var clipboardRenderSignature: String? = null
    private var copyActionButton: Button? = null
    private var cutActionButton: Button? = null

    var dimensions: KeyboardDimensions = KeyboardDimensions()
        private set

    var keyWeightOverrides: Map<String, Float> = emptyMap()
    internal var surfaceTouchHandler: ((View, MotionEvent, KeyboardHitboxGrid) -> Boolean)? = null
    internal var surfaceStylusTouchHandler: ((MotionEvent, KeyboardHitboxGrid) -> Boolean)? = null
    internal var surfaceAccessibilityKeyClick: ((KeyHitbox) -> Unit)? = null
    internal var surfaceAccessibilityKeyLongPress: ((KeyHitbox) -> Boolean)? = null
    internal var surfaceAccessibilityGutterClick: ((GutterAction) -> Unit)? = null
    internal var onFloatingBoundsChanged: (() -> Unit)? = null
    internal var onVoiceRetryClick: (() -> Unit)? = null
    internal var onVoiceStopClick: (() -> Unit)? = null
    internal var floatingController: KeyboardFloatingController? = null
    private var floatingLayoutChangeListener: View.OnLayoutChangeListener? = null
    private var floatingHostLayoutChangeListener: View.OnLayoutChangeListener? = null

    internal data class FloatingViewportMetrics(
        val widthPx: Int,
        val heightPx: Int,
        val safeTopPx: Int,
    )

    private var lettersLayoutRows: List<List<String>> = KeyboardLayoutConfig.defaultLayout
    private var symbolsLayoutRows: List<List<String>> = KeyboardLayoutConfig.symbolsLayout
    private var specialLayoutRows: List<List<String>> = KeyboardLayoutConfig.specialLayout
    private var currentInputMode: CustomKeyboard.InputMode = CustomKeyboard.InputMode.LETTERS
    private var currentCapsMode: CustomKeyboard.CapsMode = CustomKeyboard.CapsMode.OFF
    private var showNumberRow: Boolean = false
    private var oneHandedMode: OneHandedMode = OneHandedMode.OFF
    private var oneHandedWidthFactor: Float = 0.82f
    private var splitMode: SplitMode = SplitMode.AUTO
    private var splitGapDp: Int = 88
    private var floatingModeEnabled: Boolean = false
    private var floatingOpacity: Float = 0.95f

    fun updateDimensions(newDimensions: KeyboardDimensions) {
        dimensions = newDimensions
        popupController.dimensions = newDimensions
    }

    fun updateKeyWeightOverrides(overrides: Map<String, Float>) {
        keyWeightOverrides = overrides
    }

    fun createRootLayout(): ViewGroup {
        val host = FrameLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            clipChildren = false
            clipToPadding = false
        }
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            setBackgroundColor(themeManager.paletteBackgroundColor)
            setPadding(dimensions.px8, dimensions.px8, dimensions.px8, dimensions.px8)
        }
        host.addView(layout)
        ViewCompat.setOnApplyWindowInsetsListener(host) { view, insets ->
            if (floatingModeEnabled) {
                view.post {
                    if (floatingModeEnabled) {
                        applyFloatingContainerLayout()
                        onFloatingBoundsChanged?.invoke()
                    }
                }
            }
            insets
        }
        floatingHostLayout = host
        rootLayout = layout
        return host
    }

    internal fun rebuildLayout(
        lettersLayout: List<List<String>>,
        symbolsLayout: List<List<String>>,
        specialLayout: List<List<String>>,
        capsVisualMode: CustomKeyboard.CapsMode,
        showNumberRow: Boolean = this.showNumberRow,
        oneHandedMode: OneHandedMode = this.oneHandedMode,
        oneHandedWidthFactor: Float = this.oneHandedWidthFactor,
    ) {
        val root = rootLayout ?: return
        root.setBackgroundColor(themeManager.paletteBackgroundColor)
        root.setPadding(dimensions.px8, dimensions.px8, dimensions.px8, dimensions.px8)
        root.removeAllViews()

        val dragHandle = createFloatingDragHandle()
        floatingDragHandle = dragHandle
        root.addView(dragHandle)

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

        val (autofillScroll, autofillInner) = createAutofillChipsContainer()
        autofillChipsScroll = autofillScroll
        autofillChipsContainer = autofillInner
        voiceStatusContainer = createVoiceStatusContainer()
        selectionActionsContainer = createSelectionActionsContainer()
        suggestionsContainer = createSuggestionsContainer()
        copyActionButton = null
        cutActionButton = null
        suggestionButtons.clear()
        suggestionSlotValues.clear()

        barContainer.addView(suggestionsContainer)
        barContainer.addView(autofillScroll)
        barContainer.addView(voiceStatusContainer)
        barContainer.addView(selectionActionsContainer)

        val surface = KeyboardSurfaceView(context, themeManager).apply {
            isVoiceInputEnabled = { themeManager.isVoiceInputEnabled }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            onSurfaceTouchListener = { event, grid ->
                surfaceTouchHandler?.invoke(this, event, grid) ?: false
            }
            onStylusTouchListener = { event, grid ->
                surfaceStylusTouchHandler?.invoke(event, grid) ?: false
            }
            onSurfaceSizeChangedListener = { w, h ->
                refreshSurfaceGrid(w, h)
                if (floatingModeEnabled) {
                    post { applyFloatingContainerLayout() }
                }
            }
            onAccessibilityKeyClick = { key ->
                surfaceAccessibilityKeyClick?.invoke(key)
            }
            onAccessibilityKeyLongPress = { key ->
                surfaceAccessibilityKeyLongPress?.invoke(key) ?: false
            }
            onAccessibilityGutterClick = { gutter ->
                surfaceAccessibilityGutterClick?.invoke(gutter.action)
            }
        }
        keyboardSurfaceView = surface

        keyboardModesContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            addView(surface)
        }
        root.addView(keyboardModesContainer)

        updateKeyboardModeContainers(
            lettersLayout = lettersLayout,
            symbolsLayout = symbolsLayout,
            specialLayout = specialLayout,
            capsVisualMode = capsVisualMode,
            showNumberRow = showNumberRow,
            oneHandedMode = oneHandedMode,
            oneHandedWidthFactor = oneHandedWidthFactor,
        )
        applyFloatingContainerLayout()
    }

    internal fun updateKeyboardModeContainers(
        lettersLayout: List<List<String>>,
        symbolsLayout: List<List<String>>,
        specialLayout: List<List<String>>,
        capsVisualMode: CustomKeyboard.CapsMode,
        showNumberRow: Boolean = this.showNumberRow,
        oneHandedMode: OneHandedMode = this.oneHandedMode,
        oneHandedWidthFactor: Float = this.oneHandedWidthFactor,
    ) {
        lettersLayoutRows = lettersLayout
        symbolsLayoutRows = symbolsLayout
        specialLayoutRows = specialLayout
        currentCapsMode = capsVisualMode
        this.showNumberRow = showNumberRow
        this.oneHandedMode = oneHandedMode
        this.oneHandedWidthFactor = oneHandedWidthFactor
        refreshSurfaceMetricsAndGrid()
    }

    internal fun attachRichMediaDrawer(drawer: RichMediaDrawerView) {
        richMediaDrawerView = drawer
        if (currentInputMode == CustomKeyboard.InputMode.MEDIA) {
            showMediaDrawerWithKeyboard(drawer)
        }
    }

    fun setInputMode(mode: CustomKeyboard.InputMode, capsVisualMode: CustomKeyboard.CapsMode) {
        currentInputMode = mode
        currentCapsMode = capsVisualMode
        if (mode == CustomKeyboard.InputMode.MEDIA) {
            val drawer = richMediaDrawerView
            if (drawer != null) {
                drawer.refresh()
                showMediaDrawerWithKeyboard(drawer)
            }
            refreshSurfaceMetricsAndGrid()
            return
        }
        keyboardSurfaceView?.let { swapModesChild(it) }
        refreshSurfaceMetricsAndGrid()
    }

    private fun showMediaDrawerWithKeyboard(drawer: RichMediaDrawerView) {
        val container = keyboardModesContainer ?: return
        val surface = keyboardSurfaceView
        val alreadyMounted =
            container.childCount == (if (surface != null) 2 else 1) &&
                container.getChildAt(0) === drawer &&
                (surface == null || container.getChildAt(1) === surface)
        if (!alreadyMounted) {
            container.removeAllViews()
            drawer.visibility = View.VISIBLE
            container.addView(drawer)
            if (surface != null) {
                surface.visibility = View.VISIBLE
                container.addView(surface)
            }
        } else {
            drawer.visibility = View.VISIBLE
            surface?.visibility = View.VISIBLE
        }
    }

    private fun swapModesChild(targetChild: View) {
        val container = keyboardModesContainer ?: return
        if (container.childCount == 1 && container.getChildAt(0) === targetChild) {
            targetChild.visibility = View.VISIBLE
            return
        }
        container.removeAllViews()
        targetChild.visibility = View.VISIBLE
        container.addView(targetChild)
    }

    internal fun updateErgonomicSettings(
        showNumberRow: Boolean,
        oneHandedMode: OneHandedMode,
        oneHandedWidthFactor: Float,
        splitMode: SplitMode = this.splitMode,
        splitGapDp: Int = this.splitGapDp,
        floatingModeEnabled: Boolean = this.floatingModeEnabled,
        floatingOpacity: Float = this.floatingOpacity,
    ) {
        val layoutChanged = this.showNumberRow != showNumberRow ||
            this.oneHandedMode != oneHandedMode ||
            this.oneHandedWidthFactor != oneHandedWidthFactor ||
            this.splitMode != splitMode ||
            this.splitGapDp != splitGapDp
        val floatingChanged = this.floatingModeEnabled != floatingModeEnabled ||
            this.floatingOpacity != floatingOpacity
        if (!layoutChanged && !floatingChanged) {
            return
        }
        this.showNumberRow = showNumberRow
        this.oneHandedMode = oneHandedMode
        this.oneHandedWidthFactor = oneHandedWidthFactor
        this.splitMode = splitMode
        this.splitGapDp = splitGapDp.coerceIn(40, 160)
        this.floatingModeEnabled = floatingModeEnabled
        this.floatingOpacity = floatingOpacity.coerceIn(
            KeyboardFloatingController.MIN_OPACITY,
            KeyboardFloatingController.MAX_OPACITY,
        )
        if (floatingChanged) {
            applyFloatingContainerLayout()
        }
        if (layoutChanged) {
            refreshSurfaceMetricsAndGrid()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createFloatingDragHandle(): TextView {
        var lastRawX = 0f
        var lastRawY = 0f
        var activePointerId = MotionEvent.INVALID_POINTER_ID
        val screenLoc = IntArray(2)
        return TextView(context).apply {
            text = "⋯"
            gravity = Gravity.CENTER
            setTextColor(themeManager.paletteTextColor)
            contentDescription = context.getString(R.string.a11y_floating_drag_handle)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (22 * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(24),
            ).apply {
                bottomMargin = dimensions.px4
            }
            visibility = if (floatingModeEnabled) View.VISIBLE else View.GONE
            setOnTouchListener { view, event ->
                val fc = floatingController ?: return@setOnTouchListener false
                fun pointerScreenCoords(pointerIndex: Int): Pair<Float, Float> {
                    val deltaX = event.rawX - event.getX(0)
                    val deltaY = event.rawY - event.getY(0)
                    val offsetX = if (deltaX != 0f) {
                        deltaX
                    } else {
                        view.getLocationOnScreen(screenLoc)
                        screenLoc[0].toFloat()
                    }
                    val offsetY = if (deltaY != 0f) {
                        deltaY
                    } else {
                        view.getLocationOnScreen(screenLoc)
                        screenLoc[1].toFloat()
                    }
                    return (event.getX(pointerIndex) + offsetX) to (event.getY(pointerIndex) + offsetY)
                }

                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                        val idx = event.actionIndex
                        activePointerId = event.getPointerId(idx)
                        val (sx, sy) = pointerScreenCoords(idx)
                        lastRawX = sx
                        lastRawY = sy
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val idx = if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                            event.findPointerIndex(activePointerId)
                        } else {
                            0
                        }
                        if (idx < 0) return@setOnTouchListener false
                        val (sx, sy) = pointerScreenCoords(idx)
                        val dx = sx - lastRawX
                        val dy = sy - lastRawY
                        lastRawX = sx
                        lastRawY = sy
                        val rect = fc.onDragDelta(dx, dy)
                        applyFloatingRectToRoot(rect)
                        onFloatingBoundsChanged?.invoke()
                        true
                    }
                    MotionEvent.ACTION_POINTER_UP -> {
                        val upId = event.getPointerId(event.actionIndex)
                        if (upId != activePointerId) return@setOnTouchListener true
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                        view.parent?.requestDisallowInterceptTouchEvent(false)
                        val snapped = fc.onDragFinished()
                        applyFloatingRectToRoot(snapped)
                        keyboardSurfaceView?.notifySurfaceGeometryMoved()
                        onFloatingBoundsChanged?.invoke()
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                        view.parent?.requestDisallowInterceptTouchEvent(false)
                        val snapped = fc.onDragFinished()
                        applyFloatingRectToRoot(snapped)
                        keyboardSurfaceView?.notifySurfaceGeometryMoved()
                        onFloatingBoundsChanged?.invoke()
                        true
                    }
                    else -> false
                }
            }
        }
    }

    internal fun resolveFloatingViewportMetrics(): FloatingViewportMetrics {
        val displayW = context.resources.displayMetrics.widthPixels.coerceAtLeast(320)
        val displayH = context.resources.displayMetrics.heightPixels.coerceAtLeast(480)
        val host = floatingHostLayout
        val hostW = host?.width?.takeIf { it > 0 } ?: displayW
        val hostH = host?.height?.takeIf { it > 0 } ?: displayH
        val rootInsets = host?.let { ViewCompat.getRootWindowInsets(it) }
        val sysInsets = rootInsets?.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
        )
        val topInset = sysInsets?.top?.coerceAtLeast(0) ?: 0
        val bottomInset = sysInsets?.bottom?.coerceAtLeast(0) ?: 0
        val hostLoc = IntArray(2)
        host?.getLocationInWindow(hostLoc)
        val safeTop = (topInset - hostLoc[1]).coerceIn(0, (hostH - 1).coerceAtLeast(0))
        val usableHeight = (hostH - bottomInset).coerceAtLeast(safeTop + 1)
        return FloatingViewportMetrics(
            widthPx = hostW.coerceAtLeast(1),
            heightPx = usableHeight,
            safeTopPx = safeTop,
        )
    }

    internal fun applyFloatingContainerLayout() {
        val root = rootLayout ?: return
        val host = floatingHostLayout
        floatingDragHandle?.visibility = if (floatingModeEnabled) View.VISIBLE else View.GONE
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)

        if (!floatingModeEnabled) {
            floatingLayoutChangeListener?.let { root.removeOnLayoutChangeListener(it) }
            if (host != null) {
                floatingHostLayoutChangeListener?.let { host.removeOnLayoutChangeListener(it) }
            }
            root.alpha = 1f
            root.elevation = 0f
            root.background = null
            root.setBackgroundColor(themeManager.paletteBackgroundColor)
            val existingLp = root.layoutParams
            val lp = (existingLp as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            if (existingLp !== lp ||
                lp.width != ViewGroup.LayoutParams.MATCH_PARENT ||
                lp.leftMargin != 0 ||
                lp.topMargin != 0
            ) {
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT
                lp.leftMargin = 0
                lp.topMargin = 0
                root.layoutParams = lp
            }
            updateHostLayoutHeight(host, ViewGroup.LayoutParams.WRAP_CONTENT)
            return
        }

        val viewport = resolveFloatingViewportMetrics()
        val displayW = viewport.widthPx
        val displayH = viewport.heightPx
        val safeTopPx = viewport.safeTopPx
        val cardWidthPx = minOf((displayW * 0.88f).roundToInt(), (360f * density).roundToInt())
            .coerceIn(1, displayW)
        val estimatedHeightPx = root.measuredHeight.takeIf { it > 0 }
            ?: (computeDefaultSurfaceHeight(resolveActiveRows().size) + dimensions.suggestionBarHeightPx + (40f * density).roundToInt())

        root.alpha = floatingOpacity
        root.elevation = (8f * density)
        root.background = GradientDrawable().apply {
            setColor(themeManager.paletteBackgroundColor)
            cornerRadius = themeManager.cornerRadiusPx.toFloat().coerceAtLeast(12f * density)
            setStroke((1f * density).roundToInt().coerceAtLeast(1), themeManager.paletteAccentColor)
        }

        updateHostLayoutHeight(host, ViewGroup.LayoutParams.MATCH_PARENT)

        if (host != null) {
            val hostListener = floatingHostLayoutChangeListener ?: View.OnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
                if (!floatingModeEnabled) return@OnLayoutChangeListener
                val widthChanged = (r - l) != (oldR - oldL)
                val heightChanged = (b - t) != (oldB - oldT)
                if (!widthChanged && !heightChanged) return@OnLayoutChangeListener
                host.post {
                    if (!floatingModeEnabled) return@post
                    applyFloatingContainerLayout()
                    onFloatingBoundsChanged?.invoke()
                }
            }.also { floatingHostLayoutChangeListener = it }
            host.removeOnLayoutChangeListener(hostListener)
            host.addOnLayoutChangeListener(hostListener)
        }

        val listener = floatingLayoutChangeListener ?: View.OnLayoutChangeListener { view, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (!floatingModeEnabled) return@OnLayoutChangeListener
            val newHeight = (bottom - top).coerceAtLeast(0)
            val oldHeight = (oldBottom - oldTop).coerceAtLeast(0)
            if (newHeight <= 0) return@OnLayoutChangeListener
            val fc = floatingController ?: return@OnLayoutChangeListener
            val currentRect = fc.getTouchableRegionRect()
            if (newHeight != oldHeight || currentRect == null || currentRect.height() != newHeight) {
                val currViewport = resolveFloatingViewportMetrics()
                val currDensity = context.resources.displayMetrics.density.coerceAtLeast(1f)
                val resolvedCardW = view.width.takeIf { it > 0 }
                    ?: currentRect?.width()
                    ?: minOf((currViewport.widthPx * 0.88f).roundToInt(), (360f * currDensity).roundToInt())
                        .coerceIn(1, currViewport.widthPx)
                val updatedRect = fc.updateViewportAndCardSize(
                    displayWidthPx = currViewport.widthPx,
                    displayHeightPx = currViewport.heightPx,
                    safeTopPx = currViewport.safeTopPx,
                    cardWidthPx = resolvedCardW,
                    cardHeightPx = newHeight,
                )
                view.post {
                    if (!floatingModeEnabled) return@post
                    applyFloatingRectToRoot(updatedRect)
                    floatingHostLayout?.requestLayout()
                    onFloatingBoundsChanged?.invoke()
                }
            }
        }.also { floatingLayoutChangeListener = it }
        root.removeOnLayoutChangeListener(listener)
        root.addOnLayoutChangeListener(listener)

        val fc = floatingController
        if (fc != null) {
            val rect = fc.updateViewportAndCardSize(
                displayWidthPx = displayW,
                displayHeightPx = displayH,
                safeTopPx = safeTopPx,
                cardWidthPx = cardWidthPx,
                cardHeightPx = estimatedHeightPx,
            )
            applyFloatingRectToRoot(rect)
        } else {
            val existingLp = root.layoutParams
            val lp = (existingLp as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(
                cardWidthPx,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            if (existingLp !== lp || lp.width != cardWidthPx) {
                lp.width = cardWidthPx
                root.layoutParams = lp
            }
        }
    }

    private fun updateHostLayoutHeight(host: ViewGroup?, targetHeight: Int) {
        if (host == null) return
        val existing = host.layoutParams
        if (existing is ViewGroup.MarginLayoutParams) {
            if (existing.width != ViewGroup.LayoutParams.MATCH_PARENT || existing.height != targetHeight) {
                existing.width = ViewGroup.LayoutParams.MATCH_PARENT
                existing.height = targetHeight
                host.layoutParams = existing
            }
        } else {
            host.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                targetHeight,
            )
        }
    }

    private fun applyFloatingRectToRoot(rect: Rect) {
        val root = rootLayout ?: return
        val existingLp = root.layoutParams
        val lp = (existingLp as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(
            rect.width(),
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        val changed = existingLp !== lp ||
            lp.width != rect.width() ||
            lp.leftMargin != rect.left ||
            lp.topMargin != rect.top
        if (changed) {
            lp.width = rect.width()
            lp.leftMargin = rect.left
            lp.topMargin = rect.top
            root.layoutParams = lp
            keyboardSurfaceView?.notifySurfaceGeometryMoved()
        }
    }

    internal fun currentHitboxGrid(): KeyboardHitboxGrid? = keyboardSurfaceView?.currentGrid

    private fun resolveActiveRows(): List<List<String>> {
        return when (currentInputMode) {
            CustomKeyboard.InputMode.LETTERS -> KeyboardLayoutConfig.withOptionalNumberRow(lettersLayoutRows, showNumberRow)
            CustomKeyboard.InputMode.SYMBOLS -> KeyboardLayoutConfig.withOptionalNumberRow(symbolsLayoutRows, showNumberRow)
            CustomKeyboard.InputMode.SPECIAL -> specialLayoutRows
            CustomKeyboard.InputMode.EDITING -> KeyboardLayoutConfig.editingLayout
            CustomKeyboard.InputMode.MEDIA -> KeyboardLayoutConfig.withOptionalNumberRow(lettersLayoutRows, showNumberRow)
        }
    }

    private fun refreshSurfaceMetricsAndGrid() {
        val surface = keyboardSurfaceView ?: return
        val rows = resolveActiveRows()
        surface.updateMetrics(dimensions, rows.size)
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val displayW = context.resources.displayMetrics.widthPixels.coerceAtLeast(320)
        val defaultW = if (floatingModeEnabled) {
            minOf((displayW * 0.88f).roundToInt(), (360f * density).roundToInt()) - (dimensions.px8 * 2)
        } else {
            displayW - (dimensions.px8 * 2)
        }
        val measuredW = surface.width.takeIf { it > 0 } ?: defaultW.coerceAtLeast(240)
        val measuredH = surface.height.takeIf { it > 0 } ?: computeDefaultSurfaceHeight(rows.size)
        refreshSurfaceGrid(measuredW, measuredH)
    }

    private fun refreshSurfaceGrid(surfaceWidthPx: Int, surfaceHeightPx: Int) {
        val surface = keyboardSurfaceView ?: return
        val rows = resolveActiveRows()
        val effectiveHeight = surfaceHeightPx.takeIf { it > 0 } ?: computeDefaultSurfaceHeight(rows.size)
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val effectiveSplitMode = if (!floatingModeEnabled &&
            KeyboardLayoutConfig.shouldUseSplitLayout(splitMode, surfaceWidthPx, density, isLandscape)
        ) {
            splitMode
        } else {
            SplitMode.OFF
        }
        val effectiveSplitGapPx = if (effectiveSplitMode != SplitMode.OFF) {
            (splitGapDp * density).roundToInt()
        } else {
            0
        }
        val grid = KeyboardHitboxGrid.build(
            rows = rows,
            mode = currentInputMode,
            capsMode = currentCapsMode,
            oneHandedMode = oneHandedMode,
            oneHandedWidthFactor = oneHandedWidthFactor,
            showNumberRow = showNumberRow,
            surfaceWidthPx = surfaceWidthPx,
            surfaceHeightPx = effectiveHeight,
            keyGapPx = dimensions.keyGapPx,
            keyWeights = keyWeightOverrides,
            topRowMap = CustomKeyboard.topRowMap,
            splitMode = effectiveSplitMode,
            splitGapPx = effectiveSplitGapPx,
        )
        surface.updateCapsMode(currentCapsMode)
        surface.updateGrid(grid)
    }

    private fun computeDefaultSurfaceHeight(rowCount: Int): Int {
        val rows = rowCount.coerceAtLeast(1)
        val rowH = dimensions.keyRowHeightPx.coerceAtLeast(dimensions.keyMinHeightPx).coerceAtLeast(44)
        val gap = dimensions.keyGapPx.coerceAtLeast(0) * (rows - 1)
        return rows * rowH + gap
    }

    internal fun setSurfacePressedKey(lowerKey: String?, bounds: RectF?) {
        keyboardSurfaceView?.setPressedKey(lowerKey, bounds)
    }

    internal fun updateGlideTrail(points: List<TrajectoryPoint>) {
        keyboardSurfaceView?.updateGlideTrail(points)
    }

    fun updateVoiceSessionState(state: VoiceSessionState) {
        val bar = voiceStatusContainer ?: return
        val tv = voiceStatusText ?: return
        val retryBtn = voiceRetryButton
        val stopBtn = voiceStopButton
        when (state) {
            is VoiceSessionState.Idle -> {
                bar.visibility = View.GONE
                tv.text = ""
                retryBtn?.visibility = View.GONE
                stopBtn?.visibility = View.GONE
            }
            is VoiceSessionState.Listening -> {
                val baseLabel = context.getString(R.string.voice_state_listening)
                tv.text = if (state.partialText.isBlank()) {
                    baseLabel
                } else {
                    "$baseLabel: ${state.partialText}"
                }
                tv.setTextColor(themeManager.paletteAccentColor)
                retryBtn?.visibility = View.GONE
                stopBtn?.visibility = View.VISIBLE
                bar.visibility = View.VISIBLE
            }
            is VoiceSessionState.Processing -> {
                tv.text = context.getString(R.string.voice_state_processing)
                tv.setTextColor(themeManager.paletteTextColor)
                retryBtn?.visibility = View.GONE
                stopBtn?.visibility = View.VISIBLE
                bar.visibility = View.VISIBLE
            }
            is VoiceSessionState.Error -> {
                val msg = runCatching { context.getString(state.messageResId, state.errorCode) }
                    .getOrElse { context.getString(R.string.voice_input_failed) }
                tv.text = msg
                tv.setTextColor(themeManager.paletteAccentColor)
                retryBtn?.visibility = View.VISIBLE
                stopBtn?.visibility = View.VISIBLE
                bar.visibility = View.VISIBLE
            }
        }
    }

    private fun createVoiceStatusContainer(): LinearLayout {
        val label = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f,
            )
            themeManager.applyTypography(this, dimensions.suggestionTextSizePx)
            setTextColor(themeManager.paletteAccentColor)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        voiceStatusText = label

        val retryBtn = Button(context).apply {
            text = context.getString(R.string.voice_btn_retry)
            isAllCaps = false
            visibility = View.GONE
            minHeight = dimensions.keyMinHeightPx
            themeManager.applyTypography(this, dimensions.suggestionTextSizePx)
            themeManager.applyButtonBackground(this, themeManager.paletteAccentColor)
            setTextColor(themeManager.paletteCapsStrongTextColor)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                setMargins(dimensions.px4, 0, dimensions.px4, 0)
            }
            setOnClickListener { onVoiceRetryClick?.invoke() }
        }
        voiceRetryButton = retryBtn

        val stopBtn = Button(context).apply {
            text = context.getString(R.string.voice_btn_stop)
            isAllCaps = false
            visibility = View.GONE
            minHeight = dimensions.keyMinHeightPx
            themeManager.applyTypography(this, dimensions.suggestionTextSizePx)
            themeManager.applyButtonBackground(this, themeManager.paletteCapsNeutralColor)
            setTextColor(themeManager.paletteTextColor)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                setMargins(dimensions.px4, 0, 0, 0)
            }
            setOnClickListener { onVoiceStopClick?.invoke() }
        }
        voiceStopButton = stopBtn

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dimensions.suggestionBarHeightPx,
            )
            setPadding(dimensions.px8, dimensions.px4, dimensions.px8, dimensions.px4)
            setBackgroundColor(themeManager.paletteKeyBackgroundColor)
            visibility = View.GONE
            addView(label)
            addView(retryBtn)
            addView(stopBtn)
        }
    }

    fun renderAutofillChips(chips: List<View>) {
        val container = autofillChipsContainer ?: return
        val scroll = autofillChipsScroll ?: return
        container.removeAllViews()
        if (chips.isEmpty()) {
            scroll.visibility = View.GONE
            if (selectionActionsContainer?.visibility != View.VISIBLE &&
                suggestionButtons.any { it?.visibility == View.VISIBLE }
            ) {
                suggestionsContainer?.visibility = View.VISIBLE
            }
            return
        }
        chips.forEach { chip ->
            (chip.parent as? ViewGroup)?.removeView(chip)
            container.addView(chip)
        }
        scroll.visibility = View.VISIBLE
        if (selectionActionsContainer?.visibility != View.VISIBLE &&
            suggestionsContainer?.visibility != View.GONE
        ) {
            suggestionsContainer?.visibility = View.INVISIBLE
        }
    }

    private fun createAutofillChipsContainer(): Pair<HorizontalScrollView, LinearLayout> {
        val inner = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setPadding(dimensions.px4, dimensions.px4, dimensions.px4, dimensions.px4)
        }
        val scroll = HorizontalScrollView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dimensions.suggestionBarHeightPx,
            )
            isFillViewport = false
            isHorizontalScrollBarEnabled = false
            addView(inner)
            visibility = View.GONE
        }
        return scroll to inner
    }

    private fun createSuggestionsContainer(): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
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
            layoutParams = FrameLayout.LayoutParams(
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

    fun keyWeight(label: String): Float {
        return KeyboardLayoutConfig.defaultKeyWeight(
            label.trim().lowercase(Locale.ROOT),
            keyWeightOverrides,
        )
    }

    fun displayLabel(value: String, mode: CustomKeyboard.CapsMode): String {
        return KeyboardLayoutConfig.displayLabel(value, mode)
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
            if (!areSuggestionsEnabled || !themeManager.isSuggestionsEnabled) {
                suggestions?.visibility = View.GONE
            } else if (autofillChipsScroll?.visibility != View.VISIBLE &&
                suggestionButtons.any { it?.visibility == View.VISIBLE }
            ) {
                suggestions?.visibility = View.VISIBLE
            }
            return
        }

        container.visibility = View.VISIBLE
        suggestions?.visibility = if (!areSuggestionsEnabled || !themeManager.isSuggestionsEnabled) {
            View.GONE
        } else {
            View.INVISIBLE
        }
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
        keyboardSurfaceView?.let { surface ->
            surface.updateCapsMode(capsMode)
            surface.syncThemePaints()
            surface.invalidate()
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
        currentCapsMode = mode
        if (currentInputMode != CustomKeyboard.InputMode.LETTERS) {
            keyboardSurfaceView?.updateCapsMode(mode)
            return
        }
        keyboardSurfaceView?.let { surface ->
            surface.updateCapsMode(mode)
            val existingGrid = surface.currentGrid
            if (existingGrid != null) {
                refreshSurfaceGrid(
                    existingGrid.surfaceBounds.width().toInt(),
                    existingGrid.surfaceBounds.height().toInt(),
                )
            }
        }
    }

    fun showKeyPreview(key: View, label: String) = popupController.showKeyPreview(key, label)
    fun showKeyPreviewAt(keyBounds: RectF, label: String) {
        val surface = keyboardSurfaceView ?: return
        popupController.showKeyPreviewAt(surface, keyBounds, label)
    }

    fun dismissKeyPreview() = popupController.dismissKeyPreview()
    fun showAccentPopup(key: View, accents: List<String>, capsMode: CustomKeyboard.CapsMode) =
        popupController.showAccentPopup(key, accents, capsMode)

    fun showAccentPopupAt(keyBounds: RectF, accents: List<String>, capsMode: CustomKeyboard.CapsMode) {
        val surface = keyboardSurfaceView ?: return
        popupController.showAccentPopupAt(surface, keyBounds, accents, capsMode)
    }

    fun dismissAccentPopup() = popupController.dismissAccentPopup()
    fun handleAccentSelection(event: MotionEvent, pointerId: Int = MotionEvent.INVALID_POINTER_ID) =
        popupController.handleAccentSelection(event, pointerId)
    fun commitAccentSelection() = popupController.commitAccentSelection()
    fun releasePopups() = popupController.release()
}
