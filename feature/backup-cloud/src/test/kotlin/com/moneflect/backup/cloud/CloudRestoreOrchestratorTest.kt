package com.moneflect.backup.cloud

import com.moneflect.backup.crypto.AtomicRestoreEngine
import com.moneflect.backup.crypto.BackupKeyManager
import com.moneflect.backup.crypto.BackupVerificationException
import com.moneflect.backup.crypto.DekUnlockMethod
import com.moneflect.backup.crypto.LocalBackupEngine
import com.moneflect.backup.crypto.RecoverySecretKdf
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class CloudRestoreOrchestratorTest {

    private lateinit var tempDir: File
    private lateinit var activeDb: File
    private lateinit var authProvider: FakeCloudAuthProvider
    private lateinit var blobStorage: InMemoryCloudBlobStorage
    private lateinit var manifestStore: InMemoryBackupManifestStore
    private lateinit var snapshotProvider: FakeDatabaseSnapshotProvider
    private lateinit var integrityChecker: FakeBackupIntegrityChecker

    private val fastKdf = RecoverySecretKdf(
        defaultMemoryKiB = 16,
        defaultIterations = 1,
        defaultParallelism = 1,
    )

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("cloud-restore-test").toFile()
        activeDb = File(tempDir, "active.db").apply {
            writeText("MONEFLECT_DB_V3:original-ledger-snapshot")
        }
        authProvider = FakeCloudAuthProvider()
        blobStorage = InMemoryCloudBlobStorage()
        manifestStore = InMemoryBackupManifestStore()
        snapshotProvider = FakeDatabaseSnapshotProvider(activeDb, schemaVersion = 3)
        integrityChecker = FakeBackupIntegrityChecker()
    }

    @Test
    fun `restore downloads verifies and restores database using recovery secret on new device`() = runTest {
        val secret = "reinstall-recovery-secret-2026"
        val deviceKeyStore = FakeDeviceKeyStore()
        val backupEngine = LocalBackupEngine(
            snapshotProvider = snapshotProvider,
            integrityChecker = integrityChecker,
            keyManager = BackupKeyManager(deviceKeyStore, fastKdf),
        )
        val backupOrchestrator = CloudBackupOrchestrator(
            authProvider = authProvider,
            localBackupEngine = backupEngine,
            blobStorage = blobStorage,
            manifestStore = manifestStore,
        )

        val backupResult = backupOrchestrator.runBackup(
            workingDir = File(tempDir, "backup-work"),
            recoverySecret = secret.toCharArray(),
            backupId = "cloud-rt-1",
        )

        // Simulate reinstall / second device: different active DB and no device key available.
        activeDb.writeText("MONEFLECT_DB_V3:empty-new-device-db")
        val newDeviceKeyStore = FakeDeviceKeyStore(keyBytes = null)
        val restoreEngine = AtomicRestoreEngine(
            snapshotProvider = snapshotProvider,
            integrityChecker = integrityChecker,
            keyManager = BackupKeyManager(newDeviceKeyStore, fastKdf),
        )
        val restoreOrchestrator = CloudRestoreOrchestrator(
            authProvider = authProvider,
            blobStorage = blobStorage,
            manifestStore = manifestStore,
            restoreEngine = restoreEngine,
        )

        val restoreResult = restoreOrchestrator.restoreBackup(
            manifest = backupResult.manifest,
            unlockMethod = DekUnlockMethod.RecoverySecret(secret.toCharArray()),
            workingDir = File(tempDir, "restore-work"),
            maxSupportedSchemaVersion = 5,
        )

        assertEquals("cloud-rt-1", restoreResult.backupId)
        assertEquals(3, restoreResult.restoredSchemaVersion)
        assertEquals("MONEFLECT_DB_V3:original-ledger-snapshot", activeDb.readText())
    }

    @Test
    fun `tampered remote blob is rejected before touching active database`() = runTest {
        val secret = "tamper-test-recovery-secret"
        val deviceKeyStore = FakeDeviceKeyStore()
        val backupEngine = LocalBackupEngine(
            snapshotProvider = snapshotProvider,
            integrityChecker = integrityChecker,
            keyManager = BackupKeyManager(deviceKeyStore, fastKdf),
        )
        val backupOrchestrator = CloudBackupOrchestrator(
            authProvider = authProvider,
            localBackupEngine = backupEngine,
            blobStorage = blobStorage,
            manifestStore = manifestStore,
        )

        val backupResult = backupOrchestrator.runBackup(
            workingDir = File(tempDir, "backup-work"),
            recoverySecret = secret.toCharArray(),
            backupId = "cloud-tamper-1",
        )

        // Flip a byte in the stored remote blob while keeping the same length.
        val path = backupResult.manifest.objectPath
        val remoteBytes = blobStorage.blobs[path]!!.copyOf()
        remoteBytes[remoteBytes.lastIndex] = (remoteBytes.last().toInt() xor 0xFF).toByte()
        blobStorage.blobs[path] = remoteBytes

        val untouchedContent = "MONEFLECT_DB_V3:current-good-active-db"
        activeDb.writeText(untouchedContent)

        val restoreEngine = AtomicRestoreEngine(
            snapshotProvider = snapshotProvider,
            integrityChecker = integrityChecker,
            keyManager = BackupKeyManager(deviceKeyStore, fastKdf),
        )
        val restoreOrchestrator = CloudRestoreOrchestrator(
            authProvider = authProvider,
            blobStorage = blobStorage,
            manifestStore = manifestStore,
            restoreEngine = restoreEngine,
        )

        try {
            restoreOrchestrator.restoreBackup(
                manifest = backupResult.manifest,
                unlockMethod = DekUnlockMethod.DeviceKey,
                workingDir = File(tempDir, "restore-work"),
                maxSupportedSchemaVersion = 5,
            )
            fail("Expected BackupVerificationException for tampered blob")
        } catch (_: BackupVerificationException) {
            // Expected
        }

        // Active DB must remain completely untouched and never closed.
        assertEquals(untouchedContent, activeDb.readText())
        assertEquals(0, snapshotProvider.closedCount)
    }

    @Test
    fun `truncated remote blob is rejected before touching active database`() = runTest {
        val secret = "truncate-test-recovery-secret"
        val deviceKeyStore = FakeDeviceKeyStore()
        val backupEngine = LocalBackupEngine(
            snapshotProvider = snapshotProvider,
            integrityChecker = integrityChecker,
            keyManager = BackupKeyManager(deviceKeyStore, fastKdf),
        )
        val backupOrchestrator = CloudBackupOrchestrator(
            authProvider = authProvider,
            localBackupEngine = backupEngine,
            blobStorage = blobStorage,
            manifestStore = manifestStore,
        )

        val backupResult = backupOrchestrator.runBackup(
            workingDir = File(tempDir, "backup-work"),
            recoverySecret = secret.toCharArray(),
            backupId = "cloud-truncate-1",
        )

        val path = backupResult.manifest.objectPath
        val truncated = blobStorage.blobs[path]!!.copyOf(16)
        blobStorage.blobs[path] = truncated

        val untouchedContent = "MONEFLECT_DB_V3:must-stay-intact"
        activeDb.writeText(untouchedContent)

        val restoreOrchestrator = CloudRestoreOrchestrator(
            authProvider = authProvider,
            blobStorage = blobStorage,
            manifestStore = manifestStore,
            restoreEngine = AtomicRestoreEngine(
                snapshotProvider = snapshotProvider,
                integrityChecker = integrityChecker,
                keyManager = BackupKeyManager(deviceKeyStore, fastKdf),
            ),
        )

        try {
            restoreOrchestrator.restoreBackup(
                manifest = backupResult.manifest,
                unlockMethod = DekUnlockMethod.DeviceKey,
                workingDir = File(tempDir, "restore-work"),
                maxSupportedSchemaVersion = 5,
            )
            fail("Expected BackupVerificationException for truncated blob")
        } catch (_: BackupVerificationException) {
            // Expected
        }

        assertEquals(untouchedContent, activeDb.readText())
        assertEquals(0, snapshotProvider.closedCount)
    }
}
