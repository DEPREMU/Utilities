package com.package.name.backgroundservice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.package.name.common.Logger as Log

class ServiceReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val action = intent.action ?: return
        when (action) {
            Intent.ACTION_SCREEN_ON -> {
                Log.d(TAG, "Screen ON event, sending resume event to React Native")
                BackgroundServiceModule.sendEvent(EVENT_SUSPEND_RESUME, STATE_RESUMED)
            }

            Intent.ACTION_SCREEN_OFF -> {
                Log.d(TAG, "Screen OFF event, sending suspend event to React Native")
                BackgroundServiceModule.sendEvent(EVENT_SUSPEND_RESUME, STATE_SUSPENDED)
            }

            else -> {
                Log.d(TAG, "Ignoring action: $action")
            }
        }
    }

    companion object {
        private const val TAG = "ServiceReceiver"
        private const val EVENT_SUSPEND_RESUME = "onUpdateSuspendResume"
        private const val STATE_RESUMED = "resumed"
        private const val STATE_SUSPENDED = "suspended"
    }
}
