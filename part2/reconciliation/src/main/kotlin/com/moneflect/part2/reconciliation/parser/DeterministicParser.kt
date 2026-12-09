package com.moneflect.part2.reconciliation.parser

import com.moneflect.part2.contracts.model.ParsedEventCandidate
import com.moneflect.part2.contracts.model.RawFinancialEvent
import com.moneflect.part2.contracts.model.TransactionDirection
import com.moneflect.part2.contracts.model.TransactionType

/**
 * Deterministic parser for a specific bank, card issuer, UPI format, or CSV row layout.
 */
interface DeterministicParser {
    val name: String
    fun supports(event: RawFinancialEvent, text: String): Boolean
    fun parse(event: RawFinancialEvent, text: String): ParsedEventCandidate?
}

/**
 * Shared regex extraction helpers for Indian bank, card, and UPI messages.
 */
internal object ParserSupport {

    private val accountSuffixPatterns = listOf(
        Regex("""(?i)(?:a/c|acct|account|card)\s*(?:no\.?|number|ending(?:\s+with|\s+in)?)?\s*[:#-]?\s*(?:[xX*]+)?(\d{4})\b"""),
        Regex("""(?i)ending\s+(?:with\s+|in\s+)?(?:[xX*]+)?(\d{4})\b"""),
        Regex("""(?i)(?:xx|x{2,}|\*{2,})(\d{4})\b"""),
        Regex("""(?i)\bA/C\s*[xX*](\d{4})\b"""),
    )

    private val referencePatterns = listOf(
        Regex("""(?i)\b(?:upi\s*ref(?:\s*no\.?)?|utr(?:\s*no\.?)?|rrn|txn\s*id|transaction\s*id|ref(?:erence)?\s*(?:no\.?|id)?|refno)\s*[:#-]?\s*([A-Za-z0-9]{6,32})\b"""),
        Regex("""(?i)\bUPI[:/]\s*([0-9]{9,20})\b"""),
        Regex("""(?i)\b(?:IMPS|NEFT|RTGS)[/:]([A-Za-z0-9]{6,24})\b"""),
    )

    private val merchantPatterns = listOf(
        Regex("""(?i)\b(?:at|to\s+vpa|to\s+merchant|paid\s+to|trf\s+to|sent\s+to|transfer\s+to)\s+([A-Za-z0-9@&._' -]{2,60}?)(?=\s+(?:on\b|via\b|using\b|from\b|ref|utr|rrn|upi|txn|\(|\[|\.|,|;|$))"""),
        Regex("""(?i)\bto\s+([A-Za-z0-9@&._' -]{2,60}?)(?=\s+(?:on\b|via\b|using\b|from\b|ref|utr|rrn|upi|txn|\(|\[|\.|,|;|$))"""),
        Regex("""(?i)\b(?:from|by\s+(?:neft|imps|rtgs|upi))\s+([A-Za-z0-9@&._' -]{2,60}?)(?=\s+(?:on\b|via\b|to\b|ref|utr|rrn|upi|txn|\(|\[|\.|,|;|$))"""),
        Regex("""(?i);\s*([A-Za-z0-9@&._' -]{2,50}?)\s+credited\b"""),
    )

