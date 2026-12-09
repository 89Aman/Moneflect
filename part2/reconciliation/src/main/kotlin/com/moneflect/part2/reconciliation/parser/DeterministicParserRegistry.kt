package com.moneflect.part2.reconciliation.parser

import com.moneflect.part2.contracts.model.ParsedEventCandidate
import com.moneflect.part2.contracts.model.RawFinancialEvent

/**
 * Step 2 of the Part 2 reconciliation pipeline.
 * Runs deterministic Kotlin/regex parsers in priority order before any local AI fallback is considered.
 */
class DeterministicParserRegistry(
    private val parsers: List<DeterministicParser> = defaultParsers(),
) {

    fun parse(event: RawFinancialEvent, sanitizedText: String, sanitizedSubject: String? = null): ParsedEventCandidate? {
        val parseInput = if (sanitizedSubject.isNullOrBlank()) {
            sanitizedText
        } else {
            "$sanitizedSubject. $sanitizedText"
        }

        for (parser in parsers) {
            if (parser.supports(event, parseInput)) {
                val candidate = parser.parse(event, parseInput)
                if (candidate != null) {
                    return candidate
                }
            }
        }
        return null
    }

    companion object {
        fun defaultParsers(): List<DeterministicParser> = listOf(
            BankCsvRowParser(),
            HdfcParser(),
            IciciParser(),
            SbiParser(),
            UpiParser(),
        )
    }
}
