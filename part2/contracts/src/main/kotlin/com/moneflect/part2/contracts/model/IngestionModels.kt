package com.moneflect.part2.contracts.model

import kotlinx.serialization.Serializable

/**
 * Ephemeral in-memory raw financial event emitted by a source connector (Gmail, Notification, SAF import).
 * Must be filtered and parsed locally; raw text is never persisted into the `transactions` table.
 */
@Serializable
data class RawFinancialEvent(
    val eventId: String,
    val sourceType: SourceType,
    val sourceMessageId: String,
    val sourceOrigin: String,
    val subjectOrTitle: String? = null,
    val rawText: String,
    val receivedAtEpochMillis: Long,
    val metadata: Map<String, String> = emptyMap(),
) {
    init {
        require(eventId.isNotBlank()) { "eventId must not be blank" }
        require(sourceMessageId.isNotBlank()) { "sourceMessageId must not be blank" }
        require(sourceOrigin.isNotBlank()) { "sourceOrigin must not be blank" }
    }
}

/**
 * Structured candidate produced by a deterministic parser (or local AI fallback) prior to deduplication
 * and ledger persistence.
 */
@Serializable
data class ParsedEventCandidate(
    val eventId: String,
    val sourceType: SourceType,
    val sourceMessageId: String,
    val sourceOrigin: String,
    val amountMinor: Long,
    val currency: String = "INR",
    val direction: TransactionDirection,
    val inferredType: TransactionType = TransactionType.UNKNOWN,
    val merchant: String,
    val description: String? = null,
    val maskedAccountSuffix: String? = null,
    val referenceId: String? = null,
    val occurredAtEpochMillis: Long,
    val parserName: String,
    val confidence: Double = 1.0,
    val isAmbiguous: Boolean = false,
) {
    init {
        require(eventId.isNotBlank()) { "eventId must not be blank" }
        require(amountMinor >= 0L) { "amountMinor must be non-negative, got $amountMinor" }
        require(currency.isNotBlank()) { "currency must not be blank" }
        require(merchant.isNotBlank()) { "merchant must not be blank" }
        require(confidence in 0.0..1.0) { "confidence must be in [0.0, 1.0], got $confidence" }
    }
}

/**
 * Per-source connection, permission, allowlist, and sync cursor state.
 */
@Serializable
data class SourceSyncState(
    val sourceType: SourceType,
    val isEnabled: Boolean,
    val permissionStatus: PermissionStatus,
    val lastSyncAtEpochMillis: Long? = null,
    val syncCursor: String? = null,
    val status: SyncStatus = SyncStatus.IDLE,
    val lastError: String? = null,
    val allowedPackageNames: Set<String> = emptySet(),
)

/**
 * Inclusive time window used for user-selected Gmail imports and transaction queries.
 */
@Serializable
data class DateRange(
    val startEpochMillis: Long,
    val endEpochMillis: Long,
) {
    init {
        require(startEpochMillis <= endEpochMillis) {
            "startEpochMillis ($startEpochMillis) must be <= endEpochMillis ($endEpochMillis)"
        }
    }
}

/**
 * Normalized CIBIL credit report snapshot extracted from a user-selected CIBIL PDF report.
 * Maps to Part 1's `cibil_snapshots` table.
 */
@Serializable
data class CibilReportRecord(
    val score: Int,
    val retrievedAtEpochMillis: Long,
    val sourceFileName: String,
    val factors: List<String> = emptyList(),
) {
    init {
        require(score in 300..900) { "CIBIL score must be in 300..900, got $score" }
        require(sourceFileName.isNotBlank()) { "sourceFileName must not be blank" }
    }
}

/**
 * Structured fixed deposit notice extracted via deterministic parser or local AI fallback.
 * Maps to Part 1's `fixed_deposits` table.
 */
@Serializable
data class FixedDepositNotice(
    val bankName: String,
    val principalMinor: Long,
    val interestRatePercent: Double,
    val startEpochMillis: Long,
    val maturityEpochMillis: Long,
    val maturityValueMinor: Long? = null,
    val currency: String = "INR",
) {
    init {
        require(bankName.isNotBlank()) { "bankName must not be blank" }
        require(principalMinor > 0L) { "principalMinor must be positive, got $principalMinor" }
        require(interestRatePercent >= 0.0) { "interestRatePercent must be non-negative" }
        require(maturityEpochMillis >= startEpochMillis) { "maturityEpochMillis must be >= startEpochMillis" }
    }
}
