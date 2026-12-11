package com.moneflect.app.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.moneflect.app.data.local.MoneflectDatabase
import com.moneflect.app.data.repository.LocalExportRepository
import com.moneflect.app.data.repository.SettingsRepository
import com.moneflect.app.integration.part2.Part2Coordinator
import com.moneflect.app.integration.part3.Part3BackupStatus
import com.moneflect.app.integration.part3.Part3Coordinator
import com.moneflect.app.security.BiometricLockManager
import com.moneflect.ota.OtaReleaseManifest
import com.moneflect.ota.OtaUpgradeState
import com.moneflect.part2.connectors.saf.SafDocumentHandle
import com.moneflect.part2.connectors.saf.SafImportKind
import com.moneflect.part2.connectors.settings.SourceSettingsSnapshot
import com.moneflect.part2.contracts.model.PermissionStatus
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.localai.model.ModelDownloadState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class ExportUiSnapshot(
    val isExporting: Boolean = false,
    val activeExportFormat: ExportFormat? = null,
    val lastExport: ExportConfirmation? = null,
    val exportError: String? = null,
)

private data class Part1SettingsSnapshot(
    val biometricLockEnabled: Boolean,
    val biometricError: String?,
    val inactivityTimeoutMs: Long,
    val privacyScreenEnabled: Boolean,
    val export: ExportUiSnapshot,
)

