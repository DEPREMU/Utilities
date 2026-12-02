package com.package.name.keyboard.models

import android.graphics.RectF
import com.package.name.keyboard.CustomKeyboard
import java.util.Locale

internal enum class KeyRole {
    LETTER,
    NUMBER,
    MODIFIER,
    SPACE,
    BACKSPACE,
    ENTER,
    MODE_SWITCH,
    EDIT_ACTION,
}

internal enum class OneHandedMode(val prefValue: String) {
    OFF("off"),
    LEFT("left"),
    RIGHT("right");

    companion object {
        fun fromPref(raw: String?): OneHandedMode {
            val normalized = raw?.trim()?.lowercase(Locale.ROOT)
            return entries.firstOrNull { it.prefValue == normalized } ?: OFF
        }
    }
}

internal enum class GutterAction {
    FLIP_SIDE,
    EXPAND_FULL,
    OPEN_EDITING,
}

internal data class KeyHitbox(
    val rawKey: String,
    val lowerKey: String,
    val displayLabel: String,
    val bounds: RectF,
    val centerX: Float,
    val centerY: Float,
    val spatialX: Double,
    val spatialY: Double,
    val weight: Float,
    val hints: List<String>,
    val role: KeyRole,
)

internal data class GutterActionHitbox(
    val action: GutterAction,
    val bounds: RectF,
)

internal data class TrajectoryPoint(
    val x: Float,
    val y: Float,
    val timestampMs: Long,
)

