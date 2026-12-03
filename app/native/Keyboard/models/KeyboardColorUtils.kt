package com.package.name.keyboard.models

import android.graphics.Color
import java.util.Locale
import kotlin.math.pow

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
        if (hex.any { !isHexDigit(it) }) return null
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

    private fun isHexDigit(ch: Char): Boolean {
        return ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'
    }

    fun formatHexColor(color: Int, emptyIfZero: Boolean = false): String {
        if (emptyIfZero && color == 0) return ""
        return String.format(Locale.ROOT, "#%06X", 0xFFFFFF and color)
    }

    fun opaqueColor(color: Int): Int = 0xFF000000.toInt() or (color and 0xFFFFFF)

    fun relativeLuminance(color: Int): Double {
        fun linearize(channel: Int): Double {
            val srgb = (channel and 0xFF) / 255.0
            return if (srgb <= 0.03928) srgb / 12.92 else ((srgb + 0.055) / 1.055).pow(2.4)
        }
        val r = linearize(color ushr 16)
        val g = linearize(color ushr 8)
        val b = linearize(color)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    fun contrastRatio(foreground: Int, background: Int): Double {
        val l1 = relativeLuminance(opaqueColor(foreground))
        val l2 = relativeLuminance(opaqueColor(background))
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    fun ensureMinimumContrast(
        foreground: Int,
        background: Int,
        minContrast: Double = 4.5,
    ): Int {
        val fg = opaqueColor(foreground)
        val bg = opaqueColor(background)
        if (contrastRatio(fg, bg) >= minContrast) return fg

        val whiteContrast = contrastRatio(Color.WHITE, bg)
        val blackContrast = contrastRatio(Color.BLACK, bg)
        val target = if (whiteContrast >= blackContrast) Color.WHITE else Color.BLACK

        var low = 0f
        var high = 1f
        var best = target
        repeat(16) {
            val mid = (low + high) * 0.5f
            val candidate = opaqueColor(blendColors(fg, target, mid))
            if (contrastRatio(candidate, bg) >= minContrast) {
                best = candidate
                high = mid
            } else {
                low = mid
            }
        }
        return if (contrastRatio(best, bg) >= minContrast) best else target
    }

    fun deriveWallpaperPalette(
        primaryColor: Int,
        secondaryColor: Int?,
        tertiaryColor: Int?,
        isDark: Boolean,
        fallbackBg: Int,
        fallbackKey: Int,
        fallbackAccent: Int,
        fallbackText: Int,
    ): IntArray {
        val primary = opaqueColor(primaryColor)
        val secondary = secondaryColor?.let(::opaqueColor) ?: primary
        val tertiary = tertiaryColor?.let(::opaqueColor) ?: secondary

        if (isDark) {
            var bg = opaqueColor(blendColors(fallbackBg, primary, 0.24f))
            if (relativeLuminance(bg) > 0.12) {
                bg = opaqueColor(blendColors(0xFF121212.toInt(), primary, 0.18f))
            }

            var keyBg = opaqueColor(blendColors(fallbackKey, secondary, 0.30f))
            if (relativeLuminance(keyBg) > 0.22) {
                keyBg = opaqueColor(blendColors(0xFF23252A.toInt(), secondary, 0.22f))
            }
            if (contrastRatio(keyBg, bg) < 1.15) {
                keyBg = opaqueColor(blendColors(keyBg, Color.WHITE, 0.10f))
            }

            var accent = tertiary
            if (relativeLuminance(accent) < 0.22) {
                accent = opaqueColor(blendColors(accent, Color.WHITE, 0.35f))
            }
            if (contrastRatio(accent, bg) < 2.0) {
                accent = opaqueColor(blendColors(fallbackAccent, tertiary, 0.55f))
            }

            val tintedText = opaqueColor(blendColors(fallbackText, primary, 0.12f))
            val text = ensureMinimumContrast(tintedText, keyBg, minContrast = 4.5)
            return intArrayOf(bg, keyBg, accent, text)
        }

        var bg = opaqueColor(blendColors(0xFFF3F4F6.toInt(), primary, 0.18f))
        if (relativeLuminance(bg) < 0.55) {
            bg = opaqueColor(blendColors(Color.WHITE, primary, 0.14f))
        }

        var keyBg = opaqueColor(blendColors(Color.WHITE, secondary, 0.14f))
        if (relativeLuminance(keyBg) < 0.65) {
            keyBg = opaqueColor(blendColors(Color.WHITE, secondary, 0.10f))
        }
        if (contrastRatio(keyBg, bg) < 1.10 && relativeLuminance(bg) > 0.85) {
            bg = opaqueColor(blendColors(bg, 0xFFE5E7EB.toInt(), 0.25f))
        }

        var accent = tertiary
        if (relativeLuminance(accent) > 0.45) {
            accent = opaqueColor(blendColors(accent, 0xFF14181F.toInt(), 0.40f))
        }
        if (contrastRatio(accent, bg) < 2.2) {
            accent = opaqueColor(blendColors(fallbackAccent, tertiary, 0.55f))
        }

        val tintedText = opaqueColor(blendColors(fallbackText, primary, 0.14f))
        val text = ensureMinimumContrast(tintedText, keyBg, minContrast = 4.5)
        return intArrayOf(bg, keyBg, accent, text)
    }
}
