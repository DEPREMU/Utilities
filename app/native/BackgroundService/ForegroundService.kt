package com.package.name.backgroundservice

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import com.facebook.react.bridge.Arguments
import com.package.name.common.Logger as Log
import com.package.name.keyboard.state.ClipboardMonitor
import com.package.name.keyboard.state.ClipboardRepository
import com.package.name.notifications.NotificationHelper

class ForegroundService : Service() {
    companion object {
        private const val TAG = "ForegroundService"

        @Volatile
        private var runningInstance: ForegroundService? = null

        const val EXTRA_TITLE = "utilities.extra.notification.title"
        const val EXTRA_MESSAGE = "utilities.extra.notification.message"
        const val EXTRA_ENABLE_CLIPBOARD = "utilities.extra.clipboard.enabled"

        private const val RESTART_REQUEST_CODE = 1001
        private const val DEFAULT_RESTART_DELAY_MS = 2_000L

        fun isServiceRunning(): Boolean = runningInstance != null

        fun intentFor(
            context: Context,
            config: ForegroundConfig,
        ): Intent {
            return Intent(context, ForegroundService::class.java).apply {
                putExtra(EXTRA_TITLE, config.notification.title)
                putExtra(EXTRA_MESSAGE, config.notification.message)
                putExtra(EXTRA_ENABLE_CLIPBOARD, config.clipboard.enabled)
            }
        }

        fun start(
            context: Context,
            config: ForegroundConfig,
        ) {
            val intent = intentFor(context, config)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun setClipboardMonitoringEnabled(enabled: Boolean): Boolean {
            val service = runningInstance ?: return false
            service.mainHandler.post {
                if (!service.isShuttingDown) {
                    service.updateClipboardMonitoring(enabled)
                }
            }
            return true
        }
    }

    private lateinit var notificationHelper: NotificationHelper
    private lateinit var wakeLockManager: WakeLockManager
    private lateinit var clipboardMonitor: ClipboardMonitor
    private lateinit var preferences: ForegroundPreferences
    private lateinit var recoveryCoordinator: ReactContextRecoveryCoordinator
    private var config: ForegroundConfig = ForegroundConfig()
    private var screenReceiver: ServiceReceiver? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isShuttingDown = false

    override fun onCreate() {
        super.onCreate()
        runningInstance = this
        notificationHelper = NotificationHelper(this)
        wakeLockManager = WakeLockManager(this)
        clipboardMonitor = ClipboardMonitor(this)
        preferences = ForegroundPreferences(this)
        recoveryCoordinator = ReactContextRecoveryCoordinator(
            appContext = applicationContext,
            looper = Looper.getMainLooper(),
            onPeriodicTick = { wakeLockManager.refresh() },
        )

        config = preferences.load()
        wakeLockManager.acquire()
        registerScreenReceiver()
        recoveryCoordinator.startPeriodicHealthCheck()
        Log.d(TAG, "Service created with screen receiver registered")
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        config = ForegroundConfig.fromIntent(intent, config)
        preferences.save(config)

        updateClipboardMonitoring(config.clipboard.enabled)
        notificationHelper.startForeground(this, config.notification)
        Log.d(TAG, "Service started with title: ${config.notification.title}")

        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        notificationHelper.startForeground(this, config.notification)
        scheduleRestart()
        recoveryCoordinator.triggerRecovery(reason = "onTaskRemoved")
    }

    override fun onDestroy() {
        if (isShuttingDown) {
            super.onDestroy()
            return
        }

        isShuttingDown = true
        if (runningInstance === this) {
            runningInstance = null
        }

        recoveryCoordinator.destroy()
        mainHandler.removeCallbacksAndMessages(null)
        wakeLockManager.release()
        clipboardMonitor.destroy()
        unregisterScreenReceiver()
        scheduleRestart()
        Log.d(TAG, "Service destroyed, restart scheduled.")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun updateClipboardMonitoring(enabled: Boolean) {
        config = config.copy(
            clipboard = config.clipboard.copy(enabled = enabled),
            wasConfigured = true,
        )
        preferences.save(config)

        if (enabled) {
            clipboardMonitor.start(config.clipboard) { text ->
                ClipboardRepository.prependEntry(content = text)
                BackgroundServiceModule.sendEvent(
                    "ClipboardEvent",
                    Arguments.createMap().apply {
                        putString("type", "update")
                        putString("text", text)
                    },
                )
            }
            Log.d(TAG, "Clipboard monitoring enabled")
            return
        }

        clipboardMonitor.stop()
        Log.d(TAG, "Clipboard monitoring disabled")
    }

    private fun registerScreenReceiver() {
        if (screenReceiver != null) return

        val receiver = ServiceReceiver()
        val screenFilter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, screenFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(receiver, screenFilter)
        }
        screenReceiver = receiver
    }

    private fun unregisterScreenReceiver() {
        val receiver = screenReceiver ?: return
        screenReceiver = null
        try {
            unregisterReceiver(receiver)
            Log.d(TAG, "Screen receiver unregistered")
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Screen receiver was already unregistered: ${e.message}")
        } catch (e: Exception) {
            Log.e(TAG, "Error unregistering screen receiver: ${e.message}")
        }
    }

    private fun scheduleRestart(delayMs: Long = DEFAULT_RESTART_DELAY_MS) {
        val alarmManager = getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val restartIntent = intentFor(applicationContext, config).setPackage(packageName)

        val pendingFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT
        } else {
            PendingIntent.FLAG_CANCEL_CURRENT
        }

        val pendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                applicationContext,
                RESTART_REQUEST_CODE,
                restartIntent,
                pendingFlags,
            )
        } else {
            PendingIntent.getService(
                applicationContext,
                RESTART_REQUEST_CODE,
                restartIntent,
                pendingFlags,
            )
        }

        val triggerAt = SystemClock.elapsedRealtime() + delayMs

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pendingIntent)
                } else {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pendingIntent)
                }
            } else {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pendingIntent)
            }
            Log.d(TAG, "Scheduled restart in ${delayMs}ms")
        } catch (e: SecurityException) {
            Log.w(TAG, "Exact alarm permission denied, falling back to inexact alarm", e)
            alarmManager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pendingIntent)
        }
    }
}
