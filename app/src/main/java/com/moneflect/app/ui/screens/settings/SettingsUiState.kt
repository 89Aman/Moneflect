package com.moneflect.app.ui.screens.settings

import com.moneflect.app.data.local.MoneflectDatabase
import com.moneflect.app.integration.part3.Part3BackupStatus
import com.moneflect.app.security.BiometricLockManager
import com.moneflect.part2.contracts.model.PermissionStatus
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.SyncStatus
import com.moneflect.part2.localai.model.ModelDownloadState

enum class BackupScheduleFrequency(
    val key: String,
    val label: String,
    val intervalHours: Long?,
) {
    OFF("off", "Off", null),
    WEEKLY("weekly", "Weekly", 168L),
    MONTHLY("monthly", "Monthly", 720L);

    companion object {
        fun fromKey(raw: String?): BackupScheduleFrequency {
            val normalized = raw?.trim()?.lowercase()
            return entries.firstOrNull { it.key == normalized } ?: OFF
        }
    }
}

enum class ExportFormat(val label: String, val fileExtension: String) {
    JSON("Backup File", "json"),
    CSV("Spreadsheet (CSV)", "csv"),
}

data class ExportConfirmation(
    val format: ExportFormat,
    val content: String,
    val byteCount: Int,
    val recordHint: String,
    val exportedAtMs: Long,
)

data class InactivityTimeoutOption(
    val label: String,
    val durationMs: Long,
)

data class SettingsAppIconItem(
    val key: String,
    val label: String,
    val tagline: String,
)

data class DataSourceSummary(
    val sourceType: SourceType,
    val label: String,
    val isEnabled: Boolean,
    val permissionStatus: PermissionStatus,
    val syncStatus: SyncStatus,
    val lastSyncAtEpochMillis: Long? = null,
    val lastError: String? = null,
)

data class SettingsUiState(
    val biometricLockEnabled: Boolean = false,
    val biometricError: String? = null,
    val inactivityTimeoutMs: Long = BiometricLockManager.DEFAULT_INACTIVITY_TIMEOUT_MS,
    val privacyScreenEnabled: Boolean = true,
    val isDatabaseEncrypted: Boolean = true,
    val databaseSchemaVersion: Int = MoneflectDatabase.SCHEMA_VERSION,
    val isExporting: Boolean = false,
    val activeExportFormat: ExportFormat? = null,
    val lastExport: ExportConfirmation? = null,
    val exportError: String? = null,
    val dataSources: List<DataSourceSummary> = emptyList(),
    val isSyncingSources: Boolean = false,
    val syncStatusMessage: String? = null,
    val aiEnabled: Boolean = false,
    val aiWifiOnly: Boolean = true,
    val aiModelState: ModelDownloadState? = null,
    val aiStatusMessage: String? = null,
    val cloudBackupStatus: Part3BackupStatus = Part3BackupStatus(),
    val backupSchedule: BackupScheduleFrequency = BackupScheduleFrequency.OFF,
) {
    companion object {
        const val DEFAULT_ICON_KEY: String = "growth"

        val InactivityTimeoutOptions: List<InactivityTimeoutOption> = listOf(
            InactivityTimeoutOption(label = "Immediate", durationMs = 0L),
            InactivityTimeoutOption(label = "30 sec", durationMs = 30_000L),
            InactivityTimeoutOption(label = "1 min", durationMs = 60_000L),
            InactivityTimeoutOption(label = "5 min", durationMs = 300_000L),
            InactivityTimeoutOption(label = "15 min", durationMs = 900_000L),
        )

        val AppIconGallery: List<SettingsAppIconItem> = listOf(
            SettingsAppIconItem(key = "growth", label = "Growth", tagline = "Default"),
            SettingsAppIconItem(key = "wallet", label = "Wallet", tagline = "Everyday"),
            SettingsAppIconItem(key = "analytics", label = "Analytics", tagline = "Insights"),
            SettingsAppIconItem(key = "layers", label = "Layers", tagline = "Balanced"),
            SettingsAppIconItem(key = "continuity", label = "Continuity", tagline = "Steady"),
            SettingsAppIconItem(key = "stack", label = "Stack", tagline = "Reserves"),
        )

        fun normalizeIconKey(raw: String?): String {
            if (raw.isNullOrBlank() || raw.equals("default", ignoreCase = true)) {
                return DEFAULT_ICON_KEY
            }
            val normalized = raw.trim().lowercase().replace(' ', '_').replace('-', '_')
            return AppIconGallery.firstOrNull { it.key == normalized }?.key ?: DEFAULT_ICON_KEY
        }
    }
}
