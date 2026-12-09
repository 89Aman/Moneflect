package com.moneflect.settings.backup

import com.moneflect.backup.cloud.BackupManifest
import com.moneflect.backup.cloud.BackupScheduleConfig
import com.moneflect.backup.cloud.BackupVerificationState
import com.moneflect.backup.crypto.DatabaseCorruptionGuard
import com.moneflect.backup.crypto.DatabaseHealthState

/**
 * Bridges `:core:backup-crypto` and `:feature:backup-cloud` models to UI state models
 * in `:feature:settings-backup`.
 */
fun BackupManifest.toBackupHistoryItem(): BackupHistoryItem = BackupHistoryItem(
    backupId = backupId,
    createdAtEpochMs = createdAtEpochMs,
    sizeBytes = sizeBytes,
    schemaVersion = schemaVersion,
    encryptionVersion = encryptionVersion,
    verified = verificationState == BackupVerificationState.VERIFIED,
)

fun BackupSettingsPreferences.toBackupScheduleConfig(
    intervalHours: Long = BackupScheduleConfig.DEFAULT_INTERVAL_HOURS,
): BackupScheduleConfig = BackupScheduleConfig(
    enabled = autoBackupEnabled,
    wifiOnly = wifiOnly,
    chargingOnly = chargingOnly,
    retentionCount = retentionWindow.coerceIn(
        BackupScheduleConfig.MIN_RETENTION_COUNT,
        BackupScheduleConfig.MAX_RETENTION_COUNT,
    ),
    intervalHours = intervalHours,
)

fun BackupScheduleConfig.toBackupSettingsPreferences(
    appSwitcherMaskingEnabled: Boolean = true,
): BackupSettingsPreferences = BackupSettingsPreferences(
    autoBackupEnabled = enabled,
    wifiOnly = wifiOnly,
    chargingOnly = chargingOnly,
    retentionWindow = retentionCount.coerceIn(MIN_RETENTION_WINDOW, MAX_RETENTION_WINDOW),
    appSwitcherMaskingEnabled = appSwitcherMaskingEnabled,
)

fun DatabaseCorruptionGuard.toCorruptionRecoveryUiState(
    lastVerifiedBackup: BackupHistoryItem?,
): CorruptionRecoveryUiState? {
    val corrupted = healthState.value as? DatabaseHealthState.Corrupted ?: return null
    return CorruptionRecoveryUiState(
        isCorruptionDetected = true,
        writesHalted = !writeGate.writesAllowed,
        failureSummary = corrupted.reason,
        lastVerifiedBackup = lastVerifiedBackup,
    )
}
