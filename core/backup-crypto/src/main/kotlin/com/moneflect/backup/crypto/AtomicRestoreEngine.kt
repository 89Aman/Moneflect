package com.moneflect.backup.crypto

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Expected verification parameters (typically from the trusted Firestore manifest or local artifact)
 * checked BEFORE touching the active database.
 */
data class RestoreExpectations(
    val expectedSizeBytes: Long,
    val expectedSha256Checksum: String,
    val maxSupportedSchemaVersion: Int,
    val minSupportedSchemaVersion: Int = 1,
)

/**
 * Result of a completed atomic restore.
 */
data class RestoreResult(
    val backupId: String,
    val restoredSchemaVersion: Int,
    val safetySnapshotFile: File?,
    val restoredAtEpochMs: Long,
)

/**
 * Performs verified, atomic database restore with safety snapshot and automatic rollback.
 *
 * Security & integrity invariants:
 * 1. Verifies file size, SHA-256 checksum, envelope format, and AES-256-GCM auth tag BEFORE touching the active DB.
 * 2. Unwraps the DEK locally using the device key or user-supplied recovery secret; wipes DEK immediately after use.
 * 3. Decrypts and decompresses to a temporary staging file, validates schema version, and runs SQLite integrity check.
 * 4. Takes a safety snapshot of the current DB (if readable), closes DB handles, swaps atomically, and reopens/migrates.
 * 5. Rolls back to the safety snapshot if the swap or post-restore migration fails.
 */
