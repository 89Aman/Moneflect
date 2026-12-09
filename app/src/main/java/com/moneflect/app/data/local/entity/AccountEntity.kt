package com.moneflect.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "accounts",
    indices = [
        Index(value = ["account_type"]),
        Index(value = ["is_archived"]),
        Index(value = ["masked_identifier"])
    ]
)
data class AccountEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "nickname")
    val nickname: String,
    @ColumnInfo(name = "bank_or_provider")
    val bankOrProvider: String,
    @ColumnInfo(name = "account_type")
    val accountType: String,
    @ColumnInfo(name = "masked_identifier")
    val maskedIdentifier: String? = null,
    @ColumnInfo(name = "currency")
    val currency: String = "INR",
    @ColumnInfo(name = "opening_balance_minor")
    val openingBalanceMinor: Long = 0L,
    @ColumnInfo(name = "opening_balance_effective_at")
    val openingBalanceEffectiveAt: Long,
    @ColumnInfo(name = "calculated_balance_minor")
    val calculatedBalanceMinor: Long = 0L,
    @ColumnInfo(name = "confirmed_balance_minor")
    val confirmedBalanceMinor: Long? = null,
    @ColumnInfo(name = "balance_confidence")
    val balanceConfidence: String = BalanceConfidenceLevel.ESTIMATED,
    @ColumnInfo(name = "balance_source")
    val balanceSource: String = "MANUAL",
    @ColumnInfo(name = "last_synced_at")
    val lastSyncedAt: Long? = null,
    @ColumnInfo(name = "is_archived")
    val isArchived: Boolean = false,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long
)

object AccountTypes {
    const val BANK_SAVINGS = "BANK_SAVINGS"
    const val BANK_CURRENT = "BANK_CURRENT"
    const val CASH = "CASH"
    const val WALLET = "WALLET"
    const val OTHER_ASSET = "OTHER_ASSET"
    const val MANUAL_DEBT = "MANUAL_DEBT"
}

object BalanceConfidenceLevel {
    const val CONFIRMED = "CONFIRMED"
    const val STATEMENT_BASED = "STATEMENT_BASED"
    const val ESTIMATED = "ESTIMATED"
}
