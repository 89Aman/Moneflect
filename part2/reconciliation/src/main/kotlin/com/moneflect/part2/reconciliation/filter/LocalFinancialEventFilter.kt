package com.moneflect.part2.reconciliation.filter

import com.moneflect.part2.contracts.model.RawFinancialEvent
import com.moneflect.part2.contracts.model.SourceType

sealed interface FilterDecision {
    data class Allowed(
        val sanitizedSubject: String?,
        val sanitizedText: String,
    ) : FilterDecision

    data class Discarded(
        val reason: String,
    ) : FilterDecision
}

/**
 * Step 1 of the Part 2 reconciliation pipeline.
 * Confirms financial relevance, discards non-financial/promotional noise, and strictly blocks
 * messages containing OTPs, PINs, passwords, CVVs, or authentication codes.
 */
class LocalFinancialEventFilter {

    private val promotionalPattern = Regex(
        pattern = """\b(pre-approved|apply\s+now|limited\s+time\s+offer|flat\s+\d+%\s+off|win\s+cashback|upgrade\s+your\s+card|instant\s+loan\s+offer|unsubscribe|newsletter|webinar|sale\s+ends|discount\s+code|promo\s+code)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    private val loginOrSecurityOnlyPattern = Regex(
        pattern = """\b(new\s+login\s+detected|logged\s+in\s+from|password\s+changed|profile\s+updated|device\s+registered)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    private val currencyOrAmountPattern = Regex(
        pattern = """(?i)(?:rs\.?|inr|₹|usd|\$)\s*\d[\d,]*(?:\.\d{1,2})?|\b\d[\d,]*(?:\.\d{1,2})?\s*(?:inr|rs\.?|usd)\b|\b(?:debited|credited|spent|paid)\s+(?:by|for|with)\s+\d[\d,]*(?:\.\d{1,2})?\b""",
    )

    private val transactionActionPattern = Regex(
        pattern = """\b(debited|credited|spent|paid|received|withdrawn|deposited|transferred|payment|purchase|refund|reversed|reversal|bill\s+payment|autopay|mandate|upi|neft|imps|rtgs|pos|atm|emi|interest\s+credited|fee|charges|using\s+(?:your\s+)?[\w\s]{0,30}card)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    private val statementCsvPattern = Regex(
        pattern = """\d{1,4}[-/]\w{1,3}[-/]\d{2,4}.*,.*\d""",
    )

    private val statementKeyValuePattern = Regex(
        pattern = """(?i)(?:date|narration|description|particulars|debit|credit|withdrawal|deposit|amount|ref(?:no)?|utr)\s*:[^|]+\|.*\d""",
    )

    fun evaluate(event: RawFinancialEvent): FilterDecision {
        val combined = buildString {
            if (!event.subjectOrTitle.isNullOrBlank()) {
                append(event.subjectOrTitle)
                append(' ')
            }
            append(event.rawText)
        }.trim()

        if (combined.isBlank()) {
            return FilterDecision.Discarded("Empty financial event")
        }

        // Strict security boundary: never ingest OTPs, PINs, passwords, CVVs, or auth codes.
        if (SensitiveDataGuard.containsSensitiveAuthData(combined)) {
            return FilterDecision.Discarded("Blocked sensitive authentication content (OTP/PIN/password/CVV/auth code)")
        }

        // Reject login/profile security notices that have no transaction content.
        if (loginOrSecurityOnlyPattern.containsMatchIn(combined) && !currencyOrAmountPattern.containsMatchIn(combined)) {
            return FilterDecision.Discarded("Non-transactional security/login notification")
        }

        // Structured CSV statement rows are already user-selected via SAF; verify they look like data rows.
        if (event.sourceType == SourceType.STATEMENT_CSV) {
            val isHeaderOnly = event.rawText.lowercase().let { lower ->
                lower.contains("narration") && lower.contains("date") && !Regex("""\d""").containsMatchIn(lower)
            }
            if (isHeaderOnly) {
                return FilterDecision.Discarded("CSV header row")
            }
            if (statementCsvPattern.containsMatchIn(event.rawText) ||
                statementKeyValuePattern.containsMatchIn(event.rawText) ||
                currencyOrAmountPattern.containsMatchIn(event.rawText)
            ) {
                return FilterDecision.Allowed(
                    sanitizedSubject = event.subjectOrTitle?.let(SensitiveDataGuard::redact),
                    sanitizedText = SensitiveDataGuard.redact(event.rawText),
                )
            }
            return FilterDecision.Discarded("Non-financial CSV row")
        }

        val hasAmount = currencyOrAmountPattern.containsMatchIn(combined)
        val hasTxAction = transactionActionPattern.containsMatchIn(combined)

        // Promotional/marketing messages often mention currency (e.g. "Get Rs. 500 off") without an actual transaction.
        if (promotionalPattern.containsMatchIn(combined) && !hasCompletedTransactionVerb(combined)) {
            return FilterDecision.Discarded("Promotional or marketing message")
        }

        if (!hasAmount || !hasTxAction) {
            return FilterDecision.Discarded("Not a financial transaction event")
        }

        return FilterDecision.Allowed(
            sanitizedSubject = event.subjectOrTitle?.let(SensitiveDataGuard::redact),
            sanitizedText = SensitiveDataGuard.redact(event.rawText),
        )
    }

    private fun hasCompletedTransactionVerb(text: String): Boolean {
        return Regex(
            pattern = """\b(has\s+been\s+debited|has\s+been\s+credited|is\s+debited|is\s+credited|debited\s+(?:by|for|with|from)|credited\s+(?:by|with|to)|spent\s+on|paid\s+to|payment\s+of|received\s+from|withdrawn\s+from|refund\s+of)\b""",
            option = RegexOption.IGNORE_CASE,
        ).containsMatchIn(text)
    }
}
