package com.package.name.backgroundservice

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.WritableMap
import com.facebook.react.modules.core.DeviceEventManagerModule
import com.package.name.common.Logger as Log
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean

class BackgroundServiceModule(
    reactContext: ReactApplicationContext,
) : ReactContextBaseJavaModule(reactContext) {
    companion object {
        const val NAME = "BackgroundServiceModule"
        private const val MAX_PENDING_EVENTS = 100
        private const val QUERY_APP_STATE_EVENT = "queryAppState"

        @Volatile
        private var reactContext: ReactApplicationContext? = null
        private val pendingEvents = ArrayDeque<Pair<String, WritableMap?>>()

        val isReactAlive = AtomicBoolean(false)

        private fun tryEmitEvent(
            eventName: String,
            params: WritableMap?,
        ): Boolean {
            val context = reactContext ?: return false
            if (!context.hasActiveReactInstance()) return false
            if (!isReactAlive.get() && eventName != QUERY_APP_STATE_EVENT) return false

            return try {
                val safeParams = params ?: Arguments.createMap()
                context
                    .getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
                    .emit(eventName, safeParams)

                Log.d(NAME, "Event $eventName emitted to JS")
                true
            } catch (error: Exception) {
                Log.w(NAME, "Failed to emit event $eventName: ${error.message}")
                false
            }
        }

        private fun enqueueEvent(
            eventName: String,
            params: WritableMap?,
        ) {
            synchronized(pendingEvents) {
                if (pendingEvents.size >= MAX_PENDING_EVENTS) {
                    pendingEvents.removeFirst()
                }
                pendingEvents.addLast(eventName to params)
            }
        }

        fun flushPendingEvents() {
            val context = reactContext ?: return
            if (!isReactAlive.get()) return

            context.runOnUiQueueThread {
                while (true) {
                    val next = synchronized(pendingEvents) {
                        if (pendingEvents.isEmpty()) null else pendingEvents.removeFirst()
                    } ?: break

                    val (eventName, params) = next
                    if (!tryEmitEvent(eventName, params)) {
                        synchronized(pendingEvents) {
                            if (pendingEvents.size < MAX_PENDING_EVENTS) {
                                pendingEvents.addFirst(next)
                            }
                        }
                        return@runOnUiQueueThread
                    }
                }
            }
        }

        fun sendEvent(
            eventName: String,
            params: WritableMap?,
        ) {
            val context = reactContext

            if (context == null) {
                if (eventName != QUERY_APP_STATE_EVENT) {
                    enqueueEvent(eventName, params)
                }
                return
            }

            context.runOnUiQueueThread {
                if (tryEmitEvent(eventName, params)) {
                    return@runOnUiQueueThread
                }
                if (eventName == QUERY_APP_STATE_EVENT) {
                    return@runOnUiQueueThread
                }

                enqueueEvent(eventName, params)
                Log.w(NAME, "Could not emit, queued event $eventName")
            }
        }

        fun sendEvent(
            eventName: String,
            state: String,
        ) {
            val params = Arguments.createMap().apply {
                putString("state", state)
            }
            sendEvent(eventName, params)
        }
    }

    private var title: String = ForegroundDefaults.defaultTitle
    private var message: String = ForegroundDefaults.defaultMessage

    init {
        Companion.reactContext = reactApplicationContext
        Companion.flushPendingEvents()
        Log.d(NAME, "BackgroundServiceModule initialized")
    }

    override fun invalidate() {
        if (Companion.reactContext === reactApplicationContext) {
            Companion.reactContext = null
            isReactAlive.set(false)
        }
        super.invalidate()
    }

    override fun getName(): String = NAME

    @ReactMethod
    fun start(
        titleNotification: String,
        messageNotification: String,
    ) {
        title = titleNotification
        message = messageNotification

        val preferences = ForegroundPreferences(reactApplicationContext)
        val currentConfig = preferences.load()
        val updatedConfig = currentConfig.copy(
            notification = NotificationContent(
                title = titleNotification,
                message = messageNotification,
            ),
            wasConfigured = true,
        )
        preferences.save(updatedConfig)

        Log.d(NAME, "Starting foreground service")
        ForegroundService.start(reactApplicationContext, updatedConfig)
    }

    @ReactMethod
    fun stop() {
        val serviceIntent = Intent(reactApplicationContext, ForegroundService::class.java)
        reactApplicationContext.stopService(serviceIntent)
        Log.d(NAME, "Foreground service stopped")
    }

    @ReactMethod
    fun startClipboardService() {
        Log.d(NAME, "startClipboardService() called")
        val config = buildClipboardConfig(enabled = true)

        try {
            val startedInRunningService = ForegroundService.setClipboardMonitoringEnabled(enabled = true)
            if (!startedInRunningService) {
                ForegroundService.start(reactApplicationContext, config)
            }
            Log.d(NAME, "Clipboard monitoring started")
        } catch (e: Exception) {
            Log.e(NAME, "Error starting clipboard service: ${e.message}")
        }
    }

    @ReactMethod
    fun stopClipboardService() {
        Log.d(NAME, "Stopping clipboard monitoring (service will continue)")
        try {
            val stoppedInRunningService = ForegroundService.setClipboardMonitoringEnabled(enabled = false)
            if (!stoppedInRunningService) {
                Log.d(NAME, "Foreground service is not running, nothing to stop")
                return
            }
            Log.d(NAME, "Clipboard monitoring stopped")
        } catch (e: Exception) {
            Log.e(NAME, "Error stopping clipboard service: ${e.message}")
        }
    }

    @ReactMethod
    fun isRunning(promise: Promise) {
        Log.d(NAME, "isRunning() called")
        try {
            if (ForegroundService.isServiceRunning()) {
                promise.resolve(true)
                return
            }

            val activityManager =
                reactApplicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (activityManager == null) {
                promise.resolve(false)
                return
            }

            @Suppress("DEPRECATION")
            val services = activityManager.getRunningServices(Int.MAX_VALUE)
            val isServiceRunning = services.any { serviceInfo ->
                serviceInfo.service.className == ForegroundService::class.java.name
            }

            Log.d(NAME, "Service running: $isServiceRunning")
            promise.resolve(isServiceRunning)
        } catch (e: Exception) {
            Log.e(NAME, "Error checking service: ${e.message}")
            promise.reject("ERROR_CHECKING_SERVICE", e.message, e)
        }
    }

    @ReactMethod
    fun getMethods(promise: Promise) {
        Log.d(NAME, "getMethods() called")
        val methods = mapOf(
            "start" to "available",
            "stop" to "available",
            "startClipboardService" to "available",
            "stopClipboardService" to "available",
            "isRunning" to "available",
            "getMethods" to "available",
            "setClipboardText" to "available",
        )
        promise.resolve(Arguments.makeNativeMap(methods))
    }

    @ReactMethod
    fun setClipboardText(text: String) {
        try {
            Log.d(NAME, "setClipboardText() called")
            val clipboard =
                reactApplicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            val clip = ClipData.newPlainText("label", text)
            clipboard.setPrimaryClip(clip)
            Log.d(NAME, "Text set to clipboard")
        } catch (e: Exception) {
            Log.e(NAME, "Error setting clipboard text: ${e.message}")
        }
    }

    @ReactMethod
    fun setReactAlive(alive: Boolean) {
        isReactAlive.set(alive)
        if (alive) {
            Companion.flushPendingEvents()
        }
    }

    private fun buildClipboardConfig(enabled: Boolean): ForegroundConfig {
        val preferences = ForegroundPreferences(reactApplicationContext)
        val currentConfig = preferences.load()
        val notification = if (currentConfig.wasConfigured) {
            currentConfig.notification
        } else {
            NotificationContent(title, message)
        }
        return currentConfig.copy(
            notification = notification,
            clipboard = ClipboardConfig(enabled = enabled),
            wasConfigured = true,
        )
    }
}
