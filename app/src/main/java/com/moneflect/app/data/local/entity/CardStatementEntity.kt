package com.moneflect.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "card_statements",
    foreignKeys = [
        ForeignKey(
            entity = CreditCardEntity::class,
            parentColumns = ["id"],
            childColumns = ["credit_card_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["credit_card_id"]),
        Index(value = ["due_date"]),
        Index(value = ["status"])
    ]
)
data class CardStatementEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "credit_card_id")
    val creditCardId: String,
    @ColumnInfo(name = "statement_date")
    val statementDate: Long,
    @ColumnInfo(name = "statement_balance_minor")
    val statementBalanceMinor: Long,
    @ColumnInfo(name = "minimum_due_minor")
    val minimumDueMinor: Long,
    @ColumnInfo(name = "due_date")
    val dueDate: Long,
    @ColumnInfo(name = "paid_amount_minor")
    val paidAmountMinor: Long = 0L,
    @ColumnInfo(name = "status")
    val status: String = CardStatementStatuses.UNPAID,
    @ColumnInfo(name = "source_type")
    val sourceType: String = TransactionSourceTypes.MANUAL,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long
)

object CardStatementStatuses {
    const val UNPAID = "UNPAID"
    const val PARTIALLY_PAID = "PARTIALLY_PAID"
    const val PAID = "PAID"
    const val OVERDUE = "OVERDUE"
}
