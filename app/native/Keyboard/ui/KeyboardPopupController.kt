package com.package.name.keyboard.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import com.package.name.keyboard.CustomKeyboard
import com.package.name.keyboard.state.KeyboardDimensions
import java.util.Locale

class KeyboardPopupController(
    private val context: Context,
    private val themeManager: KeyboardThemeManager,
    private val commitKey: (String) -> Unit,
) {
    var dimensions: KeyboardDimensions = KeyboardDimensions()

    private var keyPreviewPopup: PopupWindow? = null
    private var popupTextView: TextView? = null
    private var accentPopup: PopupWindow? = null
    private var accentPopupView: LinearLayout? = null
    private var activeAccentView: TextView? = null
    private val locationBuffer = IntArray(2)

    fun showKeyPreview(key: View, label: String) {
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

        key.getLocationInWindow(locationBuffer)
        val popupWidth = textView.measuredWidth
        val popupHeight = textView.measuredHeight
        val finalX = locationBuffer[0] + (key.width - popupWidth) / 2
        val finalY = locationBuffer[1] - popupHeight - dimensions.px10

        val popup = keyPreviewPopup ?: return
        if (popup.isShowing) {
            popup.update(finalX, finalY, -1, -1)
        } else {
            popup.showAtLocation(key, Gravity.NO_GRAVITY, finalX, finalY)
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
                elevation = dimensions.keyElevationPx
            }
        }

        val container = accentPopupView ?: return
        container.background = themeManager.createKeyBackgroundStateList(themeManager.paletteKeyBackgroundColor)
        container.setPadding(
            dimensions.keyPreviewPaddingPx,
            dimensions.keyPreviewPaddingPx,
            dimensions.keyPreviewPaddingPx,
            dimensions.keyPreviewPaddingPx,
        )
        container.removeAllViews()

        accents.forEach { accent ->
            val tv = TextView(context).apply {
                text = if (capsMode != CustomKeyboard.CapsMode.OFF) {
                    accent.uppercase(Locale.ROOT)
                } else {
                    accent
                }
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
            }
            container.addView(tv)
        }

        key.getLocationInWindow(locationBuffer)
        val screenWidth = context.resources.displayMetrics.widthPixels

        container.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val contentWidth = container.measuredWidth
        val contentHeight = container.measuredHeight

        val margin = dimensions.px4
        val maxPopupWidth = (screenWidth - (margin * 2)).coerceAtLeast(dimensions.keyMinWidthPx)
        val popupWidth = contentWidth.coerceAtMost(maxPopupWidth)

        val popup = accentPopup ?: return
        popup.width = popupWidth

        var finalX = locationBuffer[0] + (key.width - popupWidth) / 2
        if (finalX + popupWidth > screenWidth - margin) {
            finalX = screenWidth - popupWidth - margin
        }
        if (finalX < margin) {
            finalX = margin
        }
        val finalY = locationBuffer[1] - contentHeight - dimensions.px10

        popup.showAtLocation(key, Gravity.NO_GRAVITY, finalX, finalY)
        activeAccentView = null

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

    fun handleAccentSelection(event: MotionEvent) {
        val popupView = accentPopupView ?: return
        val popup = accentPopup ?: return
        if (!popup.isShowing) return

        popupView.getLocationOnScreen(locationBuffer)
        val x = event.rawX - locationBuffer[0]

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

    fun dismissAll() {
        dismissKeyPreview()
        dismissAccentPopup()
    }

    fun release() {
        dismissAll()
        keyPreviewPopup = null
        popupTextView = null
        accentPopup = null
        accentPopupView = null
    }
}
