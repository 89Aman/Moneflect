package com.moneflect.part2.reconciliation.parser

import java.math.BigDecimal
import java.math.RoundingMode

data class ParsedAmount(
    val amountMinor: Long,
    val amountMajor: BigDecimal,
    val currency: String,
)

/**
 * Deterministic monetary amount parser using [BigDecimal] to avoid floating-point drift.
 * Handles Indian grouping (e.g., 1,25,000.50), standard grouping (12,345.00), and common symbols.
 */
object AmountParser {

    private val currencyPrefixRegex = Regex(
        pattern = """(?i)\b(INR|Rs\.?|USD|EUR|GBP)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""",
    )

    private val symbolPrefixRegex = Regex(
        pattern = """([₹$€£])\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""",
    )

    private val currencySuffixRegex = Regex(
        pattern = """(?i)\b([0-9][0-9,]*(?:\.[0-9]{1,2})?)\s*(INR|Rs\.?|USD|EUR|GBP)\b""",
    )

    fun extract(text: String): ParsedAmount? {
        currencyPrefixRegex.find(text)?.let { match ->
            val currency = normalizeCurrency(match.groupValues[1])
            return toParsedAmount(match.groupValues[2], currency)
        }
        symbolPrefixRegex.find(text)?.let { match ->
            val currency = normalizeCurrency(match.groupValues[1])
            return toParsedAmount(match.groupValues[2], currency)
        }
        currencySuffixRegex.find(text)?.let { match ->
            val currency = normalizeCurrency(match.groupValues[2])
            return toParsedAmount(match.groupValues[1], currency)
        }
        return null
    }

    fun parsePlainNumber(raw: String, currency: String = "INR"): ParsedAmount? {
        val cleaned = raw.trim().replace(",", "").replace("₹", "").replace("Rs.", "", ignoreCase = true)
            .replace("INR", "", ignoreCase = true).trim()
        if (cleaned.isEmpty()) return null
        val normalized = cleaned.removePrefix("+").removePrefix("-")
        return toParsedAmount(normalized, normalizeCurrency(currency))
    }

    fun toMinorUnits(amount: BigDecimal): Long {
        return amount.abs().movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
    }

    private fun toParsedAmount(numberToken: String, currency: String): ParsedAmount? {
        val cleaned = numberToken.replace(",", "").trim()
        val decimal = cleaned.toBigDecimalOrNull() ?: return null
        if (decimal < BigDecimal.ZERO) return null
        return ParsedAmount(
            amountMinor = toMinorUnits(decimal),
            amountMajor = decimal.setScale(2, RoundingMode.HALF_UP),
            currency = currency,
        )
    }

    private fun normalizeCurrency(token: String): String = when (token.trim().uppercase().removeSuffix(".")) {
        "RS", "INR", "₹" -> "INR"
        "USD", "$" -> "USD"
        "EUR", "€" -> "EUR"
        "GBP", "£" -> "GBP"
        else -> token.trim().uppercase()
    }
}
