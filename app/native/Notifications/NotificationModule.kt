package com.package.name.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.ReadableArray
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.ReadableType
import com.package.name.R
import com.package.name.common.Logger as Log
import org.json.JSONArray
import org.json.JSONObject

class NotificationModule(
    reactContext: ReactApplicationContext,
) : ReactContextBaseJavaModule(reactContext) {

    private val reasonTracker = NotificationReasonTracker()

    init {
        Log.d(NAME, "NotificationModule initialized")
    }

    override fun getName(): String = NAME

    @ReactMethod
    fun createNotificationChannel(
        channelId: String,
        channelName: String,
        importance: Int,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val notificationManager = getNotificationManager()
        if (notificationManager == null) {
            Log.e(NAME, "NotificationManager unavailable. Cannot create notification channel.")
            return
        }

        val channel = NotificationChannel(channelId, channelName, importance).apply {
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        notificationManager.createNotificationChannel(channel)
        Log.d(NAME, "Channel created: $channelId")
    }

    @ReactMethod
    fun cancelPreviousReasonNotification(reasonNotification: String) {
        try {
            val prevNotifyId = reasonTracker.getNotificationId(reasonNotification) ?: return
            cancelNotification(prevNotifyId, reasonNotification)
            Log.d(NAME, "Cancelled previous notification for reason: $reasonNotification (id=$prevNotifyId)")
        } catch (e: Exception) {
            Log.e(NAME, "Error cancelling previous notification for reason: $reasonNotification", e)
        }
    }

    @ReactMethod
    fun sendNotification(
        notificationId: Int,
        title: String,
        message: String,
        channelId: String,
        reasonNotification: String,
        overrideNotification: Boolean,
        data: ReadableMap?,
        actions: ReadableArray?,
        promise: Promise,
    ) {
        if (!overrideNotification) {
            cancelPreviousReasonNotification(reasonNotification)
        }

        val context = reactApplicationContext
        val notificationManager = getNotificationManager()
        if (notificationManager == null) {
            Log.e(NAME, "NotificationManager unavailable. Cannot send notification.")
            promise.reject("NOTIFICATION_ERROR", "NotificationManager unavailable")
            return
        }

        try {
            val finalNotificationId = reasonTracker.resolveNotificationId(
                reason = reasonNotification,
                requestedId = notificationId,
                overrideExisting = overrideNotification,
            )

            val notificationBuilder = NotificationCompat.Builder(context, channelId)
                .setContentTitle(title)
                .setContentText(message)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setAutoCancel(true)
                .setPriority(
                    if (overrideNotification) {
                        NotificationCompat.PRIORITY_LOW
                    } else {
                        NotificationCompat.PRIORITY_DEFAULT
                    },
                )

            val openAppIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            if (openAppIntent != null) {
                val pendingFlags = pendingIntentImmutableFlags()
                val openAppPendingIntent = PendingIntent.getActivity(
                    context,
                    finalNotificationId,
                    openAppIntent,
                    pendingFlags,
                )
                notificationBuilder.setContentIntent(openAppPendingIntent)
            }

            val dataJsonString = serializeDataMap(data)
            addNotificationActions(
                context = context,
                builder = notificationBuilder,
                finalNotificationId = finalNotificationId,
                title = title,
                message = message,
                reasonNotification = reasonNotification,
                dataJsonString = dataJsonString,
                actions = actions,
            )

            notificationManager.notify(finalNotificationId, notificationBuilder.build())
            reasonTracker.record(reasonNotification, finalNotificationId)

            Log.d(NAME, "Notification sent successfully with ID: $finalNotificationId")
            promise.resolve(finalNotificationId)
        } catch (e: Exception) {
            Log.e(NAME, "Error sending notification", e)
            promise.reject("NOTIFICATION_ERROR", e.message, e)
        }
    }

    @ReactMethod
    fun cancelNotification(notificationId: Int, reasonNotification: String) {
        val notificationManager = getNotificationManager()
        if (notificationManager == null) {
            Log.e(NAME, "NotificationManager unavailable. Cannot cancel notification.")
            return
        }

        try {
            notificationManager.cancel(notificationId)
            reasonTracker.clear(reasonNotification)
            Log.d(NAME, "Notification cancelled: $notificationId")
        } catch (e: Exception) {
            Log.e(NAME, "Error cancelling notification $notificationId", e)
        }
    }

    @ReactMethod
    fun cancelAllNotifications() {
        val notificationManager = getNotificationManager()
        if (notificationManager == null) {
            Log.e(NAME, "NotificationManager unavailable. Cannot cancel all notifications.")
            return
        }

        notificationManager.cancelAll()
        reasonTracker.clearAll()
        Log.d(NAME, "All notifications cancelled")
    }

    private fun getNotificationManager(): NotificationManager? {
        return reactApplicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
    }

    private fun addNotificationActions(
        context: Context,
        builder: NotificationCompat.Builder,
        finalNotificationId: Int,
        title: String,
        message: String,
        reasonNotification: String,
        dataJsonString: String,
        actions: ReadableArray?,
    ) {
        if (actions == null || actions.size() == 0) {
            return
        }

        val pendingFlags = pendingIntentImmutableFlags()
        for (i in 0 until actions.size()) {
            try {
                val action = actions.getMap(i) ?: continue
                val actionId = action.getString("actionId")
                val actionTitle = action.getString("title")
                if (actionId == null || actionTitle == null) {
                    Log.w(NAME, "Action $i has null actionId or title")
                    continue
                }

                val iconResId = ICON_RESOURCE_MAP[action.getString("icon")] ?: android.R.drawable.ic_dialog_info
                val actionIntent = Intent(context, NotificationActionReceiver::class.java).apply {
                    putExtra("actionId", actionId)
                    putExtra("notificationId", finalNotificationId)
                    putExtra("title", title)
                    putExtra("message", message)
                    putExtra("reasonNotification", reasonNotification)
                    putExtra("data", dataJsonString)
                }

                val actionPendingIntent = PendingIntent.getBroadcast(
                    context,
                    finalNotificationId * ACTION_REQUEST_CODE_MULTIPLIER + i,
                    actionIntent,
                    pendingFlags,
                )

                builder.addAction(iconResId, actionTitle, actionPendingIntent)
            } catch (e: Exception) {
                Log.e(NAME, "Error processing action $i", e)
            }
        }
    }

    private fun serializeDataMap(data: ReadableMap?): String {
        if (data == null) return "{}"
        return try {
            readableMapToJson(data).toString()
        } catch (e: Exception) {
            Log.e(NAME, "Error converting data to JSON: ${e.message}")
            "{}"
        }
    }

    private fun readableMapToJson(readableMap: ReadableMap): JSONObject {
        val json = JSONObject()
        val iterator = readableMap.keySetIterator()

        while (iterator.hasNextKey()) {
            val key = iterator.nextKey()
            when (readableMap.getType(key)) {
                ReadableType.Null -> json.put(key, JSONObject.NULL)
                ReadableType.Boolean -> json.put(key, readableMap.getBoolean(key))
                ReadableType.Number -> json.put(key, readableMap.getDouble(key))
                ReadableType.String -> json.put(key, readableMap.getString(key))
                ReadableType.Map -> readableMap.getMap(key)?.let { json.put(key, readableMapToJson(it)) }
                ReadableType.Array -> readableMap.getArray(key)?.let { json.put(key, readableArrayToJson(it)) }
            }
        }
        return json
    }

    private fun readableArrayToJson(readableArray: ReadableArray): JSONArray {
        val jsonArray = JSONArray()
        for (i in 0 until readableArray.size()) {
            when (readableArray.getType(i)) {
                ReadableType.Null -> jsonArray.put(JSONObject.NULL)
                ReadableType.Boolean -> jsonArray.put(readableArray.getBoolean(i))
                ReadableType.Number -> jsonArray.put(readableArray.getDouble(i))
                ReadableType.String -> jsonArray.put(readableArray.getString(i))
                ReadableType.Map -> readableArray.getMap(i)?.let { jsonArray.put(readableMapToJson(it)) }
                ReadableType.Array -> readableArray.getArray(i)?.let { jsonArray.put(readableArrayToJson(it)) }
            }
        }
        return jsonArray
    }

    private fun pendingIntentImmutableFlags(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
    }

    companion object {
        const val NAME = "NotificationModule"
        private const val ACTION_REQUEST_CODE_MULTIPLIER = 100

        private val ICON_RESOURCE_MAP: Map<String, Int> = mapOf(
            "pause" to android.R.drawable.ic_media_pause,
            "play" to android.R.drawable.ic_media_play,
            "stop" to android.R.drawable.ic_menu_close_clear_cancel,
            "delete" to android.R.drawable.ic_menu_delete,
            "info" to android.R.drawable.ic_dialog_info,
            "settings" to android.R.drawable.ic_menu_preferences,
        )
    }
}
