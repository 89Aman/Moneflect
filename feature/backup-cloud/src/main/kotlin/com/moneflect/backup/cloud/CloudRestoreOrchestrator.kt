package com.moneflect.backup.cloud

import com.moneflect.backup.crypto.AtomicRestoreEngine
import com.moneflect.backup.crypto.BackupVerificationException
import com.moneflect.backup.crypto.DekUnlockMethod
import com.moneflect.backup.crypto.RestoreExpectations
import com.moneflect.backup.crypto.RestoreResult
import java.io.File

/**
 * Orchestrates cloud backup listing, download, and verified atomic restore via [AtomicRestoreEngine].
 */
class CloudRestoreOrchestrator(
    private val authProvider: CloudAuthProvider,
    private val blobStorage: CloudBlobStorage,
    private val manifestStore: BackupManifestStore,
    private val restoreEngine: AtomicRestoreEngine,
    private val crashReporter: PrivacySafeCrashReporter = NoOpCrashReporter,
) {
    suspend fun listAvailableBackups(): List<BackupManifest> {
        val userId = authProvider.requireUserId()
        return manifestStore.listManifests(userId)
            .sortedByDescending { it.createdAtEpochMs }
    }

    suspend fun downloadBackup(
        manifest: BackupManifest,
        destinationFile: File,
    ): File {
        authProvider.requireUserId()
        val bytesDownloaded = blobStorage.downloadEncryptedBlob(
            objectPath = manifest.objectPath,
            destinationFile = destinationFile,
        )
        if (bytesDownloaded != manifest.sizeBytes) {
            destinationFile.delete()
            val message = "Downloaded backup size mismatch for ${manifest.backupId}: " +
                "expected ${manifest.sizeBytes} bytes, got $bytesDownloaded bytes"
            crashReporter.logEvent(message)
            throw BackupVerificationException(message)
        }
        return destinationFile
    }

    /**
     * Downloads the selected encrypted backup to a staging file and delegates full size, SHA-256,
     * AES-256-GCM auth tag, schema, and SQLite integrity verification + atomic swap to [AtomicRestoreEngine].
     */
    suspend fun restoreBackup(
        manifest: BackupManifest,
        unlockMethod: DekUnlockMethod,
        workingDir: File,
        maxSupportedSchemaVersion: Int,
        minSupportedSchemaVersion: Int = 1,
    ): RestoreResult {
        authProvider.requireUserId()
        if (manifest.verificationState != BackupVerificationState.VERIFIED) {
            throw BackupVerificationException(
                "Cannot restore backup ${manifest.backupId} in state ${manifest.verificationState}",
            )
        }

        workingDir.mkdirs()
        val stagedEncryptedFile = File(workingDir, ".cloud-download-${manifest.backupId}.enc")
        return try {
            downloadBackup(manifest, stagedEncryptedFile)
            val expectations = RestoreExpectations(
                expectedSizeBytes = manifest.sizeBytes,
                expectedSha256Checksum = manifest.sha256Checksum,
                maxSupportedSchemaVersion = maxSupportedSchemaVersion,
                minSupportedSchemaVersion = minSupportedSchemaVersion,
            )
            restoreEngine.restoreFromEncryptedBackup(
                encryptedFile = stagedEncryptedFile,
                expectations = expectations,
                unlockMethod = unlockMethod,
                workingDir = workingDir,
            )
        } catch (e: Throwable) {
            crashReporter.recordNonFatal(e, "Cloud restore failed for backup ${manifest.backupId}")
            throw e
        } finally {
            if (stagedEncryptedFile.exists()) {
                stagedEncryptedFile.delete()
            }
        }
    }
}
