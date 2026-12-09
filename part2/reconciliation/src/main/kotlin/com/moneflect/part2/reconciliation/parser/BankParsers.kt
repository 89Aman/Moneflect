package com.moneflect.part2.reconciliation.parser

import com.moneflect.part2.contracts.model.ParsedEventCandidate
import com.moneflect.part2.contracts.model.RawFinancialEvent
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.TransactionDirection

abstract class RegexBankParser(
    override val name: String,
    private val bankMarkers: List<String>,
    private val defaultMerchant: String,
) : DeterministicParser {

    override fun supports(event: RawFinancialEvent, text: String): Boolean {
        if (event.sourceType == SourceType.STATEMENT_CSV) return false
        val haystack = "${event.sourceOrigin} ${event.subjectOrTitle.orEmpty()} $text".lowercase()
        return bankMarkers.any { marker -> haystack.contains(marker) }
    }

    override fun parse(event: RawFinancialEvent, text: String): ParsedEventCandidate? {
        val amount = AmountParser.extract(text) ?: extractFallbackAmount(text) ?: return null
        val direction = ParserSupport.extractDirection(text) ?: return null
        val occurredAt = DateParser.extractEpochMillis(text, event.receivedAtEpochMillis)
        val suffix = ParserSupport.extractMaskedAccountSuffix(text, event.metadata)
        val referenceId = ParserSupport.extractReferenceId(text, event.metadata)
        val inferredType = ParserSupport.inferTransactionType(text, direction)
        val merchant = ParserSupport.extractMerchant(text, defaultMerchant)

        return ParsedEventCandidate(
            eventId = event.eventId,
            sourceType = event.sourceType,
            sourceMessageId = event.sourceMessageId,
            sourceOrigin = event.sourceOrigin,
            amountMinor = amount.amountMinor,
            currency = amount.currency,
            direction = direction,
            inferredType = inferredType,
            merchant = merchant,
            description = buildSafeSummary(merchant, inferredType.name),
            maskedAccountSuffix = suffix,
            referenceId = referenceId,
            occurredAtEpochMillis = occurredAt,
            parserName = name,
            confidence = if (referenceId != null) 0.98 else 0.90,
            isAmbiguous = false,
        )
    }

    protected open fun extractFallbackAmount(text: String): ParsedAmount? = null

    private fun buildSafeSummary(merchant: String, typeLabel: String): String =
        "$merchant ($typeLabel)"
}

class HdfcParser : RegexBankParser(
    name = "hdfc_deterministic_v1",
    bankMarkers = listOf("hdfc", "hdfcbank", "com.snapwork.hdfc", "alerts@hdfcbank.net"),
    defaultMerchant = "HDFC Transaction",
)

class IciciParser : RegexBankParser(
    name = "icici_deterministic_v1",
    bankMarkers = listOf("icici", "icicibank", "com.csam.icici", "credit_cards@icicibank.com"),
    defaultMerchant = "ICICI Transaction",
)

class SbiParser : RegexBankParser(
    name = "sbi_deterministic_v1",
    bankMarkers = listOf("sbi", "sbicard", "yono", "com.sbi.", "onlinesbi"),
    defaultMerchant = "SBI Transaction",
) {
    // SBI UPI alerts often omit currency prefix: "debited by 799.00 on date 16Mar26"
    private val sbiBareAmountRegex = Regex(
        pattern = """(?i)\b(?:debited|credited)\s+(?:by|for|with)\s+([0-9][0-9,]*(?:\.[0-9]{1,2})?)\b""",
    )

    override fun extractFallbackAmount(text: String): ParsedAmount? {
        val match = sbiBareAmountRegex.find(text) ?: return null
        return AmountParser.parsePlainNumber(match.groupValues[1], "INR")
    }
}

class UpiParser : RegexBankParser(
    name = "upi_deterministic_v1",
    bankMarkers = listOf(
        "upi",
        "utr",
        "vpa",
        "gpay",
        "google pay",
        "phonepe",
        "paytm",
        "bhim",
        "cred",
        "com.google.android.apps.nbu.paisa.user",
        "com.phonepe.app",
        "net.one97.paytm",
    ),
    defaultMerchant = "UPI Payment",
)

/**
 * Deterministic parser for Indian bank statement CSV rows.
 * Supports both:
 * 1. Pipe-delimited `Header: Value | ...` rows emitted by `:part2:connectors`'s `SafDocumentImporter`
 *    (e.g., `Date: 2026-04-01 | Narration: UPI-SWIGGY, BANGALORE | RefNo: UTR9911001 | Debit: 450.00`).
 * 2. Raw comma-separated CSV rows:
 *    - 5-to-7 columns: Date, Narration/Description, Ref/Chq/UTR, Withdrawal/Debit, Deposit/Credit [, Balance]
 *    - 4 columns: Date, Narration/Description, Ref/UTR, SignedAmount
 */
