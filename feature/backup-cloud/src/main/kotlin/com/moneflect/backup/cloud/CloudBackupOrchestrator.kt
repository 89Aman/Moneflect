package com.moneflect.backup.cloud

import com.moneflect.backup.crypto.LocalBackupArtifact
import com.moneflect.backup.crypto.LocalBackupEngine
import java.io.File
import java.util.UUID

class CloudBackupVerificationException(message: String, cause: Throwable? = null) :
    RuntimeException(message, cause)

data class CloudBackupResult(
    val manifest: BackupManifest,
    val localArtifact: LocalBackupArtifact,
    val prunedBackupIds: List<String>,
)

/**
 * Orchestrates end-to-end encrypted cloud backup:
 * 1. Creates a local verified AES-256-GCM encrypted `.enc` backup via [LocalBackupEngine].
 * 2. Uploads the `.enc` blob to Cloud Storage under `finance-backups/{uid}/history/{backupId}.enc`.
 * 3. Verifies remote object existence and exact byte size BEFORE writing any Firestore manifest.
 * 4. Writes the Firestore manifest LAST with `VERIFIED` state.
 * 5. Enforces rolling retention (3..5 verified backups) and NEVER deletes the last verified backup.
 */
class CloudBackupOrchestrator(
    private val authProvider: CloudAuthProvider,
    private val localBackupEngine: LocalBackupEngine,
    private val blobStorage: CloudBlobStorage,
    private val manifestStore: BackupManifestStore,
    private val crashReporter: PrivacySafeCrashReporter = NoOpCrashReporter,
) {
    suspend fun runBackup(
        workingDir: File,
        recoverySecret: CharArray,
        retentionCount: Int = BackupScheduleConfig.DEFAULT_RETENTION_COUNT,
        backupId: String = UUID.randomUUID().toString(),
    ): CloudBackupResult {
        require(retentionCount in BackupScheduleConfig.MIN_RETENTION_COUNT..BackupScheduleConfig.MAX_RETENTION_COUNT) {
            "retentionCount must be in ${BackupScheduleConfig.MIN_RETENTION_COUNT}..${BackupScheduleConfig.MAX_RETENTION_COUNT}"
        }
        val userId = authProvider.requireUserId()

        val artifact = localBackupEngine.createLocalBackup(
            outputDir = workingDir,
            recoverySecret = recoverySecret,
            backupId = backupId,
        )
        val localFile = File(artifact.encryptedFilePath)

        return try {
            val uploaded = blobStorage.uploadEncryptedBlob(
                userId = userId,
                backupId = artifact.backupId,
                localFile = localFile,
            )

            val verified = blobStorage.verifyRemoteBlob(
                objectPath = uploaded.objectPath,
                expectedSizeBytes = artifact.encryptedSizeBytes,
            )
            if (verified == null || verified.sizeBytes != artifact.encryptedSizeBytes) {
                val message = "Remote backup verification failed for ${artifact.backupId}: " +
                    "expected ${artifact.encryptedSizeBytes} bytes, got ${verified?.sizeBytes}"
                crashReporter.logEvent(message)
                throw CloudBackupVerificationException(message)
            }

            val manifest = BackupManifest(
                backupId = artifact.backupId,
                objectPath = uploaded.objectPath,
                createdAtEpochMs = artifact.createdAtEpochMs,
                schemaVersion = artifact.schemaVersion,
                sizeBytes = artifact.encryptedSizeBytes,
                sha256Checksum = artifact.sha256Checksum,
                encryptionVersion = artifact.encryptionVersion,
                verificationState = BackupVerificationState.VERIFIED,
                keyBundleMetadata = artifact.keyBundle,
            )

            // Manifest is ALWAYS written LAST, only after remote upload + verification succeed.
            manifestStore.saveManifest(userId, manifest)

            val pruned = enforceRetention(
                userId = userId,
                retentionCount = retentionCount,
                protectedBackupId = manifest.backupId,
            )

            CloudBackupResult(
                manifest = manifest,
                localArtifact = artifact,
                prunedBackupIds = pruned,
            )
        } finally {
            runCatching {
                if (localFile.exists()) {
                    localFile.delete()
                }
            }
        }
    }

    /**
     * Retains the newest [retentionCount] verified backups (always keeping [protectedBackupId]
     * and never deleting the last verified backup).
     */
    suspend fun enforceRetention(
        userId: String,
        retentionCount: Int,
        protectedBackupId: String? = null,
    ): List<String> {
        require(retentionCount in BackupScheduleConfig.MIN_RETENTION_COUNT..BackupScheduleConfig.MAX_RETENTION_COUNT) {
            "retentionCount must be in ${BackupScheduleConfig.MIN_RETENTION_COUNT}..${BackupScheduleConfig.MAX_RETENTION_COUNT}"
        }

        val verifiedBackups = manifestStore.listManifests(userId)
            .filter { it.verificationState == BackupVerificationState.VERIFIED }
            .sortedWith(
                compareByDescending<BackupManifest> { it.createdAtEpochMs }
                    .thenByDescending { it.backupId },
            )

        if (verifiedBackups.size <= 1 || verifiedBackups.size <= retentionCount) {
            return emptyList()
        }

        val keptIds = linkedSetOf<String>()
        if (protectedBackupId != null && verifiedBackups.any { it.backupId == protectedBackupId }) {
            keptIds.add(protectedBackupId)
        }
        for (candidate in verifiedBackups) {
            if (keptIds.size >= retentionCount) break
            keptIds.add(candidate.backupId)
        }

        // Safety invariant: never prune all verified backups.
        if (keptIds.isEmpty()) {
            keptIds.add(verifiedBackups.first().backupId)
        }

        val toPrune = verifiedBackups.filter { it.backupId !in keptIds }
        val prunedIds = mutableListOf<String>()

        for (expired in toPrune) {
            try {
                blobStorage.deleteBlob(expired.objectPath)
                manifestStore.deleteManifest(userId, expired.backupId)
                prunedIds.add(expired.backupId)
            } catch (e: Exception) {
                crashReporter.recordNonFatal(e, "Retention prune failed for backup ${expired.backupId}")
            }
        }
        return prunedIds
    }
}
