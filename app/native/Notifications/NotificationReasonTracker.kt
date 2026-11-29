package com.package.name.notifications

import java.util.concurrent.ConcurrentHashMap

class NotificationReasonTracker {
    private val reasonIds = ConcurrentHashMap<String, Int>()

    fun getNotificationId(reason: String): Int? = reasonIds[reason]

    fun resolveNotificationId(
        reason: String,
        requestedId: Int,
        overrideExisting: Boolean,
    ): Int {
        if (!overrideExisting) return requestedId
        return reasonIds[reason] ?: requestedId
    }

    fun record(reason: String, notificationId: Int) {
        if (reason.isBlank()) return
        reasonIds[reason] = notificationId
    }

    fun clear(reason: String) {
        if (reason.isBlank()) return
        reasonIds.remove(reason)
    }

    fun clearAll() {
        reasonIds.clear()
    }

    companion object {
        val DEFAULT_REASONS: Set<String> = setOf(
            "cryptos",
            "allNotifications",
            "streamers",
            "locationEnabled",
            "noInternetConnection",
            "batteryAlerts",
            "downDetector",
        )
    }
}
