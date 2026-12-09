package com.moneflect.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Links a normalized transaction to one or more provenance sources
 * (Gmail message ID, notification key, imported statement reference, or manual entry).
 */
@Entity(
    tableName = "transaction_sources",
    foreignKeys = [
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["transaction_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["transaction_id"]),
        Index(value = ["source_type", "external_source_id"], unique = true),
        Index(value = ["bank_reference_id"])
    ]
)
data class TransactionSourceEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "transaction_id")
    val transactionId: String,
    @ColumnInfo(name = "source_type")
    val sourceType: String,
    @ColumnInfo(name = "external_source_id")
    val externalSourceId: String,
    @ColumnInfo(name = "bank_reference_id")
    val bankReferenceId: String? = null,
    @ColumnInfo(name = "source_timestamp")
    val sourceTimestamp: Long,
    @ColumnInfo(name = "ingested_at")
    val ingestedAt: Long
)
