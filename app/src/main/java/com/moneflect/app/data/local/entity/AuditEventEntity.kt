package com.moneflect.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "audit_events",
    indices = [
        Index(value = ["entity_type"]),
        Index(value = ["entity_id"]),
        Index(value = ["created_at"]),
        Index(value = ["entity_type", "entity_id"])
    ]
)
data class AuditEventEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "entity_type")
    val entityType: String,
    @ColumnInfo(name = "entity_id")
    val entityId: String,
    @ColumnInfo(name = "action")
    val action: String,
    @ColumnInfo(name = "previous_value_summary")
    val previousValueSummary: String? = null,
    @ColumnInfo(name = "new_value_summary")
    val newValueSummary: String? = null,
    @ColumnInfo(name = "reason")
    val reason: String? = null,
    @ColumnInfo(name = "actor")
    val actor: String = AuditActors.USER,
    @ColumnInfo(name = "created_at")
    val createdAt: Long
)

object AuditEntityTypes {
    const val TRANSACTION = "TRANSACTION"
    const val ACCOUNT = "ACCOUNT"
    const val CREDIT_CARD = "CREDIT_CARD"
    const val CARD_STATEMENT = "CARD_STATEMENT"
    const val CARD_PAYMENT = "CARD_PAYMENT"
    const val FIXED_DEPOSIT = "FIXED_DEPOSIT"
    const val CIBIL_SNAPSHOT = "CIBIL_SNAPSHOT"
    const val MERCHANT_RULE = "MERCHANT_RULE"
    const val SETTINGS = "SETTINGS"
    const val DATA_EXPORT = "DATA_EXPORT"
}

object AuditActions {
    const val CREATE = "CREATE"
    const val UPDATE = "UPDATE"
    const val SOFT_DELETE = "SOFT_DELETE"
    const val CATEGORY_OVERRIDE = "CATEGORY_OVERRIDE"
    const val RECONCILE = "RECONCILE"
    const val BALANCE_CONFIRMED = "BALANCE_CONFIRMED"
    const val PAYMENT_RECORDED = "PAYMENT_RECORDED"
    const val EXPORT = "EXPORT"
}

object AuditActors {
    const val USER = "USER"
    const val SYSTEM = "SYSTEM"
    const val RULE_ENGINE = "RULE_ENGINE"
}