    private val creditCardCue = Regex(
        pattern = """\b(credit\s*card|cc\s+ending|card\s+ending|hdfc\s+bank\s+card|icici\s+bank\s+card|sbi\s+card)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    private val cardRepaymentCue = Regex(
        pattern = """\b(credit\s*card\s*(?:bill\s*)?payment|card\s*bill\s*payment|payment\s+(?:of\s+.*?)?received\s+towards\s+your\s+.*?credit\s*card|billdesk\s+.*card|cred\s+club|cred\s+pay)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    private val refundCue = Regex(
        pattern = """\b(refund|reversed|reversal|cashback\s+credited|chargeback)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    private val atmWithdrawalCue = Regex(
        pattern = """\b(atm\s*(?:cash\s*)?withdrawal|withdrawn\s+at\s+atm|cash\s+withdrawn)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    private val bankFeeCue = Regex(
        pattern = """\b(annual\s+fee|service\s+charge|bank\s+charge|sms\s+charge|late\s+fee|gst\s+on|convenience\s+fee|finance\s+charge)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    private val interestCue = Regex(
        pattern = """\b(interest\s+credited|int\.?\s*pd|quarterly\s+interest|fd\s+interest)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    private val selfTransferCue = Regex(
        pattern = """\b(self\s+transfer|own\s+account|own\s+a/c|internal\s+transfer)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    private val debitCue = Regex(
        pattern = """\b(debited|spent|paid|withdrawn|purchase|charged|sent\s+to|trf\s+to|payment\s+of|using\s+(?:your\s+)?[\w\s]{0,30}card)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    private val creditCue = Regex(
        pattern = """\b(credited|received|deposited|refund|reversal|salary|payment\s+received)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    fun extractMaskedAccountSuffix(text: String, metadata: Map<String, String>): String? {
        metadata["maskedAccountSuffix"]?.takeLast(4)?.takeIf { it.all(Char::isDigit) && it.length == 4 }?.let { return it }
        metadata["accountSuffix"]?.takeLast(4)?.takeIf { it.all(Char::isDigit) && it.length == 4 }?.let { return it }
        for (pattern in accountSuffixPatterns) {
            val match = pattern.find(text) ?: continue
            return match.groupValues[1]
        }
        return null
    }

    fun extractReferenceId(text: String, metadata: Map<String, String>): String? {
        metadata["referenceId"]?.trim()?.takeIf { it.isNotEmpty() }?.let { return it.uppercase() }
        for (pattern in referencePatterns) {
            val match = pattern.find(text) ?: continue
            val token = match.groupValues[1].trim()
            if (token.length >= 6) {
                return token.uppercase()
            }
        }
        return null
    }

    fun extractDirection(text: String): TransactionDirection? {
        val lower = text.lowercase()
        // Explicit "payment received towards your credit card" is a CREDIT to the card liability account.
        if (lower.contains("payment") && lower.contains("received")) {
            return TransactionDirection.CREDIT
        }
        // Account-level explicit verb takes priority (e.g. "Acct XX5678 debited ... ZOMATO credited" is DEBIT).
        val acctDebit = Regex("""(?i)(?:a/c|acct|account|card)[^.;]{0,40}\b(?:has\s+been\s+|is\s+)?debited\b""").containsMatchIn(text)
        if (acctDebit) return TransactionDirection.DEBIT

        val acctCredit = Regex("""(?i)(?:a/c|acct|account|card)[^.;]{0,40}\b(?:has\s+been\s+|is\s+)?credited\b""").containsMatchIn(text)
        if (acctCredit) return TransactionDirection.CREDIT

        val debitIdx = debitCue.find(text)?.range?.first
        val creditIdx = creditCue.find(text)?.range?.first
        return when {
            debitIdx != null && creditIdx == null -> TransactionDirection.DEBIT
            creditIdx != null && debitIdx == null -> TransactionDirection.CREDIT
            debitIdx != null && creditIdx != null -> if (debitIdx <= creditIdx) TransactionDirection.DEBIT else TransactionDirection.CREDIT
            else -> null
        }
    }

    fun inferTransactionType(text: String, direction: TransactionDirection): TransactionType {
        if (cardRepaymentCue.containsMatchIn(text)) return TransactionType.CREDIT_CARD_REPAYMENT
        if (refundCue.containsMatchIn(text) && direction == TransactionDirection.CREDIT) return TransactionType.REFUND
        if (atmWithdrawalCue.containsMatchIn(text)) return TransactionType.CASH_WITHDRAWAL
        if (bankFeeCue.containsMatchIn(text) && direction == TransactionDirection.DEBIT) return TransactionType.BANK_FEE
        if (interestCue.containsMatchIn(text) && direction == TransactionDirection.CREDIT) return TransactionType.INTEREST_INCOME
        if (selfTransferCue.containsMatchIn(text)) return TransactionType.INTERNAL_TRANSFER
        if (creditCardCue.containsMatchIn(text) && direction == TransactionDirection.DEBIT) {
            return TransactionType.CREDIT_CARD_PURCHASE
        }
        return when (direction) {
            TransactionDirection.DEBIT -> TransactionType.EXPENSE
            TransactionDirection.CREDIT -> TransactionType.INCOME
        }
    }

    fun extractMerchant(text: String, fallback: String): String {
        for (pattern in merchantPatterns) {
            val match = pattern.find(text) ?: continue
            val candidate = cleanMerchant(match.groupValues[1])
            if (candidate.isNotBlank() && !isNoiseMerchant(candidate)) {
                return candidate
            }
        }
        return fallback
    }

    fun cleanMerchant(raw: String): String {
        val trimmed = raw
            .replace(Regex("""(?i)^(vpa|merchant|info|upi)\s*[:/-]?\s*"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '.', ',', ';', ':', '-', '/', '(', ')')
        // If VPA like swiggy@axisbank, convert handle before '@' to readable name if no spaces exist.
        if (trimmed.contains('@') && !trimmed.contains(' ')) {
            val handle = trimmed.substringBefore('@').replace('.', ' ').replace('_', ' ').trim()
            if (handle.length >= 2) {
                return handle.split(' ').filter { it.isNotBlank() }
                    .joinToString(" ") { part -> part.replaceFirstChar { it.uppercaseChar() } }
            }
        }
        return trimmed.take(64)
    }

    private fun isNoiseMerchant(value: String): Boolean {
        val lower = value.lowercase()
        return lower in setOf("your", "a/c", "acct", "account", "upi", "bank", "hdfc bank", "icici bank", "sbi") ||
            lower.startsWith("a/c ") || lower.startsWith("acct ")
    }
}
