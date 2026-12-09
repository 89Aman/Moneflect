package com.moneflect.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Normalized financial ledger entry.
 * Privacy invariant: NEVER store raw email, SMS, or notification message bodies in this table.
 */
@Entity(
    tableName = "transactions",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.RESTRICT
        ),
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.SET_NULL
        ),
        ForeignKey(
            entity = CreditCardEntity::class,
            parentColumns = ["id"],
            childColumns = ["credit_card_id"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["account_id"]),
        Index(value = ["category_id"]),
        Index(value = ["credit_card_id"]),
        Index(value = ["transaction_date"]),
        Index(value = ["transaction_type"]),
        Index(value = ["categorization_state"]),
        Index(value = ["is_deleted"]),
        Index(value = ["source_reference"]),
        Index(value = ["account_id", "transaction_date"])
    ]
)
data class TransactionEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "amount_minor")
    val amountMinor: Long,
    @ColumnInfo(name = "currency")
    val currency: String = "INR",
    @ColumnInfo(name = "direction")
    val direction: String,
    @ColumnInfo(name = "transaction_type")
    val transactionType: String,
    @ColumnInfo(name = "merchant_or_description")
    val merchantOrDescription: String,
    @ColumnInfo(name = "category_id")
    val categoryId: String? = null,
    @ColumnInfo(name = "account_id")
    val accountId: String,
    @ColumnInfo(name = "counterparty_account_id")
    val counterpartyAccountId: String? = null,
    @ColumnInfo(name = "credit_card_id")
    val creditCardId: String? = null,
    @ColumnInfo(name = "related_transaction_id")
    val relatedTransactionId: String? = null,
    @ColumnInfo(name = "transaction_date")
    val transactionDate: Long,
    @ColumnInfo(name = "source_type")
    val sourceType: String = TransactionSourceTypes.MANUAL,
    @ColumnInfo(name = "source_reference")
    val sourceReference: String? = null,
    @ColumnInfo(name = "categorization_state")
    val categorizationState: String = CategorizationStates.USER_CONFIRMED,
    @ColumnInfo(name = "reconciliation_state")
    val reconciliationState: String = ReconciliationStates.UNRECONCILED,
    @ColumnInfo(name = "notes")
    val notes: String? = null,
    @ColumnInfo(name = "tags")
    val tags: String? = null,
    @ColumnInfo(name = "is_recurring")
    val isRecurring: Boolean = false,
    @ColumnInfo(name = "is_deleted")
    val isDeleted: Boolean = false,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long
)

object TransactionDirections {
    const val DEBIT = "DEBIT"
    const val CREDIT = "CREDIT"
}

object TransactionTypes {
    const val EXPENSE = "EXPENSE"
    const val INCOME = "INCOME"
    const val INTERNAL_TRANSFER = "INTERNAL_TRANSFER"
    const val CREDIT_CARD_PURCHASE = "CREDIT_CARD_PURCHASE"
    const val CREDIT_CARD_PAYMENT = "CREDIT_CARD_PAYMENT"
    const val REFUND = "REFUND"
    const val FD_DEPOSIT = "FD_DEPOSIT"
    const val FD_MATURITY_PRINCIPAL = "FD_MATURITY_PRINCIPAL"
    const val FD_INTEREST = "FD_INTEREST"
    const val CASH_WITHDRAWAL = "CASH_WITHDRAWAL"
    const val BANK_FEE = "BANK_FEE"
}

object TransactionSourceTypes {
    const val MANUAL = "MANUAL"
    const val GMAIL = "GMAIL"
    const val NOTIFICATION = "NOTIFICATION"
    const val IMPORTED_FILE = "IMPORTED_FILE"
}

object CategorizationStates {
    const val NEEDS_REVIEW = "NEEDS_REVIEW"
    const val AUTO_RULE = "AUTO_RULE"
    const val AI_SUGGESTED = "AI_SUGGESTED"
    const val USER_CONFIRMED = "USER_CONFIRMED"
}

object ReconciliationStates {
    const val UNRECONCILED = "UNRECONCILED"
    const val RECONCILED = "RECONCILED"
    const val DUPLICATE_SUSPECTED = "DUPLICATE_SUSPECTED"
    const val MISMATCH = "MISMATCH"
}
