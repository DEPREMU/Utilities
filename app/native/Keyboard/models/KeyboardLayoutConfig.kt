package com.package.name.keyboard.models

import com.package.name.keyboard.CustomKeyboard
import java.util.Locale

internal enum class LayoutStyle(val prefValue: String) {
    QWERTY("qwerty"),
    QWERTZ("qwertz"),
    AZERTY("azerty"),
    CUSTOM("custom"),
}

internal enum class SplitMode(val prefValue: String) {
    OFF("off"),
    AUTO("auto"),
    ALWAYS("always");

    companion object {
        fun fromPref(raw: String?): SplitMode {
            val normalized = raw?.trim()?.lowercase(Locale.ROOT)
            return entries.firstOrNull { it.prefValue == normalized } ?: AUTO
        }
    }
}

internal object KeyboardLayoutConfig {
    val defaultLayout: List<List<String>> = listOf(
        listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l", "ñ"),
        listOf("caps", "z", "x", "c", "v", "b", "n", "m", "backspace"),
        listOf("123", ",", "space", ".", "enter"),
    )

    val qwertyLayout: List<List<String>> = defaultLayout

    val qwertzLayout: List<List<String>> = listOf(
        listOf("q", "w", "e", "r", "t", "z", "u", "i", "o", "p"),
        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l", "ñ"),
        listOf("caps", "y", "x", "c", "v", "b", "n", "m", "backspace"),
        listOf("123", ",", "space", ".", "enter"),
    )

    val azertyLayout: List<List<String>> = listOf(
        listOf("a", "z", "e", "r", "t", "y", "u", "i", "o", "p"),
        listOf("q", "s", "d", "f", "g", "h", "j", "k", "l", "m"),
        listOf("caps", "w", "x", "c", "v", "b", "n", "ñ", "backspace"),
        listOf("123", ",", "space", ".", "enter"),
    )

    val numberRow: List<String> = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")

    val editingLayout: List<List<String>> = listOf(
        listOf("DOC_START", "SELECT_ALL", "DPAD_UP", "SELECT", "DOC_END"),
        listOf("HOME", "DPAD_LEFT", "DPAD_DOWN", "DPAD_RIGHT", "END"),
        listOf("UNDO", "REDO", "PASTE", "backspace"),
        listOf("abc", "space", "enter"),
    )

    fun withOptionalNumberRow(
        layout: List<List<String>>,
        showNumberRow: Boolean,
    ): List<List<String>> {
        if (!showNumberRow || layout.isEmpty()) return layout
        val firstRow = layout.first()
        if (firstRow == numberRow) return layout
        return buildList(layout.size + 1) {
            add(numberRow)
            addAll(layout)
        }
    }

    fun shouldUseSplitLayout(
        splitMode: SplitMode,
        surfaceWidthPx: Int,
        density: Float,
        isLandscape: Boolean,
    ): Boolean {
        return when (splitMode) {
            SplitMode.OFF -> false
            SplitMode.ALWAYS -> true
            SplitMode.AUTO -> {
                val widthDp = surfaceWidthPx.toFloat() / density.coerceAtLeast(1f)
                isLandscape || widthDp >= AUTO_SPLIT_MIN_WIDTH_DP
            }
        }
    }

    fun splitRowIndex(rowKeys: List<String>): Int {
        if (rowKeys.size <= 1) return rowKeys.size
        return (rowKeys.size + 1) / 2
    }

    private const val AUTO_SPLIT_MIN_WIDTH_DP = 600f

    val symbolsLayout: List<List<String>> = listOf(
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
        listOf("@", "#", "$", "&", "_", "-", "(", ")", "+", "%"),
        listOf("{&=", "\"", "*", "'", ":", "/", "!", "?", "+", "backspace"),
        listOf("abc", ",", "space", ".", "enter"),
    )

    val specialLayout: List<List<String>> = listOf(
        listOf("£", "€", "¥", "¢", "©", "®", "™", "~", "¿"),
        listOf("tab", "[", "]", "{", "}", "<", ">", "^", "¡"),
        listOf("123", "`", ";", "÷", "\\", "|", "¦", "¬", "backspace"),
        listOf("abc", "space", "×", "§", "¶", "°", "enter"),
    )

