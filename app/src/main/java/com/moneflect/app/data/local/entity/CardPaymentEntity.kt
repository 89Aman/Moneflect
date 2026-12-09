package com.moneflect.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "card_payments",
    foreignKeys = [
        ForeignKey(
            entity = CreditCardEntity::class,
            parentColumns = ["id"],
            childColumns = ["credit_card_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = CardStatementEntity::class,
            parentColumns = ["id"],
            childColumns = ["statement_id"],
            onDelete = ForeignKey.SET_NULL
        ),
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["source_account_id"],
            onDelete = ForeignKey.SET_NULL
        ),
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["transaction_id"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["credit_card_id"]),
        Index(value = ["statement_id"]),
        Index(value = ["source_account_id"]),
        Index(value = ["transaction_id"]),
        Index(value = ["payment_date"])
    ]
)
data class CardPaymentEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "credit_card_id")
    val creditCardId: String,
    @ColumnInfo(name = "statement_id")
    val statementId: String? = null,
    @ColumnInfo(name = "source_account_id")
    val sourceAccountId: String? = null,
    @ColumnInfo(name = "transaction_id")
    val transactionId: String? = null,
    @ColumnInfo(name = "amount_minor")
    val amountMinor: Long,
    @ColumnInfo(name = "payment_date")
    val paymentDate: Long,
    @ColumnInfo(name = "confirmation_reference")
    val confirmationReference: String? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long
)
