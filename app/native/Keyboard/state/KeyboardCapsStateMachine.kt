package com.package.name.keyboard.state

import com.package.name.keyboard.CustomKeyboard

internal class KeyboardCapsStateMachine {
    var capsMode: CustomKeyboard.CapsMode = CustomKeyboard.CapsMode.OFF
        private set

    var currentMode: CustomKeyboard.InputMode = CustomKeyboard.InputMode.LETTERS

    var autoCapSuppressed: Boolean = false
        private set

    private var lastShiftTapTimeMs: Long = UNSET_TAP_MS
    private var lastAutoCapitalizeNext: Boolean = true
    private var cachedEffectiveCaps: CustomKeyboard.CapsMode? = null
    private var cachedForAutoCap: Boolean? = null

    fun invalidateCache() {
        cachedEffectiveCaps = null
        cachedForAutoCap = null
    }

    fun setCapsMode(mode: CustomKeyboard.CapsMode) {
        capsMode = mode
        cachedEffectiveCaps = null
    }

    fun shouldAutoCapitalize(
        beforeCursor: CharSequence?,
        sentenceDelimiters: String,
    ): Boolean {
        if (beforeCursor == null) {
            lastAutoCapitalizeNext = true
            return true
        }
        val trimmed = beforeCursor.trimEnd()
        if (trimmed.isEmpty()) {
            lastAutoCapitalizeNext = true
            return true
        }
        val result = sentenceDelimiters.contains(trimmed.last())
        lastAutoCapitalizeNext = result
        return result
    }

    fun fallbackAutoCapitalize(): Boolean = lastAutoCapitalizeNext

    fun effectiveCapsMode(shouldAutoCap: Boolean): CustomKeyboard.CapsMode {
        val cached = cachedEffectiveCaps
        if (cached != null && cachedForAutoCap == shouldAutoCap) {
            return cached
        }
        val mode = if (capsMode == CustomKeyboard.CapsMode.OFF && shouldAutoCap && !autoCapSuppressed) {
            CustomKeyboard.CapsMode.SINGLE
        } else {
            capsMode
        }
        cachedEffectiveCaps = mode
        cachedForAutoCap = shouldAutoCap
        return mode
    }

    fun onShiftPressed(
        nowMs: Long,
        doubleTapThresholdMs: Long,
        shouldAutoCap: Boolean,
    ) {
        if (capsMode == CustomKeyboard.CapsMode.OFF && shouldAutoCap && !autoCapSuppressed) {
            autoCapSuppressed = true
            invalidateCache()
            return
        }

        val previousTap = lastShiftTapTimeMs
        val delta = if (previousTap >= 0L) nowMs - previousTap else Long.MAX_VALUE

        val nextMode = when (capsMode) {
            CustomKeyboard.CapsMode.LOCK -> CustomKeyboard.CapsMode.OFF
            CustomKeyboard.CapsMode.SINGLE -> {
                if (delta in 0L..doubleTapThresholdMs) CustomKeyboard.CapsMode.LOCK else CustomKeyboard.CapsMode.OFF
            }
            CustomKeyboard.CapsMode.OFF -> {
                if (delta in 0L..doubleTapThresholdMs) CustomKeyboard.CapsMode.LOCK else CustomKeyboard.CapsMode.SINGLE
            }
        }

        lastShiftTapTimeMs = nowMs
        autoCapSuppressed = false
        setCapsMode(nextMode)
    }

    fun prepareForCommit(shouldAutoCapBefore: Boolean): Boolean {
        if (!autoCapSuppressed && capsMode == CustomKeyboard.CapsMode.OFF && shouldAutoCapBefore) {
            setCapsMode(CustomKeyboard.CapsMode.SINGLE)
            return true
        }
        return false
    }

    fun prepareCasedText(raw: String, shouldAutoCap: Boolean): String {
        if (raw.isEmpty()) return raw

        val shouldUppercase =
            capsMode == CustomKeyboard.CapsMode.LOCK ||
                capsMode == CustomKeyboard.CapsMode.SINGLE ||
                (!autoCapSuppressed && shouldAutoCap)

        if (!shouldUppercase) return raw

        val first = raw[0].uppercaseChar()
        return if (raw.length > 1) "$first${raw.substring(1)}" else first.toString()
    }

    fun onAfterCommit(tempAutoCap: Boolean, shouldAutoCapAfter: Boolean) {
        if (!shouldAutoCapAfter) {
            autoCapSuppressed = false
            invalidateCache()
        }

        if (tempAutoCap || (capsMode == CustomKeyboard.CapsMode.SINGLE && !shouldAutoCapAfter)) {
            setCapsMode(CustomKeyboard.CapsMode.OFF)
        }
    }

    fun onBackspacePressed() {
        autoCapSuppressed = true
        if (capsMode == CustomKeyboard.CapsMode.SINGLE) {
            capsMode = CustomKeyboard.CapsMode.OFF
        }
        invalidateCache()
    }

    fun onSpacePressed() {
        autoCapSuppressed = false
        invalidateCache()
    }

    fun onSelectionChanged(shouldAutoCapAfter: Boolean) {
        if (!shouldAutoCapAfter) {
            autoCapSuppressed = false
            if (capsMode == CustomKeyboard.CapsMode.SINGLE) {
                capsMode = CustomKeyboard.CapsMode.OFF
            }
        }
        invalidateCache()
    }

    fun resetForNewInput() {
        capsMode = CustomKeyboard.CapsMode.OFF
        autoCapSuppressed = false
        lastShiftTapTimeMs = UNSET_TAP_MS
        lastAutoCapitalizeNext = true
        cachedEffectiveCaps = null
        cachedForAutoCap = null
    }

    private companion object {
        private const val UNSET_TAP_MS = -1L
    }
}
