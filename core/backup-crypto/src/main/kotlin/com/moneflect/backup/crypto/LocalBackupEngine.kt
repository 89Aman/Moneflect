package com.moneflect.backup.crypto

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Orchestrates the local encrypted backup pipeline:
 * 1. Take a consistent SQLite/SQLCipher snapshot (accounting for WAL state).
 * 2. Run SQLite integrity check on the snapshot.
 * 3. Generate a fresh 256-bit DEK and wrap it with both the device key and recovery secret.
 * 4. GZIP-compress and encrypt with AES-256-GCM (fresh nonce + versioned AAD).
 * 5. Atomically place the `.enc` file and compute its SHA-256 checksum.
 */
class LocalBackupEngine(
    private val snapshotProvider: DatabaseSnapshotProvider,
    private val integrityChecker: BackupIntegrityChecker,
    private val keyManager: BackupKeyManager,
    private val cipher: AesGcmBackupCipher = AesGcmBackupCipher(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    /**
     * Creates a verified, encrypted `.enc` backup file inside [outputDir].
     *
     * Note: the caller owns wiping [recoverySecret] after this call returns if they hold onto it;
     * this method does not store or log [recoverySecret].
     */
    suspend fun createLocalBackup(
        outputDir: File,
        recoverySecret: CharArray,
        backupId: String = UUID.randomUUID().toString(),
    ): LocalBackupArtifact {
        require(backupId.isNotBlank() && !backupId.contains("/") && !backupId.contains("\\") && !backupId.contains("..")) {
            "Invalid backupId"
        }
        outputDir.mkdirs()

        val createdAt = clock()
        val tempSnapshot = File(outputDir, ".snapshot-$backupId.tmp")
        val tempEncrypted = File(outputDir, ".$backupId.enc.tmp")
        val finalEncrypted = File(outputDir, "$backupId.enc")

        try {
            val snapshotInfo = try {
                snapshotProvider.createConsistentSnapshot(tempSnapshot)
            } catch (e: BackupCryptoException) {
                throw e
            } catch (e: Exception) {
                throw SnapshotException("Failed to create consistent database snapshot", e)
            }

            if (!tempSnapshot.isFile || tempSnapshot.length() == 0L) {
                throw SnapshotException("Consistent snapshot file is missing or empty")
            }

            val integrity = integrityChecker.checkIntegrity(tempSnapshot)
            if (!integrity.isValid) {
                throw SnapshotException("Snapshot failed SQLite integrity check: ${integrity.details}")
            }

            val header = keyManager.createKeyBundle(
                recoverySecret = recoverySecret,
                keyId = backupId,
                createdAtEpochMs = createdAt,
            ).use { bundle ->
                cipher.encryptFile(
                    plaintextSnapshotFile = tempSnapshot,
                    encryptedOutputFile = tempEncrypted,
                    dek = bundle.dek,
                    backupId = backupId,
                    schemaVersion = snapshotInfo.schemaVersion,
                    createdAtEpochMs = createdAt,
                    keyBundle = bundle.metadata,
                )
            }

            moveAtomically(tempEncrypted, finalEncrypted)

            val sha256 = CryptoUtils.sha256Hex(finalEncrypted)
            val encryptedSize = finalEncrypted.length()

            return LocalBackupArtifact(
                backupId = backupId,
                encryptedFilePath = finalEncrypted.absolutePath,
                createdAtEpochMs = createdAt,
                schemaVersion = header.schemaVersion,
                encryptedSizeBytes = encryptedSize,
                sha256Checksum = sha256,
                encryptionVersion = header.formatVersion,
                keyBundle = header.keyBundle,
                verified = true,
            )
        } catch (e: Throwable) {
            tempEncrypted.delete()
            throw e
        } finally {
            tempSnapshot.delete()
        }
    }

    private fun moveAtomically(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: UnsupportedOperationException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
