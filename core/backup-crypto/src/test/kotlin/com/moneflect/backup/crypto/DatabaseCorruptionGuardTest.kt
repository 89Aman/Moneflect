package com.moneflect.backup.crypto

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertFailsWith

class DatabaseCorruptionGuardTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val recoverySecret = "corruption-recovery-passphrase-7788!".toCharArray()

    @Test
    fun startupCheck_allowsWritesForHealthyAndFreshInstall() = runTest {
        val dbDir = tempFolder.newFolder("db-healthy")
        val dbFile = File(dbDir, "moneflect.db")
        val harness = FakeDatabaseHarness(dbFile)
        val guard = DatabaseCorruptionGuard(harness)

        // Fresh install (file does not exist yet)
        assertEquals(DatabaseHealthState.Healthy, guard.verifyOnStartup(dbFile))
        assertTrue(guard.writeGate.writesAllowed)
        guard.writeGate.requireWritesAllowed()

        // Valid DB
        harness.writeValidDatabase(schemaVersion = 1, payloadText = "valid-ledger")
        assertEquals(DatabaseHealthState.Healthy, guard.verifyOnStartup(dbFile))
        assertTrue(guard.writeGate.writesAllowed)
        guard.writeGate.requireWritesAllowed()
    }

    @Test
    fun corruptionDetected_haltsWritesAndRecoversCleanlyFromLastVerifiedBackup() = runTest {
        val dbDir = tempFolder.newFolder("db-corrupt")
        val backupDir = tempFolder.newFolder("backups-corrupt")
        val workDir = tempFolder.newFolder("work-corrupt")

        val dbFile = File(dbDir, "moneflect.db")
        val harness = FakeDatabaseHarness(dbFile)
        val goodPayload = "verified-financial-history-v3"
        harness.writeValidDatabase(schemaVersion = 3, payloadText = goodPayload)

        val keyManager = BackupKeyManager(InMemoryDeviceKeyStore(), testRecoverySecretKdf())
        val backupEngine = LocalBackupEngine(harness, harness, keyManager)
        val artifact = backupEngine.createLocalBackup(
            outputDir = backupDir,
            recoverySecret = recoverySecret.copyOf(),
            backupId = "bkp-last-good",
        )

        // Intentionally corrupt local DB file
        harness.corruptDatabaseFile()

        val guard = DatabaseCorruptionGuard(harness)
        val startupState = guard.verifyOnStartup(dbFile, lastVerifiedBackupId = artifact.backupId)

        assertTrue(startupState is DatabaseHealthState.Corrupted)
        val corrupted = startupState as DatabaseHealthState.Corrupted
        assertEquals(artifact.backupId, corrupted.lastVerifiedBackupId)
        assertFalse(guard.writeGate.writesAllowed)
        assertEquals(corrupted, guard.healthState.value)

        // Any attempted write must be blocked
        assertFailsWith<DatabaseCorruptedException> {
            guard.writeGate.requireWritesAllowed()
        }

        // Restore from last verified backup using recovery secret
        val restoreEngine = AtomicRestoreEngine(
            snapshotProvider = harness,
            integrityChecker = harness,
            keyManager = keyManager,
            corruptionGuard = guard,
        )
        val restoreResult = restoreEngine.restoreFromEncryptedBackup(
            encryptedFile = File(artifact.encryptedFilePath),
            expectations = RestoreExpectations(
                expectedSizeBytes = artifact.encryptedSizeBytes,
                expectedSha256Checksum = artifact.sha256Checksum,
                maxSupportedSchemaVersion = 3,
            ),
            unlockMethod = DekUnlockMethod.RecoverySecret(recoverySecret.copyOf()),
            workingDir = workDir,
        )

        assertEquals("bkp-last-good", restoreResult.backupId)
        assertEquals(goodPayload, harness.readPayloadText())
        assertTrue(harness.checkIntegrity(dbFile).isValid)

        // Guard must automatically recover and re-enable writes
        assertEquals(DatabaseHealthState.Healthy, guard.healthState.value)
        assertTrue(guard.writeGate.writesAllowed)
        guard.writeGate.requireWritesAllowed()
    }
}
