package com.moneflect.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "merchant_rules",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["category_id"]),
        Index(value = ["merchant_pattern"], unique = true)
    ]
)
data class MerchantRuleEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "merchant_pattern")
    val merchantPattern: String,
    @ColumnInfo(name = "match_type")
    val matchType: String = "CONTAINS",
    @ColumnInfo(name = "category_id")
    val categoryId: String,
    @ColumnInfo(name = "default_transaction_type")
    val defaultTransactionType: String? = null,
    @ColumnInfo(name = "is_user_approved")
    val isUserApproved: Boolean = true,
    @ColumnInfo(name = "priority")
    val priority: Int = 100,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long
)
