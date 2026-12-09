package com.moneflect.backup.cloud

import com.moneflect.backup.crypto.BackupKeyManager
import com.moneflect.backup.crypto.LocalBackupEngine
import com.moneflect.backup.crypto.RecoverySecretKdf
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudDataDeletionManagerTest {

    private val fastKdf = RecoverySecretKdf(
        defaultMemoryKiB = 16,
        defaultIterations = 1,
        defaultParallelism = 1,
    )

    @Test
    fun `deleteAllLocalAndCloudData removes all remote blobs manifests device key and local files`() = runTest {
        val tempDir = Files.createTempDirectory("cloud-delete-test").toFile()
        val localBackupDir = File(tempDir, "local-backups")
        val activeDb = File(tempDir, "active.db").apply {
            writeText("MONEFLECT_DB_V3:records")
        }

        val authProvider = FakeCloudAuthProvider()
        val blobStorage = InMemoryCloudBlobStorage()
        val manifestStore = InMemoryBackupManifestStore()
        val deviceKeyStore = FakeDeviceKeyStore()
        val localBackupEngine = LocalBackupEngine(
            snapshotProvider = FakeDatabaseSnapshotProvider(activeDb, schemaVersion = 3),
            integrityChecker = FakeBackupIntegrityChecker(),
            keyManager = BackupKeyManager(deviceKeyStore, fastKdf),
        )
        val orchestrator = CloudBackupOrchestrator(
            authProvider = authProvider,
            localBackupEngine = localBackupEngine,
            blobStorage = blobStorage,
            manifestStore = manifestStore,
        )

        orchestrator.runBackup(localBackupDir, "delete-test-secret-123".toCharArray(), backupId = "del-1")
        orchestrator.runBackup(localBackupDir, "delete-test-secret-123".toCharArray(), backupId = "del-2")

        // Also seed an orphan blob that has no Firestore manifest.
        val orphanPath = CloudBlobStorage.objectPathFor("uid-alice-123", "orphan-blob")
        blobStorage.blobs[orphanPath] = byteArrayOf(1, 2, 3, 4)

        var localCleared = false
        val deletionManager = CloudDataDeletionManager(
            authProvider = authProvider,
            blobStorage = blobStorage,
            manifestStore = manifestStore,
            deviceKeyStore = deviceKeyStore,
            localBackupDirProvider = { localBackupDir },
            onClearLocalData = { localCleared = true },
        )

        val report = deletionManager.deleteAllLocalAndCloudData()

        assertEquals(3, report.deletedBlobPaths.size)
        assertEquals(2, report.deletedManifestIds.size)
        assertTrue(report.deviceKeyDeleted)
        assertFalse(deviceKeyStore.hasDeviceKey())
        assertTrue(blobStorage.listUserBackupPaths("uid-alice-123").isEmpty())
        assertTrue(manifestStore.listManifests("uid-alice-123").isEmpty())
        assertTrue(localBackupDir.listFiles().orEmpty().isEmpty())
        assertTrue(localCleared)
    }

    @Test
    fun `disconnectAndRevokeAccount disconnects auth without deleting existing backups`() = runTest {
        val tempDir = Files.createTempDirectory("cloud-disconnect-test").toFile()
        val authProvider = FakeCloudAuthProvider()
        val blobStorage = InMemoryCloudBlobStorage()
        val manifestStore = InMemoryBackupManifestStore()
        val deviceKeyStore = FakeDeviceKeyStore()

        val orphanPath = CloudBlobStorage.objectPathFor("uid-alice-123", "existing-backup")
        blobStorage.blobs[orphanPath] = byteArrayOf(9, 8, 7)

        val deletionManager = CloudDataDeletionManager(
            authProvider = authProvider,
            blobStorage = blobStorage,
            manifestStore = manifestStore,
            deviceKeyStore = deviceKeyStore,
            localBackupDirProvider = { tempDir },
        )

        val result = deletionManager.disconnectAndRevokeAccount()

        assertTrue(result.isSuccess)
        assertNull(authProvider.currentUser())
        assertEquals(1, authProvider.revokeCalledCount)
        assertTrue(deviceKeyStore.hasDeviceKey())
        assertEquals(1, blobStorage.blobs.size)
    }
}
