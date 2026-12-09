package com.moneflect.part2.contracts.model

import kotlinx.serialization.Serializable

/**
 * Origin channel for a transaction or financial event.
 * Maps to `transactions.source_type` and `transaction_sources.source_type` in Part 1's schema.
 */
@Serializable
enum class SourceType {
    MANUAL,
    GMAIL,
    NOTIFICATION,
    STATEMENT_CSV,
    STATEMENT_PDF,
    CIBIL_PDF,
}

/**
 * Monetary flow direction relative to the account.
 */
@Serializable
enum class TransactionDirection {
    DEBIT,
    CREDIT,
}

/**
 * Accounting classification aligned with Part 1 Section 3 accounting rules.
 */
@Serializable
enum class TransactionType {
    EXPENSE,
    INCOME,
    INTERNAL_TRANSFER,
    CREDIT_CARD_PURCHASE,
    CREDIT_CARD_REPAYMENT,
    REFUND,
    FD_DEPOSIT,
    FD_MATURITY,
    INTEREST_INCOME,
    CASH_WITHDRAWAL,
    BANK_FEE,
    UNKNOWN,
}

/**
 * Deduplication and matching lifecycle state for a normalized transaction.
 */
@Serializable
enum class ReconciliationState {
    UNRECONCILED,
    MATCHED,
    DUPLICATE_MERGED,
    TRANSFER_LINKED,
    NEEDS_REVIEW,
}

/**
 * Provenance and confidence state of a transaction's assigned category.
 */
@Serializable
enum class CategorizationState {
    UNCATEGORIZED,
    RULE_MATCHED,
    USER_CONFIRMED,
    AI_SUGGESTED,
    NEEDS_USER_INPUT,
}

/**
 * Optional permissions requested during Part 2 onboarding and source setup.
 * Note: READ_SMS and RECEIVE_SMS are intentionally excluded.
 */
@Serializable
enum class IngestionPermission {
    GMAIL_READONLY,
    NOTIFICATION_LISTENER,
    POST_NOTIFICATIONS,
    STORAGE_ACCESS_FRAMEWORK,
}

/**
 * Current authorization state of an optional ingestion permission.
 */
@Serializable
enum class PermissionStatus {
    NOT_REQUESTED,
    GRANTED,
    DENIED,
    REVOKED,
}

/**
 * Operational sync status of an ingestion source connector.
 */
@Serializable
enum class SyncStatus {
    IDLE,
    SYNCING,
    SUCCEEDED,
    FAILED,
    DISABLED,
}
