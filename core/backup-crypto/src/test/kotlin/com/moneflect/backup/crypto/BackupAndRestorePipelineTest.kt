package com.moneflect.backup.crypto

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import kotlin.test.assertFailsWith

class BackupAndRestorePipelineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val recoverySecret = "moneflect-recovery-passphrase-9942!".toCharArray()
    private val wrongRecoverySecret = "completely-wrong-passphrase-0000!".toCharArray()

    @Test
    fun fullBackupAndLocalRestore_roundTripSucceeds() = runTest {
        val dbDir = tempFolder.newFolder("db")
        val backupDir = tempFolder.newFolder("backups")
        val restoreWorkDir = tempFolder.newFolder("restore-work")

        val harness = FakeDatabaseHarness(File(dbDir, "moneflect.db"))
        val originalContent = "accounts=[HDFC,ICICI];txns=42;fds=3;rules=10;".repeat(50)
        harness.writeValidDatabase(schemaVersion = 3, payloadText = originalContent)

        val deviceKeyStore = InMemoryDeviceKeyStore()
        val keyManager = BackupKeyManager(deviceKeyStore, testRecoverySecretKdf())
        val backupEngine = LocalBackupEngine(harness, harness, keyManager)
        val restoreEngine = AtomicRestoreEngine(harness, harness, keyManager)

        val artifact = backupEngine.createLocalBackup(
            outputDir = backupDir,
            recoverySecret = recoverySecret.copyOf(),
            backupId = "bkp-001",
        )
        val encFile = File(artifact.encryptedFilePath)
        assertTrue(encFile.isFile)
        assertEquals(encFile.length(), artifact.encryptedSizeBytes)
        // GZIP + encryption of repetitive payload should be much smaller than plaintext
        assertTrue("Expected GZIP compression to reduce size", artifact.encryptedSizeBytes < originalContent.length)

        // Mutate active DB to a newer state, then restore from backup using DeviceKey
        harness.writeValidDatabase(schemaVersion = 3, payloadText = "newer-state-that-should-be-replaced")

        val result = restoreEngine.restoreFromEncryptedBackup(
            encryptedFile = encFile,
            expectations = RestoreExpectations(
                expectedSizeBytes = artifact.encryptedSizeBytes,
                expectedSha256Checksum = artifact.sha256Checksum,
                maxSupportedSchemaVersion = 5,
            ),
            unlockMethod = DekUnlockMethod.DeviceKey,
            workingDir = restoreWorkDir,
        )

        assertEquals("bkp-001", result.backupId)
        assertEquals(3, result.restoredSchemaVersion)
        assertNotNull(result.safetySnapshotFile)
        assertTrue(result.safetySnapshotFile!!.isFile)
        assertEquals(originalContent, harness.readPayloadText())
        assertEquals(1, harness.closeCount)
        assertEquals(1, harness.reopenCount)
        assertEquals(3, harness.lastMigratedSchemaVersion)
    }

    @Test
    fun reinstallOrSecondDevice_restoresUsingRecoverySecretWithoutDeviceKey() = runTest {
        val device1Db = tempFolder.newFolder("device1-db")
        val backupDir = tempFolder.newFolder("cloud-sync-sim")
        val device2Db = tempFolder.newFolder("device2-db")
        val restoreWorkDir = tempFolder.newFolder("device2-work")

        // Device 1 creates encrypted backup
        val harness1 = FakeDatabaseHarness(File(device1Db, "moneflect.db"))
        val expectedLedger = "ledger-snapshot-with-all-accounts-and-cards"
        harness1.writeValidDatabase(schemaVersion = 4, payloadText = expectedLedger)

        val device1KeyStore = InMemoryDeviceKeyStore()
        val keyManager1 = BackupKeyManager(device1KeyStore, testRecoverySecretKdf())
        val artifact = LocalBackupEngine(harness1, harness1, keyManager1).createLocalBackup(
            outputDir = backupDir,
            recoverySecret = recoverySecret.copyOf(),
            backupId = "bkp-reinstall",
        )

        // Device 2 has a completely different (or absent) device key
        val device2KeyStore = InMemoryDeviceKeyStore(initialKey = null)
        val keyManager2 = BackupKeyManager(device2KeyStore, testRecoverySecretKdf())
        val harness2 = FakeDatabaseHarness(File(device2Db, "moneflect.db"))
        val restoreEngine2 = AtomicRestoreEngine(harness2, harness2, keyManager2)

        val result = restoreEngine2.restoreFromEncryptedBackup(
            encryptedFile = File(artifact.encryptedFilePath),
            expectations = RestoreExpectations(
                expectedSizeBytes = artifact.encryptedSizeBytes,
                expectedSha256Checksum = artifact.sha256Checksum,
                maxSupportedSchemaVersion = 4,
            ),
            unlockMethod = DekUnlockMethod.RecoverySecret(recoverySecret.copyOf()),
            workingDir = restoreWorkDir,
        )

        assertEquals("bkp-reinstall", result.backupId)
        assertEquals(expectedLedger, harness2.readPayloadText())
        assertTrue(harness2.checkIntegrity(harness2.dbFile).isValid)
    }

    @Test
    fun wrongRecoverySecret_rejectedWithoutModifyingActiveDb() = runTest {
        val dbDir = tempFolder.newFolder("db-wrong-secret")
        val backupDir = tempFolder.newFolder("backups-wrong-secret")
        val workDir = tempFolder.newFolder("work-wrong-secret")

        val harness = FakeDatabaseHarness(File(dbDir, "moneflect.db"))
        harness.writeValidDatabase(schemaVersion = 2, payloadText = "backup-payload")

        val keyManager = BackupKeyManager(InMemoryDeviceKeyStore(), testRecoverySecretKdf())
        val artifact = LocalBackupEngine(harness, harness, keyManager).createLocalBackup(
            outputDir = backupDir,
            recoverySecret = recoverySecret.copyOf(),
            backupId = "bkp-secret-check",
        )

        val activeBefore = "active-db-must-remain-untouched"
        harness.writeValidDatabase(schemaVersion = 2, payloadText = activeBefore)

        val restoreEngine = AtomicRestoreEngine(harness, harness, keyManager)
        assertFailsWith<InvalidRecoverySecretException> {
            restoreEngine.restoreFromEncryptedBackup(
                encryptedFile = File(artifact.encryptedFilePath),
                expectations = RestoreExpectations(
                    expectedSizeBytes = artifact.encryptedSizeBytes,
                    expectedSha256Checksum = artifact.sha256Checksum,
                    maxSupportedSchemaVersion = 2,
                ),
                unlockMethod = DekUnlockMethod.RecoverySecret(wrongRecoverySecret.copyOf()),
                workingDir = workDir,
            )
        }

        assertEquals(activeBefore, harness.readPayloadText())
        assertEquals(0, harness.closeCount)
    }

    @Test
    fun tamperedCiphertextAndTruncatedBlob_rejectedWithoutModifyingActiveDb() = runTest {
        val dbDir = tempFolder.newFolder("db-tamper")
        val backupDir = tempFolder.newFolder("backups-tamper")
        val workDir = tempFolder.newFolder("work-tamper")

        val harness = FakeDatabaseHarness(File(dbDir, "moneflect.db"))
        harness.writeValidDatabase(schemaVersion = 2, payloadText = "original-backed-up-data")

        val keyManager = BackupKeyManager(InMemoryDeviceKeyStore(), testRecoverySecretKdf())
        val artifact = LocalBackupEngine(harness, harness, keyManager).createLocalBackup(
            outputDir = backupDir,
            recoverySecret = recoverySecret.copyOf(),
            backupId = "bkp-tamper",
        )

        val activeBefore = "precious-active-ledger-data"
        harness.writeValidDatabase(schemaVersion = 2, payloadText = activeBefore)

        val restoreEngine = AtomicRestoreEngine(harness, harness, keyManager)
        val originalEnc = File(artifact.encryptedFilePath)

        // 1. Truncated blob rejected by size check
        val truncatedFile = File(backupDir, "truncated.enc")
        truncatedFile.writeBytes(originalEnc.readBytes().copyOf(originalEnc.length().toInt() - 10))
        assertFailsWith<BackupVerificationException> {
            restoreEngine.restoreFromEncryptedBackup(
                encryptedFile = truncatedFile,
                expectations = RestoreExpectations(
                    expectedSizeBytes = artifact.encryptedSizeBytes,
                    expectedSha256Checksum = artifact.sha256Checksum,
                    maxSupportedSchemaVersion = 2,
                ),
                unlockMethod = DekUnlockMethod.DeviceKey,
                workingDir = workDir,
            )
        }
        assertEquals(activeBefore, harness.readPayloadText())
        assertEquals(0, harness.closeCount)

        // 2. Tampered ciphertext rejected by SHA-256 check
        val tamperedFile = File(backupDir, "tampered.enc")
        originalEnc.copyTo(tamperedFile, overwrite = true)
        RandomAccessFile(tamperedFile, "rw").use { raf ->
            raf.seek(raf.length() - 1)
            val b = raf.readByte().toInt() xor 0x01
            raf.seek(raf.length() - 1)
            raf.writeByte(b)
        }
        assertFailsWith<BackupVerificationException> {
            restoreEngine.restoreFromEncryptedBackup(
                encryptedFile = tamperedFile,
                expectations = RestoreExpectations(
                    expectedSizeBytes = artifact.encryptedSizeBytes,
                    expectedSha256Checksum = artifact.sha256Checksum,
                    maxSupportedSchemaVersion = 2,
                ),
                unlockMethod = DekUnlockMethod.DeviceKey,
                workingDir = workDir,
            )
        }
        assertEquals(activeBefore, harness.readPayloadText())

        // 3. Even if attacker ALSO forged size + SHA-256 expectations, AES-256-GCM auth tag still rejects it!
        val forgedSha256 = CryptoUtils.sha256Hex(tamperedFile)
        assertNotEquals(artifact.sha256Checksum, forgedSha256)
        assertFailsWith<BackupVerificationException> {
            restoreEngine.restoreFromEncryptedBackup(
                encryptedFile = tamperedFile,
                expectations = RestoreExpectations(
                    expectedSizeBytes = tamperedFile.length(),
                    expectedSha256Checksum = forgedSha256,
                    maxSupportedSchemaVersion = 2,
                ),
                unlockMethod = DekUnlockMethod.DeviceKey,
                workingDir = workDir,
            )
        }
        assertEquals(activeBefore, harness.readPayloadText())
        assertEquals(0, harness.closeCount)

        // 4. Tampering with authenticated header metadata (AAD) is rejected even with matching size & SHA-256
        val headerTamperedFile = File(backupDir, "header-tampered.enc")
        val rawBytes = originalEnc.readBytes()
        val headerText = String(rawBytes, 10, 200, Charsets.UTF_8)
        val idx = headerText.indexOf("bkp-tamper")
        assertTrue("Expected backupId in header JSON", idx >= 0)
        // Flip last character of backupId in the JSON header while keeping exact byte length
        rawBytes[10 + idx + "bkp-tamper".length - 1] = 'X'.code.toByte()
        headerTamperedFile.writeBytes(rawBytes)
        assertFailsWith<BackupVerificationException> {
            restoreEngine.restoreFromEncryptedBackup(
                encryptedFile = headerTamperedFile,
                expectations = RestoreExpectations(
                    expectedSizeBytes = headerTamperedFile.length(),
                    expectedSha256Checksum = CryptoUtils.sha256Hex(headerTamperedFile),
                    maxSupportedSchemaVersion = 2,
                ),
                unlockMethod = DekUnlockMethod.DeviceKey,
                workingDir = workDir,
            )
        }
        assertEquals(activeBefore, harness.readPayloadText())
        assertEquals(0, harness.closeCount)
    }

    @Test
    fun atomicRestore_rollsBackToSafetySnapshotWhenReopenFails() = runTest {
        val dbDir = tempFolder.newFolder("db-rollback")
        val backupDir = tempFolder.newFolder("backups-rollback")
        val workDir = tempFolder.newFolder("work-rollback")

        val harness = FakeDatabaseHarness(File(dbDir, "moneflect.db"))
        harness.writeValidDatabase(schemaVersion = 2, payloadText = "older-backup-state")

        val keyManager = BackupKeyManager(InMemoryDeviceKeyStore(), testRecoverySecretKdf())
        val artifact = LocalBackupEngine(harness, harness, keyManager).createLocalBackup(
            outputDir = backupDir,
            recoverySecret = recoverySecret.copyOf(),
            backupId = "bkp-rollback",
        )

        val currentState = "current-valid-state-before-failed-restore"
        harness.writeValidDatabase(schemaVersion = 2, payloadText = currentState)
        harness.failOnReopen = true

        val restoreEngine = AtomicRestoreEngine(harness, harness, keyManager)
        val ex = assertFailsWith<RestoreException> {
            restoreEngine.restoreFromEncryptedBackup(
                encryptedFile = File(artifact.encryptedFilePath),
                expectations = RestoreExpectations(
                    expectedSizeBytes = artifact.encryptedSizeBytes,
                    expectedSha256Checksum = artifact.sha256Checksum,
                    maxSupportedSchemaVersion = 2,
                ),
                unlockMethod = DekUnlockMethod.DeviceKey,
                workingDir = workDir,
            )
        }

        assertTrue("Expected rollback to succeed", ex.rolledBack)
        assertEquals(currentState, harness.readPayloadText())
        assertTrue(harness.checkIntegrity(harness.dbFile).isValid)
    }
}
