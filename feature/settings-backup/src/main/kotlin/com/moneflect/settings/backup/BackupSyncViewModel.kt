package com.moneflect.settings.backup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Manages Settings -> Backup & Sync state, user controls, recovery secret setup gate,
 * offline queueing, restore, disconnect/revoke, and two-step full data deletion.
 */
class BackupSyncViewModel(
    private val gateway: BackupSyncGateway,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _uiState = MutableStateFlow(BackupSyncUiState())
    val uiState: StateFlow<BackupSyncUiState> = _uiState.asStateFlow()

    fun refresh() {
        viewModelScope.launch(ioDispatcher) {
            _uiState.update { it.copy(activeOperation = BackupOperation.REFRESHING, errorMessage = null) }
            runCatching { gateway.loadSnapshot() }
                .onSuccess { snapshot ->
                    val sortedHistory = snapshot.backupHistory.sortedByDescending { it.createdAtEpochMs }
                    val totalBytes = sortedHistory.sumOf { it.sizeBytes.coerceAtLeast(0L) }
                    _uiState.update { current ->
                        current.copy(
                            isSignedIn = snapshot.isSignedIn,
                            accountEmail = snapshot.accountEmail,
                            autoBackupEnabled = snapshot.preferences.autoBackupEnabled,
                            wifiOnly = snapshot.preferences.wifiOnly,
                            chargingOnly = snapshot.preferences.chargingOnly,
                            retentionWindow = snapshot.preferences.retentionWindow
                                .coerceIn(MIN_RETENTION_WINDOW, MAX_RETENTION_WINDOW),
                            appSwitcherMaskingEnabled = snapshot.preferences.appSwitcherMaskingEnabled,
                            backupHistory = sortedHistory,
                            storageUsageBytes = totalBytes,
                            isOffline = !snapshot.isOnline,
                            isRecoverySecretConfigured = snapshot.isRecoverySecretConfigured,
                            activeOperation = BackupOperation.IDLE,
                        )
                    }
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            activeOperation = BackupOperation.IDLE,
                            errorMessage = error.message ?: "Unable to load backup status.",
                        )
                    }
                }
        }
    }

    fun setAutoBackupEnabled(enabled: Boolean) {
        updatePreferences { it.copy(autoBackupEnabled = enabled) }
    }

    fun setWifiOnly(enabled: Boolean) {
        updatePreferences { it.copy(wifiOnly = enabled) }
    }

    fun setChargingOnly(enabled: Boolean) {
        updatePreferences { it.copy(chargingOnly = enabled) }
    }

    fun setRetentionWindow(count: Int) {
        val clamped = count.coerceIn(MIN_RETENTION_WINDOW, MAX_RETENTION_WINDOW)
        updatePreferences { it.copy(retentionWindow = clamped) }
    }

    fun setAppSwitcherMaskingEnabled(enabled: Boolean) {
        updatePreferences { it.copy(appSwitcherMaskingEnabled = enabled) }
    }

    fun setOfflineStatus(isOffline: Boolean) {
        _uiState.update { it.copy(isOffline = isOffline) }
    }

    private fun updatePreferences(
        transform: (BackupSettingsPreferences) -> BackupSettingsPreferences,
    ) {
        val current = _uiState.value
        val previousPrefs = BackupSettingsPreferences(
            autoBackupEnabled = current.autoBackupEnabled,
            wifiOnly = current.wifiOnly,
            chargingOnly = current.chargingOnly,
            retentionWindow = current.retentionWindow,
            appSwitcherMaskingEnabled = current.appSwitcherMaskingEnabled,
        )
        val updatedPrefs = transform(previousPrefs)
        _uiState.update {
            it.copy(
                autoBackupEnabled = updatedPrefs.autoBackupEnabled,
                wifiOnly = updatedPrefs.wifiOnly,
                chargingOnly = updatedPrefs.chargingOnly,
                retentionWindow = updatedPrefs.retentionWindow,
                appSwitcherMaskingEnabled = updatedPrefs.appSwitcherMaskingEnabled,
                errorMessage = null,
            )
        }
        viewModelScope.launch(ioDispatcher) {
            runCatching { gateway.persistPreferences(updatedPrefs) }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            autoBackupEnabled = previousPrefs.autoBackupEnabled,
                            wifiOnly = previousPrefs.wifiOnly,
                            chargingOnly = previousPrefs.chargingOnly,
                            retentionWindow = previousPrefs.retentionWindow,
                            appSwitcherMaskingEnabled = previousPrefs.appSwitcherMaskingEnabled,
                            errorMessage = error.message ?: "Failed to save backup preference.",
                        )
                    }
                }
        }
    }

    fun backupNow() {
        val state = _uiState.value
        if (state.isBusy) return
        viewModelScope.launch(ioDispatcher) {
            _uiState.update {
                it.copy(
                    activeOperation = BackupOperation.BACKING_UP,
                    statusMessage = null,
                    errorMessage = null,
                )
            }
            val result = if (state.isOffline) {
                gateway.queueOfflineBackup()
            } else {
                gateway.triggerManualBackup()
            }
            when (result) {
                is BackupActionResult.Success -> {
                    val snapshot = runCatching { gateway.loadSnapshot() }.getOrNull()
                    val sortedHistory = snapshot?.backupHistory?.sortedByDescending { it.createdAtEpochMs }
                        ?: _uiState.value.backupHistory
                    _uiState.update {
                        it.copy(
                            backupHistory = sortedHistory,
                            storageUsageBytes = sortedHistory.sumOf { item -> item.sizeBytes.coerceAtLeast(0L) },
                            isBackupQueuedOffline = false,
                            activeOperation = BackupOperation.IDLE,
                            statusMessage = result.message ?: "Encrypted backup completed and verified.",
                            errorMessage = null,
                        )
                    }
                }

                is BackupActionResult.QueuedOffline -> {
                    _uiState.update {
                        it.copy(
                            isOffline = true,
                            isBackupQueuedOffline = true,
                            activeOperation = BackupOperation.IDLE,
                            statusMessage = result.message,
                            errorMessage = null,
                        )
                    }
                }

                is BackupActionResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            activeOperation = BackupOperation.IDLE,
                            errorMessage = result.message,
                        )
                    }
                }
            }
        }
    }

    fun downloadBackup(backupId: String) {
        if (_uiState.value.isBusy) return
        viewModelScope.launch(ioDispatcher) {
            _uiState.update {
                it.copy(
                    activeOperation = BackupOperation.DOWNLOADING,
                    statusMessage = null,
                    errorMessage = null,
                )
            }
            when (val result = gateway.downloadBackup(backupId)) {
                is BackupActionResult.Success -> {
                    _uiState.update {
                        it.copy(
                            activeOperation = BackupOperation.IDLE,
                            lastDownloadedBackupId = backupId,
                            statusMessage = result.message ?: "Encrypted backup downloaded.",
                            errorMessage = null,
                        )
                    }
                }

                is BackupActionResult.QueuedOffline -> {
                    _uiState.update {
                        it.copy(
                            isOffline = true,
                            activeOperation = BackupOperation.IDLE,
                            errorMessage = result.message,
                        )
                    }
                }

                is BackupActionResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            activeOperation = BackupOperation.IDLE,
                            errorMessage = result.message,
                        )
                    }
                }
            }
        }
    }

    fun restoreBackup(backupId: String, recoverySecret: CharArray? = null) {
        if (_uiState.value.isBusy) {
            recoverySecret?.fill('\u0000')
            return
        }
        val secretCopy = recoverySecret?.copyOf()
        recoverySecret?.fill('\u0000')

        viewModelScope.launch(ioDispatcher) {
            try {
                _uiState.update {
                    it.copy(
                        activeOperation = BackupOperation.RESTORING,
                        statusMessage = null,
                        errorMessage = null,
                    )
                }
                when (val result = gateway.restoreBackup(backupId, secretCopy)) {
                    is BackupActionResult.Success -> {
                        _uiState.update {
                            it.copy(
                                activeOperation = BackupOperation.IDLE,
                                statusMessage = result.message ?: "Backup verified and restored.",
                                errorMessage = null,
                            )
                        }
                    }

                    is BackupActionResult.QueuedOffline -> {
                        _uiState.update {
                            it.copy(
                                isOffline = true,
                                activeOperation = BackupOperation.IDLE,
                                errorMessage = result.message,
                            )
                        }
                    }

                    is BackupActionResult.Failure -> {
                        val message = if (result.isBadBackup) {
                            "${result.message} Your active database was not modified."
                        } else {
                            result.message
                        }
                        _uiState.update {
                            it.copy(
                                activeOperation = BackupOperation.IDLE,
                                errorMessage = message,
                            )
                        }
                    }
                }
            } finally {
                secretCopy?.fill('\u0000')
            }
        }
    }

    fun openRecoverySecretSetup() {
        _uiState.update {
            it.copy(
                showRecoverySecretDialog = true,
                recoverySecretWarningAcknowledged = false,
                errorMessage = null,
            )
        }
    }

    fun dismissRecoverySecretSetup() {
        _uiState.update {
            it.copy(
                showRecoverySecretDialog = false,
                recoverySecretWarningAcknowledged = false,
            )
        }
    }

    fun setRecoverySecretWarningAcknowledged(acknowledged: Boolean) {
        _uiState.update { it.copy(recoverySecretWarningAcknowledged = acknowledged, errorMessage = null) }
    }

    fun saveRecoverySecret(secret: CharArray, confirmSecret: CharArray) {
        val secretCopy = secret.copyOf()
        val confirmCopy = confirmSecret.copyOf()
        secret.fill('\u0000')
        confirmSecret.fill('\u0000')

        val state = _uiState.value
        if (!state.recoverySecretWarningAcknowledged) {
            secretCopy.fill('\u0000')
            confirmCopy.fill('\u0000')
            _uiState.update {
                it.copy(
                    errorMessage = "You must acknowledge the unrecoverability warning before saving a recovery secret.",
                )
            }
            return
        }
        if (secretCopy.size < MIN_RECOVERY_SECRET_LENGTH) {
            secretCopy.fill('\u0000')
            confirmCopy.fill('\u0000')
            _uiState.update {
                it.copy(
                    errorMessage = "Recovery secret must be at least $MIN_RECOVERY_SECRET_LENGTH characters.",
                )
            }
            return
        }
        if (!secretCopy.contentEquals(confirmCopy)) {
            secretCopy.fill('\u0000')
            confirmCopy.fill('\u0000')
            _uiState.update {
                it.copy(errorMessage = "Recovery secrets do not match.")
            }
            return
        }
        confirmCopy.fill('\u0000')

        viewModelScope.launch(ioDispatcher) {
            try {
                _uiState.update {
                    it.copy(
                        activeOperation = BackupOperation.UPDATING_SECRET,
                        statusMessage = null,
                        errorMessage = null,
                    )
                }
                when (val result = gateway.configureRecoverySecret(secretCopy)) {
                    is BackupActionResult.Success -> {
                        _uiState.update {
                            it.copy(
                                isRecoverySecretConfigured = true,
                                showRecoverySecretDialog = false,
                                recoverySecretWarningAcknowledged = false,
                                activeOperation = BackupOperation.IDLE,
                                statusMessage = result.message ?: "Recovery secret configured.",
                                errorMessage = null,
                            )
                        }
                    }

                    is BackupActionResult.QueuedOffline -> {
                        _uiState.update {
                            it.copy(
                                activeOperation = BackupOperation.IDLE,
                                errorMessage = result.message,
                            )
                        }
                    }

                    is BackupActionResult.Failure -> {
                        _uiState.update {
                            it.copy(
                                activeOperation = BackupOperation.IDLE,
                                errorMessage = result.message,
                            )
                        }
                    }
                }
            } finally {
                secretCopy.fill('\u0000')
            }
        }
    }

    fun disconnectGoogleAccount() {
        if (_uiState.value.isBusy) return
        viewModelScope.launch(ioDispatcher) {
            _uiState.update {
                it.copy(
                    activeOperation = BackupOperation.DISCONNECTING,
                    statusMessage = null,
                    errorMessage = null,
                )
            }
            when (val result = gateway.disconnectGoogleAccount()) {
                is BackupActionResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isSignedIn = false,
                            accountEmail = null,
                            autoBackupEnabled = false,
                            isBackupQueuedOffline = false,
                            activeOperation = BackupOperation.IDLE,
                            statusMessage = result.message
                                ?: "Google account disconnected. Local ledger records were kept.",
                            errorMessage = null,
                        )
                    }
                }

                is BackupActionResult.QueuedOffline -> {
                    _uiState.update {
                        it.copy(
                            activeOperation = BackupOperation.IDLE,
                            errorMessage = result.message,
                        )
                    }
                }

                is BackupActionResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            activeOperation = BackupOperation.IDLE,
                            errorMessage = result.message,
                        )
                    }
                }
            }
        }
    }

    fun requestDeleteAllData() {
        _uiState.update {
            it.copy(
                deleteAllConfirmationStep = DeleteAllConfirmationStep.FIRST_CONFIRMATION,
                errorMessage = null,
            )
        }
    }

    fun advanceDeleteAllConfirmation() {
        if (_uiState.value.deleteAllConfirmationStep != DeleteAllConfirmationStep.FIRST_CONFIRMATION) {
            return
        }
        _uiState.update {
            it.copy(deleteAllConfirmationStep = DeleteAllConfirmationStep.SECOND_CONFIRMATION)
        }
    }

    fun cancelDeleteAllData() {
        _uiState.update {
            it.copy(deleteAllConfirmationStep = DeleteAllConfirmationStep.NONE)
        }
    }

    fun confirmDeleteAllData() {
        if (_uiState.value.isBusy) return
        if (_uiState.value.deleteAllConfirmationStep != DeleteAllConfirmationStep.SECOND_CONFIRMATION) {
            _uiState.update {
                it.copy(
                    errorMessage = "Complete both confirmation steps before deleting all local and cloud data.",
                )
            }
            return
        }
        viewModelScope.launch(ioDispatcher) {
            _uiState.update {
                it.copy(
                    activeOperation = BackupOperation.DELETING_ALL,
                    statusMessage = null,
                    errorMessage = null,
                )
            }
            when (val result = gateway.deleteAllLocalAndCloudData()) {
                is BackupActionResult.Success -> {
                    _uiState.update {
                        it.copy(
                            backupHistory = emptyList(),
                            storageUsageBytes = 0L,
                            isRecoverySecretConfigured = false,
                            autoBackupEnabled = false,
                            isBackupQueuedOffline = false,
                            deleteAllConfirmationStep = DeleteAllConfirmationStep.NONE,
                            activeOperation = BackupOperation.IDLE,
                            statusMessage = result.message ?: "All local and cloud backup data deleted.",
                            errorMessage = null,
                        )
                    }
                }

                is BackupActionResult.QueuedOffline -> {
                    _uiState.update {
                        it.copy(
                            deleteAllConfirmationStep = DeleteAllConfirmationStep.NONE,
                            activeOperation = BackupOperation.IDLE,
                            errorMessage = result.message,
                        )
                    }
                }

                is BackupActionResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            deleteAllConfirmationStep = DeleteAllConfirmationStep.NONE,
                            activeOperation = BackupOperation.IDLE,
                            errorMessage = result.message,
                        )
                    }
                }
            }
        }
    }

    fun clearMessages() {
        _uiState.update { it.copy(statusMessage = null, errorMessage = null) }
    }
}
