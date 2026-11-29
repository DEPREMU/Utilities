package com.package.name.backgroundservice

import android.content.Context
import androidx.core.content.edit

class ForegroundPreferences(context: Context) {
    private val appContext = context.applicationContext
    private val prefs by lazy {
        appContext.getSharedPreferences(ForegroundDefaults.prefsName, Context.MODE_PRIVATE)
    }

    fun load(): ForegroundConfig {
        val notification = NotificationContent(
            title = prefs.getString(KEY_TITLE, ForegroundDefaults.defaultTitle) ?: ForegroundDefaults.defaultTitle,
            message = prefs.getString(KEY_MESSAGE, ForegroundDefaults.defaultMessage) ?: ForegroundDefaults.defaultMessage,
        )

        val clipboard = ClipboardConfig(
            enabled = prefs.getBoolean(KEY_CLIPBOARD_ENABLED, false),
        )

        val wasConfigured = prefs.getBoolean(KEY_WAS_CONFIGURED, false)
        return ForegroundConfig(notification, clipboard, wasConfigured)
    }

    fun save(config: ForegroundConfig) {
        prefs.edit {
            putString(KEY_TITLE, config.notification.title)
            putString(KEY_MESSAGE, config.notification.message)
            putBoolean(KEY_CLIPBOARD_ENABLED, config.clipboard.enabled)
            putBoolean(KEY_WAS_CONFIGURED, config.wasConfigured)
        }
    }

    private companion object {
        private const val KEY_TITLE = "title"
        private const val KEY_MESSAGE = "message"
        private const val KEY_CLIPBOARD_ENABLED = "clipboardEnabled"
        private const val KEY_WAS_CONFIGURED = "wasConfigured"
    }
}