internal data class KeyboardHitboxGrid(
    val mode: CustomKeyboard.InputMode,
    val oneHandedMode: OneHandedMode,
    val showNumberRow: Boolean,
    val surfaceBounds: RectF,
    val keyboardBounds: RectF,
    val gutterBounds: RectF?,
    val keys: List<KeyHitbox>,
    val gutterActions: List<GutterActionHitbox>,
    val splitMode: SplitMode = SplitMode.OFF,
    val centerGapBounds: RectF? = null,
) {
    fun hitTestKey(x: Float, y: Float): KeyHitbox? {
        if (centerGapBounds?.contains(x, y) == true) return null
        for (key in keys) {
            if (key.bounds.contains(x, y)) return key
        }
        if (!keyboardBounds.contains(x, y) || keys.isEmpty()) return null

        var nearest: KeyHitbox? = null
        var bestDistSq = Float.MAX_VALUE
        for (key in keys) {
            val clampedX = x.coerceIn(key.bounds.left, key.bounds.right)
            val clampedY = y.coerceIn(key.bounds.top, key.bounds.bottom)
            val dx = x - clampedX
            val dy = y - clampedY
            val distSq = dx * dx + dy * dy
            if (distSq < bestDistSq) {
                bestDistSq = distSq
                nearest = key
            }
        }
        return nearest
    }

    fun hitTestGutter(x: Float, y: Float): GutterActionHitbox? {
        for (action in gutterActions) {
            if (action.bounds.contains(x, y)) return action
        }
        return null
    }

    fun findKey(lowerKey: String): KeyHitbox? {
        return keys.firstOrNull { it.lowerKey == lowerKey }
    }

    companion object {
        fun build(
            rows: List<List<String>>,
            mode: CustomKeyboard.InputMode,
            capsMode: CustomKeyboard.CapsMode,
            oneHandedMode: OneHandedMode,
            oneHandedWidthFactor: Float,
            showNumberRow: Boolean,
            surfaceWidthPx: Int,
            surfaceHeightPx: Int,
            keyGapPx: Int,
            keyWeights: Map<String, Float> = emptyMap(),
            topRowMap: Map<String, List<String>> = KeyboardLayoutConfig.defaultTopRowMap,
            splitMode: SplitMode = SplitMode.OFF,
            splitGapPx: Int = 0,
        ): KeyboardHitboxGrid {
            val safeWidth = surfaceWidthPx.coerceAtLeast(1).toFloat()
            val safeHeight = surfaceHeightPx.coerceAtLeast(1).toFloat()
            val gap = keyGapPx.coerceAtLeast(0).toFloat()
            val surfaceBounds = RectF(0f, 0f, safeWidth, safeHeight)

            val clampedFactor = oneHandedWidthFactor.coerceIn(0.65f, 0.95f)
            val effectiveOneHanded = if (safeWidth <= 1f) OneHandedMode.OFF else oneHandedMode

            val keyboardBounds: RectF
            val gutterBounds: RectF?
            val gutterActions: List<GutterActionHitbox>

            when (effectiveOneHanded) {
                OneHandedMode.OFF -> {
                    keyboardBounds = RectF(0f, 0f, safeWidth, safeHeight)
                    gutterBounds = null
                    gutterActions = emptyList()
                }
                OneHandedMode.LEFT -> {
                    val kbWidth = safeWidth * clampedFactor
                    keyboardBounds = RectF(0f, 0f, kbWidth, safeHeight)
                    gutterBounds = RectF(kbWidth, 0f, safeWidth, safeHeight)
                    gutterActions = buildGutterActions(gutterBounds, gap)
                }
                OneHandedMode.RIGHT -> {
                    val kbLeft = safeWidth * (1f - clampedFactor)
                    gutterBounds = RectF(0f, 0f, kbLeft, safeHeight)
                    keyboardBounds = RectF(kbLeft, 0f, safeWidth, safeHeight)
                    gutterActions = buildGutterActions(gutterBounds, gap)
                }
            }

            val requestedSplitGap = splitGapPx.coerceAtLeast(0).toFloat()
            val isSplitActive =
                splitMode != SplitMode.OFF &&
                    effectiveOneHanded == OneHandedMode.OFF &&
                    requestedSplitGap > 0f &&
                    keyboardBounds.width() > requestedSplitGap + 120f
            val effectiveSplitMode = if (isSplitActive) splitMode else SplitMode.OFF
            val centerGapBounds = if (isSplitActive) {
                val halfGap = requestedSplitGap * 0.5f
                RectF(
                    keyboardBounds.centerX() - halfGap,
                    keyboardBounds.top,
                    keyboardBounds.centerX() + halfGap,
                    keyboardBounds.bottom,
                )
            } else {
                null
            }

            if (rows.isEmpty()) {
                return KeyboardHitboxGrid(
                    mode = mode,
                    oneHandedMode = effectiveOneHanded,
                    showNumberRow = showNumberRow,
                    surfaceBounds = surfaceBounds,
                    keyboardBounds = keyboardBounds,
                    gutterBounds = gutterBounds,
                    keys = emptyList(),
                    gutterActions = gutterActions,
                    splitMode = effectiveSplitMode,
                    centerGapBounds = centerGapBounds,
                )
            }

            val rowCount = rows.size
            val totalRowGap = gap * (rowCount - 1).coerceAtLeast(0)
            val rowHeight = ((keyboardBounds.height() - totalRowGap) / rowCount.toFloat()).coerceAtLeast(1f)
            val kbWidth = keyboardBounds.width().coerceAtLeast(1f)
            val kbHeight = keyboardBounds.height().coerceAtLeast(1f)
            val keys = ArrayList<KeyHitbox>(rowCount * 10)

            for (rowIndex in rows.indices) {
                val rowKeys = rows[rowIndex]
                if (rowKeys.isEmpty()) continue

                val rowTop = keyboardBounds.top + rowIndex * (rowHeight + gap)
                val rowBottom = (rowTop + rowHeight).coerceAtMost(keyboardBounds.bottom)

                if (centerGapBounds != null && rowKeys.size >= 2) {
                    val splitAt = KeyboardLayoutConfig.splitRowIndex(rowKeys).coerceIn(1, rowKeys.lastIndex)
                    val leftKeys = rowKeys.subList(0, splitAt)
                    val rightKeys = rowKeys.subList(splitAt, rowKeys.size)
                    appendClusterKeys(
                        clusterKeys = leftKeys,
                        clusterLeft = keyboardBounds.left,
                        clusterRight = centerGapBounds.left,
                        rowTop = rowTop,
                        rowBottom = rowBottom,
                        gap = gap,
                        keyboardBounds = keyboardBounds,
                        kbWidth = kbWidth,
                        kbHeight = kbHeight,
                        capsMode = capsMode,
                        keyWeights = keyWeights,
                        topRowMap = topRowMap,
                        outKeys = keys,
                    )
                    appendClusterKeys(
                        clusterKeys = rightKeys,
                        clusterLeft = centerGapBounds.right,
                        clusterRight = keyboardBounds.right,
                        rowTop = rowTop,
                        rowBottom = rowBottom,
                        gap = gap,
                        keyboardBounds = keyboardBounds,
                        kbWidth = kbWidth,
                        kbHeight = kbHeight,
                        capsMode = capsMode,
                        keyWeights = keyWeights,
                        topRowMap = topRowMap,
                        outKeys = keys,
                    )
                } else {
                    appendClusterKeys(
                        clusterKeys = rowKeys,
                        clusterLeft = keyboardBounds.left,
                        clusterRight = keyboardBounds.right,
                        rowTop = rowTop,
                        rowBottom = rowBottom,
                        gap = gap,
                        keyboardBounds = keyboardBounds,
                        kbWidth = kbWidth,
                        kbHeight = kbHeight,
                        capsMode = capsMode,
                        keyWeights = keyWeights,
                        topRowMap = topRowMap,
                        outKeys = keys,
                    )
                }
            }

            return KeyboardHitboxGrid(
                mode = mode,
                oneHandedMode = effectiveOneHanded,
                showNumberRow = showNumberRow,
                surfaceBounds = surfaceBounds,
                keyboardBounds = keyboardBounds,
                gutterBounds = gutterBounds,
                keys = keys,
                gutterActions = gutterActions,
                splitMode = effectiveSplitMode,
                centerGapBounds = centerGapBounds,
            )
        }

        private fun appendClusterKeys(
            clusterKeys: List<String>,
            clusterLeft: Float,
            clusterRight: Float,
            rowTop: Float,
            rowBottom: Float,
            gap: Float,
            keyboardBounds: RectF,
            kbWidth: Float,
            kbHeight: Float,
            capsMode: CustomKeyboard.CapsMode,
            keyWeights: Map<String, Float>,
            topRowMap: Map<String, List<String>>,
            outKeys: MutableList<KeyHitbox>,
        ) {
            if (clusterKeys.isEmpty()) return
            val clusterWidth = (clusterRight - clusterLeft).coerceAtLeast(1f)
            val totalColGap = gap * (clusterKeys.size - 1).coerceAtLeast(0)
            val availableWidth = (clusterWidth - totalColGap).coerceAtLeast(clusterKeys.size.toFloat())
            val weights = clusterKeys.map { raw ->
                KeyboardLayoutConfig.defaultKeyWeight(raw.lowercase(Locale.ROOT), keyWeights)
            }
            val totalWeight = weights.sum().coerceAtLeast(1f)

            var cursorX = clusterLeft
            for (colIndex in clusterKeys.indices) {
                val rawKey = clusterKeys[colIndex]
                val lowerKey = rawKey.lowercase(Locale.ROOT)
                val weight = weights[colIndex]
                val keyWidth = availableWidth * (weight / totalWeight)
                val keyRight = if (colIndex == clusterKeys.lastIndex) {
                    clusterRight
                } else {
                    (cursorX + keyWidth).coerceAtMost(clusterRight)
                }
                val bounds = RectF(cursorX, rowTop, keyRight, rowBottom)
                val centerX = bounds.centerX()
                val centerY = bounds.centerY()
                val spatialX = ((centerX - keyboardBounds.left) / kbWidth).toDouble().coerceIn(0.0, 1.0)
                val spatialY = ((centerY - keyboardBounds.top) / kbHeight).toDouble().coerceIn(0.0, 1.0)

                outKeys.add(
                    KeyHitbox(
                        rawKey = rawKey,
                        lowerKey = lowerKey,
                        displayLabel = KeyboardLayoutConfig.displayLabel(rawKey, capsMode),
                        bounds = bounds,
                        centerX = centerX,
                        centerY = centerY,
                        spatialX = spatialX,
                        spatialY = spatialY,
                        weight = weight,
                        hints = topRowMap[lowerKey].orEmpty(),
                        role = classifyKeyRole(lowerKey),
                    ),
                )
                cursorX = keyRight + gap
            }
        }

        private fun buildGutterActions(gutterBounds: RectF, gap: Float): List<GutterActionHitbox> {
            val actions = listOf(
                GutterAction.EXPAND_FULL,
                GutterAction.FLIP_SIDE,
                GutterAction.OPEN_EDITING,
            )
            val pad = gap.coerceAtLeast(4f)
            val innerLeft = (gutterBounds.left + pad).coerceAtMost(gutterBounds.right)
            val innerRight = (gutterBounds.right - pad).coerceAtLeast(innerLeft)
            val availableHeight = (gutterBounds.height() - pad * (actions.size + 1)).coerceAtLeast(actions.size.toFloat())
            val slotHeight = availableHeight / actions.size.toFloat()

            return actions.mapIndexed { index, action ->
                val top = gutterBounds.top + pad + index * (slotHeight + pad)
                val bottom = (top + slotHeight).coerceAtMost(gutterBounds.bottom - pad)
                GutterActionHitbox(
                    action = action,
                    bounds = RectF(innerLeft, top, innerRight, bottom.coerceAtLeast(top + 1f)),
                )
            }
        }

        internal fun classifyKeyRole(lowerKey: String): KeyRole {
            return when {
                lowerKey == "space" -> KeyRole.SPACE
                lowerKey == "backspace" -> KeyRole.BACKSPACE
                lowerKey == "enter" -> KeyRole.ENTER
                lowerKey == "123" || lowerKey == "abc" || lowerKey == "{&=" -> KeyRole.MODE_SWITCH
                lowerKey == "caps" || lowerKey == "tab" -> KeyRole.MODIFIER
                lowerKey in EDIT_ACTION_KEYS -> KeyRole.EDIT_ACTION
                lowerKey.length == 1 && lowerKey[0].isDigit() -> KeyRole.NUMBER
                lowerKey.length == 1 && lowerKey[0].isLetter() -> KeyRole.LETTER
                else -> KeyRole.MODIFIER
            }
        }

        private val EDIT_ACTION_KEYS = setOf(
            "dpad_up",
            "dpad_down",
            "dpad_left",
            "dpad_right",
            "select",
            "select_all",
            "home",
            "end",
            "doc_start",
            "doc_end",
            "undo",
            "redo",
            "paste",
        )
    }
}
