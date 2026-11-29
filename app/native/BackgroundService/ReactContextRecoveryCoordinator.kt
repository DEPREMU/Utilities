package com.package.name.backgroundservice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import com.facebook.react.ReactApplication
import com.facebook.react.ReactInstanceManager
import com.facebook.react.bridge.ReactContext
import com.package.name.common.Logger as Log
import java.lang.reflect.Method

class ReactContextRecoveryCoordinator(
    private val appContext: Context,
    looper: Looper = Looper.getMainLooper(),
    private val onPeriodicTick: (() -> Unit)? = null,
) {
    private val handler = Handler(looper)
    private val recreateLock = Any()

    @Volatile
    private var isDestroyed = false

    @Volatile
    private var isPeriodicHealthCheckRunning = false

    @Volatile
    private var isRecreatingContext = false

    @Volatile
    private var canUseDirectReactNativeHost = true

    @Volatile
    private var pendingReactInitListener: ReactInstanceManager.ReactInstanceEventListener? = null

    private var lastRecoveryTriggerElapsed = 0L

    private val periodicHealthCheckRunnable = object : Runnable {
        override fun run() {
            if (!isPeriodicHealthCheckRunning || isDestroyed) {
                return
            }

            onPeriodicTick?.invoke()
            ensureReactBridgeAvailable("periodic-health-check")
            if (isPeriodicHealthCheckRunning && !isDestroyed) {
                handler.postDelayed(this, HEALTH_CHECK_INTERVAL_MS)
            }
        }
    }

    fun startPeriodicHealthCheck() {
        if (isDestroyed || isPeriodicHealthCheckRunning) {
            return
        }

        isPeriodicHealthCheckRunning = true
        handler.removeCallbacks(periodicHealthCheckRunnable)
        handler.post(periodicHealthCheckRunnable)
        Log.d(TAG, "Started periodic app health check every ${HEALTH_CHECK_INTERVAL_MS}ms")
    }

    fun stopPeriodicHealthCheck() {
        isPeriodicHealthCheckRunning = false
        handler.removeCallbacks(periodicHealthCheckRunnable)
        Log.d(TAG, "Stopped periodic app health check")
    }

    fun triggerRecovery(reason: String) {
        if (isDestroyed) return

        val now = SystemClock.elapsedRealtime()
        if (now - lastRecoveryTriggerElapsed < MIN_RECOVERY_TRIGGER_GAP_MS) {
            Log.d(TAG, "Skipping duplicated recovery flow. reason=$reason")
            return
        }

        lastRecoveryTriggerElapsed = now
        Log.d(TAG, "Triggering recovery flow. reason=$reason")
        ensureReactBridgeAvailable(reason)
    }

    fun ensureReactBridgeAvailable(reason: String) {
        if (isDestroyed) return

        if (hasActiveReactContext()) {
            Log.d(TAG, "React context already active, skipping recovery. reason=$reason")
            return
        }

        synchronized(recreateLock) {
            if (isRecreatingContext) {
                Log.d(TAG, "React context recreation already in progress. reason=$reason")
                return
            }
        }

        probeReactLivenessWithRetries(1, "pre-recreation:$reason") { isAlive ->
            if (isAlive || isDestroyed) {
                return@probeReactLivenessWithRetries
            }

            Log.w(TAG, "React runtime did not respond to probes, recreating context safely. reason=$reason")
            recreateReactContextSafely(reason)
        }
    }

    fun destroy() {
        isDestroyed = true
        isPeriodicHealthCheckRunning = false
        handler.removeCallbacksAndMessages(null)
        getReactInstanceManagerCompat()?.let { manager ->
            completeRecreationState(manager)
        } ?: synchronized(recreateLock) {
            pendingReactInitListener = null
            isRecreatingContext = false
        }
    }

    private fun checkReactAliveAsync(timeoutMs: Long, callback: (Boolean) -> Unit) {
        if (isDestroyed) {
            callback(false)
            return
        }

        BackgroundServiceModule.isReactAlive.set(false)
        BackgroundServiceModule.sendEvent("queryAppState", "asking")

        handler.postDelayed({
            if (isDestroyed) return@postDelayed
            callback(BackgroundServiceModule.isReactAlive.get())
        }, timeoutMs)
    }

    private fun probeReactLivenessWithRetries(
        attempt: Int,
        phase: String,
        callback: (Boolean) -> Unit,
    ) {
        if (isDestroyed) {
            callback(false)
            return
        }

        if (hasActiveReactContext()) {
            Log.d(TAG, "[$phase] React context already active, probe completed")
            callback(true)
            return
        }

        checkReactAliveAsync(EVENT_QUERY_TIMEOUT_MS) { eventAlive ->
            if (isDestroyed) {
                callback(false)
                return@checkReactAliveAsync
            }

            val alive = eventAlive || hasActiveReactContext()
            if (alive) {
                callback(true)
                return@checkReactAliveAsync
            }

            if (attempt >= EVENT_QUERY_MAX_ATTEMPTS) {
                Log.w(TAG, "[$phase] React runtime did not respond after $EVENT_QUERY_MAX_ATTEMPTS attempts")
                callback(false)
                return@checkReactAliveAsync
            }

            Log.w(TAG, "[$phase] React runtime did not respond (attempt=$attempt/$EVENT_QUERY_MAX_ATTEMPTS), retrying")
            probeReactLivenessWithRetries(attempt + 1, phase, callback)
        }
    }

    private fun hasActiveReactContext(): Boolean {
        return try {
            val manager = getReactInstanceManagerCompat() ?: return false
            val current = manager.currentReactContext ?: return false
            current.hasActiveCatalystInstance() && !isContextDestroyed(current)
        } catch (_: Exception) {
            false
        }
    }

    private fun recreateReactContextSafely(reason: String) {
        if (isDestroyed) return

        val app = appContext as? ReactApplication
        if (app == null) {
            Log.e(TAG, "Application is not ReactApplication, cannot recreate React context. reason=$reason")
            launchMainActivity(reason)
            return
        }

        val manager = getReactInstanceManagerCompat()
        if (manager == null) {
            Log.w(TAG, "ReactInstanceManager unavailable, trying ReactHost start. reason=$reason")
            val started = startReactHostCompat(app, reason)
            if (!started) {
                Log.e(TAG, "Unable to start ReactHost fallback, launching app. reason=$reason")
                launchMainActivity(reason)
                return
            }

            handler.postDelayed({
                if (isDestroyed) return@postDelayed
                if (!hasActiveReactContext()) {
                    Log.e(TAG, "ReactHost start did not recover active context in time. reason=$reason")
                    launchMainActivity(reason)
                }
            }, RECREATE_WATCHDOG_TIMEOUT_MS)
            return
        }

        synchronized(recreateLock) {
            if (isRecreatingContext) {
                Log.d(TAG, "Recreation already in progress. reason=$reason")
                return
            }

            if (hasActiveReactContext()) {
                Log.d(TAG, "React already active, skipping recreation. reason=$reason")
                return
            }

            isRecreatingContext = true
        }

        handler.post {
            if (isDestroyed) {
                completeRecreationState(manager)
                return@post
            }

            try {
                if (hasActiveReactContext()) {
                    Log.d(TAG, "React became active before recreation started. reason=$reason")
                    completeRecreationState(manager)
                    return@post
                }

                val listener = object : ReactInstanceManager.ReactInstanceEventListener {
                    override fun onReactContextInitialized(context: ReactContext) {
                        Log.d(TAG, "New React context initialized. reason=$reason")
                        completeRecreationState(manager)
                    }
                }

                synchronized(recreateLock) {
                    pendingReactInitListener?.let { previousListener ->
                        manager.removeReactInstanceEventListener(previousListener)
                    }
                    pendingReactInitListener = listener
                }

                manager.addReactInstanceEventListener(listener)

                manager.currentReactContext?.let {
                    Log.w(TAG, "Destroying old React context before recreation. reason=$reason")
                    manager.destroy()
                }

                manager.createReactContextInBackground()
                Log.d(TAG, "Requested React context recreation. reason=$reason")

                handler.postDelayed({
                    if (isDestroyed || !isRecreatingContext) {
                        return@postDelayed
                    }

                    Log.e(TAG, "React context recreation timed out, launching fallback. reason=$reason")
                    completeRecreationState(manager)
                    launchMainActivity(reason)
                }, RECREATE_WATCHDOG_TIMEOUT_MS)
            } catch (error: Exception) {
                Log.e(TAG, "Error recreating React context: ${error.message} reason=$reason")
                completeRecreationState(manager)
                launchMainActivity(reason)
            }
        }
    }

    private fun completeRecreationState(manager: ReactInstanceManager) {
        synchronized(recreateLock) {
            pendingReactInitListener?.let { listener ->
                runCatching { manager.removeReactInstanceEventListener(listener) }
            }
            pendingReactInitListener = null
            isRecreatingContext = false
        }
    }

    private fun getReactInstanceManagerCompat(): ReactInstanceManager? {
        val app = appContext as? ReactApplication ?: return null

        if (canUseDirectReactNativeHost) {
            try {
                @Suppress("DEPRECATION")
                return app.reactNativeHost.reactInstanceManager
            } catch (error: RuntimeException) {
                if (error.message.orEmpty().contains("You should not use ReactNativeHost directly in the New Architecture")) {
                    canUseDirectReactNativeHost = false
                } else {
                    Log.w(TAG, "Unable to read ReactNativeHost directly: ${error.message}")
                }
            } catch (error: Exception) {
                Log.w(TAG, "Unexpected error while reading ReactNativeHost: ${error.message}")
            }
        }

        val reactHost = getReactHostCompat(app) ?: return null
        return tryInvokeNoArgs(reactHost, "getReactInstanceManager") as? ReactInstanceManager
    }

    private fun getReactHostCompat(app: ReactApplication): Any? {
        return try {
            val method = app.javaClass.methods.firstOrNull {
                it.name == "getReactHost" && it.parameterCount == 0
            } ?: return null
            method.invoke(app)
        } catch (error: Exception) {
            Log.w(TAG, "Unable to resolve ReactHost: ${error.message}")
            null
        }
    }

    private fun startReactHostCompat(app: ReactApplication, reason: String): Boolean {
        val reactHost = getReactHostCompat(app) ?: return false
        val started = tryInvokeNoArgs(reactHost, "start") != null
        if (started) {
            Log.d(TAG, "ReactHost.start() invoked successfully. reason=$reason")
            return true
        }

        val loaded = tryInvokeNoArgs(reactHost, "loadReactNative") != null
        if (loaded) {
            Log.d(TAG, "ReactHost.loadReactNative() invoked successfully. reason=$reason")
            return true
        }

        return false
    }

    private fun tryInvokeNoArgs(target: Any, methodName: String): Any? {
        return try {
            val method: Method = target.javaClass.methods.firstOrNull {
                it.name == methodName && it.parameterCount == 0
            } ?: return null
            method.invoke(target)
        } catch (_: Exception) {
            null
        }
    }

    private fun isContextDestroyed(reactContext: ReactContext): Boolean {
        return try {
            val method = reactContext.javaClass.getMethod("isDestroyed")
            (method.invoke(reactContext) as? Boolean) == true
        } catch (_: Exception) {
            false
        }
    }

    private fun launchMainActivity(reason: String) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !Settings.canDrawOverlays(appContext)) {
                Log.w(TAG, "Fallback launch skipped: Missing overlay permission for background activity launch. reason=$reason")
                return
            }

            val launchIntent = appContext.packageManager.getLaunchIntentForPackage(appContext.packageName)
            if (launchIntent == null) {
                Log.e(TAG, "Fallback launch failed: package launch intent is null. reason=$reason")
                return
            }

            launchIntent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
            launchIntent.putExtra("launchedFromService", true)
            appContext.startActivity(launchIntent)
            Log.d(TAG, "MainActivity launched as fallback. reason=$reason")
        } catch (error: Exception) {
            Log.e(TAG, "Error launching MainActivity fallback: ${error.message} reason=$reason")
        }
    }

    companion object {
        private const val TAG = "ReactContextRecovery"
        private const val HEALTH_CHECK_INTERVAL_MS = 10_000L
        private const val MIN_RECOVERY_TRIGGER_GAP_MS = 1_500L
        private const val EVENT_QUERY_TIMEOUT_MS = 2_000L
        private const val EVENT_QUERY_MAX_ATTEMPTS = 5
        private const val RECREATE_WATCHDOG_TIMEOUT_MS = 20_000L
    }
}
