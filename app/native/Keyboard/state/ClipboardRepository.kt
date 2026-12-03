package com.package.name.keyboard.state

import android.content.ClipboardManager
import android.content.Context
import com.package.name.common.Logger as Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

object ClipboardRepository {

    data class ClipboardEntry(
        val id: String?,
        val content: String,
    )

    const val MAX_CLIPBOARD_ITEMS = 50

    private val _clipboardItems = MutableStateFlow<List<ClipboardEntry>>(emptyList())
    val clipboardItems: StateFlow<List<ClipboardEntry>> = _clipboardItems
    private val lock = Any()

    private fun sanitize(items: List<ClipboardEntry>): List<ClipboardEntry> {
        if (items.isEmpty()) return emptyList()
        val seenContent = LinkedHashSet<String>(minOf(items.size, MAX_CLIPBOARD_ITEMS))
        val out = ArrayList<ClipboardEntry>(minOf(items.size, MAX_CLIPBOARD_ITEMS))

        for (item in items) {
            val trimmed = item.content.trim()
            if (trimmed.isEmpty()) continue
            if (!seenContent.add(trimmed)) continue
            out.add(item.copy(content = trimmed))
            if (out.size >= MAX_CLIPBOARD_ITEMS) break
        }

        return out
    }

    fun setClipboardItems(items: List<ClipboardEntry>): Boolean {
        return synchronized(lock) {
            val sanitized = sanitize(items)
            if (_clipboardItems.value == sanitized) return@synchronized false
            _clipboardItems.value = sanitized
            true
        }
    }

    fun prependEntry(content: String, id: String? = null) {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return
        synchronized(lock) {
            val current = _clipboardItems.value
            val updated = ArrayList<ClipboardEntry>(minOf(current.size + 1, MAX_CLIPBOARD_ITEMS))
            updated.add(ClipboardEntry(id = id, content = trimmed))
            for (item in current) {
                if (updated.size >= MAX_CLIPBOARD_ITEMS) break
                if (item.content != trimmed) {
                    updated.add(item)
                }
            }
            if (updated == current) return
            _clipboardItems.value = updated
        }
    }

    fun removeEntry(id: String?, content: String) {
        synchronized(lock) {
            val current = _clipboardItems.value
            val updated = if (!id.isNullOrBlank()) {
                current.filter { it.id != id }
            } else {
                current.filter { it.content != content }
            }
            if (updated == current) return
            _clipboardItems.value = updated
        }
    }

    suspend fun loadSystemClipboard(context: Context): List<ClipboardEntry> {
        val appContext = context.applicationContext
        return withContext(Dispatchers.IO) {
            try {
                val clipboard =
                    appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        ?: return@withContext emptyList()
                val clip = clipboard.primaryClip ?: return@withContext emptyList()

                val collected = ArrayList<ClipboardEntry>(clip.itemCount)
                for (i in 0 until clip.itemCount) {
                    val text = clip.getItemAt(i).coerceToText(appContext)?.toString()?.trim()
                    if (!text.isNullOrEmpty()) {
                        collected.add(ClipboardEntry(id = null, content = text))
                    }
                }
                collected
            } catch (e: SecurityException) {
                Log.w("ClipboardRepository", "Clipboard read denied", e)
                emptyList()
            } catch (e: Exception) {
                Log.w("ClipboardRepository", "Failed to load system clipboard", e)
                emptyList()
            }
        }
    }

    fun updateFromSystem(items: List<ClipboardEntry>) {
        setClipboardItems(items)
    }
}
