package com.moneflect.part2.reconciliation.filter

/**
 * Blocks and redacts sensitive authentication material (OTPs, PINs, passwords, CVVs, auth codes).
 * Enforces the Part 2 invariant that authentication secrets are never persisted or exposed to AI.
 */
object SensitiveDataGuard {

    private val sensitiveKeywordPattern = Regex(
        pattern = """\b(otp|one[\s-]?time[\s-]?password|one[\s-]?time[\s-]?pin|mpin|tpin|atm[\s-]?pin|upi[\s-]?pin|pin\b|cvv|cvc|security[\s-]?code|verification[\s-]?code|auth(?:entication)?[\s-]?code|passcode|password|secret[\s-]?code|3ds[\s-]?code|dynamic[\s-]?code)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    private val otpPhrasePattern = Regex(
        pattern = """\b(do\s+not\s+share\s+(?:this\s+)?(?:otp|code|pin)|valid\s+for\s+\d+\s*(?:min|mins|minutes|sec|secs|seconds)|use\s+(?:code|otp)\s+\d{4,8}|is\s+your\s+(?:otp|verification\s+code|login\s+code|auth\s+code))\b""",
        option = RegexOption.IGNORE_CASE,
    )

    private val inlineSecretRedactionPattern = Regex(
        pattern = """(?i)\b(otp|mpin|tpin|upi[\s-]?pin|atm[\s-]?pin|pin|cvv|cvc|password|passcode|auth(?:entication)?[\s-]?code|verification[\s-]?code|security[\s-]?code)\b(\s*(?:is|:|=|-)\s*[A-Za-z0-9]{3,16})?""",
    )

    /**
     * Returns true when [text] contains any OTP, PIN, password, CVV, or auth code indicator.
     */
    fun containsSensitiveAuthData(text: String): Boolean {
        if (text.isBlank()) return false
        return sensitiveKeywordPattern.containsMatchIn(text) || otpPhrasePattern.containsMatchIn(text)
    }

    /**
     * Redacts any sensitive auth keywords and adjacent codes from [text].
     * Used as defense-in-depth before constructing any redacted summary for local AI fallback.
     */
    fun redact(text: String): String {
        if (text.isBlank()) return text
        return inlineSecretRedactionPattern.replace(text, "[REDACTED]")
    }
}
