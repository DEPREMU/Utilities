package com.package.name.keyboard.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.core.view.ViewCompat
import com.package.name.R
import com.package.name.keyboard.CustomKeyboard
import com.package.name.keyboard.models.GutterAction
import com.package.name.keyboard.models.GutterActionHitbox
import com.package.name.keyboard.models.KeyHitbox
import com.package.name.keyboard.models.KeyRole
import com.package.name.keyboard.models.KeyboardHitboxGrid
import com.package.name.keyboard.models.TrajectoryPoint
import com.package.name.keyboard.state.KeyboardDimensions
import kotlin.math.ceil

internal interface KeyboardSurfaceRenderer {
    fun updateGrid(grid: KeyboardHitboxGrid)
    fun setPressedKey(keyLower: String?, bounds: RectF?)
    fun updateGlideTrail(points: List<TrajectoryPoint>)
    fun dispatchSurfaceTouchEvent(event: MotionEvent): Boolean
}

@SuppressLint("ViewConstructor")
internal class KeyboardSurfaceView(
    context: Context,
    private val themeManager: KeyboardThemeManager,
) : View(context), KeyboardSurfaceRenderer {

    var currentGrid: KeyboardHitboxGrid? = null
        private set

    var capsMode: CustomKeyboard.CapsMode = CustomKeyboard.CapsMode.OFF
        private set

    var onSurfaceTouchListener: ((MotionEvent, KeyboardHitboxGrid) -> Boolean)? = null
    var onStylusTouchListener: ((MotionEvent, KeyboardHitboxGrid) -> Boolean)? = null
    var onSurfaceSizeChangedListener: ((Int, Int) -> Unit)? = null
    var onAccessibilityKeyClick: ((KeyHitbox) -> Unit)? = null
    var onAccessibilityKeyLongPress: ((KeyHitbox) -> Boolean)? = null
    var onAccessibilityGutterClick: ((GutterActionHitbox) -> Unit)? = null
    var isVoiceInputEnabled: () -> Boolean = { true }
    internal var forceTouchExplorationForTesting: Boolean? = null

    private val accessibilityManager: AccessibilityManager? =
        context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager

    internal val accessibilityHelper = KeyboardAccessibilityHelper(
        hostView = this,
        context = context,
        onKeyClick = { key -> onAccessibilityKeyClick?.invoke(key) },
        onKeyLongPress = { key -> onAccessibilityKeyLongPress?.invoke(key) ?: false },
        onGutterClick = { gutter -> onAccessibilityGutterClick?.invoke(gutter) },
        isVoiceInputEnabled = { isVoiceInputEnabled() },
    )

    private var pressedKeyLower: String? = null
    private val lastPressedBounds = RectF()
    private val currentPressedBounds = RectF()
    private val dirtyBounds = RectF()
    private val scratchRect = RectF()
    private val glideTrailPoints = ArrayList<TrajectoryPoint>(64)
    private val glidePath = Path()

    private var dimensions = KeyboardDimensions()
    private var desiredSurfaceHeightPx: Int = 0
    private val spaceLabel: String = context.getString(R.string.key_space)

    private val keyFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val keyPressedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val keyStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val keyLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val keyHintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
    }
    private val gutterBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val gutterLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val glideTrailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    init {
        isClickable = true
        isFocusable = true
        ViewCompat.setAccessibilityDelegate(this, accessibilityHelper)
        syncThemePaints()
    }

    internal fun isTouchExplorationActive(): Boolean {
        return forceTouchExplorationForTesting ?: (accessibilityManager?.isTouchExplorationEnabled == true)
    }

    internal fun isAccessibilityActive(): Boolean {
        return forceTouchExplorationForTesting == true || accessibilityManager?.isEnabled == true
    }

    fun updateMetrics(newDimensions: KeyboardDimensions, rowCount: Int) {
        dimensions = newDimensions
        val rows = rowCount.coerceAtLeast(1)
        val gapTotal = newDimensions.keyGapPx.coerceAtLeast(0) * (rows - 1)
        val rowH = newDimensions.keyRowHeightPx.coerceAtLeast(newDimensions.keyMinHeightPx).coerceAtLeast(1)
        desiredSurfaceHeightPx = rows * rowH + gapTotal
        syncThemePaints()
        requestLayout()
        invalidate()
    }

    fun syncThemePaints() {
        keyStrokePaint.color = themeManager.keyStrokeColor
        keyStrokePaint.strokeWidth = (themeManager.keyStrokeWidthDp * resources.displayMetrics.density).coerceAtLeast(0f)
        val typeface = resolveTypeface()
        keyLabelPaint.typeface = typeface
        keyLabelPaint.textSize = dimensions.keyTextSizePx.takeIf { it > 0f }
            ?: (themeManager.keyTextSizeSp * resources.displayMetrics.scaledDensity)
        keyHintPaint.typeface = typeface
        val hintFactor = themeManager.hintTextSizeFactor.coerceIn(0.2f, 1f)
        keyHintPaint.textSize = keyLabelPaint.textSize * hintFactor
        gutterLabelPaint.typeface = typeface
        gutterLabelPaint.textSize = (keyLabelPaint.textSize * 0.85f).coerceAtLeast(10f)
        glideTrailPaint.color = themeManager.paletteAccentColor
        glideTrailPaint.strokeWidth = (dimensions.px8.coerceAtLeast(6)).toFloat()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val measuredW = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
        val specModeH = MeasureSpec.getMode(heightMeasureSpec)
        val specSizeH = MeasureSpec.getSize(heightMeasureSpec)
        val fallbackH = desiredSurfaceHeightPx.takeIf { it > 0 } ?: suggestedMinimumHeight.coerceAtLeast(220)
        val measuredH = when (specModeH) {
            MeasureSpec.EXACTLY -> specSizeH
            MeasureSpec.AT_MOST -> fallbackH.coerceAtMost(specSizeH)
            else -> fallbackH
        }
        setMeasuredDimension(measuredW, measuredH.coerceAtLeast(1))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0 && (w != oldw || h != oldh)) {
            onSurfaceSizeChangedListener?.invoke(w, h)
        }
    }

    override fun updateGrid(grid: KeyboardHitboxGrid) {
        currentGrid = grid
        syncThemePaints()
        accessibilityHelper.updateState(grid, capsMode)
        invalidate()
    }

    fun updateCapsMode(mode: CustomKeyboard.CapsMode) {
        if (capsMode == mode) return
        capsMode = mode
        accessibilityHelper.updateState(currentGrid, capsMode)
        invalidate()
    }

    override fun setPressedKey(keyLower: String?, bounds: RectF?) {
        val previousEmpty = pressedKeyLower == null
        lastPressedBounds.set(currentPressedBounds)
        pressedKeyLower = keyLower
        if (bounds != null) {
            currentPressedBounds.set(bounds)
        } else {
            currentPressedBounds.setEmpty()
        }

        if (previousEmpty && keyLower == null) return
        dirtyBounds.setEmpty()
        if (!lastPressedBounds.isEmpty) dirtyBounds.union(lastPressedBounds)
        if (!currentPressedBounds.isEmpty) dirtyBounds.union(currentPressedBounds)
        if (dirtyBounds.isEmpty) {
            invalidate()
        } else {
            val margin = 4
            @Suppress("DEPRECATION")
            invalidate(
                (dirtyBounds.left - margin).toInt(),
                (dirtyBounds.top - margin).toInt(),
                ceil(dirtyBounds.right + margin).toInt(),
                ceil(dirtyBounds.bottom + margin).toInt(),
            )
        }
    }

    override fun updateGlideTrail(points: List<TrajectoryPoint>) {
        glideTrailPoints.clear()
        if (points.isNotEmpty()) {
            val start = (points.size - MAX_RENDERED_TRAIL_POINTS).coerceAtLeast(0)
            for (i in start until points.size) {
                glideTrailPoints.add(points[i])
            }
        }
        invalidate()
    }

    fun notifySurfaceGeometryMoved() {
        if (currentGrid == null) return
        accessibilityHelper.invalidateRoot()
        if (isAccessibilityActive()) {
            sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        }
    }

    override fun dispatchSurfaceTouchEvent(event: MotionEvent): Boolean {
        val grid = currentGrid ?: return false
        if (onStylusTouchListener?.invoke(event, grid) == true) {
            return true
        }
        return onSurfaceTouchListener?.invoke(event, grid) ?: false
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        if (!isTouchExplorationActive()) {
            return false
        }
        return accessibilityHelper.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (currentGrid != null && accessibilityHelper.dispatchKeyEvent(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    internal fun dispatchHoverEventForTesting(event: MotionEvent): Boolean = dispatchHoverEvent(event)

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (currentGrid != null) {
            accessibilityHelper.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (dispatchSurfaceTouchEvent(event)) {
            return true
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val grid = currentGrid ?: return
        val cornerRadius = themeManager.cornerRadiusPx.toFloat()

        grid.gutterBounds?.let { gutter ->
            drawGutter(canvas, gutter, grid, cornerRadius)
        }

        for (i in grid.keys.indices) {
            drawKey(canvas, grid.keys[i], cornerRadius)
        }

        if (glideTrailPoints.size >= 2) {
            drawGlideTrail(canvas)
        }
    }

    private fun drawGutter(
        canvas: Canvas,
        gutter: RectF,
        grid: KeyboardHitboxGrid,
        cornerRadius: Float,
    ) {
        gutterBgPaint.color = themeManager.paletteBackgroundColor
        canvas.drawRect(gutter, gutterBgPaint)
        keyFillPaint.color = themeManager.paletteCapsMediumColor
        gutterLabelPaint.color = themeManager.paletteTextColor

        val textBaselineOffset = (gutterLabelPaint.descent() + gutterLabelPaint.ascent()) * 0.5f
        for (i in grid.gutterActions.indices) {
            val item = grid.gutterActions[i]
            canvas.drawRoundRect(item.bounds, cornerRadius, cornerRadius, keyFillPaint)
            val label = when (item.action) {
                GutterAction.EXPAND_FULL -> "⛶"
                GutterAction.FLIP_SIDE -> "⇄"
                GutterAction.OPEN_EDITING -> "✎"
            }
            canvas.drawText(
                label,
                item.bounds.centerX(),
                item.bounds.centerY() - textBaselineOffset,
                gutterLabelPaint,
            )
        }
    }

    internal fun isKeyPressedForTesting(key: KeyHitbox): Boolean {
        return isKeyPressed(key)
    }

    private fun isKeyPressed(key: KeyHitbox): Boolean {
        if (pressedKeyLower != key.lowerKey) return false
        return currentPressedBounds.isEmpty || currentPressedBounds == key.bounds
    }

    private fun drawKey(canvas: Canvas, key: KeyHitbox, cornerRadius: Float) {
        val isPressed = isKeyPressed(key)
        val (fillColor, textColor) = resolveKeyColors(key, isPressed)

        keyFillPaint.color = fillColor
        canvas.drawRoundRect(key.bounds, cornerRadius, cornerRadius, keyFillPaint)

        if (isPressed) {
            keyPressedPaint.color = themeManager.paletteAccentColor
            keyPressedPaint.alpha = 52
            canvas.drawRoundRect(key.bounds, cornerRadius, cornerRadius, keyPressedPaint)
        }

        if (keyStrokePaint.strokeWidth > 0f && themeManager.keyStrokeColor != 0) {
            canvas.drawRoundRect(key.bounds, cornerRadius, cornerRadius, keyStrokePaint)
        }

        val label = resolveSurfaceLabel(key)
        keyLabelPaint.color = textColor
        val baselineOffset = (keyLabelPaint.descent() + keyLabelPaint.ascent()) * 0.5f
        canvas.drawText(label, key.centerX, key.centerY - baselineOffset, keyLabelPaint)

        if (key.hints.isNotEmpty() && key.role == KeyRole.LETTER) {
            keyHintPaint.color = textColor
            keyHintPaint.alpha = if (isPressed) 115 else 153
            val hintText = key.hints.take(3).joinToString("")
            val padX = (dimensions.px4.coerceAtLeast(4)).toFloat()
            val padY = (dimensions.px4.coerceAtLeast(4)).toFloat()
            canvas.drawText(
                hintText,
                key.bounds.right - padX,
                key.bounds.top + padY - keyHintPaint.ascent(),
                keyHintPaint,
            )
        }
    }

    private fun drawGlideTrail(canvas: Canvas) {
        val count = glideTrailPoints.size
        glidePath.reset()
        glidePath.moveTo(glideTrailPoints[0].x, glideTrailPoints[0].y)
        for (i in 1 until count) {
            val prev = glideTrailPoints[i - 1]
            val curr = glideTrailPoints[i]
            val progress = i.toFloat() / (count - 1).coerceAtLeast(1).toFloat()
            glideTrailPaint.alpha = (40 + progress * 175).toInt().coerceIn(30, 220)
            canvas.drawLine(prev.x, prev.y, curr.x, curr.y, glideTrailPaint)
        }
    }

    private fun resolveKeyColors(key: KeyHitbox, isPressed: Boolean): Pair<Int, Int> {
        val baseColor: Int
        var textColor: Int = themeManager.paletteTextColor
        when (key.lowerKey) {
            "caps" -> {
                when (capsMode) {
                    CustomKeyboard.CapsMode.OFF -> baseColor = themeManager.paletteCapsNeutralColor
                    CustomKeyboard.CapsMode.SINGLE -> baseColor = themeManager.paletteCapsMediumColor
                    CustomKeyboard.CapsMode.LOCK -> {
                        baseColor = themeManager.paletteCapsStrongColor
                        textColor = themeManager.paletteCapsStrongTextColor
                    }
                }
            }
            "enter" -> {
                baseColor = themeManager.paletteAccentColor
                textColor = themeManager.paletteCapsStrongTextColor
            }
            else -> {
                baseColor = if (key.role == KeyRole.MODE_SWITCH || key.role == KeyRole.EDIT_ACTION || key.role == KeyRole.BACKSPACE) {
                    themeManager.paletteCapsNeutralColor
                } else {
                    themeManager.paletteKeyBackgroundColor
                }
            }
        }
        val finalBg = if (isPressed) {
            themeManager.paletteAccentColor
        } else {
            baseColor
        }
        if (isPressed) {
            textColor = themeManager.paletteCapsStrongTextColor
        }
        return finalBg to textColor
    }

    private fun resolveSurfaceLabel(key: KeyHitbox): String {
        return when (key.lowerKey) {
            "backspace" -> "⌫"
            "enter" -> "⏎"
            "caps" -> "⇧"
            "123" -> "123"
            "{&=" -> "{&="
            "abc" -> "ABC"
            "tab" -> "Tab"
            "space" -> spaceLabel
            else -> key.displayLabel
        }
    }

    private fun resolveTypeface(): Typeface {
        val family = themeManager.fontFamily
        return if (family.isBlank()) {
            Typeface.create(Typeface.DEFAULT, themeManager.fontStyle)
        } else {
            Typeface.create(family, themeManager.fontStyle)
        }
    }

    private companion object {
        private const val MAX_RENDERED_TRAIL_POINTS = 64
    }
}
