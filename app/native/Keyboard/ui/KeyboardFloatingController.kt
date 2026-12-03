package com.package.name.keyboard.ui

import android.graphics.Rect
import kotlin.math.roundToInt

internal class KeyboardFloatingController(
    private val densityProvider: () -> Float,
    private val onPositionCommitted: (Float, Float) -> Unit = { _, _ -> },
) {
    var isFloatingEnabled: Boolean = false
        private set

    var normalizedX: Float = 0.5f
        private set

    var normalizedY: Float = 0.75f
        private set

    var opacity: Float = 0.95f
        private set

    private var lastDisplayWidthPx: Int = 1080
    private var lastDisplayHeightPx: Int = 1920
    private var lastSafeTopPx: Int = 0
    private var lastCardWidthPx: Int = 800
    private var lastCardHeightPx: Int = 600
    private var lastCardRect: Rect? = null

    fun updateFloatingProfile(
        enabled: Boolean,
        normalizedX: Float,
        normalizedY: Float,
        opacity: Float,
    ) {
        isFloatingEnabled = enabled
        this.normalizedX = normalizedX.coerceIn(0f, 1f)
        this.normalizedY = normalizedY.coerceIn(0f, 1f)
        this.opacity = opacity.coerceIn(MIN_OPACITY, MAX_OPACITY)
        if (!enabled) {
            lastCardRect = null
        } else {
            recomputeRect()
        }
    }

    fun updateViewportAndCardSize(
        displayWidthPx: Int,
        displayHeightPx: Int,
        safeTopPx: Int,
        cardWidthPx: Int,
        cardHeightPx: Int,
    ): Rect {
        lastDisplayWidthPx = displayWidthPx.coerceAtLeast(1)
        lastDisplayHeightPx = displayHeightPx.coerceAtLeast(1)
        lastSafeTopPx = safeTopPx.coerceAtLeast(0).coerceAtMost(lastDisplayHeightPx - 1)
        lastCardWidthPx = cardWidthPx.coerceIn(1, lastDisplayWidthPx)
        lastCardHeightPx = cardHeightPx.coerceIn(1, (lastDisplayHeightPx - lastSafeTopPx).coerceAtLeast(1))
        return recomputeRect()
    }

    fun clampToViewport(displayWidthPx: Int, displayHeightPx: Int, safeTopPx: Int) {
        updateViewportAndCardSize(
            displayWidthPx = displayWidthPx,
            displayHeightPx = displayHeightPx,
            safeTopPx = safeTopPx,
            cardWidthPx = lastCardWidthPx,
            cardHeightPx = lastCardHeightPx,
        )
    }

    fun onDragDelta(dxPx: Float, dyPx: Float): Rect {
        val maxX = (lastDisplayWidthPx - lastCardWidthPx).coerceAtLeast(1).toFloat()
        val maxYSpan = (lastDisplayHeightPx - lastSafeTopPx - lastCardHeightPx).coerceAtLeast(1).toFloat()
        normalizedX = (normalizedX + dxPx / maxX).coerceIn(0f, 1f)
        normalizedY = (normalizedY + dyPx / maxYSpan).coerceIn(0f, 1f)
        return recomputeRect()
    }

    fun onDragFinished(): Rect {
        val snapMarginPx = (SNAP_MARGIN_DP * densityProvider().coerceAtLeast(1f)).roundToInt()
        val maxX = (lastDisplayWidthPx - lastCardWidthPx).coerceAtLeast(0)
        val minY = lastSafeTopPx
        val maxY = (lastDisplayHeightPx - lastCardHeightPx).coerceAtLeast(minY)

        val currentRect = recomputeRect()
        if (maxX > 0) {
            when {
                currentRect.left <= snapMarginPx -> normalizedX = 0f
                maxX - currentRect.left <= snapMarginPx -> normalizedX = 1f
            }
        }
        if (maxY > minY) {
            when {
                currentRect.top - minY <= snapMarginPx -> normalizedY = 0f
                maxY - currentRect.top <= snapMarginPx -> normalizedY = 1f
            }
        }

        val snapped = recomputeRect()
        onPositionCommitted(normalizedX, normalizedY)
        return snapped
    }

    fun getTouchableRegionRect(): Rect? {
        if (!isFloatingEnabled) return null
        return lastCardRect ?: recomputeRect()
    }

    private fun recomputeRect(): Rect {
        val maxX = (lastDisplayWidthPx - lastCardWidthPx).coerceAtLeast(0)
        val minY = lastSafeTopPx.coerceAtLeast(0)
        val maxY = (lastDisplayHeightPx - lastCardHeightPx).coerceAtLeast(minY)
        val left = (normalizedX * maxX).roundToInt().coerceIn(0, maxX)
        val top = (minY + normalizedY * (maxY - minY)).roundToInt().coerceIn(minY, maxY)
        val rect = Rect(left, top, left + lastCardWidthPx, top + lastCardHeightPx)
        lastCardRect = rect
        return rect
    }

    companion object {
        const val MIN_OPACITY = 0.40f
        const val MAX_OPACITY = 1.0f
        const val SNAP_MARGIN_DP = 16f
    }
}