private data class Part2UiSnapshot(
    val sources: List<DataSourceSummary> = emptyList(),
    val isSyncingSources: Boolean = false,
    val syncStatusMessage: String? = null,
    val aiEnabled: Boolean = false,
    val aiWifiOnly: Boolean = true,
    val aiModelState: ModelDownloadState? = null,
    val aiStatusMessage: String? = null,
)

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val localExportRepository: LocalExportRepository,
    private val biometricLockManager: BiometricLockManager? = null,
    private val isDatabaseEncrypted: Boolean = true,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val part2Coordinator: Part2Coordinator? = null,
    private val part3Coordinator: Part3Coordinator? = null,
) : ViewModel() {

    private val exportState = MutableStateFlow(ExportUiSnapshot())
    private val isSyncingSources = MutableStateFlow(false)
    private val biometricError = MutableStateFlow<String?>(null)
    private val localSyncMessage = MutableStateFlow<String?>(null)
    private val aiStatusMessage = MutableStateFlow<String?>(null)

    private val part1Flow: Flow<Part1SettingsSnapshot> = combine(
        settingsRepository.observeBiometricLockEnabled(),
        biometricError,
        settingsRepository.observeInactivityTimeoutMs(),
        settingsRepository.observePrivacyScreenEnabled(),
        exportState,
    ) { biometricEnabled, bioErr, timeoutMs, privacyScreenEnabled, export ->
        Part1SettingsSnapshot(
            biometricLockEnabled = biometricEnabled,
            biometricError = bioErr,
            inactivityTimeoutMs = timeoutMs,
            privacyScreenEnabled = privacyScreenEnabled,
            export = export,
        )
    }

    private val part2AiFlow: Flow<Triple<Boolean, Boolean, ModelDownloadState?>> = combine(
        part2Coordinator?.aiEnabled ?: flowOf(false),
        part2Coordinator?.aiWifiOnly ?: flowOf(true),
        part2Coordinator?.aiModelState ?: flowOf<ModelDownloadState?>(null),
    ) { enabled, wifiOnly, modelState ->
        Triple(enabled, wifiOnly, modelState)
    }

    private val syncMessageFlow: Flow<String?> = combine(
        part2Coordinator?.lastSyncMessage ?: flowOf<String?>(null),
        localSyncMessage,
    ) { coordinatorMsg, localMsg ->
        localMsg ?: coordinatorMsg
    }

    private val part2Flow: Flow<Part2UiSnapshot> = combine(
        part2Coordinator?.sourceSnapshots ?: flowOf(emptyList()),
        isSyncingSources,
        syncMessageFlow,
        part2AiFlow,
        aiStatusMessage,
    ) { snapshots, syncing, syncMessage, ai, aiMsg ->
        Part2UiSnapshot(
            sources = snapshots.map { it.toSummary() },
            isSyncingSources = syncing,
            syncStatusMessage = syncMessage,
            aiEnabled = ai.first,
            aiWifiOnly = ai.second,
            aiModelState = ai.third,
            aiStatusMessage = aiMsg,
        )
    }

    private val part3Flow: Flow<Part3BackupStatus> =
        part3Coordinator?.status ?: flowOf(Part3BackupStatus())

    private val backupScheduleFlow: Flow<BackupScheduleFrequency> =
        settingsRepository.observeString("backup_schedule_frequency", "off")
            .map { BackupScheduleFrequency.fromKey(it) }

    val uiState: StateFlow<SettingsUiState> = combine(
        part1Flow,
        part2Flow,
        part3Flow,
        backupScheduleFlow,
    ) { part1, part2, part3, backupSchedule ->
        SettingsUiState(
            biometricLockEnabled = part1.biometricLockEnabled,
            biometricError = part1.biometricError,
            inactivityTimeoutMs = part1.inactivityTimeoutMs,
            privacyScreenEnabled = part1.privacyScreenEnabled,
            isDatabaseEncrypted = isDatabaseEncrypted,
            databaseSchemaVersion = MoneflectDatabase.SCHEMA_VERSION,
            isExporting = part1.export.isExporting,
            activeExportFormat = part1.export.activeExportFormat,
            lastExport = part1.export.lastExport,
            exportError = part1.export.exportError,
            dataSources = part2.sources,
            isSyncingSources = part2.isSyncingSources,
            syncStatusMessage = part2.syncStatusMessage,
            aiEnabled = part2.aiEnabled,
            aiWifiOnly = part2.aiWifiOnly,
            aiModelState = part2.aiModelState,
            aiStatusMessage = part2.aiStatusMessage,
            cloudBackupStatus = part3,
            backupSchedule = backupSchedule,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000L),
        initialValue = SettingsUiState(
            biometricLockEnabled = biometricLockManager?.state?.value?.isLockEnabled ?: false,
            inactivityTimeoutMs = biometricLockManager?.state?.value?.inactivityTimeoutMs
                ?: BiometricLockManager.DEFAULT_INACTIVITY_TIMEOUT_MS,
            privacyScreenEnabled = biometricLockManager?.state?.value?.privacyScreenEnabled ?: true,
            isDatabaseEncrypted = isDatabaseEncrypted,
            databaseSchemaVersion = MoneflectDatabase.SCHEMA_VERSION,
        ),
    )

    init {
        viewModelScope.launch(ioDispatcher) {
            part2Coordinator?.refreshSources()
            part3Coordinator?.refreshStatus()
            val coordinator = part3Coordinator ?: return@launch
            if (coordinator.status.value.otaState is OtaUpgradeState.Idle) {
                runCatching { coordinator.checkForOtaUpdate() }
            }
        }
    }

    fun setBiometricLockEnabled(enabled: Boolean) {
        biometricError.value = null
        viewModelScope.launch {
            settingsRepository.setBiometricLockEnabled(enabled)
            biometricLockManager?.setLockEnabled(enabled)
        }
    }

    fun reportBiometricUnavailable() {
        biometricError.value = "Set up a screen lock or fingerprint in Android Settings first."
    }

    fun clearBiometricError() {
        biometricError.value = null
    }

    fun setInactivityTimeoutMs(timeoutMs: Long) {
        val clamped = timeoutMs.coerceAtLeast(0L)
        viewModelScope.launch {
            settingsRepository.setInactivityTimeoutMs(clamped)
            biometricLockManager?.setInactivityTimeoutMs(clamped)
        }
    }

    fun setPrivacyScreenEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setPrivacyScreenEnabled(enabled)
            biometricLockManager?.setPrivacyScreenEnabled(enabled)
        }
    }

    fun exportJson() {
        runExport(format = ExportFormat.JSON) {
            val payload = localExportRepository.exportJson()
            ExportConfirmation(
                format = ExportFormat.JSON,
                content = payload,
                byteCount = payload.toByteArray(Charsets.UTF_8).size,
                recordHint = "Complete backup of your financial records",
                exportedAtMs = clockMs(),
            )
        }
    }

    fun exportTransactionsCsv() {
        runExport(format = ExportFormat.CSV) {
            val payload = localExportRepository.exportTransactionsCsv()
            val rowCount = payload.lines().drop(1).count { it.isNotBlank() }
            val rowLabel = if (rowCount == 1) "1 transaction" else "$rowCount transactions"
            ExportConfirmation(
                format = ExportFormat.CSV,
                content = payload,
                byteCount = payload.toByteArray(Charsets.UTF_8).size,
                recordHint = "$rowLabel saved for spreadsheet",
                exportedAtMs = clockMs(),
            )
        }
    }

    fun clearExportStatus() {
        exportState.update { it.copy(lastExport = null, exportError = null) }
    }

    fun toggleDataSource(
        sourceType: SourceType,
        enabled: Boolean,
        permissionStatus: PermissionStatus = if (enabled) PermissionStatus.GRANTED else PermissionStatus.NOT_REQUESTED,
    ) {
        val coordinator = part2Coordinator ?: return
        viewModelScope.launch {
            coordinator.setSourceEnabled(
                sourceType = sourceType,
                enabled = enabled,
                permissionStatus = permissionStatus,
            )
        }
    }

    fun syncNotificationPermission(isGranted: Boolean) {
        val coordinator = part2Coordinator ?: return
        viewModelScope.launch {
            val notificationSnapshot = coordinator.sourceSnapshots.value
                .firstOrNull { it.sourceType == SourceType.NOTIFICATION }
                ?: return@launch
            if (!notificationSnapshot.isEnabled) return@launch
            val targetStatus = if (isGranted) PermissionStatus.GRANTED else PermissionStatus.DENIED
            if (notificationSnapshot.permissionStatus != targetStatus) {
                coordinator.setSourceEnabled(
                    sourceType = SourceType.NOTIFICATION,
                    enabled = true,
                    permissionStatus = targetStatus,
                )
            }
        }
    }

    fun setSyncStatusMessage(message: String?) {
        localSyncMessage.value = message
    }

    fun hasGmailAccessToken(): Boolean = part2Coordinator?.hasGmailAccessToken() == true

    fun connectGmailWithToken(token: String) {
        val coordinator = part2Coordinator ?: return
        coordinator.setGmailAccessToken(token)
        viewModelScope.launch {
            coordinator.setSourceEnabled(
                sourceType = SourceType.GMAIL,
                enabled = true,
                permissionStatus = PermissionStatus.GRANTED,
            )
            syncDataSource(SourceType.GMAIL)
        }
    }

    fun syncDataSource(sourceType: SourceType) {
        val coordinator = part2Coordinator ?: return
        if (isSyncingSources.value) return
        viewModelScope.launch {
            isSyncingSources.value = true
            try {
                coordinator.syncNow(sourceType)
            } finally {
                isSyncingSources.value = false
            }
        }
    }

    fun runFullScanNow() {
        val coordinator = part2Coordinator ?: return
        if (isSyncingSources.value) return
        viewModelScope.launch(ioDispatcher) {
            isSyncingSources.value = true
            try {
                coordinator.runFullScanNow()
            } finally {
                isSyncingSources.value = false
            }
        }
    }

    fun importSafStatement(
        uri: String,
        displayName: String,
        mimeType: String? = null,
        sourceType: SourceType = SourceType.STATEMENT_CSV,
    ) {
        val coordinator = part2Coordinator ?: return
        if (isSyncingSources.value) return
        viewModelScope.launch {
            isSyncingSources.value = true
            try {
                val isPdf = sourceType == SourceType.STATEMENT_PDF ||
                    sourceType == SourceType.CIBIL_PDF ||
                    mimeType?.contains("pdf", ignoreCase = true) == true ||
                    displayName.endsWith(".pdf", ignoreCase = true)
                val resolvedMimeType = mimeType?.takeIf { it.isNotBlank() }
                    ?: if (isPdf) "application/pdf" else "text/csv"
                val resolvedName = displayName.ifBlank { if (isPdf) "statement.pdf" else "statement.csv" }
                if (sourceType == SourceType.CIBIL_PDF) {
                    coordinator.importCibilPdf(
                        SafDocumentHandle(
                            uri = uri,
                            displayName = resolvedName,
                            mimeType = resolvedMimeType,
                            importKind = SafImportKind.CIBIL_REPORT_PDF,
                        ),
                    )
                } else {
                    val kind = if (isPdf) {
                        SafImportKind.BANK_STATEMENT_PDF
                    } else {
                        SafImportKind.BANK_STATEMENT_CSV
                    }
                    coordinator.importSafDocument(
                        SafDocumentHandle(
                            uri = uri,
                            displayName = resolvedName,
                            mimeType = resolvedMimeType,
                            importKind = kind,
                        ),
                    )
                }
                localSyncMessage.value = null
            } catch (t: Throwable) {
                val fallbackName = displayName.ifBlank { "file" }
                localSyncMessage.value = t.message?.takeIf { it.isNotBlank() }
                    ?: "Unable to import $fallbackName. Check that it is a valid, unencrypted file."
            } finally {
                isSyncingSources.value = false
            }
        }
    }

    fun clearSyncStatusMessage() {
        localSyncMessage.value = null
        part2Coordinator?.clearSyncMessage()
    }

    fun setAiEnabled(enabled: Boolean) {
        part2Coordinator?.setAiEnabled(enabled)
    }

    fun setAiWifiOnly(wifiOnly: Boolean) {
        part2Coordinator?.setAiWifiOnly(wifiOnly)
    }

    fun startAiModelDownload(huggingFaceToken: String? = null) {
        part2Coordinator?.startAiModelDownload(viewModelScope, huggingFaceToken)
    }

    fun importAiModel(uri: String, displayName: String? = null) {
        val coordinator = part2Coordinator ?: return
        viewModelScope.launch {
            aiStatusMessage.value = null
            val imported = try {
                coordinator.importAiModelFromUri(uri = uri, displayName = displayName)
            } catch (_: Throwable) {
                false
            }
            aiStatusMessage.value = if (imported) {
                "On-device AI model imported and ready."
            } else {
                "Could not import AI model. Select a valid .litertlm file."
            }
        }
    }

    fun clearAiStatusMessage() {
        aiStatusMessage.value = null
    }

    fun cancelAiModelDownload() {
        part2Coordinator?.cancelAiModelDownload()
    }

    fun deleteAiModel() {
        val coordinator = part2Coordinator ?: return
        viewModelScope.launch {
            coordinator.deleteAiModel()
        }
    }

    fun refreshCloudStatus() {
        val coordinator = part3Coordinator ?: return
        viewModelScope.launch {
            coordinator.refreshStatus()
        }
    }

    fun signInWithGoogleIdToken(idToken: String) {
        val coordinator = part3Coordinator ?: return
        viewModelScope.launch {
            if (idToken.isNotBlank()) {
                settingsRepository.setString("google_oauth_id_token", idToken, recordAudit = false)
            }
            coordinator.signInWithGoogleIdToken(idToken)
        }
    }

    fun runCloudBackup(recoverySecret: String) {
        val coordinator = part3Coordinator ?: return
        val secretChars = recoverySecret.toCharArray()
        viewModelScope.launch {
            try {
                coordinator.runEncryptedBackup(recoverySecret = secretChars)
            } finally {
                secretChars.fill('\u0000')
            }
        }
    }

    fun restoreLatestCloudBackup(
        recoverySecret: String? = null,
        backupId: String? = null,
    ) {
        val coordinator = part3Coordinator ?: return
        val secretChars = recoverySecret?.takeIf { it.isNotBlank() }?.toCharArray()
        viewModelScope.launch {
            try {
                coordinator.restoreLatestBackup(
                    recoverySecret = secretChars,
                    backupId = backupId,
                )
            } finally {
                secretChars?.fill('\u0000')
            }
        }
    }

    fun deleteAllCloudBackups() {
        val coordinator = part3Coordinator ?: return
        viewModelScope.launch {
            coordinator.deleteAllCloudBackups()
        }
    }

    fun clearLocalData(onClear: suspend () -> Unit) {
        viewModelScope.launch(ioDispatcher) {
            onClear()
        }
    }

    fun disconnectCloudAccount() {
        val coordinator = part3Coordinator ?: return
        viewModelScope.launch {
            coordinator.disconnectCloudAccount()
        }
    }

    fun checkForOtaUpdate() {
        val coordinator = part3Coordinator ?: return
        viewModelScope.launch {
            coordinator.checkForOtaUpdate()
        }
    }

    fun downloadOtaUpdate(manifest: OtaReleaseManifest) {
        val coordinator = part3Coordinator ?: return
        viewModelScope.launch {
            coordinator.downloadAndVerifyOta(manifest)
        }
    }

    fun installOtaUpdate(apkFile: File) {
        part3Coordinator?.launchOtaInstall(apkFile)
    }

    fun clearCloudMessages() {
        part3Coordinator?.clearMessages()
    }

    fun setBackupSchedule(
        frequency: BackupScheduleFrequency,
        onApplySchedule: (BackupScheduleFrequency) -> Unit = {},
    ) {
        viewModelScope.launch {
            settingsRepository.setString("backup_schedule_frequency", frequency.key)
            onApplySchedule(frequency)
        }
    }

    private fun runExport(
        format: ExportFormat,
        block: suspend () -> ExportConfirmation,
    ) {
        if (exportState.value.isExporting) return
        viewModelScope.launch {
            exportState.update {
                it.copy(
                    isExporting = true,
                    activeExportFormat = format,
                    exportError = null,
                )
            }
            try {
                val confirmation = withContext(ioDispatcher) { block() }
                exportState.update {
                    it.copy(
                        isExporting = false,
                        activeExportFormat = null,
                        lastExport = confirmation,
                        exportError = null,
                    )
                }
            } catch (t: Throwable) {
                exportState.update {
                    it.copy(
                        isExporting = false,
                        activeExportFormat = null,
                        exportError = t.message?.takeIf { msg -> msg.isNotBlank() }
                            ?: "Unable to export ${format.label} right now.",
                    )
                }
            }
        }
    }

    companion object {
        fun factory(
            settingsRepository: SettingsRepository,
            localExportRepository: LocalExportRepository,
            biometricLockManager: BiometricLockManager? = null,
            isDatabaseEncrypted: Boolean = true,
            part2Coordinator: Part2Coordinator? = null,
            part3Coordinator: Part3Coordinator? = null,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                if (modelClass.isAssignableFrom(SettingsViewModel::class.java)) {
                    return SettingsViewModel(
                        settingsRepository = settingsRepository,
                        localExportRepository = localExportRepository,
                        biometricLockManager = biometricLockManager,
                        isDatabaseEncrypted = isDatabaseEncrypted,
                        part2Coordinator = part2Coordinator,
                        part3Coordinator = part3Coordinator,
                    ) as T
                }
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
        }
    }
}

private fun SourceSettingsSnapshot.toSummary(): DataSourceSummary = DataSourceSummary(
    sourceType = sourceType,
    label = when (sourceType) {
        SourceType.GMAIL -> "Gmail Alerts"
        SourceType.NOTIFICATION -> "Notification Access"
        SourceType.STATEMENT_CSV -> "Bank Statement (CSV)"
        SourceType.STATEMENT_PDF -> "Bank Statement (PDF)"
        SourceType.CIBIL_PDF -> "Credit Report (PDF)"
        SourceType.MANUAL -> "Manual Entry"
    },
    isEnabled = isEnabled,
    permissionStatus = permissionStatus,
    syncStatus = syncStatus,
    lastSyncAtEpochMillis = lastSyncAtEpochMillis,
    lastError = lastError,
)
