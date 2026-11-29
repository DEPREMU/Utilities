package com.package.name.keyboard

import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.ReadableArray
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.ReadableType
import com.package.name.keyboard.contracts.KeyboardCommandRepository
import com.package.name.keyboard.state.ClipboardRepository

class KeyboardModule(
    reactContext: ReactApplicationContext,
) : ReactContextBaseJavaModule(reactContext) {
    private companion object {
        private const val MAX_LAYOUT_ROWS = 8
        private const val MAX_LAYOUT_KEYS_PER_ROW = 24
    }

    override fun getName(): String = "KeyboardModule"

    @ReactMethod
    fun sendKey(
        key: String,
        promise: Promise,
    ) {
        KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.CommitText(key))
        promise.resolve("Key sent: $key")
    }

    @ReactMethod
    fun backspace(promise: Promise) {
        KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.Delete)
        promise.resolve(true)
    }

    @ReactMethod
    fun enter(promise: Promise) {
        KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.Enter)
        promise.resolve(true)
    }

    @ReactMethod
    fun setLayout(
        layout: ReadableArray,
        promise: Promise,
    ) {
        try {
            val parsedLayout = parseLayout(layout)
            if (parsedLayout.isEmpty()) {
                promise.reject("ERROR_SET_LAYOUT", "Layout cannot be empty")
                return
            }
            KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.SetLayout(parsedLayout))
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("ERROR_SET_LAYOUT", e)
        }
    }

    @ReactMethod
    fun resetLayout(promise: Promise) {
        KeyboardCommandRepository.sendCommand(KeyboardCommandRepository.Command.ResetLayout)
        promise.resolve(true)
    }

    @ReactMethod
    fun setClipboardSuggestions(
        list: ReadableArray,
        promise: Promise,
    ) {
        try {
            val items = buildList {
                for (i in 0 until list.size()) {
                    when (list.getType(i)) {
                        ReadableType.String -> {
                            list.getString(i)?.trim()?.takeIf { it.isNotEmpty() }?.let { content ->
                                add(ClipboardRepository.ClipboardEntry(id = null, content = content))
                            }
                        }
                        ReadableType.Map -> {
                            parseClipboardItem(list.getMap(i))?.let { add(it) }
                        }
                        else -> Unit
                    }
                }
            }
            CustomKeyboard.setClipboardSuggestionsFromModule(items)
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("ERROR_CLIPBOARD_SUGGESTIONS", e)
        }
    }

    private fun parseClipboardItem(item: ReadableMap?): ClipboardRepository.ClipboardEntry? {
        if (item == null) return null

        val contentRaw = when {
            item.hasKey("content") && item.getType("content") == ReadableType.String -> item.getString("content")
            item.hasKey("text") && item.getType("text") == ReadableType.String -> item.getString("text")
            else -> null
        }

        val content = contentRaw?.trim()?.takeIf { it.isNotEmpty() } ?: return null

        val id = if (item.hasKey("id") && item.getType("id") == ReadableType.String) {
            item.getString("id")?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }

        return ClipboardRepository.ClipboardEntry(id = id, content = content)
    }

    private fun parseLayout(layout: ReadableArray): List<List<String>> {
        val totalRows = minOf(layout.size(), MAX_LAYOUT_ROWS)
        return buildList(totalRows) {
            for (i in 0 until totalRows) {
                val row = layout.getArray(i) ?: continue
                val keyCount = minOf(row.size(), MAX_LAYOUT_KEYS_PER_ROW)
                val keys = buildList(keyCount) {
                    for (j in 0 until keyCount) {
                        if (row.getType(j) == ReadableType.String) {
                            row.getString(j)?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
                        }
                    }
                }
                if (keys.isNotEmpty()) {
                    add(keys)
                }
            }
        }
    }
}
