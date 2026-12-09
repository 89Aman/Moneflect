package com.moneflect.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "credit_cards",
    indices = [
        Index(value = ["is_archived"]),
        Index(value = ["issuer"])
    ]
)
data class CreditCardEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "issuer")
    val issuer: String,
    @ColumnInfo(name = "nickname")
    val nickname: String,
    @ColumnInfo(name = "masked_identifier")
    val maskedIdentifier: String? = null,
    @ColumnInfo(name = "credit_limit_minor")
    val creditLimitMinor: Long,
    @ColumnInfo(name = "current_outstanding_minor")
    val currentOutstandingMinor: Long = 0L,
    @ColumnInfo(name = "billing_cycle_day")
    val billingCycleDay: Int? = null,
    @ColumnInfo(name = "due_day_of_month")
    val dueDayOfMonth: Int? = null,
    @ColumnInfo(name = "currency")
    val currency: String = "INR",
    @ColumnInfo(name = "balance_confidence")
    val balanceConfidence: String = BalanceConfidenceLevel.ESTIMATED,
    @ColumnInfo(name = "last_updated_at")
    val lastUpdatedAt: Long,
    @ColumnInfo(name = "is_archived")
    val isArchived: Boolean = false,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long
)
