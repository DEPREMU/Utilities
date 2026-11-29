package com.package.name.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.facebook.react.bridge.Arguments
import com.package.name.backgroundservice.BackgroundServiceModule
import com.package.name.common.Logger as Log
import org.json.JSONObject

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val actionId = intent.getStringExtra(EXTRA_ACTION_ID)
            ?.takeIf { it in SUPPORTED_ACTIONS }
            ?: return

        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
        val title = intent.getStringExtra(EXTRA_TITLE) ?: ""
        val message = intent.getStringExtra(EXTRA_MESSAGE) ?: ""
        val reasonNotification = intent.getStringExtra(EXTRA_REASON_NOTIFICATION) ?: ""
        val dataJsonString = intent.getStringExtra(EXTRA_DATA) ?: "{}"

        Log.d(TAG, "Action received: $actionId for notification $notificationId")

        if (actionId in OPEN_APP_ACTIONS) {
            launchAppForAction(context, actionId, notificationId, reasonNotification)
        }

        val dataMap = parseDataMap(dataJsonString)
        val params = Arguments.createMap().apply {
            putString(EXTRA_ACTION_ID, actionId)
            putInt(EXTRA_NOTIFICATION_ID, notificationId)
            putString(EXTRA_TITLE, title)
            putString(EXTRA_MESSAGE, message)
            putString(EXTRA_REASON_NOTIFICATION, reasonNotification)
            putMap(EXTRA_DATA, dataMap)
        }

        BackgroundServiceModule.sendEvent(EVENT_NOTIFICATION_ACTION, params)
    }

    private fun launchAppForAction(
        context: Context,
        actionId: String,
        notificationId: Int,
        reasonNotification: String,
    ) {
        try {
            val packageName = context.packageName
            val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)?.apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
                )
                putExtra("openSettings", true)
                putExtra(EXTRA_ACTION_ID, actionId)
                putExtra(EXTRA_NOTIFICATION_ID, notificationId)
                putExtra(EXTRA_REASON_NOTIFICATION, reasonNotification)
            }

            if (launchIntent != null) {
                context.startActivity(launchIntent)
            } else {
                Log.e(TAG, "Could not get launch intent for package: $packageName")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error opening app for notification action", e)
        }
    }

    private fun parseDataMap(dataJsonString: String) = Arguments.createMap().apply {
        try {
            val jsonObject = JSONObject(dataJsonString)
            val keys = jsonObject.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                when (val value = jsonObject.get(key)) {
                    JSONObject.NULL -> putNull(key)
                    is String -> putString(key, value)
                    is Int -> putInt(key, value)
                    is Long -> putDouble(key, value.toDouble())
                    is Double -> putDouble(key, value)
                    is Boolean -> putBoolean(key, value)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing action data JSON: ${e.message}")
        }
    }

    companion object {
        private const val TAG = "NotificationAction"
        private const val EVENT_NOTIFICATION_ACTION = "onNotificationAction"
        private const val EXTRA_ACTION_ID = "actionId"
        private const val EXTRA_NOTIFICATION_ID = "notificationId"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_MESSAGE = "message"
        private const val EXTRA_REASON_NOTIFICATION = "reasonNotification"
        private const val EXTRA_DATA = "data"

        private val SUPPORTED_ACTIONS = setOf("pause", "stop", "dismiss", "info", "settings")
        private val OPEN_APP_ACTIONS = setOf("settings", "info")
    }
}
