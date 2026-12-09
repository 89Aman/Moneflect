package com.moneflect.settings.backup

const val MIN_RETENTION_WINDOW = 3
const val MAX_RETENTION_WINDOW = 5
const val MIN_RECOVERY_SECRET_LENGTH = 12

const val UNRECOVERABILITY_WARNING_TEXT =
    "If you lose both your device key and your recovery secret, your encrypted backups cannot be recovered. Moneflect cannot reset or recover this secret for you."

enum class BackupOperation {
    IDLE,
    REFRESHING,
    BACKING_UP,
    DOWNLOADING,
    RESTORING,
    UPDATING_SECRET,
    DISCONNECTING,
    DELETING_ALL,
}

enum class DeleteAllConfirmationStep {
    NONE,
    FIRST_CONFIRMATION,
    SECOND_CONFIRMATION,
}

data class BackupHistoryItem(
    val backupId: String,
    val createdAtEpochMs: Long,
    val sizeBytes: Long,
    val schemaVersion: Int,
    val encryptionVersion: Int,
    val verified: Boolean,
)

data class BackupSettingsPreferences(
    val autoBackupEnabled: Boolean = false,
    val wifiOnly: Boolean = true,
    val chargingOnly: Boolean = true,
    val retentionWindow: Int = MIN_RETENTION_WINDOW,
    val appSwitcherMaskingEnabled: Boolean = true,
) {
    init {
        require(retentionWindow in MIN_RETENTION_WINDOW..MAX_RETENTION_WINDOW) {
            "retentionWindow must be in $MIN_RETENTION_WINDOW..$MAX_RETENTION_WINDOW"
        }
    }
}

data class BackupSyncUiState(
    val isSignedIn: Boolean = false,
    val accountEmail: String? = null,
    val autoBackupEnabled: Boolean = false,
    val wifiOnly: Boolean = true,
    val chargingOnly: Boolean = true,
    val retentionWindow: Int = MIN_RETENTION_WINDOW,
    val appSwitcherMaskingEnabled: Boolean = true,
    val backupHistory: List<BackupHistoryItem> = emptyList(),
    val storageUsageBytes: Long = 0L,
    val isOffline: Boolean = false,
    val isBackupQueuedOffline: Boolean = false,
    val isRecoverySecretConfigured: Boolean = false,
    val showRecoverySecretDialog: Boolean = false,
    val recoverySecretWarningAcknowledged: Boolean = false,
    val deleteAllConfirmationStep: DeleteAllConfirmationStep = DeleteAllConfirmationStep.NONE,
    val activeOperation: BackupOperation = BackupOperation.IDLE,
    val lastDownloadedBackupId: String? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
) {
    val isBusy: Boolean
        get() = activeOperation != BackupOperation.IDLE

    val latestVerifiedBackup: BackupHistoryItem?
        get() = backupHistory.firstOrNull { it.verified }
}

data class CorruptionRecoveryUiState(
    val isCorruptionDetected: Boolean = true,
    val writesHalted: Boolean = true,
    val failureSummary: String = "Local database integrity check failed on startup.",
    val lastVerifiedBackup: BackupHistoryItem? = null,
    val isRestoring: Boolean = false,
    val restoreSucceeded: Boolean = false,
    val errorMessage: String? = null,
)

sealed interface BackupActionResult {
    data class Success(val message: String? = null) : BackupActionResult
    data class QueuedOffline(val message: String = "Device is offline. Backup queued until connectivity returns.") : BackupActionResult
    data class Failure(
        val message: String,
        val isBadBackup: Boolean = false,
    ) : BackupActionResult
}

data class BackupSyncSnapshot(
    val isSignedIn: Boolean,
    val accountEmail: String?,
    val isRecoverySecretConfigured: Boolean,
    val isOnline: Boolean,
    val preferences: BackupSettingsPreferences,
    val backupHistory: List<BackupHistoryItem>,
)

/**
 * Decoupled gateway between the Settings/Backup UI and the underlying crypto/cloud modules.
 * Implemented by [CloudBackupSyncGateway] in production and faked in unit tests.
 */
interface BackupSyncGateway {
    suspend fun loadSnapshot(): BackupSyncSnapshot
    suspend fun persistPreferences(preferences: BackupSettingsPreferences)
    suspend fun triggerManualBackup(): BackupActionResult
    suspend fun queueOfflineBackup(): BackupActionResult
    suspend fun downloadBackup(backupId: String): BackupActionResult
    suspend fun restoreBackup(backupId: String, recoverySecret: CharArray?): BackupActionResult
    suspend fun configureRecoverySecret(recoverySecret: CharArray): BackupActionResult
    suspend fun disconnectGoogleAccount(): BackupActionResult
    suspend fun deleteAllLocalAndCloudData(): BackupActionResult
}

fun formatStorageSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> String.format("%.2f GB", bytes / gb)
        bytes >= mb -> String.format("%.2f MB", bytes / mb)
        bytes >= kb -> String.format("%.1f KB", bytes / kb)
        else -> "$bytes B"
    }
}
