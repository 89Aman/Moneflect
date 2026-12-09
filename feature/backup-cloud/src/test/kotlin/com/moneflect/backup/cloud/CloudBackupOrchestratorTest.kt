package com.moneflect.backup.cloud

import com.moneflect.backup.crypto.BackupKeyManager
import com.moneflect.backup.crypto.LocalBackupEngine
import com.moneflect.backup.crypto.RecoverySecretKdf
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class CloudBackupOrchestratorTest {

    private lateinit var tempDir: File
    private lateinit var activeDb: File
    private lateinit var eventLog: MutableList<String>
    private lateinit var authProvider: FakeCloudAuthProvider
    private lateinit var blobStorage: InMemoryCloudBlobStorage
    private lateinit var manifestStore: InMemoryBackupManifestStore
    private lateinit var localBackupEngine: LocalBackupEngine
    private var currentEpochMs: Long = 1_700_000_000_000L

    private val fastKdf = RecoverySecretKdf(
        defaultMemoryKiB = 16,
        defaultIterations = 1,
        defaultParallelism = 1,
    )

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("cloud-backup-test").toFile()
        activeDb = File(tempDir, "moneflect.db").apply {
            writeText("MONEFLECT_DB_V3:ledger-data-v1")
        }
        eventLog = mutableListOf()
        authProvider = FakeCloudAuthProvider()
        blobStorage = InMemoryCloudBlobStorage(eventLog)
        manifestStore = InMemoryBackupManifestStore(eventLog)
        localBackupEngine = LocalBackupEngine(
            snapshotProvider = FakeDatabaseSnapshotProvider(activeDb, schemaVersion = 3),
            integrityChecker = FakeBackupIntegrityChecker(),
            keyManager = BackupKeyManager(
                deviceKeyStore = FakeDeviceKeyStore(),
                recoverySecretKdf = fastKdf,
            ),
            clock = { currentEpochMs },
        )
    }

    @Test
    fun `runBackup uploads verifies and writes manifest LAST`() = runTest {
        val orchestrator = CloudBackupOrchestrator(
            authProvider = authProvider,
            localBackupEngine = localBackupEngine,
            blobStorage = blobStorage,
            manifestStore = manifestStore,
        )

        val result = orchestrator.runBackup(
            workingDir = File(tempDir, "work"),
            recoverySecret = "correct-horse-battery-staple".toCharArray(),
            retentionCount = 3,
            backupId = "backup-001",
        )

        assertEquals(
            listOf(
                "upload:backup-001",
                "verify:finance-backups/uid-alice-123/history/backup-001.enc",
                "saveManifest:backup-001",
            ),
            eventLog,
        )
        assertEquals(BackupVerificationState.VERIFIED, result.manifest.verificationState)
        assertEquals(
            "finance-backups/uid-alice-123/history/backup-001.enc",
            result.manifest.objectPath,
        )
        assertTrue(result.prunedBackupIds.isEmpty())
    }

    @Test
    fun `manifest is NOT written when upload fails`() = runTest {
        blobStorage.failNextUpload = true
        val orchestrator = CloudBackupOrchestrator(
            authProvider = authProvider,
            localBackupEngine = localBackupEngine,
            blobStorage = blobStorage,
            manifestStore = manifestStore,
        )

        try {
            orchestrator.runBackup(
                workingDir = File(tempDir, "work"),
                recoverySecret = "correct-horse-battery-staple".toCharArray(),
                backupId = "backup-upload-fail",
            )
            fail("Expected upload failure")
        } catch (_: RuntimeException) {
            // Expected
        }

        assertTrue(manifestStore.listManifests("uid-alice-123").isEmpty())
        assertFalse(eventLog.any { it.startsWith("saveManifest:") })
    }

    @Test
    fun `manifest is NOT written when remote verification fails`() = runTest {
        blobStorage.failNextVerify = true
        val orchestrator = CloudBackupOrchestrator(
            authProvider = authProvider,
            localBackupEngine = localBackupEngine,
            blobStorage = blobStorage,
            manifestStore = manifestStore,
        )

        try {
            orchestrator.runBackup(
                workingDir = File(tempDir, "work"),
                recoverySecret = "correct-horse-battery-staple".toCharArray(),
                backupId = "backup-verify-fail",
            )
            fail("Expected CloudBackupVerificationException")
        } catch (_: CloudBackupVerificationException) {
            // Expected
        }

        assertTrue(manifestStore.listManifests("uid-alice-123").isEmpty())
        assertFalse(eventLog.any { it.startsWith("saveManifest:") })
    }

    @Test
    fun `rolling retention keeps configured 3 backups and prunes oldest blobs and manifests`() = runTest {
        val orchestrator = CloudBackupOrchestrator(
            authProvider = authProvider,
            localBackupEngine = localBackupEngine,
            blobStorage = blobStorage,
            manifestStore = manifestStore,
        )

        val ids = listOf("b1", "b2", "b3", "b4", "b5")
        val prunedAll = mutableListOf<String>()
        for (id in ids) {
            currentEpochMs += 60_000L
            val res = orchestrator.runBackup(
                workingDir = File(tempDir, "work"),
                recoverySecret = "correct-horse-battery-staple".toCharArray(),
                retentionCount = 3,
                backupId = id,
            )
            prunedAll.addAll(res.prunedBackupIds)
        }

        assertEquals(listOf("b1", "b2"), prunedAll)
        val remainingManifests = manifestStore.listManifests("uid-alice-123").map { it.backupId }
        assertEquals(listOf("b5", "b4", "b3"), remainingManifests)
        assertEquals(3, blobStorage.listUserBackupPaths("uid-alice-123").size)
    }

    @Test
    fun `retention never deletes the last verified backup`() = runTest {
        val orchestrator = CloudBackupOrchestrator(
            authProvider = authProvider,
            localBackupEngine = localBackupEngine,
            blobStorage = blobStorage,
            manifestStore = manifestStore,
        )

        orchestrator.runBackup(
            workingDir = File(tempDir, "work"),
            recoverySecret = "correct-horse-battery-staple".toCharArray(),
            retentionCount = 3,
            backupId = "only-backup",
        )

        val pruned = orchestrator.enforceRetention(
            userId = "uid-alice-123",
            retentionCount = 3,
            protectedBackupId = null,
        )

        assertTrue(pruned.isEmpty())
        assertEquals(1, manifestStore.listManifests("uid-alice-123").size)
        assertEquals(1, blobStorage.listUserBackupPaths("uid-alice-123").size)
    }

    @Test
    fun `manifest Firestore map round-trip preserves metadata and excludes plaintext secrets`() = runTest {
        val orchestrator = CloudBackupOrchestrator(
            authProvider = authProvider,
            localBackupEngine = localBackupEngine,
            blobStorage = blobStorage,
            manifestStore = manifestStore,
        )

        val result = orchestrator.runBackup(
            workingDir = File(tempDir, "work"),
            recoverySecret = "super-secret-recovery-phrase".toCharArray(),
            backupId = "manifest-rt",
        )

        val firestoreMap = result.manifest.toFirestoreMap()
        val serialized = firestoreMap.toString()
        assertFalse(serialized.contains("super-secret-recovery-phrase"))

        val restored = BackupManifest.fromFirestoreMap(firestoreMap)
        assertEquals(result.manifest, restored)
    }
}
