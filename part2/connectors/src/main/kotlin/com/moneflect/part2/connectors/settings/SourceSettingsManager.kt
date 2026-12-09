package com.moneflect.part2.connectors.settings

import com.moneflect.part2.connectors.gmail.GmailConnector
import com.moneflect.part2.connectors.gmail.GmailSyncResult
import com.moneflect.part2.contracts.model.AuditEvent
import com.moneflect.part2.contracts.model.DateRange
import com.moneflect.part2.contracts.model.IngestionPermission
import com.moneflect.part2.contracts.model.PermissionStatus
import com.moneflect.part2.contracts.model.SourceSyncState
import com.moneflect.part2.contracts.model.SourceType
import com.moneflect.part2.contracts.model.SyncStatus
import com.moneflect.part2.contracts.repository.AuditEventRepository
import com.moneflect.part2.contracts.repository.SourceSyncStateRepository
import com.moneflect.part2.contracts.service.ClockProvider
import kotlinx.serialization.Serializable

/**
 * Snapshot of a source's settings, permission status, allowlist, and last sync metadata.
 */
@Serializable
data class SourceSettingsSnapshot(
    val sourceType: SourceType,
    val isEnabled: Boolean,
    val permissionStatus: PermissionStatus,
    val syncStatus: SyncStatus,
    val lastSyncAtEpochMillis: Long?,
    val allowedPackageNames: Set<String> = emptySet(),
    val lastError: String? = null,
)

/**
 * Result of triggering manual "Sync Now" from Settings.
 */
sealed interface SyncNowResult {
    data class GmailSynced(val result: GmailSyncResult) : SyncNowResult
    data class PassiveSourceActive(val sourceType: SourceType, val lastSyncAtEpochMillis: Long?) : SyncNowResult
    data class RequiresUserDocumentPick(val sourceType: SourceType) : SyncNowResult
    data class Skipped(val sourceType: SourceType, val reason: String) : SyncNowResult
}

/**
 * Central Settings controller for Connected Sources & Permissions (Plan Section 12).
 *
 * Enforces:
 * - Connect/disconnect each source with real persistent state.
 * - Manage allowed banking-app notification packages.
 * - Expose permission status and last sync time.
 * - Trigger manual Sync Now for enabled, permitted sources.
 * - Disabling/disconnecting a source stops future ingestion WITHOUT deleting existing ledger records.
 */
