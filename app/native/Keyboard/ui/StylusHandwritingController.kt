package com.package.name.keyboard.ui

import android.view.MotionEvent
import com.package.name.keyboard.models.KeyHitbox
import com.package.name.keyboard.models.KeyboardHitboxGrid
import com.package.name.keyboard.models.TrajectoryPoint
import java.io.File
import kotlin.math.hypot

internal class StylusHandwritingController(
    private val isStylusEnabled: () -> Boolean,
    private val inkModelDecoder: ((List<TrajectoryPoint>, File) -> String?)? = null,
    private val resolveInkModelFile: () -> File? = { null },
    private val onCommitRecognizedText: (String) -> Unit,
    private val onFallbackKeyTap: (KeyHitbox) -> Unit,
    private val onFallbackGlideTrajectory: (List<TrajectoryPoint>, KeyboardHitboxGrid) -> Unit,
    private val onTrailUpdated: (List<TrajectoryPoint>) -> Unit = {},
) {
    var isHandwritingSessionActive: Boolean = false
        private set

    private val activeStroke = ArrayList<TrajectoryPoint>(64)
    private var activeStylusPointerId: Int = MotionEvent.INVALID_POINTER_ID

    private fun isStylusToolType(toolType: Int): Boolean {
        return toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER
    }

    private fun findStylusPointerIndex(event: MotionEvent): Int {
        if (activeStylusPointerId != MotionEvent.INVALID_POINTER_ID) {
            val activeIdx = event.findPointerIndex(activeStylusPointerId)
            if (activeIdx >= 0 && isStylusToolType(event.getToolType(activeIdx))) {
                return activeIdx
            }
        }
        val actionMasked = event.actionMasked
        if (actionMasked == MotionEvent.ACTION_DOWN || actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            val idx = event.actionIndex.coerceIn(0, (event.pointerCount - 1).coerceAtLeast(0))
            return if (idx in 0 until event.pointerCount && isStylusToolType(event.getToolType(idx))) idx else -1
        }
        for (i in 0 until event.pointerCount) {
            if (isStylusToolType(event.getToolType(i))) {
                return i
            }
        }
        return -1
    }

    fun isStylusEvent(event: MotionEvent): Boolean {
        return findStylusPointerIndex(event) >= 0
    }

    fun onStylusHandwritingStarted(@Suppress("UNUSED_PARAMETER") grid: KeyboardHitboxGrid?): Boolean {
        if (!isStylusEnabled()) return false
        activeStroke.clear()
        activeStylusPointerId = MotionEvent.INVALID_POINTER_ID
        isHandwritingSessionActive = true
        return true
    }

    fun onStylusMotionEvent(event: MotionEvent, grid: KeyboardHitboxGrid?): Boolean {
        if (!isStylusEnabled()) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                if (idx !in 0 until event.pointerCount || !isStylusToolType(event.getToolType(idx))) {
                    return false
                }
                activeStylusPointerId = event.getPointerId(idx)
                activeStroke.clear()
                isHandwritingSessionActive = true
                activeStroke.add(TrajectoryPoint(event.getX(idx), event.getY(idx), event.eventTime))
                onTrailUpdated(activeStroke.toList())
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val idx = findStylusPointerIndex(event)
                if (idx < 0) return false
                if (activeStylusPointerId == MotionEvent.INVALID_POINTER_ID) {
                    activeStylusPointerId = event.getPointerId(idx)
                }
                if (!isHandwritingSessionActive) {
                    isHandwritingSessionActive = true
                }
                activeStroke.add(TrajectoryPoint(event.getX(idx), event.getY(idx), event.eventTime))
                onTrailUpdated(activeStroke.toList())
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val idx = event.actionIndex
                if (idx !in 0 until event.pointerCount) return false
                val pointerId = event.getPointerId(idx)
                if (activeStylusPointerId != MotionEvent.INVALID_POINTER_ID) {
                    if (pointerId != activeStylusPointerId) {
                        return false
                    }
                    if (!isStylusToolType(event.getToolType(idx))) {
                        finishHandwritingSession()
                        return false
                    }
                } else if (!isStylusToolType(event.getToolType(idx))) {
                    return false
                }
                activeStroke.add(TrajectoryPoint(event.getX(idx), event.getY(idx), event.eventTime))
                val strokeSnapshot = activeStroke.toList()
                finishHandwritingSession()
                processCompletedStroke(strokeSnapshot, grid)
                return true
            }
            MotionEvent.ACTION_UP -> {
                val idx = if (activeStylusPointerId != MotionEvent.INVALID_POINTER_ID) {
                    event.findPointerIndex(activeStylusPointerId)
                } else {
                    val candidate = event.actionIndex.takeIf { it in 0 until event.pointerCount } ?: 0
                    if (candidate in 0 until event.pointerCount && isStylusToolType(event.getToolType(candidate))) {
                        candidate
                    } else {
                        -1
                    }
                }
                if (idx !in 0 until event.pointerCount || !isStylusToolType(event.getToolType(idx))) {
                    if (isHandwritingSessionActive) {
                        finishHandwritingSession()
                    }
                    return false
                }
                activeStroke.add(TrajectoryPoint(event.getX(idx), event.getY(idx), event.eventTime))
                val strokeSnapshot = activeStroke.toList()
                finishHandwritingSession()
                processCompletedStroke(strokeSnapshot, grid)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (!isHandwritingSessionActive && !isStylusEvent(event)) return false
                finishHandwritingSession()
                return true
            }
        }
        return false
    }

    fun finishHandwritingSession() {
        activeStroke.clear()
        activeStylusPointerId = MotionEvent.INVALID_POINTER_ID
        isHandwritingSessionActive = false
        onTrailUpdated(emptyList())
    }

    private fun processCompletedStroke(
        stroke: List<TrajectoryPoint>,
        grid: KeyboardHitboxGrid?,
    ) {
        if (stroke.isEmpty()) return

        val inkFile = resolveInkModelFile()
        val decoder = inkModelDecoder
        if (inkFile != null && inkFile.exists() && inkFile.isFile && decoder != null) {
            val recognized = runCatching { decoder(stroke, inkFile) }.getOrNull()
            if (!recognized.isNullOrBlank()) {
                onCommitRecognizedText(recognized)
                return
            }
        }

        if (grid == null) return

        val first = stroke.first()
        val last = stroke.last()
        val spanDistance = hypot((last.x - first.x).toDouble(), (last.y - first.y).toDouble())
        val firstKey = grid.hitTestKey(first.x, first.y)
        val lastKey = grid.hitTestKey(last.x, last.y)

        if (stroke.size >= 3 &&
            firstKey != null &&
            lastKey != null &&
            firstKey.lowerKey != lastKey.lowerKey &&
            spanDistance >= MIN_GLIDE_SPAN_PX
        ) {
            onFallbackGlideTrajectory(stroke, grid)
            return
        }

        val targetKey = lastKey ?: firstKey ?: return
        onFallbackKeyTap(targetKey)
    }

    private companion object {
        private const val MIN_GLIDE_SPAN_PX = 32.0
    }
}
