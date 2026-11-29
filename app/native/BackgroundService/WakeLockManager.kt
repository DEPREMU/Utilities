package com.package.name.backgroundservice

import android.content.Context
import android.os.PowerManager
import com.package.name.common.Logger as Log

class WakeLockManager(context: Context) {
    private val appContext = context.applicationContext
    private val lock = Any()
    private var wakeLock: PowerManager.WakeLock? = null

    fun acquire(timeoutMs: Long = DEFAULT_WAKELOCK_TIMEOUT_MS) {
        val safeTimeoutMs = timeoutMs.coerceAtLeast(MIN_WAKELOCK_TIMEOUT_MS)
        synchronized(lock) {
            val manager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val current = wakeLock ?: manager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                WAKE_LOCK_TAG,
            ).apply {
                setReferenceCounted(false)
            }.also { wakeLock = it }

            if (!current.isHeld) {
                current.acquire(safeTimeoutMs)
            }
        }
    }

    fun refresh(timeoutMs: Long = DEFAULT_WAKELOCK_TIMEOUT_MS) {
        val safeTimeoutMs = timeoutMs.coerceAtLeast(MIN_WAKELOCK_TIMEOUT_MS)
        synchronized(lock) {
            val manager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val current = wakeLock ?: manager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                WAKE_LOCK_TAG,
            ).apply {
                setReferenceCounted(false)
            }.also { wakeLock = it }

            current.acquire(safeTimeoutMs)
        }
    }

    fun release() {
        synchronized(lock) {
            val current = wakeLock ?: return
            try {
                if (current.isHeld) {
                    current.release()
                }
            } catch (e: RuntimeException) {
                Log.w(TAG, "Failed to release wake lock", e)
            } finally {
                wakeLock = null
            }
        }
    }

    companion object {
        private const val TAG = "WakeLockManager"
        private const val WAKE_LOCK_TAG = "Utilities:ForegroundServiceWakeLock"
        const val DEFAULT_WAKELOCK_TIMEOUT_MS = 10L * 60L * 1000L
        private const val MIN_WAKELOCK_TIMEOUT_MS = 1_000L
    }
}
