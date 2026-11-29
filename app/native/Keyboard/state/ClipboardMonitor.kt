package com.package.name.keyboard.state

import android.content.ClipboardManager
import android.content.Context
import com.package.name.backgroundservice.ClipboardConfig
import com.package.name.common.Logger as Log

class ClipboardMonitor(context: Context) {
    private val appContext = context.applicationContext
    private val clipboardManager =
        appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    private val lock = Any()

    @Volatile
    private var enabled = false

    @Volatile
    private var onClipboardText: ((String) -> Unit)? = null

    private var isListenerRegistered = false

    private val listener = ClipboardManager.OnPrimaryClipChangedListener {
        if (!enabled) return@OnPrimaryClipChangedListener

        val manager = clipboardManager ?: return@OnPrimaryClipChangedListener
        val text = try {
            val clip = manager.primaryClip ?: return@OnPrimaryClipChangedListener
            if (clip.itemCount <= 0) return@OnPrimaryClipChangedListener
            clip.getItemAt(0)?.coerceToText(appContext)?.toString()
        } catch (e: SecurityException) {
            Log.w(TAG, "Clipboard access denied in background", e)
            null
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read clipboard item", e)
            null
        } ?: return@OnPrimaryClipChangedListener

        if (text.isBlank()) return@OnPrimaryClipChangedListener

        val callback = onClipboardText ?: return@OnPrimaryClipChangedListener
        Log.d(TAG, "Clipboard updated (length=${text.length})")
        callback.invoke(text)
    }

    fun start(
        settings: ClipboardConfig,
        onText: (String) -> Unit,
    ) {
        synchronized(lock) {
            val manager = clipboardManager
            enabled = manager != null && settings.enabled
            onClipboardText = if (enabled) onText else null
            if (enabled && manager != null && !isListenerRegistered) {
                manager.addPrimaryClipChangedListener(listener)
                isListenerRegistered = true
            } else if (!enabled && manager != null && isListenerRegistered) {
                manager.removePrimaryClipChangedListener(listener)
                isListenerRegistered = false
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            enabled = false
            onClipboardText = null
            if (isListenerRegistered) {
                clipboardManager?.removePrimaryClipChangedListener(listener)
                isListenerRegistered = false
            }
        }
    }

    fun destroy() {
        stop()
    }

    private companion object {
        private const val TAG = "ClipboardMonitor"
    }
}