class SourceSettingsManager(
    private val sourceSyncStateRepository: SourceSyncStateRepository,
    private val gmailConnector: GmailConnector? = null,
    private val auditEventRepository: AuditEventRepository? = null,
    private val clock: ClockProvider = ClockProvider { System.currentTimeMillis() },
) {
    private var postNotificationsStatus: PermissionStatus = PermissionStatus.NOT_REQUESTED
    private var safPermissionStatus: PermissionStatus = PermissionStatus.NOT_REQUESTED

    /**
     * Connects/enables a source with its current [permissionStatus] and optional [allowedPackages].
     */
    suspend fun connectSource(
        sourceType: SourceType,
        permissionStatus: PermissionStatus = PermissionStatus.GRANTED,
        allowedPackages: Set<String>? = null,
    ): SourceSyncState {
        require(sourceType != SourceType.MANUAL) { "MANUAL ledger entry is always available and cannot be connected as an external source" }
        val existing = sourceSyncStateRepository.get(sourceType)
        val packages = when {
            allowedPackages != null -> allowedPackages.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            existing != null -> existing.allowedPackageNames
            else -> emptySet()
        }
        val canEnable = permissionStatus == PermissionStatus.GRANTED
        val updated = (existing ?: SourceSyncState(
            sourceType = sourceType,
            isEnabled = canEnable,
            permissionStatus = permissionStatus,
        )).copy(
            isEnabled = canEnable,
            permissionStatus = permissionStatus,
            status = if (canEnable) SyncStatus.IDLE else SyncStatus.DISABLED,
            allowedPackageNames = packages,
            lastError = null,
        )
        sourceSyncStateRepository.upsert(updated)
        recordAudit(
            entityId = sourceType.name,
            action = "CONNECT_SOURCE",
            summary = "Connected ${sourceType.name} (enabled=$canEnable, permission=$permissionStatus)",
        )
        return updated
    }

    /**
     * Disconnects/disables a source so all future ingestion stops immediately.
     * Existing normalized transactions and transaction_sources in the ledger are NEVER deleted.
     */
    suspend fun disconnectSource(
        sourceType: SourceType,
        revokePermission: Boolean = false,
    ): SourceSyncState {
        require(sourceType != SourceType.MANUAL) { "MANUAL ledger entry cannot be disconnected" }
        val existing = sourceSyncStateRepository.get(sourceType)
        val nextPermission = if (revokePermission) {
            PermissionStatus.REVOKED
        } else {
            existing?.permissionStatus ?: PermissionStatus.NOT_REQUESTED
        }
        val updated = (existing ?: SourceSyncState(
            sourceType = sourceType,
            isEnabled = false,
            permissionStatus = nextPermission,
        )).copy(
            isEnabled = false,
            permissionStatus = nextPermission,
            status = SyncStatus.DISABLED,
            lastError = null,
        )
        sourceSyncStateRepository.upsert(updated)
        recordAudit(
            entityId = sourceType.name,
            action = "DISCONNECT_SOURCE",
            summary = "Disconnected ${sourceType.name}; future ingestion stopped, existing ledger records preserved",
        )
        return updated
    }

    /**
     * Replaces the allowlist of banking/payment app package names for NotificationListenerService.
     */
    suspend fun setAllowedBankingApps(packageNames: Set<String>): SourceSyncState {
        val sanitized = packageNames.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val existing = sourceSyncStateRepository.get(SourceType.NOTIFICATION)
            ?: SourceSyncState(
                sourceType = SourceType.NOTIFICATION,
                isEnabled = false,
                permissionStatus = PermissionStatus.NOT_REQUESTED,
                status = SyncStatus.DISABLED,
            )
        val updated = existing.copy(allowedPackageNames = sanitized)
        sourceSyncStateRepository.upsert(updated)
        recordAudit(
            entityId = SourceType.NOTIFICATION.name,
            action = "UPDATE_BANKING_ALLOWLIST",
            summary = "Updated allowed banking packages (${sanitized.size} apps)",
        )
        return updated
    }

    suspend fun addAllowedBankingApp(packageName: String): SourceSyncState {
        val trimmed = packageName.trim()
        require(trimmed.isNotEmpty()) { "packageName must not be blank" }
        val current = getAllowedBankingApps()
        return setAllowedBankingApps(current + trimmed)
    }

    suspend fun removeAllowedBankingApp(packageName: String): SourceSyncState {
        val current = getAllowedBankingApps()
        return setAllowedBankingApps(current - packageName.trim())
    }

    suspend fun getAllowedBankingApps(): Set<String> =
        sourceSyncStateRepository.get(SourceType.NOTIFICATION)?.allowedPackageNames ?: emptySet()

    /**
     * Updates the observed status of an optional [IngestionPermission].
     * If a source permission is revoked or denied, the corresponding source is automatically disabled
     * without deleting existing ledger records.
     */
    suspend fun updatePermissionStatus(
        permission: IngestionPermission,
        status: PermissionStatus,
    ) {
        when (permission) {
            IngestionPermission.GMAIL_READONLY -> updateSourcePermission(SourceType.GMAIL, status)
            IngestionPermission.NOTIFICATION_LISTENER -> updateSourcePermission(SourceType.NOTIFICATION, status)
            IngestionPermission.POST_NOTIFICATIONS -> {
                postNotificationsStatus = status
            }

            IngestionPermission.STORAGE_ACCESS_FRAMEWORK -> {
                safPermissionStatus = status
            }
        }
    }

    /**
     * Returns the current permission status across all Part 2 optional permissions.
     */
    suspend fun getPermissionStatuses(): Map<IngestionPermission, PermissionStatus> {
        val gmailStatus = sourceSyncStateRepository.get(SourceType.GMAIL)?.permissionStatus
            ?: PermissionStatus.NOT_REQUESTED
        val notificationStatus = sourceSyncStateRepository.get(SourceType.NOTIFICATION)?.permissionStatus
            ?: PermissionStatus.NOT_REQUESTED
        return mapOf(
            IngestionPermission.GMAIL_READONLY to gmailStatus,
            IngestionPermission.NOTIFICATION_LISTENER to notificationStatus,
            IngestionPermission.POST_NOTIFICATIONS to postNotificationsStatus,
            IngestionPermission.STORAGE_ACCESS_FRAMEWORK to safPermissionStatus,
        )
    }

    suspend fun getSourceStatus(sourceType: SourceType): SourceSettingsSnapshot {
        val state = sourceSyncStateRepository.get(sourceType)
        return if (state == null) {
            SourceSettingsSnapshot(
                sourceType = sourceType,
                isEnabled = false,
                permissionStatus = PermissionStatus.NOT_REQUESTED,
                syncStatus = SyncStatus.DISABLED,
                lastSyncAtEpochMillis = null,
            )
        } else {
            SourceSettingsSnapshot(
                sourceType = state.sourceType,
                isEnabled = state.isEnabled,
                permissionStatus = state.permissionStatus,
                syncStatus = state.status,
                lastSyncAtEpochMillis = state.lastSyncAtEpochMillis,
                allowedPackageNames = state.allowedPackageNames,
                lastError = state.lastError,
            )
        }
    }

    suspend fun getAllSourceStatuses(): List<SourceSettingsSnapshot> =
        listOf(
            SourceType.GMAIL,
            SourceType.NOTIFICATION,
            SourceType.STATEMENT_CSV,
            SourceType.STATEMENT_PDF,
            SourceType.CIBIL_PDF,
        ).map { getSourceStatus(it) }

    suspend fun getLastSyncTime(sourceType: SourceType): Long? =
        sourceSyncStateRepository.get(sourceType)?.lastSyncAtEpochMillis

    /**
     * Triggers a manual "Sync Now" for [sourceType].
     * Disabled or unpermitted sources are never synced.
     */
    suspend fun syncNow(
        sourceType: SourceType,
        dateRange: DateRange? = null,
    ): SyncNowResult {
        val state = sourceSyncStateRepository.get(sourceType)
        return when (sourceType) {
            SourceType.GMAIL -> {
                if (state == null || !state.isEnabled) {
                    return SyncNowResult.Skipped(sourceType, "Gmail source is disabled")
                }
                if (state.permissionStatus != PermissionStatus.GRANTED) {
                    return SyncNowResult.Skipped(sourceType, "Gmail permission is not granted")
                }
                val connector = gmailConnector
                    ?: return SyncNowResult.Skipped(sourceType, "GmailConnector is not configured")
                val effectiveRange = dateRange ?: defaultLookbackRange(state.lastSyncAtEpochMillis)
                val result = connector.sync(effectiveRange)
                SyncNowResult.GmailSynced(result)
            }

            SourceType.NOTIFICATION -> {
                if (state == null || !state.isEnabled || state.permissionStatus != PermissionStatus.GRANTED) {
                    SyncNowResult.Skipped(sourceType, "Notification listener is disabled or not granted")
                } else {
                    SyncNowResult.PassiveSourceActive(sourceType, state.lastSyncAtEpochMillis)
                }
            }

            SourceType.STATEMENT_CSV,
            SourceType.STATEMENT_PDF,
            SourceType.CIBIL_PDF,
            -> SyncNowResult.RequiresUserDocumentPick(sourceType)

            SourceType.MANUAL -> SyncNowResult.Skipped(sourceType, "Manual entries do not sync")
        }
    }

    private suspend fun updateSourcePermission(sourceType: SourceType, status: PermissionStatus) {
        val existing = sourceSyncStateRepository.get(sourceType)
        val keepEnabled = (existing?.isEnabled == true) && status == PermissionStatus.GRANTED
        val base = existing ?: SourceSyncState(
            sourceType = sourceType,
            isEnabled = false,
            permissionStatus = status,
        )
        val updated = base.copy(
            isEnabled = keepEnabled,
            permissionStatus = status,
            status = if (keepEnabled) base.status else SyncStatus.DISABLED,
        )
        sourceSyncStateRepository.upsert(updated)
    }

    private fun defaultLookbackRange(lastSyncAtEpochMillis: Long?): DateRange {
        val now = clock.nowEpochMillis()
        val start = lastSyncAtEpochMillis ?: (now - DEFAULT_SYNC_LOOKBACK_MILLIS)
        return DateRange(startEpochMillis = minOf(start, now), endEpochMillis = now)
    }

    private suspend fun recordAudit(entityId: String, action: String, summary: String) {
        val now = clock.nowEpochMillis()
        auditEventRepository?.record(
            AuditEvent(
                id = "audit:settings:${entityId.lowercase()}:$now",
                entityType = "source_settings",
                entityId = entityId,
                action = action,
                actor = "user_settings",
                summary = summary,
                createdAtEpochMillis = now,
            ),
        )
    }

    companion object {
        private const val DEFAULT_SYNC_LOOKBACK_MILLIS: Long = 7L * 86_400_000L
    }
}
