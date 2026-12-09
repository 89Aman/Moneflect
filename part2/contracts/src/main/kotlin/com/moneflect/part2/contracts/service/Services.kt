package com.moneflect.part2.contracts.service

import com.moneflect.part2.contracts.model.Category
import com.moneflect.part2.contracts.model.FixedDepositNotice
import com.moneflect.part2.contracts.model.ParsedEventCandidate
import com.moneflect.part2.contracts.model.RawFinancialEvent
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.TransactionDirection
import kotlinx.serialization.Serializable

/**
 * Result of running a [RawFinancialEvent] through the reconciliation pipeline.
 */
sealed interface ProcessingOutcome {
    data class Accepted(
        val transactionId: String,
        val sourceId: String,
        val isMerged: Boolean,
    ) : ProcessingOutcome

    data class Discarded(
        val reason: String,
    ) : ProcessingOutcome

    data class NeedsReview(
        val candidate: ParsedEventCandidate?,
        val reason: String,
    ) : ProcessingOutcome
}

/**
 * Entry point implemented by `:part2:reconciliation` and invoked by `:part2:connectors`.
 */
interface FinancialEventProcessor {
    suspend fun process(event: RawFinancialEvent): ProcessingOutcome
}

/**
 * Category suggestion returned by on-device local AI when deterministic rules do not match.
 */
@Serializable
data class AiCategorySuggestion(
    val categoryId: String,
    val confidence: Double,
    val rationale: String,
) {
    init {
        require(categoryId.isNotBlank()) { "categoryId must not be blank" }
        require(confidence in 0.0..1.0) { "confidence must be in [0.0, 1.0], got $confidence" }
    }
}

/**
 * Read-only, fallback-only local AI boundary implemented by `:part2:local-ai`.
 * Never writes directly to the ledger and never receives OTPs, PINs, passwords, or CVVs.
 */
interface LocalAiFallbackService {
    suspend fun isAvailable(): Boolean

    suspend fun suggestCategory(
        merchant: String,
        amountMinor: Long,
        currency: String,
        direction: TransactionDirection,
        availableCategories: List<Category>,
    ): AiCategorySuggestion?

    suspend fun parseAmbiguousEvent(
        redactedSummary: String,
        sourceType: SourceType,
        receivedAtEpochMillis: Long,
    ): ParsedEventCandidate?

    suspend fun extractFixedDepositNotice(
        redactedText: String,
    ): FixedDepositNotice?
}

/**
 * Injectable clock for deterministic unit tests across Part 2 modules.
 */
fun interface ClockProvider {
    fun nowEpochMillis(): Long
}
