package com.moneflect.app.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.moneflect.app.data.local.MoneflectDatabase
import com.moneflect.app.data.repository.LocalExportRepository
import com.moneflect.app.data.repository.SettingsRepository
import com.moneflect.app.security.BiometricLockManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class ExportUiSnapshot(
    val isExporting: Boolean = false,
    val activeExportFormat: ExportFormat? = null,
    val lastExport: ExportConfirmation? = null,
    val exportError: String? = null,
)

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val localExportRepository: LocalExportRepository,
    private val biometricLockManager: BiometricLockManager? = null,
    private val isDatabaseEncrypted: Boolean = true,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val exportState = MutableStateFlow(ExportUiSnapshot())

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.observeBiometricLockEnabled(),
        settingsRepository.observeInactivityTimeoutMs(),
        settingsRepository.observePrivacyScreenEnabled(),
        exportState,
    ) { biometricEnabled, timeoutMs, privacyScreenEnabled, export ->
        SettingsUiState(
            biometricLockEnabled = biometricEnabled,
            inactivityTimeoutMs = timeoutMs,
            privacyScreenEnabled = privacyScreenEnabled,
            isDatabaseEncrypted = isDatabaseEncrypted,
            databaseSchemaVersion = MoneflectDatabase.SCHEMA_VERSION,
            isExporting = export.isExporting,
            activeExportFormat = export.activeExportFormat,
            lastExport = export.lastExport,
            exportError = export.exportError,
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

    fun setBiometricLockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setBiometricLockEnabled(enabled)
            biometricLockManager?.setLockEnabled(enabled)
        }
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
                recordHint = "Full local ledger snapshot (schema v${MoneflectDatabase.SCHEMA_VERSION})",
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
                recordHint = "$rowLabel exported in RFC-4180 CSV",
                exportedAtMs = clockMs(),
            )
        }
    }

    fun clearExportStatus() {
        exportState.update { it.copy(lastExport = null, exportError = null) }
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
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                if (modelClass.isAssignableFrom(SettingsViewModel::class.java)) {
                    return SettingsViewModel(
                        settingsRepository = settingsRepository,
                        localExportRepository = localExportRepository,
                        biometricLockManager = biometricLockManager,
                        isDatabaseEncrypted = isDatabaseEncrypted,
                    ) as T
                }
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
        }
    }
}
