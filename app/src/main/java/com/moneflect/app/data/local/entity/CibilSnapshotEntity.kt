package com.moneflect.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "cibil_snapshots",
    indices = [
        Index(value = ["retrieved_at"])
    ]
)
data class CibilSnapshotEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "score")
    val score: Int,
    @ColumnInfo(name = "retrieved_at")
    val retrievedAt: Long,
    @ColumnInfo(name = "source")
    val source: String = "MANUAL",
    @ColumnInfo(name = "payment_history_status")
    val paymentHistoryStatus: String? = null,
    @ColumnInfo(name = "credit_utilization_percent")
    val creditUtilizationPercent: Int? = null,
    @ColumnInfo(name = "credit_age_months")
    val creditAgeMonths: Int? = null,
    @ColumnInfo(name = "recent_enquiries_count")
    val recentEnquiriesCount: Int? = null,
    @ColumnInfo(name = "open_accounts_count")
    val openAccountsCount: Int? = null,
    @ColumnInfo(name = "closed_accounts_count")
    val closedAccountsCount: Int? = null,
    @ColumnInfo(name = "notes")
    val notes: String? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long
)