class BankCsvRowParser : DeterministicParser {

    override val name: String = "bank_csv_deterministic_v1"

    override fun supports(event: RawFinancialEvent, text: String): Boolean {
        return event.sourceType == SourceType.STATEMENT_CSV
    }

    override fun parse(event: RawFinancialEvent, text: String): ParsedEventCandidate? {
        // Use the structured row in event.rawText directly so subjectOrTitle prefixes do not pollute column 0.
        val rowText = event.rawText.trim()
        if (rowText.isBlank()) return null

        if (isPipeDelimitedKeyValueRow(rowText)) {
            return parseKeyValueRow(event, rowText)
        }
        return parseCommaSeparatedRow(event, rowText)
    }

    private fun isPipeDelimitedKeyValueRow(rowText: String): Boolean {
        if (!rowText.contains('|')) return false
        val segments = rowText.split('|').map { it.trim() }.filter { it.isNotEmpty() }
        return segments.size >= 2 && segments.count { it.contains(':') } >= 2
    }

    private fun parseKeyValueRow(event: RawFinancialEvent, rowText: String): ParsedEventCandidate? {
        val fields = linkedMapOf<String, String>()
        rowText.split('|').forEach { segment ->
            val colonIndex = segment.indexOf(':')
            if (colonIndex > 0) {
                val key = segment.substring(0, colonIndex).trim().lowercase()
                val value = segment.substring(colonIndex + 1).trim()
                if (key.isNotEmpty() && value.isNotEmpty()) {
                    fields[key] = value
                }
            }
        }
        if (fields.isEmpty()) return null

        val dateVal = findField(fields, "date", "txn date", "transaction date", "value date", "posting date")
        val narration = findField(fields, "narration", "description", "particulars", "merchant", "details", "remarks")
            ?: return null

        val occurredAt = if (dateVal != null) {
            DateParser.extractEpochMillis(dateVal, event.receivedAtEpochMillis)
        } else {
            DateParser.extractEpochMillis(rowText, event.receivedAtEpochMillis)
        }

        val currency = findField(fields, "currency", "ccy")
            ?: event.metadata["currency"]?.takeIf { it.isNotBlank() }
            ?: "INR"

        val refVal = findField(
            fields,
            "refno",
            "ref no",
            "ref",
            "reference",
            "reference id",
            "utr",
            "utr no",
            "chq./ref.no.",
            "chq/ref no",
            "transaction id",
            "txn id",
        )?.takeIf { it != "-" }
        val referenceId = refVal?.uppercase() ?: ParserSupport.extractReferenceId(narration, event.metadata)

        val debitVal = findField(fields, "debit", "withdrawal", "withdrawal amt", "withdrawal amt.", "dr", "debit amount")
        val creditVal = findField(fields, "credit", "deposit", "deposit amt", "deposit amt.", "cr", "credit amount")
        val amountVal = findField(fields, "amount", "txn amount", "transaction amount")
        val typeHint = findField(fields, "type", "direction", "dr/cr")?.lowercase()

        val amountAndDirection: Pair<ParsedAmount, TransactionDirection> = when {
            debitVal != null -> {
                val parsed = AmountParser.parsePlainNumber(debitVal, currency) ?: return null
                if (parsed.amountMinor <= 0L) return null
                parsed to TransactionDirection.DEBIT
            }
            creditVal != null -> {
                val parsed = AmountParser.parsePlainNumber(creditVal, currency) ?: return null
                if (parsed.amountMinor <= 0L) return null
                parsed to TransactionDirection.CREDIT
            }
            amountVal != null -> {
                val parsed = AmountParser.parsePlainNumber(amountVal, currency) ?: return null
                if (parsed.amountMinor <= 0L) return null
                val dir = when {
                    amountVal.trim().startsWith("-") -> TransactionDirection.DEBIT
                    typeHint != null && (typeHint.contains("dr") || typeHint.contains("debit")) -> TransactionDirection.DEBIT
                    typeHint != null && (typeHint.contains("cr") || typeHint.contains("credit")) -> TransactionDirection.CREDIT
                    else -> ParserSupport.extractDirection(narration) ?: TransactionDirection.DEBIT
                }
                parsed to dir
            }
            else -> return null
        }

        val (amount, direction) = amountAndDirection
        val merchant = extractCsvMerchant(narration)
        val inferredType = ParserSupport.inferTransactionType(narration, direction)
        val accountField = findField(fields, "account", "account no", "card", "masked account")
        val suffix = accountField?.let { ParserSupport.extractMaskedAccountSuffix(it, event.metadata) }
            ?: ParserSupport.extractMaskedAccountSuffix(narration, event.metadata)

        return ParsedEventCandidate(
            eventId = event.eventId,
            sourceType = event.sourceType,
            sourceMessageId = event.sourceMessageId,
            sourceOrigin = event.sourceOrigin,
            amountMinor = amount.amountMinor,
            currency = amount.currency,
            direction = direction,
            inferredType = inferredType,
            merchant = merchant,
            description = "$merchant (${inferredType.name})",
            maskedAccountSuffix = suffix,
            referenceId = referenceId,
            occurredAtEpochMillis = occurredAt,
            parserName = name,
            confidence = if (referenceId != null) 0.99 else 0.92,
            isAmbiguous = false,
        )
    }

