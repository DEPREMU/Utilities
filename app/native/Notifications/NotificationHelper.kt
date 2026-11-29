package com.package.name.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import com.package.name.R
import com.package.name.backgroundservice.ForegroundDefaults
import com.package.name.backgroundservice.NotificationContent

class NotificationHelper(context: Context) {
    private val appContext = context.applicationContext
    private val manager: NotificationManager? =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    @Volatile
    private var isChannelCreated = false

    fun startForeground(
        service: Service,
        content: NotificationContent,
    ) {
        createChannelIfNeeded()
        val notification = buildNotification(content)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            service.startForeground(
                ForegroundDefaults.notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            service.startForeground(ForegroundDefaults.notificationId, notification)
        }
    }

    private fun buildNotification(content: NotificationContent): Notification {
        val notificationIntent =
            appContext.packageManager.getLaunchIntentForPackage(appContext.packageName)?.apply {
                flags =
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
            }

        val pendingIntentFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }

        val pendingIntent = notificationIntent?.let {
            PendingIntent.getActivity(appContext, 0, it, pendingIntentFlags)
        }

        return NotificationCompat
            .Builder(appContext, ForegroundDefaults.channelId)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentTitle(content.title)
            .setContentText(content.message)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun createChannelIfNeeded() {
        if (isChannelCreated || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val notificationManager = manager ?: return

        val channel = NotificationChannel(
            ForegroundDefaults.channelId,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_LOW,
        )
        notificationManager.createNotificationChannel(channel)
        isChannelCreated = true
    }

    private companion object {
        private const val CHANNEL_NAME = "Background Service"
    }
}
