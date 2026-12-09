package com.moneflect.backup.cloud

import com.moneflect.backup.crypto.DeviceKeyStore
import java.io.File

data class CloudDeletionReport(
    val deletedBlobPaths: List<String>,
    val deletedManifestIds: List<String>,
    val deviceKeyDeleted: Boolean,
    val localFilesDeletedCount: Int,
)

/**
 * Handles explicit complete local + cloud data deletion and account disconnect/revoke flows.
 *
 * Per privacy policy:
 * - [disconnectAndRevokeAccount] disconnects Google/Firebase auth without silently deleting backups.
 * - [deleteAllLocalAndCloudData] explicitly removes all remote Storage blobs, all Firestore manifests,
 *   the local Android Keystore wrapping key, local encrypted backup files, and invokes [onClearLocalData].
 */
class CloudDataDeletionManager(
    private val authProvider: CloudAuthProvider,
    private val blobStorage: CloudBlobStorage,
    private val manifestStore: BackupManifestStore,
    private val deviceKeyStore: DeviceKeyStore,
    private val localBackupDirProvider: () -> File,
    private val onClearLocalData: suspend () -> Unit = {},
    private val crashReporter: PrivacySafeCrashReporter = NoOpCrashReporter,
) {
    suspend fun deleteAllLocalAndCloudData(): CloudDeletionReport {
        val deletedBlobs = mutableListOf<String>()
        val deletedManifests = mutableListOf<String>()

        val currentUser = authProvider.currentUser()
        if (currentUser != null) {
            val uid = currentUser.uid
            val manifests = manifestStore.listManifests(uid)
            val listedPaths = blobStorage.listUserBackupPaths(uid)

            val allBlobPaths = linkedSetOf<String>()
            allBlobPaths.addAll(listedPaths)
            allBlobPaths.addAll(manifests.map { it.objectPath })

            for (path in allBlobPaths) {
                blobStorage.deleteBlob(path)
                deletedBlobs.add(path)
            }

            for (manifest in manifests) {
                manifestStore.deleteManifest(uid, manifest.backupId)
                deletedManifests.add(manifest.backupId)
            }
        }

        deviceKeyStore.deleteDeviceKey()
        val deviceKeyDeleted = !deviceKeyStore.hasDeviceKey()

        val localDir = localBackupDirProvider()
        val localFilesDeletedCount = deleteDirectoryContents(localDir)

        onClearLocalData()

        crashReporter.logEvent(
            "Cloud and local deletion completed: blobs=${deletedBlobs.size}, manifests=${deletedManifests.size}",
        )

        return CloudDeletionReport(
            deletedBlobPaths = deletedBlobs,
            deletedManifestIds = deletedManifests,
            deviceKeyDeleted = deviceKeyDeleted,
            localFilesDeletedCount = localFilesDeletedCount,
        )
    }

    suspend fun disconnectAndRevokeAccount(): Result<Unit> {
        val result = authProvider.disconnectAndRevoke()
        if (result.isFailure) {
            result.exceptionOrNull()?.let {
                crashReporter.recordNonFatal(it, "Account disconnect/revoke failed")
            }
        }
        return result
    }

    private fun deleteDirectoryContents(dir: File): Int {
        if (!dir.exists() || !dir.isDirectory) return 0
        var count = 0
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                count += deleteDirectoryContents(child)
                if (child.delete()) count++
            } else {
                if (child.delete()) count++
            }
        }
        return count
    }
}
