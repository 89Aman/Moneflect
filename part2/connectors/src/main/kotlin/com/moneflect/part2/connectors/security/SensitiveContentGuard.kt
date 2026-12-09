package com.moneflect.part2.connectors.security

/**
 * Local security guard that detects OTPs, PINs, passwords, CVVs, and authentication codes
 * so sensitive messages are discarded immediately before any persistence or downstream processing.
 */
object SensitiveContentGuard {

    private val sensitivePatterns: List<Regex> = listOf(
        Regex("""\botp\b""", RegexOption.IGNORE_CASE),
        Regex("""\bone[\s-]?time[\s-]?password\b""", RegexOption.IGNORE_CASE),
        Regex("""\bverification\s+code\b""", RegexOption.IGNORE_CASE),
        Regex("""\bsecurity\s+code\b""", RegexOption.IGNORE_CASE),
        Regex("""\bauth(?:entication|orization)?\s+code\b""", RegexOption.IGNORE_CASE),
        Regex("""\bpasscode\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:m?pin|tpin|upi\s*pin|atm\s*pin)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bcvv\b""", RegexOption.IGNORE_CASE),
        Regex("""\bpassword\b""", RegexOption.IGNORE_CASE),
        Regex("""\bdo\s+not\s+share\s+(?:this|your)\s+(?:code|otp|pin)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bvalid\s+for\s+\d+\s*(?:min|mins|minutes|sec|secs|seconds)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:use|enter)\s+\d{4,8}\s+(?:to|as|for)\s+(?:verify|login|sign\s*in|authenticate|complete)\b""", RegexOption.IGNORE_CASE),
    )

    /**
     * Returns true if any non-null text segment contains OTP, PIN, password, CVV, or auth-code indicators.
     */
    fun containsSensitiveAuthContent(vararg texts: String?): Boolean {
        val combined = texts.filterNotNull().joinToString(" ").trim()
        if (combined.isEmpty()) return false
        return sensitivePatterns.any { it.containsMatchIn(combined) }
    }
}
