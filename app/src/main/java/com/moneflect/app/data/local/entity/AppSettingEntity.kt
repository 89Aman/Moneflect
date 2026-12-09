package com.moneflect.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "app_settings")
data class AppSettingEntity(
    @PrimaryKey
    @ColumnInfo(name = "setting_key")
    val key: String,
    @ColumnInfo(name = "setting_value")
    val value: String,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long
)

object AppSettingKeys {
    const val THEME_MODE = "theme_mode" // LIGHT, DARK, SYSTEM
    const val APP_ICON = "app_icon" // default or one of 12 icon ids
    const val BIOMETRIC_LOCK_ENABLED = "biometric_lock_enabled"
    const val INACTIVITY_TIMEOUT_MS = "inactivity_timeout_ms"
    const val PRIVACY_SCREEN_ENABLED = "privacy_screen_enabled"
    const val AUTO_CATEGORIZE_ENABLED = "auto_categorize_enabled"
    const val ASK_AFTER_EVERY_EXPENSE = "ask_after_every_expense"
    const val DEFAULT_CURRENCY = "default_currency"
}
