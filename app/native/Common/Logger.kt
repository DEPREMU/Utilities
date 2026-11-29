package com.package.name.common

import android.util.Log
import com.package.name.BuildConfig
import java.util.concurrent.atomic.AtomicBoolean
import timber.log.Timber

object Logger {
    private val shouldLog: Boolean =
        runCatching {
            BuildConfig.DEBUG || BuildConfig.BUILD_TYPE.contains("preview", ignoreCase = true)
        }.getOrDefault(false)

    private val isTreePlanted = AtomicBoolean(false)

    init {
        ensureTreePlanted()
    }

    private fun ensureTreePlanted() {
        if (!shouldLog || isTreePlanted.get()) {
            return
        }
        synchronized(this) {
            if (!isTreePlanted.get()) {
                runCatching {
                    if (Timber.forest().isEmpty()) {
                        Timber.plant(Timber.DebugTree())
                    }
                    isTreePlanted.set(true)
                }
            }
        }
    }

    private fun canLog(): Boolean {
        if (!shouldLog) {
            return false
        }
        ensureTreePlanted()
        return true
    }

    fun d(tag: String, message: String): Int {
        if (!canLog()) return 0
        runCatching { Timber.tag(tag).d(message) }
        return 0
    }

    fun i(tag: String, message: String): Int {
        if (!canLog()) return 0
        runCatching { Timber.tag(tag).i(message) }
        return 0
    }

    fun w(tag: String, message: String): Int {
        if (!canLog()) return 0
        runCatching { Timber.tag(tag).w(message) }
        return 0
    }

    fun w(tag: String, message: String, throwable: Throwable?): Int {
        if (!canLog()) return 0
        runCatching {
            if (throwable != null) {
                Timber.tag(tag).w(throwable, message)
            } else {
                Timber.tag(tag).w(message)
            }
        }
        return 0
    }

    fun e(tag: String, message: String): Int {
        if (!canLog()) return 0
        runCatching { Timber.tag(tag).e(message) }
        return 0
    }

    fun e(tag: String, message: String, important: Boolean): Int {
        if (!canLog()) return 0
        return if (important) {
            runCatching { Log.e(tag, message) }.getOrDefault(0)
        } else {
            runCatching { Timber.tag(tag).e(message) }
            0
        }
    }

    fun e(tag: String, message: String, throwable: Throwable?): Int {
        if (!canLog()) return 0
        runCatching {
            if (throwable != null) {
                Timber.tag(tag).e(throwable, message)
            } else {
                Timber.tag(tag).e(message)
            }
        }
        return 0
    }

    fun v(tag: String, message: String): Int {
        if (!canLog()) return 0
        runCatching { Timber.tag(tag).v(message) }
        return 0
    }
}