class AtomicRestoreEngine(
    private val snapshotProvider: DatabaseSnapshotProvider,
    private val integrityChecker: BackupIntegrityChecker,
    private val keyManager: BackupKeyManager,
    private val cipher: AesGcmBackupCipher = AesGcmBackupCipher(),
    private val corruptionGuard: DatabaseCorruptionGuard? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    /**
     * Verifies and atomically restores [encryptedFile] over the active database.
     *
     * Any verification failure throws [BackupVerificationException] or [InvalidRecoverySecretException]
     * without modifying the active database.
     */
    suspend fun restoreFromEncryptedBackup(
        encryptedFile: File,
        expectations: RestoreExpectations,
        unlockMethod: DekUnlockMethod,
        workingDir: File,
    ): RestoreResult {
        workingDir.mkdirs()

        // --- Phase 1: Pre-flight verification (active DB is untouched) ---
        if (!encryptedFile.isFile) {
            throw BackupVerificationException("Encrypted backup file does not exist")
        }
        val actualSize = encryptedFile.length()
        if (actualSize != expectations.expectedSizeBytes) {
            throw BackupVerificationException(
                "Backup size mismatch: expected ${expectations.expectedSizeBytes} bytes, got $actualSize bytes"
            )
        }

        val actualSha256 = CryptoUtils.sha256Hex(encryptedFile)
        if (!CryptoUtils.constantTimeEqualsHex(actualSha256, expectations.expectedSha256Checksum)) {
            throw BackupVerificationException("Backup SHA-256 checksum mismatch")
        }

        val envelope = cipher.readEnvelope(encryptedFile)
        val header = envelope.header
        validateSchemaRange(header.schemaVersion, expectations)

        val stagedDbFile = File(workingDir, ".restore-staged-${header.backupId}.db")
        try {
            val dek = keyManager.unwrapDek(header.keyBundle, unlockMethod)
            try {
                cipher.decryptToFile(
                    encryptedFile = encryptedFile,
                    decryptedOutputFile = stagedDbFile,
                    dek = dek,
                )
            } finally {
                dek.wipe()
            }

            val actualSchemaVersion = try {
                integrityChecker.readSchemaVersion(stagedDbFile)
            } catch (e: Exception) {
                throw BackupVerificationException("Failed to read schema version from decrypted database", e)
            }

            if (actualSchemaVersion != header.schemaVersion) {
                throw BackupVerificationException(
                    "Schema version mismatch: header=${header.schemaVersion}, db=$actualSchemaVersion"
                )
            }
            validateSchemaRange(actualSchemaVersion, expectations)

            val stagedIntegrity = integrityChecker.checkIntegrity(stagedDbFile)
            if (!stagedIntegrity.isValid) {
                throw BackupVerificationException(
                    "Decrypted backup failed SQLite integrity check: ${stagedIntegrity.details}"
                )
            }

            // --- Phase 2: Safety snapshot & atomic swap ---
            val activeDb = snapshotProvider.activeDatabaseFile()
            val safetySnapshotFile = captureSafetySnapshotIfReadable(activeDb, workingDir, header.backupId)

            snapshotProvider.closeForRestore()

            try {
                deleteWalSidecars(activeDb)
                activeDb.parentFile?.mkdirs()
                moveAtomically(stagedDbFile, activeDb)
                snapshotProvider.reopenAndMigrate(actualSchemaVersion)
            } catch (swapError: Throwable) {
                val rolledBack = rollbackToSafetySnapshot(safetySnapshotFile, activeDb)
                throw RestoreException(
                    message = "Atomic restore failed (rolledBack=$rolledBack)",
                    rolledBack = rolledBack,
                    cause = swapError,
                )
            }

            corruptionGuard?.markRecovered()

            return RestoreResult(
                backupId = header.backupId,
                restoredSchemaVersion = actualSchemaVersion,
                safetySnapshotFile = safetySnapshotFile,
                restoredAtEpochMs = clock(),
            )
        } finally {
            if (stagedDbFile.exists()) {
                stagedDbFile.delete()
            }
        }
    }

    private fun validateSchemaRange(schemaVersion: Int, expectations: RestoreExpectations) {
        if (schemaVersion < expectations.minSupportedSchemaVersion ||
            schemaVersion > expectations.maxSupportedSchemaVersion
        ) {
            throw BackupVerificationException(
                "Unsupported schema version $schemaVersion " +
                    "(supported: ${expectations.minSupportedSchemaVersion}..${expectations.maxSupportedSchemaVersion})"
            )
        }
    }

    private suspend fun captureSafetySnapshotIfReadable(
        activeDb: File,
        workingDir: File,
        backupId: String,
    ): File? {
        if (!activeDb.isFile || activeDb.length() == 0L) return null

        val safetyFile = File(workingDir, "safety-before-$backupId-${clock()}.db")
        val readable = try {
            integrityChecker.checkIntegrity(activeDb).isValid
        } catch (_: Exception) {
            false
        }

        return if (readable) {
            try {
                snapshotProvider.createConsistentSnapshot(safetyFile)
                safetyFile
            } catch (_: Exception) {
                // Fall back to direct file copy if snapshot API fails
                runCatching {
                    activeDb.copyTo(safetyFile, overwrite = true)
                    safetyFile
                }.getOrNull()
            }
        } else {
            // Active DB is corrupted; still keep a raw copy as forensic/rollback safety if possible
            runCatching {
                activeDb.copyTo(safetyFile, overwrite = true)
                safetyFile
            }.getOrNull()
        }
    }

    private suspend fun rollbackToSafetySnapshot(safetySnapshotFile: File?, activeDb: File): Boolean {
        if (safetySnapshotFile == null || !safetySnapshotFile.isFile) return false
        return try {
            deleteWalSidecars(activeDb)
            safetySnapshotFile.copyTo(activeDb, overwrite = true)
            val prevSchema = runCatching { integrityChecker.readSchemaVersion(activeDb) }.getOrNull()
            if (prevSchema != null) {
                runCatching { snapshotProvider.reopenAndMigrate(prevSchema) }
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun deleteWalSidecars(dbFile: File) {
        File("${dbFile.absolutePath}-wal").delete()
        File("${dbFile.absolutePath}-shm").delete()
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
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
