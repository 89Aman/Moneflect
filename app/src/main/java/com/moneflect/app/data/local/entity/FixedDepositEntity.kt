package com.moneflect.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "fixed_deposits",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["receiving_account_id"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["maturity_date"]),
        Index(value = ["renewal_status"]),
        Index(value = ["receiving_account_id"])
    ]
)
data class FixedDepositEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "bank_or_provider")
    val bankOrProvider: String,
    @ColumnInfo(name = "nickname")
    val nickname: String? = null,
    @ColumnInfo(name = "principal_minor")
    val principalMinor: Long,
    @ColumnInfo(name = "annual_interest_rate_bps")
    val annualInterestRateBps: Int,
    @ColumnInfo(name = "tenure_days")
    val tenureDays: Int,
    @ColumnInfo(name = "start_date")
    val startDate: Long,
    @ColumnInfo(name = "maturity_date")
    val maturityDate: Long,
    @ColumnInfo(name = "compounding_frequency")
    val compoundingFrequency: String = "QUARTERLY",
    @ColumnInfo(name = "payout_type")
    val payoutType: String = "CUMULATIVE",
    @ColumnInfo(name = "expected_maturity_value_minor")
    val expectedMaturityValueMinor: Long,
    @ColumnInfo(name = "interest_earned_minor")
    val interestEarnedMinor: Long = 0L,
    @ColumnInfo(name = "renewal_status")
    val renewalStatus: String = FixedDepositStatuses.ACTIVE,
    @ColumnInfo(name = "receiving_account_id")
    val receivingAccountId: String? = null,
    @ColumnInfo(name = "currency")
    val currency: String = "INR",
    @ColumnInfo(name = "notes")
    val notes: String? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long
)

object FixedDepositStatuses {
    const val ACTIVE = "ACTIVE"
    const val AUTO_RENEW = "AUTO_RENEW"
    const val MATURED = "MATURED"
    const val CLOSED_PREMATURE = "CLOSED_PREMATURE"
}
