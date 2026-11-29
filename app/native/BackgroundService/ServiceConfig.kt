package com.package.name.backgroundservice

import android.content.Intent

data class NotificationContent(
    val title: String = ForegroundDefaults.defaultTitle,
    val message: String = ForegroundDefaults.defaultMessage,
)

data class ClipboardConfig(
    val enabled: Boolean = false,
)

data class ForegroundConfig(
    val notification: NotificationContent = NotificationContent(),
    val clipboard: ClipboardConfig = ClipboardConfig(),
    val wasConfigured: Boolean = false,
) {
    companion object {
        fun merge(
            title: String?,
            message: String?,
            enableClipboard: Boolean?,
            existing: ForegroundConfig = ForegroundConfig(),
        ): ForegroundConfig {
            val notification = NotificationContent(
                title = title ?: existing.notification.title,
                message = message ?: existing.notification.message,
            )

            val clipboard = ClipboardConfig(
                enabled = enableClipboard ?: existing.clipboard.enabled,
            )

            return ForegroundConfig(
                notification = notification,
                clipboard = clipboard,
                wasConfigured = true,
            )
        }

        fun fromIntent(intent: Intent?, existing: ForegroundConfig = ForegroundConfig()): ForegroundConfig {
            if (intent == null) return existing

            val hasClipboardExtra = intent.hasExtra(ForegroundService.EXTRA_ENABLE_CLIPBOARD)
            val enableClipboard = if (hasClipboardExtra) {
                intent.getBooleanExtra(ForegroundService.EXTRA_ENABLE_CLIPBOARD, existing.clipboard.enabled)
            } else {
                null
            }

            return merge(
                title = intent.getStringExtra(ForegroundService.EXTRA_TITLE),
                message = intent.getStringExtra(ForegroundService.EXTRA_MESSAGE),
                enableClipboard = enableClipboard,
                existing = existing,
            )
        }
    }
}

object ForegroundDefaults {
    const val prefsName = "ForegroundServicePrefs"
    const val channelId = "ForegroundServiceChannel"
    const val notificationId = 198
    const val defaultTitle = "Service not running"
    const val defaultMessage = "Utilities may not be running in the background, open the app to ensure it continues running."
}
