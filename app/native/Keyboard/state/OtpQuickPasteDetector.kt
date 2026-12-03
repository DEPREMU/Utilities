package com.package.name.keyboard.state

internal data class OtpCandidate(
    val code: String,
    val copiedAtMs: Long,
    val expiresAtMs: Long,
)

internal object OtpQuickPasteDetector {
    const val OTP_EXPIRY_MS: Long = 120_000L
    private const val MAX_MESSAGE_LENGTH = 160

    private val WHITESPACE_REGEX = Regex("\\s+")
    private val HYPHENATED_SIX_DIGIT_OTP_REGEX = Regex("^[0-9]{3}-[0-9]{3}$")
    private val VERIFICATION_KEYWORD_REGEX = Regex(
        "\\b(otp|code|verification|verify|passcode|pin|2fa|auth|token|c[oó]digo|verificaci[oó]n|clave)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val MESSAGE_DIGIT_CODE_REGEX = Regex("\\b([0-9]{4,8})\\b")

    fun extractOtp(
        rawText: String,
        copiedAtMs: Long,
        nowMs: Long,
        dismissedCode: String?,
    ): OtpCandidate? {
        if (copiedAtMs < 0L || nowMs < copiedAtMs) return null
        val expiresAtMs = copiedAtMs + OTP_EXPIRY_MS
        if (nowMs >= expiresAtMs) return null

        val trimmed = rawText.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_MESSAGE_LENGTH) return null
        if (containsUrlOrEmail(trimmed)) return null

        val candidateCode = if (!trimmed.any { it.isWhitespace() }) {
            extractSingleTokenOtp(trimmed)
        } else {
            extractMessageOtp(trimmed)
        } ?: return null

        if (candidateCode == dismissedCode) return null
        return OtpCandidate(
            code = candidateCode,
            copiedAtMs = copiedAtMs,
            expiresAtMs = expiresAtMs,
        )
    }

    private fun extractSingleTokenOtp(token: String): String? {
        if (token.length > 12) return null
        if (HYPHENATED_SIX_DIGIT_OTP_REGEX.matches(token)) {
            return token.replace("-", "")
        }
        if (token.length !in 4..8) return null
        if (token.all { it in '0'..'9' }) return token

        val allAsciiAlphaNum = token.all {
            it in '0'..'9' || it in 'A'..'Z' || it in 'a'..'z'
        }
        if (!allAsciiAlphaNum) return null

        val digitCount = token.count { it in '0'..'9' }
        val hasUpper = token.any { it in 'A'..'Z' }
        val hasLower = token.any { it in 'a'..'z' }
        if (digitCount < 2 || (hasLower && !hasUpper)) return null
        return token
    }

    private fun extractMessageOtp(message: String): String? {
        if (!VERIFICATION_KEYWORD_REGEX.containsMatchIn(message)) return null
        val words = message.split(WHITESPACE_REGEX)
        if (words.size > 24) return null
        val match = MESSAGE_DIGIT_CODE_REGEX.find(message) ?: return null
        return match.groupValues[1]
    }

    private fun containsUrlOrEmail(text: String): Boolean {
        val lower = text.lowercase()
        return lower.contains("http://") ||
            lower.contains("https://") ||
            lower.contains("www.") ||
            lower.contains("://") ||
            lower.contains('@') ||
            lower.contains('/')
    }
}
