package com.moneflect.part2.localai.privacy

/**
 * Outcome of sanitizing text before it can cross the local AI boundary.
 */
sealed interface SanitizationResult {
    data class Sanitized(
        val redactedText: String,
        val redactionCount: Int,
    ) : SanitizationResult

    data class Blocked(
        val reason: String,
    ) : SanitizationResult
}

/**
 * Enforces the mandatory privacy boundary before any text reaches the on-device model:
 * - Blocks OTP, PIN, password, CVV, and authentication-code messages outright.
 * - Redacts incidental sensitive fields (OTPs, PINs, passwords, CVVs, full card PANs)
 *   so raw credentials can never be seen by the model or emitted in outputs.
 */
object SensitiveDataSanitizer {
    private val OTP_PATTERN = Regex(
        pattern = """(?i)\b(?:otp|one[\s-]?time[\s-]?password|verification\s+code|auth(?:entication)?\s+code|passcode|security\s+code)\b(?:\s*(?:is|:|=|-|for\s+[\w\s]{1,25}?is))?\s*[:=-]?\s*([0-9]{4,8})\b""",
    )
    private val REVERSE_OTP_PATTERN = Regex(
        pattern = """(?i)\b([0-9]{4,8})\s+is\s+(?:your\s+)?(?:otp|one[\s-]?time[\s-]?password|verification\s+code|auth(?:entication)?\s+code|passcode)\b""",
    )
    private val PIN_PATTERN = Regex(
        pattern = """(?i)\b(?:upi\s+pin|atm\s+pin|card\s+pin|m[\s-]?pin|t[\s-]?pin|pin)\b(?:\s*(?:is|:|=|-))?\s*[:=-]?\s*([0-9]{4,6})\b""",
    )
    private val CVV_PATTERN = Regex(
        pattern = """(?i)\b(?:cvv2?|cvc2?|cid)\b(?:\s*(?:is|:|=|-))?\s*[:=-]?\s*([0-9]{3,4})\b""",
    )
    private val PASSWORD_PATTERN = Regex(
        pattern = """(?i)\b(?:password|passwd|pwd|passphrase|secret\s+key|recovery\s+secret)\b\s*(?:is|:|=|-)\s*([^\s,;]{3,64})""",
    )
    private val FULL_CARD_PAN_PATTERN = Regex(
        pattern = """(?<!\d)(?:\d{4}[\s-]?){3}\d{4}(?!\d)""",
    )

    private val AUTH_ONLY_KEYWORDS = Regex(
        pattern = """(?i)\b(?:otp|one[\s-]?time[\s-]?password|verification\s+code|auth(?:entication)?\s+code|login\s+code|upi\s+pin|atm\s+pin|card\s+pin|m[\s-]?pin|t[\s-]?pin|cvv2?|cvc2?|password|passwd|passphrase|recovery\s+secret|secret\s+key|do\s+not\s+share\s+(?:this\s+)?(?:otp|pin|code|cvv|password))\b""",
    )
    private val TRANSACTION_CONTEXT_KEYWORDS = Regex(
        pattern = """(?i)\b(?:debited|credited|spent|paid|received|purchased|withdrawn|fixed\s+deposit|fd\s+number|maturity|interest\s+rate|utr|ref(?:erence)?\s*(?:no|id|#)?|inr|rs\.?|₹)\b""",
    )

    fun containsSensitiveSecret(text: String): Boolean {
        if (text.isBlank()) return false
        return OTP_PATTERN.containsMatchIn(text) ||
            REVERSE_OTP_PATTERN.containsMatchIn(text) ||
            PIN_PATTERN.containsMatchIn(text) ||
            CVV_PATTERN.containsMatchIn(text) ||
            PASSWORD_PATTERN.containsMatchIn(text) ||
            FULL_CARD_PAN_PATTERN.containsMatchIn(text)
    }

    /**
     * Blocks pure authentication/credential messages outright.
     * For financial messages that accidentally include a sensitive field, redacts every sensitive token
     * with `[REDACTED]` before allowing the text across the local AI boundary.
     */
    fun sanitizeForLocalAi(text: String): SanitizationResult {
        if (text.isBlank()) {
            return SanitizationResult.Blocked("Empty input cannot be sent to local AI")
        }

        val hasAuthKeyword = AUTH_ONLY_KEYWORDS.containsMatchIn(text)
        val hasFinancialContext = TRANSACTION_CONTEXT_KEYWORDS.containsMatchIn(text)

        if (hasAuthKeyword && !hasFinancialContext) {
            return SanitizationResult.Blocked(
                "Message contains authentication/OTP/PIN/password/CVV content and is blocked from local AI",
            )
        }

        var working = text
        var redactions = 0

        fun applyRedaction(regex: Regex, replacement: String) {
            var count = 0
            working = regex.replace(working) {
                count += 1
                replacement
            }
            redactions += count
        }

        applyRedaction(OTP_PATTERN, "[REDACTED_OTP]")
        applyRedaction(REVERSE_OTP_PATTERN, "[REDACTED_OTP]")
        applyRedaction(PIN_PATTERN, "[REDACTED_PIN]")
        applyRedaction(CVV_PATTERN, "[REDACTED_CVV]")
        applyRedaction(PASSWORD_PATTERN, "[REDACTED_PASSWORD]")
        applyRedaction(FULL_CARD_PAN_PATTERN, "[REDACTED_CARD]")

        if (containsSensitiveSecret(working)) {
            return SanitizationResult.Blocked(
                "Sensitive credential pattern remained after redaction; blocked from local AI",
            )
        }

        return SanitizationResult.Sanitized(
            redactedText = working.trim(),
            redactionCount = redactions,
        )
    }
}
