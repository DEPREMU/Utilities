package com.package.name.keyboard.models

import kotlin.math.hypot

internal object SpatialKeyModel {
    private data class KeyPoint(
        val x: Double,
        val y: Double,
    )

    private val qwertyPositions: Map<Char, KeyPoint> = buildPositionMap(
        rows = listOf(
            "qwertyuiop",
            "asdfghjklñ",
            "zxcvbnm",
        ),
        rowOffsets = doubleArrayOf(0.0, 0.25, 1.0),
    )

    private val qwertzPositions: Map<Char, KeyPoint> = buildPositionMap(
        rows = listOf(
            "qwertzuiop",
            "asdfghjklñ",
            "yxcvbnm",
        ),
        rowOffsets = doubleArrayOf(0.0, 0.25, 1.0),
    )

    private val azertyPositions: Map<Char, KeyPoint> = buildPositionMap(
        rows = listOf(
            "azertyuiop",
            "qsdfghjklm",
            "wxcvbnñ",
        ),
        rowOffsets = doubleArrayOf(0.0, 0.25, 1.0),
    )

    fun distance(
        a: Char,
        b: Char,
        style: LayoutStyle = LayoutStyle.QWERTY,
    ): Double? {
        val positions = positionsFor(style)
        val p1 = positions[a.lowercaseChar()] ?: return null
        val p2 = positions[b.lowercaseChar()] ?: return null
        return hypot(p1.x - p2.x, p1.y - p2.y)
    }

    fun areAdjacent(
        a: Char,
        b: Char,
        style: LayoutStyle = LayoutStyle.QWERTY,
    ): Boolean {
        val dist = distance(a, b, style) ?: return false
        return dist <= ADJACENCY_THRESHOLD
    }

    fun proximityBonus(
        a: Char,
        b: Char,
        style: LayoutStyle = LayoutStyle.QWERTY,
    ): Double {
        val dist = distance(a, b, style) ?: return 0.0
        if (dist == 0.0) return 1.0
        if (dist > ADJACENCY_THRESHOLD) return 0.0
        return (1.0 - (dist / (ADJACENCY_THRESHOLD + 0.5))).coerceIn(0.0, 1.0)
    }

    fun normalizedPosition(
        ch: Char,
        style: LayoutStyle = LayoutStyle.QWERTY,
    ): Pair<Double, Double>? {
        val pos = positionsFor(style)[ch.lowercaseChar()] ?: return null
        return ((pos.x + 0.5) / 10.0).coerceIn(0.0, 1.0) to ((pos.y + 0.5) / 4.0).coerceIn(0.0, 1.0)
    }

    private fun positionsFor(style: LayoutStyle): Map<Char, KeyPoint> {
        return when (style) {
            LayoutStyle.QWERTZ -> qwertzPositions
            LayoutStyle.AZERTY -> azertyPositions
            LayoutStyle.QWERTY, LayoutStyle.CUSTOM -> qwertyPositions
        }
    }

    private fun buildPositionMap(
        rows: List<String>,
        rowOffsets: DoubleArray,
    ): Map<Char, KeyPoint> {
        val map = HashMap<Char, KeyPoint>(32)
        rows.forEachIndexed { rowIndex, chars ->
            val offset = rowOffsets.getOrElse(rowIndex) { 0.0 }
            chars.forEachIndexed { colIndex, ch ->
                map[ch] = KeyPoint(x = colIndex + offset, y = rowIndex.toDouble())
            }
        }
        return map
    }

    private const val ADJACENCY_THRESHOLD = 1.45
}
