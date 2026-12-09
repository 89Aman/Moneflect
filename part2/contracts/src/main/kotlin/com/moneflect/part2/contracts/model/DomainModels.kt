package com.moneflect.part2.contracts.model

import kotlinx.serialization.Serializable

/**
 * Normalized ledger record aligned with Part 1's `transactions` table.
 * Raw message bodies are never stored here.
 *
 * @property amountMinor Non-negative monetary magnitude in minor units (e.g. paise for INR).
 */
@Serializable
data class NormalizedTransaction(
    val id: String,
    val amountMinor: Long,
    val currency: String = "INR",
    val direction: TransactionDirection,
    val type: TransactionType,
    val merchant: String,
    val description: String? = null,
    val categoryId: String? = null,
    val userConfirmedCategoryId: String? = null,
    val accountId: String? = null,
    val maskedAccountSuffix: String? = null,
    val counterpartyAccountId: String? = null,
    val referenceId: String? = null,
    val occurredAtEpochMillis: Long,
    val primarySourceType: SourceType,
    val primarySourceReference: String? = null,
    val categorizationState: CategorizationState = CategorizationState.UNCATEGORIZED,
    val reconciliationState: ReconciliationState = ReconciliationState.UNRECONCILED,
    val isSoftDeleted: Boolean = false,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
) {
    init {
        require(id.isNotBlank()) { "Transaction id must not be blank" }
        require(amountMinor >= 0L) { "amountMinor must be non-negative, got $amountMinor" }
        require(currency.isNotBlank()) { "currency must not be blank" }
        require(merchant.isNotBlank()) { "merchant must not be blank" }
    }

    /**
     * Effective category respecting the invariant that a user-confirmed category
     * always takes precedence over any automated or AI-assigned category.
     */
    val effectiveCategoryId: String?
        get() = userConfirmedCategoryId ?: categoryId
}

/**
 * Provenance link aligned with Part 1's `transaction_sources` table.
 * Multiple sources (e.g. Gmail + banking notification) link to one [NormalizedTransaction].
 */
@Serializable
data class TransactionSource(
    val id: String,
    val transactionId: String,
    val sourceType: SourceType,
    val sourceMessageId: String,
    val sourceOrigin: String? = null,
    val bankReferenceId: String? = null,
    val capturedAtEpochMillis: Long,
) {
    init {
        require(id.isNotBlank()) { "TransactionSource id must not be blank" }
        require(transactionId.isNotBlank()) { "transactionId must not be blank" }
        require(sourceMessageId.isNotBlank()) { "sourceMessageId must not be blank" }
    }
}

/**
 * User-approved merchant-to-category rule aligned with Part 1's `merchant_rules` table.
 */
@Serializable
data class MerchantRule(
    val id: String,
    val merchantPattern: String,
    val categoryId: String,
    val isUserApproved: Boolean = true,
    val priority: Int = 100,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
) {
    init {
        require(id.isNotBlank()) { "MerchantRule id must not be blank" }
        require(merchantPattern.isNotBlank()) { "merchantPattern must not be blank" }
        require(categoryId.isNotBlank()) { "categoryId must not be blank" }
    }
}

/**
 * Transaction category aligned with Part 1's `categories` table.
 */
@Serializable
data class Category(
    val id: String,
    val name: String,
    val parentId: String? = null,
    val isSystem: Boolean = true,
) {
    init {
        require(id.isNotBlank()) { "Category id must not be blank" }
        require(name.isNotBlank()) { "Category name must not be blank" }
    }
}

/**
 * Immutable audit log record aligned with Part 1's `audit_events` table.
 */
@Serializable
data class AuditEvent(
    val id: String,
    val entityType: String,
    val entityId: String,
    val action: String,
    val actor: String,
    val summary: String,
    val createdAtEpochMillis: Long,
) {
    init {
        require(id.isNotBlank()) { "AuditEvent id must not be blank" }
        require(entityType.isNotBlank()) { "entityType must not be blank" }
        require(entityId.isNotBlank()) { "entityId must not be blank" }
        require(action.isNotBlank()) { "action must not be blank" }
        require(actor.isNotBlank()) { "actor must not be blank" }
    }
}

/**
 * Lightweight descriptor of a user account or credit card from Part 1's `accounts` / `credit_cards` tables,
 * used by reconciliation to match masked suffixes, internal transfers, and card repayments.
 */
@Serializable
data class AccountDescriptor(
    val id: String,
    val name: String,
    val maskedSuffix: String? = null,
    val isCreditCard: Boolean = false,
    val currency: String = "INR",
) {
    init {
        require(id.isNotBlank()) { "AccountDescriptor id must not be blank" }
        require(name.isNotBlank()) { "AccountDescriptor name must not be blank" }
    }
}
