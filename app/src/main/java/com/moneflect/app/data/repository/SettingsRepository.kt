package com.moneflect.app.data.repository

import com.moneflect.app.data.local.dao.AppSettingDao
import com.moneflect.app.data.local.dao.AuditEventDao
import com.moneflect.app.data.local.entity.AppSettingEntity
import com.moneflect.app.data.local.entity.AppSettingKeys
import com.moneflect.app.data.local.entity.AuditActions
import com.moneflect.app.data.local.entity.AuditActors
import com.moneflect.app.data.local.entity.AuditEntityTypes
import com.moneflect.app.data.local.entity.AuditEventEntity
import com.moneflect.app.security.BiometricLockManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

class SettingsRepository(
    private val appSettingDao: AppSettingDao,
    private val auditEventDao: AuditEventDao,
    private val clockMs: () -> Long = System::currentTimeMillis
) {

    fun observeThemeMode(): Flow<String> =
        appSettingDao.observeValue(AppSettingKeys.THEME_MODE).map { it ?: "SYSTEM" }

    fun observeAppIcon(): Flow<String> =
        appSettingDao.observeValue(AppSettingKeys.APP_ICON).map { it ?: "default" }

    fun observeBiometricLockEnabled(): Flow<Boolean> =
        appSettingDao.observeValue(AppSettingKeys.BIOMETRIC_LOCK_ENABLED).map { it == "true" }

    fun observeInactivityTimeoutMs(): Flow<Long> =
        appSettingDao.observeValue(AppSettingKeys.INACTIVITY_TIMEOUT_MS).map {
            it?.toLongOrNull() ?: BiometricLockManager.DEFAULT_INACTIVITY_TIMEOUT_MS
        }

    fun observePrivacyScreenEnabled(): Flow<Boolean> =
        appSettingDao.observeValue(AppSettingKeys.PRIVACY_SCREEN_ENABLED).map { it != "false" }

    fun observeString(key: String, defaultValue: String = ""): Flow<String> =
        appSettingDao.observeValue(key).map { it ?: defaultValue }

    suspend fun getSetting(key: String): String? = appSettingDao.getValue(key)

    suspend fun setString(key: String, value: String, recordAudit: Boolean = false) =
        setSetting(key, value, recordAudit = recordAudit)

    suspend fun setSetting(key: String, value: String, recordAudit: Boolean = false) {
        val now = clockMs()
        val previous = if (recordAudit) appSettingDao.getValue(key) else null
        appSettingDao.upsert(AppSettingEntity(key = key, value = value, updatedAt = now))
        if (recordAudit) {
            auditEventDao.insert(
                AuditEventEntity(
                    id = UUID.randomUUID().toString(),
                    entityType = AuditEntityTypes.SETTINGS,
                    entityId = key,
                    action = AuditActions.UPDATE,
                    previousValueSummary = previous,
                    newValueSummary = value,
                    actor = AuditActors.USER,
                    createdAt = now
                )
            )
        }
    }

    suspend fun setThemeMode(mode: String) = setSetting(AppSettingKeys.THEME_MODE, mode)

    suspend fun setAppIcon(iconId: String) = setSetting(AppSettingKeys.APP_ICON, iconId)

    suspend fun setBiometricLockEnabled(enabled: Boolean) =
        setSetting(AppSettingKeys.BIOMETRIC_LOCK_ENABLED, enabled.toString(), recordAudit = true)

    suspend fun setInactivityTimeoutMs(timeoutMs: Long) =
        setSetting(AppSettingKeys.INACTIVITY_TIMEOUT_MS, timeoutMs.coerceAtLeast(0L).toString(), recordAudit = true)

    suspend fun setPrivacyScreenEnabled(enabled: Boolean) =
        setSetting(AppSettingKeys.PRIVACY_SCREEN_ENABLED, enabled.toString(), recordAudit = true)
}