    val defaultTopRowMap: Map<String, List<String>> = mapOf(
        "q" to listOf("1"),
        "w" to listOf("2"),
        "e" to listOf("3", "é", "è", "ë", "ê"),
        "r" to listOf("4"),
        "t" to listOf("5"),
        "y" to listOf("6", "ý", "ÿ"),
        "u" to listOf("7", "ú", "ù", "ü", "û"),
        "i" to listOf("8", "í", "ì", "ï", "î"),
        "o" to listOf("9", "ó", "ò", "ö", "ô", "õ", "ø"),
        "p" to listOf("0"),
        "a" to listOf("@", "!", "á", "à", "ä", "â", "ã", "å"),
        "s" to listOf("#", "ß"),
        "d" to listOf("$"),
        "f" to listOf("&"),
        "g" to listOf("*"),
        "h" to listOf("-"),
        "j" to listOf("+"),
        "k" to listOf("="),
        "l" to listOf("_"),
        "z" to listOf("~", "ž", "ź", "ż"),
        "x" to listOf("`"),
        "c" to listOf("^", "ç"),
        "v" to listOf("%"),
        "b" to listOf("€"),
        "n" to listOf("£", "ñ"),
        "m" to listOf("¥"),
    )

    fun layoutToString(layout: List<List<String>>): String {
        return layout.joinToString(";\n") { row -> row.joinToString(",") }
    }

    fun parseLayoutString(raw: String?): List<List<String>>? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isBlank()) return null

        val parsed = trimmed.split(";", "\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { row ->
                val keys = row.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                keys.takeIf { it.isNotEmpty() }
            }

        return parsed.takeIf { it.isNotEmpty() }
    }

    fun parseKeyWeights(raw: String?): Map<String, Float> {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isBlank()) return emptyMap()

        val map = mutableMapOf<String, Float>()
        trimmed.split(";", "\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { pair ->
                val parts = pair.split("=").map { it.trim() }
                if (parts.size == 2) {
                    val key = parts[0].lowercase(Locale.ROOT)
                    val value = parts[1].toFloatOrNull()
                    if (key.isNotEmpty() && value != null && value.isFinite() && value > 0f) {
                        map[key] = value
                    }
                }
            }
        return map
    }

    fun parseTopRowMap(raw: String?): Map<String, List<String>>? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isBlank()) return null

        val map = mutableMapOf<String, List<String>>()
        trimmed.split(";", "\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { row ->
                val parts = row.split("=")
                if (parts.size == 2) {
                    val key = parts[0].trim().lowercase(Locale.ROOT)
                    val values = parts[1].split(",").map { it.trim() }.filter { it.isNotEmpty() }
                    if (key.isNotEmpty() && values.isNotEmpty()) {
                        map[key] = values
                    }
                }
            }
        return map.takeIf { it.isNotEmpty() }
    }

    fun defaultKeyWeight(normalizedLower: String, overrides: Map<String, Float>): Float {
        overrides[normalizedLower]?.takeIf { it.isFinite() && it > 0f }?.let { return it }
        return when (normalizedLower) {
            "backspace" -> 1.3f
            "enter" -> 1.2f
            "caps" -> 1.1f
            "space" -> 3f
            "123" -> 1.2f
            "abc", "{&=" -> 1.35f
            "tab" -> 1.4f
            "dpad_up", "dpad_down", "dpad_left", "dpad_right" -> 1.0f
            "select", "select_all", "home", "end", "doc_start", "doc_end", "undo", "redo", "paste" -> 1.15f
            else -> 1f
        }
    }

    fun displayLabel(value: String, mode: CustomKeyboard.CapsMode): String {
        return when (value.uppercase(Locale.ROOT)) {
            "DPAD_UP" -> "↑"
            "DPAD_DOWN" -> "↓"
            "DPAD_LEFT" -> "←"
            "DPAD_RIGHT" -> "→"
            "SELECT" -> "Sel"
            "SELECT_ALL" -> "All"
            "HOME" -> "Home"
            "END" -> "End"
            "DOC_START" -> "Top"
            "DOC_END" -> "Bot"
            "UNDO" -> "Undo"
            "REDO" -> "Redo"
            "PASTE" -> "Paste"
            else -> {
                if (value.length == 1 && value[0].isLetter()) {
                    when (mode) {
                        CustomKeyboard.CapsMode.OFF -> value.lowercase(Locale.ROOT)
                        CustomKeyboard.CapsMode.SINGLE, CustomKeyboard.CapsMode.LOCK -> value.uppercase(Locale.ROOT)
                    }
                } else {
                    value
                }
            }
        }
    }
}