    private fun parseCommaSeparatedRow(event: RawFinancialEvent, rowText: String): ParsedEventCandidate? {
        val cols = splitCsvLine(rowText)
        if (cols.size < 4) return null

        val dateCol = cols[0].trim()
        val narration = cols[1].trim()
        if (dateCol.isBlank() || narration.isBlank()) return null

        val occurredAt = DateParser.extractEpochMillis(dateCol, event.receivedAtEpochMillis)
        val currency = event.metadata["currency"]?.takeIf { it.isNotBlank() } ?: "INR"

        val refCol = cols[2].trim().takeIf { it.isNotBlank() && it != "-" }
        val referenceId = refCol?.uppercase() ?: ParserSupport.extractReferenceId(narration, event.metadata)

        val amountAndDirection: Pair<ParsedAmount, TransactionDirection> = if (cols.size >= 5) {
            val debitAmt = AmountParser.parsePlainNumber(cols[3], currency)
            val creditAmt = AmountParser.parsePlainNumber(cols[4], currency)
            when {
                debitAmt != null && debitAmt.amountMinor > 0L -> debitAmt to TransactionDirection.DEBIT
                creditAmt != null && creditAmt.amountMinor > 0L -> creditAmt to TransactionDirection.CREDIT
                else -> return null
            }
        } else {
            val rawAmt = cols[3].trim()
            val dir = if (rawAmt.startsWith("-")) TransactionDirection.DEBIT else TransactionDirection.CREDIT
            val parsed = AmountParser.parsePlainNumber(rawAmt, currency) ?: return null
            parsed to dir
        }

        val (amount, direction) = amountAndDirection
        val merchant = extractCsvMerchant(narration)
        val inferredType = ParserSupport.inferTransactionType(narration, direction)
        val suffix = ParserSupport.extractMaskedAccountSuffix(narration, event.metadata)

        return ParsedEventCandidate(
            eventId = event.eventId,
            sourceType = event.sourceType,
            sourceMessageId = event.sourceMessageId,
            sourceOrigin = event.sourceOrigin,
            amountMinor = amount.amountMinor,
            currency = amount.currency,
            direction = direction,
            inferredType = inferredType,
            merchant = merchant,
            description = "$merchant (${inferredType.name})",
            maskedAccountSuffix = suffix,
            referenceId = referenceId,
            occurredAtEpochMillis = occurredAt,
            parserName = name,
            confidence = if (referenceId != null) 0.99 else 0.92,
            isAmbiguous = false,
        )
    }

    private fun findField(fields: Map<String, String>, vararg keys: String): String? {
        for (key in keys) {
            fields[key]?.let { return it }
        }
        return null
    }

    private fun extractCsvMerchant(narration: String): String {
        // Common Indian statement narrations: "UPI-SWIGGY-607123456789" or "NEFT-SALARY-ACME CORP" or "POS 4321 AMAZON INDIA"
        val slashOrDashParts = narration.split('-', '/')
            .map { it.trim() }
            .filter { it.isNotBlank() }
        val nonMetaPart = slashOrDashParts.firstOrNull { part ->
            val upper = part.uppercase()
            upper !in setOf("UPI", "NEFT", "IMPS", "RTGS", "POS", "ATM", "BIL", "CR", "DR", "TRF", "SALARY") &&
                !part.all(Char::isDigit)
        }
        return ParserSupport.cleanMerchant(nonMetaPart ?: narration).ifBlank { "Bank Statement Entry" }
    }

    private fun splitCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        for (ch in line) {
            when {
                ch == '"' -> inQuotes = !inQuotes
                ch == ',' && !inQuotes -> {
                    result.add(current.toString())
                    current.clear()
                }
                else -> current.append(ch)
            }
        }
        result.add(current.toString())
        return result
    }
}
