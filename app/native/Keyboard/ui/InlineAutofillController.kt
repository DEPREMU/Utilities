package com.package.name.keyboard.ui

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Size
import android.view.View
import android.view.inputmethod.InlineSuggestion
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.Button
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import com.package.name.R
import com.package.name.keyboard.models.KeyboardColorUtils
import com.package.name.keyboard.state.OtpCandidate
import com.package.name.keyboard.state.OtpQuickPasteDetector
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

internal data class InlineAutofillState(
    val chips: List<View> = emptyList(),
    val isVisible: Boolean = false,
    val activeOtpCode: String? = null,
)

internal interface InlineAutofillHandler {
    fun buildRequest(uiExtras: Bundle): InlineSuggestionsRequest?
    fun handleResponse(response: InlineSuggestionsResponse): Boolean
    fun clearAutofillChips()
}

internal class InlineAutofillController(
    private val context: Context,
    private val themeManager: KeyboardThemeManager,
    private val onRenderChips: (List<View>) -> Unit,
    private val mainExecutor: Executor = Executor { runnable -> runnable.run() },
    private val uiHandler: Handler = Handler(Looper.getMainLooper()),
    private val wallClockMs: () -> Long = { System.currentTimeMillis() },
    private val postDelayed: (Runnable, Long) -> Unit = { runnable, delayMs -> uiHandler.postDelayed(runnable, delayMs) },
    private val removeCallbacks: (Runnable) -> Unit = { runnable -> uiHandler.removeCallbacks(runnable) },
) : InlineAutofillHandler {

    var currentState: InlineAutofillState = InlineAutofillState()
        private set

    private var activeGenerationId: Int = 0
    private var activeOtpCandidate: OtpCandidate? = null
    private var dismissedOtpCode: String? = null
    private var dismissedOtpCopiedAtMs: Long = -1L
    private var lastInspectedClipboardText: String? = null
    private var lastInspectedClipTimestampMs: Long = -1L
    private val otpExpireRunnable = Runnable {
        clearOtpChip()
    }

    override fun buildRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return buildRequestApi30(uiExtras)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun buildRequestApi30(uiExtras: Bundle): InlineSuggestionsRequest {
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val minW = (MIN_CHIP_WIDTH_DP * density).toInt().coerceAtLeast(60)
        val maxW = (MAX_CHIP_WIDTH_DP * density).toInt().coerceAtLeast(minW)
        val height = (CHIP_HEIGHT_DP * density).toInt().coerceAtLeast(36)

        val stylesBundle = UiVersions.newStylesBuilder().apply {
            val style = InlineSuggestionUi.newStyleBuilder()
                .setChipStyle(
                    androidx.autofill.inline.common.ViewStyle.Builder()
                        .setBackgroundColor(themeManager.paletteKeyBackgroundColor)
                        .build(),
                )
                .setTitleStyle(
                    androidx.autofill.inline.common.TextViewStyle.Builder()
                        .setTextColor(themeManager.paletteTextColor)
                        .build(),
                )
                .setSubtitleStyle(
                    androidx.autofill.inline.common.TextViewStyle.Builder()
                        .setTextColor(themeManager.paletteAccentColor)
                        .build(),
                )
                .build()
            addStyle(style)
        }.build()

        val spec = InlinePresentationSpec.Builder(
            Size(minW, height),
            Size(maxW, height),
        ).setStyle(stylesBundle).build()

        val specs = List(MAX_INLINE_CHIPS) { spec }
        return InlineSuggestionsRequest.Builder(specs)
            .setMaxSuggestionCount(MAX_INLINE_CHIPS)
            .setExtras(uiExtras)
            .build()
    }

    override fun handleResponse(response: InlineSuggestionsResponse): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return handleResponseApi30(response)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun handleResponseApi30(response: InlineSuggestionsResponse): Boolean {
        val suggestions = response.inlineSuggestions.take(MAX_INLINE_CHIPS)
        if (suggestions.isEmpty()) {
            clearAutofillChips()
            return false
        }

        val generation = ++activeGenerationId
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val chipSize = Size(
            ViewSize.WRAP_OR_MATCH_WIDTH.coerceAtLeast((MIN_CHIP_WIDTH_DP * density).toInt()),
            (CHIP_HEIGHT_DP * density).toInt().coerceAtLeast(36),
        )

        val expectedCount = suggestions.size
        val remaining = AtomicInteger(expectedCount)
        val inflatedViews = arrayOfNulls<View>(expectedCount)

        suggestions.forEachIndexed { index: Int, suggestion: InlineSuggestion ->
            runCatching {
                suggestion.inflate(context, chipSize, mainExecutor) { contentView ->
                    if (generation != activeGenerationId) return@inflate
                    inflatedViews[index] = contentView
                    if (remaining.decrementAndGet() == 0) {
                        val ready = inflatedViews.filterNotNull()
                        applyChips(ready)
                    }
                }
            }.onFailure {
                if (remaining.decrementAndGet() == 0 && generation == activeGenerationId) {
                    applyChips(inflatedViews.filterNotNull())
                }
            }
        }
        return true
    }

    override fun clearAutofillChips() {
        removeCallbacks(otpExpireRunnable)
        activeOtpCandidate = null
        activeGenerationId += 1
        if (!currentState.isVisible && currentState.chips.isEmpty() && currentState.activeOtpCode == null) return
        currentState = InlineAutofillState(chips = emptyList(), isVisible = false, activeOtpCode = null)
        onRenderChips(emptyList())
    }

    fun showOtpChipIfEligible(
        rawClipboardText: String,
        copiedAtMs: Long,
        isLegacyOs: Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.R,
        onCommitOtp: (String) -> Unit,
    ): Boolean {
        if (!isLegacyOs) return false
        val normalizedClip = rawClipboardText.trim()
        val hasClipChanged =
            normalizedClip != lastInspectedClipboardText ||
                (copiedAtMs > 0L && lastInspectedClipTimestampMs > 0L && copiedAtMs != lastInspectedClipTimestampMs)
        if (hasClipChanged) {
            dismissedOtpCode = null
            dismissedOtpCopiedAtMs = -1L
        }
        lastInspectedClipboardText = normalizedClip
        lastInspectedClipTimestampMs = copiedAtMs

        val nowMs = wallClockMs()
        val candidate = OtpQuickPasteDetector.extractOtp(
            rawText = rawClipboardText,
            copiedAtMs = copiedAtMs,
            nowMs = nowMs,
            dismissedCode = dismissedOtpCode,
        )
        if (candidate == null) {
            clearOtpChip()
            return false
        }

        removeCallbacks(otpExpireRunnable)
        val remainingMs = (candidate.expiresAtMs - nowMs).coerceAtLeast(1L)
        postDelayed(otpExpireRunnable, remainingMs)

        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val minTouchPx = (MIN_TOUCH_TARGET_DP * density).toInt().coerceAtLeast(48)
        val padH = (OTP_CHIP_PAD_H_DP * density).toInt().coerceAtLeast(12)
        val chipBg = themeManager.paletteAccentColor
        val chipText = KeyboardColorUtils.ensureMinimumContrast(
            foreground = themeManager.paletteCapsStrongTextColor,
            background = chipBg,
            minContrast = 4.5,
        )

        val chip = Button(context).apply {
            text = context.getString(R.string.otp_chip_label, candidate.code)
            contentDescription = context.getString(R.string.otp_chip_content_description, candidate.code)
            isAllCaps = false
            isSingleLine = true
            minHeight = minTouchPx
            minWidth = minTouchPx
            setPadding(padH, 0, padH, 0)
            setTextColor(chipText)
            themeManager.applyTypography(this)
            themeManager.applyButtonBackground(this, chipBg)
            setOnClickListener {
                dismissedOtpCode = candidate.code
                dismissedOtpCopiedAtMs = candidate.copiedAtMs
                clearOtpChip()
                onCommitOtp(candidate.code)
            }
        }

        activeOtpCandidate = candidate
        activeGenerationId += 1
        val chips = listOf<View>(chip)
        currentState = InlineAutofillState(
            chips = chips,
            isVisible = true,
            activeOtpCode = candidate.code,
        )
        onRenderChips(chips)
        return true
    }

    fun clearOtpChip() {
        removeCallbacks(otpExpireRunnable)
        if (activeOtpCandidate == null && currentState.activeOtpCode == null) return
        activeOtpCandidate = null
        activeGenerationId += 1
        currentState = InlineAutofillState(
            chips = emptyList(),
            isVisible = false,
            activeOtpCode = null,
        )
        onRenderChips(emptyList())
    }

    fun destroy() {
        clearAutofillChips()
    }

    internal fun resetOtpDismissalForTesting() {
        dismissedOtpCode = null
        dismissedOtpCopiedAtMs = -1L
        lastInspectedClipboardText = null
        lastInspectedClipTimestampMs = -1L
    }

    internal fun applyChipsForTesting(views: List<View>) {
        removeCallbacks(otpExpireRunnable)
        activeOtpCandidate = null
        activeGenerationId += 1
        applyChips(views)
    }

    private fun applyChips(views: List<View>) {
        currentState = InlineAutofillState(
            chips = views,
            isVisible = views.isNotEmpty(),
            activeOtpCode = null,
        )
        onRenderChips(views)
    }

    private object ViewSize {
        const val WRAP_OR_MATCH_WIDTH = 120
    }

    private companion object {
        private const val MAX_INLINE_CHIPS = 5
        private const val MIN_CHIP_WIDTH_DP = 72
        private const val MAX_CHIP_WIDTH_DP = 240
        private const val CHIP_HEIGHT_DP = 40
        private const val MIN_TOUCH_TARGET_DP = 48
        private const val OTP_CHIP_PAD_H_DP = 12
    }
}
