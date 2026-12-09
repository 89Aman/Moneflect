package com.moneflect.part2.connectors.gmail

import com.moneflect.part2.connectors.security.SensitiveContentGuard

/**
 * Result of running the local financial email filter before any downstream processing.
 */
sealed interface GmailFilterDecision {
    data object Accept : GmailFilterDecision
    data class DiscardUnrelated(val reason: String) : GmailFilterDecision
    data class DiscardSensitive(val reason: String) : GmailFilterDecision
}

/**
 * Local on-device filter for Gmail messages fetched under `gmail.readonly`.
 * Confirms financial sender/subject relevance and discards unrelated or OTP/PIN emails immediately.
 */
class LocalGmailFinancialFilter(
    private val extraFinancialDomains: Set<String> = emptySet(),
) {
    fun evaluate(message: GmailMessage): GmailFilterDecision {
        if (SensitiveContentGuard.containsSensitiveAuthContent(message.subject, message.bodyText)) {
            return GmailFilterDecision.DiscardSensitive("Sensitive OTP/PIN/auth code detected")
        }

        val senderLower = message.fromAddress.lowercase()
        val subjectLower = message.subject.lowercase()
        val bodyLower = message.bodyText.lowercase()

        val hasFinancialSender = isFinancialSender(senderLower)
        val hasTransactionSignal = TRANSACTION_SIGNAL_REGEX.containsMatchIn(subjectLower) ||
            TRANSACTION_SIGNAL_REGEX.containsMatchIn(bodyLower)
        val hasCurrencyAmount = CURRENCY_AMOUNT_REGEX.containsMatchIn(subjectLower) ||
            CURRENCY_AMOUNT_REGEX.containsMatchIn(bodyLower)
        val looksPromotional = PROMOTIONAL_REGEX.containsMatchIn(subjectLower) ||
            (PROMOTIONAL_REGEX.containsMatchIn(bodyLower) && !hasCurrencyAmount)

        if (looksPromotional && !hasTransactionSignal) {
            return GmailFilterDecision.DiscardUnrelated("Promotional or marketing email")
        }

        if (!hasFinancialSender) {
            return GmailFilterDecision.DiscardUnrelated("Sender is not a recognized financial institution")
        }

        val hasFinancialSubject = FINANCIAL_SUBJECT_KEYWORDS.any { subjectLower.contains(it) }
        if (!hasFinancialSubject && !hasTransactionSignal) {
            return GmailFilterDecision.DiscardUnrelated("Subject and body lack financial event indicators")
        }

        if (looksPromotional && !hasCurrencyAmount) {
            return GmailFilterDecision.DiscardUnrelated("Bank promotional email without transaction amount")
        }

        return GmailFilterDecision.Accept
    }

    private fun isFinancialSender(senderLower: String): Boolean {
        val domain = extractDomain(senderLower) ?: return false
        if (domain in KNOWN_FINANCIAL_DOMAINS || domain in extraFinancialDomains) {
            return true
        }
        return KNOWN_FINANCIAL_DOMAINS.any { domain.endsWith(".$it") } ||
            extraFinancialDomains.any { domain.endsWith(".$it") } ||
            BANK_DOMAIN_HINT_REGEX.containsMatchIn(domain)
    }

    private fun extractDomain(fromAddress: String): String? {
        val cleaned = fromAddress.substringAfter('<', fromAddress).substringBefore('>').trim()
        val atIndex = cleaned.lastIndexOf('@')
        if (atIndex < 0 || atIndex == cleaned.lastIndex) return null
        return cleaned.substring(atIndex + 1).lowercase()
    }

    companion object {
        val KNOWN_FINANCIAL_DOMAINS: Set<String> = setOf(
            "hdfcbank.net",
            "hdfcbank.com",
            "icicibank.com",
            "sbi.co.in",
            "onlinesbi.sbi",
            "axisbank.com",
            "kotak.com",
            "indusind.com",
            "yesbank.in",
            "idfcfirstbank.com",
            "rblbank.com",
            "sc.com",
            "hsbc.co.in",
            "citibank.com",
            "citi.com",
            "americanexpress.com",
            "aexp.com",
            "sbicard.com",
            "npci.org.in",
            "phonepe.com",
            "paytm.com",
            "razorpay.com",
            "cred.club",
            "cibil.com",
        )

        private val BANK_DOMAIN_HINT_REGEX = Regex("""(?:^|\.)[a-z0-9-]*(?:bank|card|upi|pay)[a-z0-9-]*\.[a-z]{2,}$""")

        private val FINANCIAL_SUBJECT_KEYWORDS: List<String> = listOf(
            "transaction alert",
            "debited",
            "credited",
            "spent",
            "payment",
            "upi",
            "neft",
            "imps",
            "rtgs",
            "credit card",
            "debit card",
            "account statement",
            "card statement",
            "fixed deposit",
            "fd advice",
            "emi",
            "refund",
            "bill paid",
            "cibil",
        )

        private val TRANSACTION_SIGNAL_REGEX = Regex(
            """\b(?:debited|credited|spent|paid|withdrawn|transferred|received|upi\s+txn|ref\s*no|utr|bill\s+payment|fixed\s+deposit)\b""",
            RegexOption.IGNORE_CASE,
        )

        private val CURRENCY_AMOUNT_REGEX = Regex(
            """(?:rs\.?|inr|₹|usd|\$)\s*\d[\d,]*(?:\.\d{1,2})?""",
            RegexOption.IGNORE_CASE,
        )

        private val PROMOTIONAL_REGEX = Regex(
            """\b(?:pre-approved|apply\s+now|limited\s+time\s+offer|win\s+exciting|newsletter|webinar|exclusive\s+offer|instant\s+loan\s+offer)\b""",
            RegexOption.IGNORE_CASE,
        )
    }
}
