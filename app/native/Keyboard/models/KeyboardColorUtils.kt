package com.package.name.keyboard.models

import java.util.Locale

internal object KeyboardColorUtils {
    fun blendColors(a: Int, b: Int, t: Float): Int {
        val clamped = t.coerceIn(0f, 1f)
        val aa = (a ushr 24) and 0xFF
        val ar = (a ushr 16) and 0xFF
        val ag = (a ushr 8) and 0xFF
        val ab = a and 0xFF

        val ba = (b ushr 24) and 0xFF
        val br = (b ushr 16) and 0xFF
        val bg = (b ushr 8) and 0xFF
        val bb = b and 0xFF

        val alpha = (aa + ((ba - aa) * clamped)).toInt() and 0xFF
        val red = (ar + ((br - ar) * clamped)).toInt() and 0xFF
        val green = (ag + ((bg - ag) * clamped)).toInt() and 0xFF
        val blue = (ab + ((bb - ab) * clamped)).toInt() and 0xFF

        return (alpha shl 24) or (red shl 16) or (green shl 8) or blue
    }

    fun isColorDark(color: Int): Boolean {
        val r = ((color ushr 16) and 0xFF) / 255.0
        val g = ((color ushr 8) and 0xFF) / 255.0
        val b = (color and 0xFF) / 255.0
        val luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b
        return luminance < 0.5
    }

    fun parseHexColorOrNull(raw: String): Int? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("#")) return null
        val hex = trimmed.substring(1)
        return when (hex.length) {
            6 -> {
                val rgb = hex.toLongOrNull(16) ?: return null
                (0xFF000000L or rgb).toInt()
            }
            8 -> {
                val argb = hex.toLongOrNull(16) ?: return null
                argb.toInt()
            }
            else -> null
        }
    }

    fun formatHexColor(color: Int, emptyIfZero: Boolean = false): String {
        if (emptyIfZero && color == 0) return ""
        return String.format(Locale.ROOT, "#%06X", 0xFFFFFF and color)
    }
}
