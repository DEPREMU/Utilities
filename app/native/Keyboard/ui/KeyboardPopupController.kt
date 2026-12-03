package com.package.name.keyboard.ui

import android.content.Context
import android.graphics.Color
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import com.package.name.R
import com.package.name.keyboard.CustomKeyboard
import com.package.name.keyboard.state.KeyboardDimensions
import java.util.Locale

class KeyboardPopupController(
    private val context: Context,
    private val themeManager: KeyboardThemeManager,
    private val commitKey: (String) -> Unit,
) {
    var dimensions: KeyboardDimensions = KeyboardDimensions()
    internal var forceTouchExplorationForTesting: Boolean? = null
    internal var lastAccessibilityAnnouncementForTesting: String? = null

    private val accessibilityManager: AccessibilityManager? =
        context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager

    private var keyPreviewPopup: PopupWindow? = null
    private var popupTextView: TextView? = null
    private var accentPopup: PopupWindow? = null
    private var accentPopupView: LinearLayout? = null
    private var activeAccentView: TextView? = null
    private var lastAccentAnchorView: View? = null
    private val locationBuffer = IntArray(2)
    private val screenLocationBuffer = IntArray(2)
    private val containerLocationBuffer = IntArray(2)
    internal var lastPopupXForTesting: Int = 0
        private set
    internal var lastPopupYForTesting: Int = 0
        private set

    fun showKeyPreview(key: View, label: String) {
        showKeyPreviewAt(key, RectF(0f, 0f, key.width.toFloat(), key.height.toFloat()), label)
    }

    fun showKeyPreviewAt(anchorView: View, keyBounds: RectF, label: String) {
        if (label.isEmpty()) return

        if (keyPreviewPopup == null) {
            val tv = TextView(context).apply {
                setTextColor(themeManager.paletteTextColor)
                themeManager.applyTypography(this, dimensions.keyPreviewTextSizePx)
                gravity = Gravity.CENTER
                setPadding(
                    dimensions.keyPreviewPaddingPx,
                    dimensions.keyPreviewPaddingPx,
                    dimensions.keyPreviewPaddingPx,
                    dimensions.keyPreviewPaddingPx,
                )
                background = GradientDrawable().apply {
                    setColor(themeManager.paletteKeyBackgroundColor)
                    cornerRadius = themeManager.cornerRadiusPx.toFloat()
                    setStroke(dimensions.keyPreviewBorderWidthPx, themeManager.paletteAccentColor)
                }
            }
            popupTextView = tv
            keyPreviewPopup = PopupWindow(
                tv,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                isTouchable = false
                isFocusable = false
                isClippingEnabled = false
                inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
                elevation = dimensions.keyElevationPx
            }
        }

        val textView = popupTextView ?: return
        textView.apply {
            text = label
            setTextColor(themeManager.paletteTextColor)
            themeManager.applyTypography(this, dimensions.keyPreviewTextSizePx)
            setPadding(
                dimensions.keyPreviewPaddingPx,
                dimensions.keyPreviewPaddingPx,
                dimensions.keyPreviewPaddingPx,
                dimensions.keyPreviewPaddingPx,
            )
            (background as? GradientDrawable)?.apply {
                setColor(themeManager.paletteKeyBackgroundColor)
                cornerRadius = themeManager.cornerRadiusPx.toFloat()
                setStroke(dimensions.keyPreviewBorderWidthPx, themeManager.paletteAccentColor)
            }
            measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        }

        anchorView.getLocationInWindow(locationBuffer)
        anchorView.getLocationOnScreen(screenLocationBuffer)
        val popupWidth = textView.measuredWidth
        val popupHeight = textView.measuredHeight
        val (minX, maxX) = resolveHorizontalBoundsInWindow(anchorView)
        val rawFinalX = locationBuffer[0] + keyBounds.left.toInt() + ((keyBounds.width().toInt() - popupWidth) / 2)
        val finalX = rawFinalX.coerceIn(minX, maxOf(minX, maxX - popupWidth))
        val finalY = resolveSafePopupY(
            anchorWindowY = locationBuffer[1],
            anchorScreenY = screenLocationBuffer[1],
            keyBounds = keyBounds,
            popupHeight = popupHeight,
        )
        lastPopupXForTesting = finalX
        lastPopupYForTesting = finalY

        val popup = keyPreviewPopup ?: return
        popup.isClippingEnabled = false
        popup.width = popupWidth
        popup.height = popupHeight
        if (popup.isShowing) {
            popup.update(finalX, finalY, popupWidth, popupHeight)
        } else {
            popup.showAtLocation(anchorView, Gravity.NO_GRAVITY, finalX, finalY)
        }

        textView.animate()
            ?.alpha(1f)
            ?.setDuration(themeManager.animationDurationMs)
            ?.setInterpolator(themeManager.getInterpolator())
            ?.start()
    }

    fun dismissKeyPreview() {
        runCatching { keyPreviewPopup?.dismiss() }
    }

    fun showAccentPopup(
        key: View,
        accents: List<String>,
        capsMode: CustomKeyboard.CapsMode,
    ) {
        showAccentPopupAt(
            key,
            RectF(0f, 0f, key.width.toFloat(), key.height.toFloat()),
            accents,
            capsMode,
        )
    }

    fun showAccentPopupAt(
        anchorView: View,
        keyBounds: RectF,
        accents: List<String>,
        capsMode: CustomKeyboard.CapsMode,
    ) {
        if (accents.isEmpty()) return

        if (accentPopup == null) {
            val container = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            accentPopupView = container

            val scrollView = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(container)
            }

            accentPopup = PopupWindow(
                scrollView,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                isTouchable = false
                isOutsideTouchable = false
                isClippingEnabled = false
                elevation = dimensions.keyElevationPx
            }
        }

        val container = accentPopupView ?: return
        val accessibleMode = isTouchExplorationActive()
        accentPopup?.apply {
            isTouchable = accessibleMode
            isOutsideTouchable = accessibleMode
            isFocusable = false
            isClippingEnabled = false
        }
        lastAccentAnchorView = anchorView
        container.background = themeManager.createKeyBackgroundStateList(themeManager.paletteKeyBackgroundColor)
        container.setPadding(
            dimensions.keyPreviewPaddingPx,
            dimensions.keyPreviewPaddingPx,
            dimensions.keyPreviewPaddingPx,
            dimensions.keyPreviewPaddingPx,
        )
        container.removeAllViews()

        val announcedLabels = ArrayList<String>(accents.size)
        accents.forEach { accent ->
            val displayedText = if (capsMode != CustomKeyboard.CapsMode.OFF) {
                accent.uppercase(Locale.ROOT)
            } else {
                accent
            }
            announcedLabels.add(displayedText)
            val tv = TextView(context).apply {
                text = displayedText
                themeManager.applyTypography(this, dimensions.accentTextSizePx)
                setTextColor(themeManager.paletteTextColor)
                gravity = Gravity.CENTER
                setPadding(
                    dimensions.keyPaddingHorizontalPx,
                    dimensions.keyPaddingVerticalPx,
                    dimensions.keyPaddingHorizontalPx,
                    dimensions.keyPaddingVerticalPx,
                )
                minWidth = dimensions.keyMinWidthPx
                tag = accent
                contentDescription = displayedText
                isClickable = accessibleMode
                isFocusable = accessibleMode
                importantForAccessibility = if (accessibleMode) {
                    View.IMPORTANT_FOR_ACCESSIBILITY_YES
                } else {
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                if (accessibleMode) {
                    setOnClickListener {
                        commitKey(accent)
                        dismissAccentPopup()
                    }
                }
            }
            container.addView(tv)
        }

        anchorView.getLocationInWindow(locationBuffer)
        anchorView.getLocationOnScreen(screenLocationBuffer)
        val screenWidth = context.resources.displayMetrics.widthPixels

        container.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val contentWidth = container.measuredWidth
        val contentHeight = container.measuredHeight

        val margin = dimensions.px4
        val (boundMinX, boundMaxX) = resolveHorizontalBoundsInWindow(anchorView)
        val availableWidth = (boundMaxX - boundMinX).takeIf { it > 0 }
            ?: (screenWidth - (margin * 2)).coerceAtLeast(dimensions.keyMinWidthPx)
        val maxPopupWidth = if (boundMaxX > boundMinX) {
            availableWidth.coerceAtLeast(1)
        } else {
            availableWidth.coerceAtLeast(dimensions.keyMinWidthPx)
        }
        val popupWidth = contentWidth.coerceAtMost(maxPopupWidth)

        val popup = accentPopup ?: return
        popup.width = popupWidth

        var finalX = locationBuffer[0] + keyBounds.left.toInt() + ((keyBounds.width().toInt() - popupWidth) / 2)
        val clampMinX = boundMinX
        val clampMaxX = maxOf(clampMinX, boundMaxX - popupWidth)
        finalX = finalX.coerceIn(clampMinX, clampMaxX)
        val finalY = resolveSafePopupY(
            anchorWindowY = locationBuffer[1],
            anchorScreenY = screenLocationBuffer[1],
            keyBounds = keyBounds,
            popupHeight = contentHeight,
        )
        lastPopupXForTesting = finalX
        lastPopupYForTesting = finalY

        popup.showAtLocation(anchorView, Gravity.NO_GRAVITY, finalX, finalY)
        activeAccentView = null

        if (accessibleMode || accessibilityManager?.isEnabled == true) {
            val announcement = context.getString(R.string.a11y_popup_accents_shown, announcedLabels.joinToString(", "))
            lastAccessibilityAnnouncementForTesting = announcement
            container.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            anchorView.announceForAccessibility(announcement)
        }

        container.alpha = 0f
        container.animate()
            ?.alpha(1f)
            ?.setDuration(themeManager.animationDurationMs)
            ?.setInterpolator(themeManager.getInterpolator())
            ?.start()
    }

    fun dismissAccentPopup() {
        runCatching { accentPopup?.dismiss() }
        activeAccentView = null
    }

    fun handleAccentSelection(event: MotionEvent, pointerId: Int = MotionEvent.INVALID_POINTER_ID) {
        val popupView = accentPopupView ?: return
        val popup = accentPopup ?: return
        if (!popup.isShowing) return

        val pointerIndex = if (pointerId != MotionEvent.INVALID_POINTER_ID) {
            event.findPointerIndex(pointerId).takeIf { it >= 0 } ?: return
        } else {
            event.actionIndex.coerceIn(0, (event.pointerCount - 1).coerceAtLeast(0))
        }

        val screenX = if (pointerIndex == 0 || event.pointerCount <= 1) {
            event.rawX
        } else {
            val deltaX = event.rawX - event.getX(0)
            val offsetX = if (deltaX != 0f) {
                deltaX
            } else {
                val anchor = lastAccentAnchorView
                if (anchor != null) {
                    anchor.getLocationOnScreen(containerLocationBuffer)
                    containerLocationBuffer[0].toFloat()
                } else {
                    0f
                }
            }
            event.getX(pointerIndex) + offsetX
        }

        popupView.getLocationOnScreen(locationBuffer)
        val x = screenX - locationBuffer[0]

        var found: TextView? = null
        for (i in 0 until popupView.childCount) {
            val child = popupView.getChildAt(i) as? TextView ?: continue
            if (x >= child.left && x <= child.right) {
                found = child
                break
            }
        }

        if (found != activeAccentView) {
            activeAccentView?.setBackgroundColor(Color.TRANSPARENT)
            activeAccentView = found
            activeAccentView?.setBackgroundColor(themeManager.paletteAccentColor)
        }
    }

    fun commitAccentSelection() {
        val view = activeAccentView ?: return
        val accent = view.tag as? String ?: return
        commitKey(accent)
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    internal fun isKeyPreviewShowing(): Boolean = keyPreviewPopup?.isShowing == true

    internal fun getKeyPreviewWidthForTesting(): Int = keyPreviewPopup?.width ?: 0

    internal fun getKeyPreviewHeightForTesting(): Int = keyPreviewPopup?.height ?: 0

    internal fun isKeyPreviewClippingEnabled(): Boolean = keyPreviewPopup?.isClippingEnabled == true

    internal fun isAccentPopupShowing(): Boolean = accentPopup?.isShowing == true

    internal fun getAccentPopupWidthForTesting(): Int = accentPopup?.width ?: 0

    internal fun isAccentPopupClippingEnabled(): Boolean = accentPopup?.isClippingEnabled == true

    internal fun isAccentPopupTouchable(): Boolean = accentPopup?.isTouchable == true

    internal fun getAccentPopupChildCount(): Int = accentPopupView?.childCount ?: 0

    internal fun getAccentPopupChildAt(index: Int): View? = accentPopupView?.getChildAt(index)

    private fun isTouchExplorationActive(): Boolean {
        return forceTouchExplorationForTesting ?: (accessibilityManager?.isTouchExplorationEnabled == true)
    }

    fun dismissAll() {
        dismissKeyPreview()
        dismissAccentPopup()
    }

    private fun resolveHorizontalBoundsInWindow(anchorView: View): Pair<Int, Int> {
        val margin = dimensions.px4
        val screenWidth = context.resources.displayMetrics.widthPixels.coerceAtLeast(320)
        val screenMin = margin
        val screenMax = (screenWidth - margin).coerceAtLeast(screenMin + dimensions.keyMinWidthPx)
        val cardView = (anchorView.parent?.parent as? View) ?: (anchorView.parent as? View)
        val cardWidth = cardView?.width ?: 0
        if (cardView != null && cardWidth in 1 until screenWidth) {
            cardView.getLocationInWindow(containerLocationBuffer)
            val cardMin = (containerLocationBuffer[0] + margin).coerceIn(screenMin, screenMax)
            val cardMax = (containerLocationBuffer[0] + cardWidth - margin).coerceIn(cardMin, screenMax)
            return cardMin to cardMax
        }
        return screenMin to screenMax
    }

    private fun resolveSafePopupY(
        anchorWindowY: Int,
        anchorScreenY: Int,
        keyBounds: RectF,
        popupHeight: Int,
    ): Int {
        val gap = dimensions.px10
        val aboveWindowY = anchorWindowY + keyBounds.top.toInt() - popupHeight - gap
        val aboveScreenY = anchorScreenY + keyBounds.top.toInt() - popupHeight - gap
        if (aboveScreenY >= 0) {
            return aboveWindowY
        }

        val belowWindowY = anchorWindowY + keyBounds.bottom.toInt() + gap
        val screenHeight = context.resources.displayMetrics.heightPixels.coerceAtLeast(480)
        val belowScreenBottom = anchorScreenY + keyBounds.bottom.toInt() + gap + popupHeight
        return if (belowScreenBottom <= screenHeight) {
            belowWindowY
        } else {
            aboveWindowY - aboveScreenY
        }
    }

    fun release() {
        dismissAll()
        keyPreviewPopup = null
        popupTextView = null
        accentPopup = null
        accentPopupView = null
        lastAccentAnchorView = null
    }
}
