package com.moneflect.app.integration.part3

import com.moneflect.app.data.local.dao.BackupManifestDao
import com.moneflect.app.data.local.entity.BackupManifestEntity
import com.moneflect.app.data.local.entity.BackupVerificationStates
import com.moneflect.backup.cloud.BackupManifest
import com.moneflect.backup.cloud.BackupManifestStore
import com.moneflect.backup.cloud.CloudAuthProvider
import com.moneflect.backup.cloud.CloudBlobStorage
import com.moneflect.backup.cloud.CloudUser
import com.moneflect.backup.cloud.NoOpCrashReporter
import com.moneflect.backup.cloud.RemoteBlobMetadata
import com.moneflect.backup.crypto.BackupIntegrityChecker
import com.moneflect.backup.crypto.DatabaseSnapshotInfo
import com.moneflect.backup.crypto.DatabaseSnapshotProvider
import com.moneflect.backup.crypto.DeviceKeyStore
import com.moneflect.backup.crypto.IntegrityCheckResult
import com.moneflect.backup.crypto.KeyManagementException
import com.moneflect.backup.crypto.WrappedKey
import com.moneflect.ota.ApkInstallLaunchResult
import com.moneflect.ota.OtaDownloader
import com.moneflect.ota.OtaManifestSource
import com.moneflect.ota.OtaReleaseManifest
import com.moneflect.ota.OtaUpgradeManager
import com.moneflect.ota.OtaUpgradeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class Part3CoordinatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun encryptedBackupAndRestoreFollowsFirebaseRulePathsAndPersistsLocalManifest() = runTest {
        val dbDir = tempFolder.newFolder("db")
        val workingDir = tempFolder.newFolder("working")
        val otaDir = tempFolder.newFolder("ota")
        val activeDb = File(dbDir, "moneflect_encrypted.db").apply {
            writeBytes("encrypted-db-payload-v1".toByteArray())
        }

        val manifestDao = FakeBackupManifestDao()
        val blobStorage = InMemoryCloudBlobStorage()
        val manifestStore = InMemoryBackupManifestStore()
        val authProvider = FakeCloudAuthProvider(CloudUser(uid = "uid_test_123", email = "user@example.com"))
        val deviceKeyStore = InMemoryDeviceKeyStore()
        val snapshotProvider = FileSnapshotProvider(activeDb)

        val otaManager = OtaUpgradeManager(
            manifestSource = object : OtaManifestSource {
                override suspend fun fetchLatestManifest(): OtaReleaseManifest = OtaReleaseManifest(
                    versionCode = 2,
                    versionName = "0.2.0",
                    downloadUrl = "https://github.com/89Aman/Moneflect/releases/download/v0.2.0/app-release.apk",
                    sizeBytes = 1024L,
                    sha256Checksum = "a".repeat(64),
                    minAndroidSdk = 26,
                    releaseNotes = "Bug fixes",
                    publishedAtEpochMs = 1_750_000_000_000L,
                )
            },
            otaCacheDir = otaDir,
            currentVersionCode = 1,
            currentSdkInt = 34,
            ioDispatcher = Dispatchers.Unconfined,
        )

        val coordinator = Part3Coordinator(
            backupManifestDao = manifestDao,
            authProvider = authProvider,
            blobStorage = blobStorage,
            manifestStore = manifestStore,
            deviceKeyStore = deviceKeyStore,
            snapshotProvider = snapshotProvider,
            integrityChecker = snapshotProvider,
            workingDir = workingDir,
            otaUpgradeManager = otaManager,
            installApk = { ApkInstallLaunchResult.Launched },
            crashReporter = NoOpCrashReporter,
            ioDispatcher = Dispatchers.Unconfined,
        )

        val secret = "correct-horse-battery-staple".toCharArray()
        val backupResult = coordinator.runEncryptedBackup(secret)
        assertTrue(backupResult.isSuccess)
        val cloudResult = backupResult.getOrThrow()

        // Verify Storage & Firestore paths match firebase/storage.rules and firebase/firestore.rules
        val expectedPath = "finance-backups/uid_test_123/history/${cloudResult.manifest.backupId}.enc"
        assertEquals(expectedPath, cloudResult.manifest.objectPath)
        assertTrue(blobStorage.blobs.containsKey(expectedPath))
        assertEquals(1, manifestStore.manifests["uid_test_123"]?.size)

        // Verify local .enc artifact was cleaned up after upload
        assertFalse(File(cloudResult.localArtifact.encryptedFilePath).exists())

        // Verify Part 1 backup_manifest table recorded VERIFIED entry
        val localManifest = manifestDao.getLatestVerified()
        assertEquals(cloudResult.manifest.backupId, localManifest?.id)
        assertEquals(expectedPath, localManifest?.storagePath)
        assertEquals(BackupVerificationStates.VERIFIED, localManifest?.verificationState)

        // Mutate active DB, clear device key to force recovery-secret fallback, and restore
        activeDb.writeBytes("corrupted-or-wiped-db".toByteArray())
        deviceKeyStore.deleteDeviceKey()
        assertFalse(deviceKeyStore.hasDeviceKey())

        val restoreResult = coordinator.restoreLatestBackup(
            recoverySecret = "correct-horse-battery-staple".toCharArray(),
            backupId = cloudResult.manifest.backupId,
        )
        assertTrue(restoreResult.isSuccess)
        assertEquals("encrypted-db-payload-v1", activeDb.readText())
        assertTrue(snapshotProvider.reopened)

        // Verify OTA update check
        val otaState = coordinator.checkForOtaUpdate()
        assertTrue(otaState is OtaUpgradeState.UpdateAvailable)
        assertEquals(2, (otaState as OtaUpgradeState.UpdateAvailable).manifest.versionCode)
    }

    @Test
    fun googleSignInAndDisconnectHandleSuccessAndErrors() = runTest {
        val dbDir = tempFolder.newFolder("db_auth")
        val workingDir = tempFolder.newFolder("working_auth")
        val otaDir = tempFolder.newFolder("ota_auth")
        val activeDb = File(dbDir, "moneflect_encrypted.db").apply {
            writeBytes("db".toByteArray())
        }

        val authProvider = FakeCloudAuthProvider(user = null)
        val snapshotProvider = FileSnapshotProvider(activeDb)
        val coordinator = Part3Coordinator(
            backupManifestDao = FakeBackupManifestDao(),
            authProvider = authProvider,
            blobStorage = InMemoryCloudBlobStorage(),
            manifestStore = InMemoryBackupManifestStore(),
            deviceKeyStore = InMemoryDeviceKeyStore(),
            snapshotProvider = snapshotProvider,
            integrityChecker = snapshotProvider,
            workingDir = workingDir,
            otaUpgradeManager = OtaUpgradeManager(
                manifestSource = object : OtaManifestSource {
                    override suspend fun fetchLatestManifest(): OtaReleaseManifest = error("unused")
                },
                otaCacheDir = otaDir,
                currentVersionCode = 1,
                currentSdkInt = 34,
                ioDispatcher = Dispatchers.Unconfined,
            ),
            installApk = { ApkInstallLaunchResult.Launched },
            crashReporter = NoOpCrashReporter,
            ioDispatcher = Dispatchers.Unconfined,
        )

        authProvider.signInFailure = IllegalStateException("Invalid token")
        val failSignIn = coordinator.signInWithGoogleIdToken("bad-token")
        assertTrue(failSignIn.isFailure)
        assertFalse(coordinator.status.value.isSignedIn)
        assertEquals("Invalid token", coordinator.status.value.errorMessage)

        authProvider.signInFailure = null
        val okSignIn = coordinator.signInWithGoogleIdToken("good-token")
        assertTrue(okSignIn.isSuccess)
        assertTrue(coordinator.status.value.isSignedIn)
        assertEquals("uid_google_1", coordinator.status.value.userId)
        assertNull(coordinator.status.value.errorMessage)

        authProvider.disconnectFailure = IllegalStateException("Revoke failed")
        val failDisconnect = coordinator.disconnectCloudAccount()
        assertTrue(failDisconnect.isFailure)
        assertEquals("Revoke failed", coordinator.status.value.errorMessage)
        assertTrue(coordinator.status.value.isSignedIn)
    }

    @Test
    fun downloadAndVerifyOtaForwardsLiveProgressStates() = runTest {
        val dbDir = tempFolder.newFolder("db_ota")
        val workingDir = tempFolder.newFolder("working_ota")
        val otaDir = tempFolder.newFolder("ota_live")
        val activeDb = File(dbDir, "moneflect_encrypted.db").apply {
            writeBytes("db".toByteArray())
        }

        val apkBytes = "apk-binary-payload".toByteArray()
        val sha256 = java.security.MessageDigest.getInstance("SHA-256")
            .digest(apkBytes)
            .joinToString("") { "%02x".format(it) }
        val manifest = OtaReleaseManifest(
            versionCode = 2,
            versionName = "0.2.0",
            downloadUrl = "https://example.com/app-release.apk",
            sizeBytes = apkBytes.size.toLong(),
            sha256Checksum = sha256,
            minAndroidSdk = 26,
            releaseNotes = "Update",
            publishedAtEpochMs = 1_750_000_000_000L,
        )

        val otaManager = OtaUpgradeManager(
            manifestSource = object : OtaManifestSource {
                override suspend fun fetchLatestManifest(): OtaReleaseManifest = manifest
            },
            downloader = object : OtaDownloader {
                override suspend fun download(
                    httpsUrl: String,
                    destinationFile: File,
                    maxBytes: Long,
                    onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit,
                ): Long {
                    onProgress(4L, maxBytes)
                    yield()
                    onProgress(maxBytes, maxBytes)
                    yield()
                    destinationFile.writeBytes(apkBytes)
                    return apkBytes.size.toLong()
                }
            },
            otaCacheDir = otaDir,
            currentVersionCode = 1,
            currentSdkInt = 34,
            ioDispatcher = Dispatchers.Unconfined,
        )

        val snapshotProvider = FileSnapshotProvider(activeDb)
        val coordinator = Part3Coordinator(
            backupManifestDao = FakeBackupManifestDao(),
            authProvider = FakeCloudAuthProvider(null),
            blobStorage = InMemoryCloudBlobStorage(),
            manifestStore = InMemoryBackupManifestStore(),
            deviceKeyStore = InMemoryDeviceKeyStore(),
            snapshotProvider = snapshotProvider,
            integrityChecker = snapshotProvider,
            workingDir = workingDir,
            otaUpgradeManager = otaManager,
            installApk = { ApkInstallLaunchResult.Launched },
            crashReporter = NoOpCrashReporter,
            ioDispatcher = Dispatchers.Unconfined,
        )

        val observedStates = mutableListOf<OtaUpgradeState>()
        val collectJob = launch(Dispatchers.Unconfined) {
            coordinator.status.collect { observedStates.add(it.otaState) }
        }

        val finalState = coordinator.downloadAndVerifyOta(manifest)
        collectJob.cancel()

        assertTrue(finalState is OtaUpgradeState.ReadyToInstall)
        assertTrue(
            "Expected Downloading(>0), got $observedStates",
            observedStates.any { it is OtaUpgradeState.Downloading && it.bytesDownloaded > 0L },
        )
        assertTrue(observedStates.last() is OtaUpgradeState.ReadyToInstall)
    }
}

private class FakeBackupManifestDao : BackupManifestDao {
    private val map = LinkedHashMap<String, BackupManifestEntity>()
    private val flow = MutableStateFlow<List<BackupManifestEntity>>(emptyList())

    override suspend fun upsert(manifest: BackupManifestEntity) {
        map[manifest.id] = manifest
        flow.value = map.values.sortedByDescending { it.createdAt }
    }

    override fun observeAll(): Flow<List<BackupManifestEntity>> = flow

    override suspend fun getLatestVerified(): BackupManifestEntity? =
        map.values.filter { it.verificationState == BackupVerificationStates.VERIFIED }
            .maxByOrNull { it.createdAt }

    override suspend fun updateVerificationState(id: String, state: String, verifiedAt: Long) {
        val existing = map[id] ?: return
        upsert(existing.copy(verificationState = state, verifiedAt = verifiedAt))
    }

    override suspend fun deleteAll() {
        map.clear()
        flow.value = emptyList()
    }
}

private class FakeCloudAuthProvider(private var user: CloudUser?) : CloudAuthProvider {
    var signInFailure: Throwable? = null
    var disconnectFailure: Throwable? = null

    override fun currentUser(): CloudUser? = user

    override suspend fun signInWithGoogleIdToken(idToken: String): Result<CloudUser> {
        signInFailure?.let { return Result.failure(it) }
        val signedIn = CloudUser(uid = "uid_google_1", email = "google@example.com")
        user = signedIn
        return Result.success(signedIn)
    }

    override suspend fun disconnectAndRevoke(): Result<Unit> {
        disconnectFailure?.let { return Result.failure(it) }
        user = null
        return Result.success(Unit)
    }
}

private class InMemoryCloudBlobStorage : CloudBlobStorage {
    val blobs = LinkedHashMap<String, ByteArray>()

    override suspend fun uploadEncryptedBlob(
        userId: String,
        backupId: String,
        localFile: File,
    ): RemoteBlobMetadata {
        val path = CloudBlobStorage.objectPathFor(userId, backupId)
        val bytes = localFile.readBytes()
        blobs[path] = bytes
        return RemoteBlobMetadata(objectPath = path, sizeBytes = bytes.size.toLong())
    }

    override suspend fun verifyRemoteBlob(objectPath: String, expectedSizeBytes: Long): RemoteBlobMetadata? {
        val bytes = blobs[objectPath] ?: return null
        if (bytes.size.toLong() != expectedSizeBytes) return null
        return RemoteBlobMetadata(objectPath = objectPath, sizeBytes = bytes.size.toLong())
    }

    override suspend fun downloadEncryptedBlob(objectPath: String, destinationFile: File): Long {
        val bytes = blobs[objectPath] ?: error("Missing blob $objectPath")
        destinationFile.parentFile?.mkdirs()
        destinationFile.writeBytes(bytes)
        return bytes.size.toLong()
    }

    override suspend fun deleteBlob(objectPath: String) {
        blobs.remove(objectPath)
    }

    override suspend fun listUserBackupPaths(userId: String): List<String> {
        val prefix = CloudBlobStorage.historyPrefixFor(userId) + "/"
        return blobs.keys.filter { it.startsWith(prefix) }
    }
}

private class InMemoryBackupManifestStore : BackupManifestStore {
    val manifests = LinkedHashMap<String, LinkedHashMap<String, BackupManifest>>()

    override suspend fun saveManifest(userId: String, manifest: BackupManifest) {
        manifests.getOrPut(userId) { LinkedHashMap() }[manifest.backupId] = manifest
    }

    override suspend fun listManifests(userId: String): List<BackupManifest> =
        manifests[userId]?.values?.sortedByDescending { it.createdAtEpochMs }.orEmpty()

    override suspend fun getManifest(userId: String, backupId: String): BackupManifest? =
        manifests[userId]?.get(backupId)

    override suspend fun deleteManifest(userId: String, backupId: String) {
        manifests[userId]?.remove(backupId)
    }
}

private class InMemoryDeviceKeyStore : DeviceKeyStore {
    private var key: SecretKey? = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val rng = SecureRandom()

    override fun wrapDek(dek: ByteArray): WrappedKey {
        val k = key ?: throw KeyManagementException("No device key")
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, k, GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(dek)
        return WrappedKey(
            ciphertextBase64 = Base64.getEncoder().encodeToString(ct),
            ivBase64 = Base64.getEncoder().encodeToString(iv),
        )
    }

    override fun unwrapDek(wrappedKey: WrappedKey): ByteArray {
        val k = key ?: throw KeyManagementException("No device key")
        val iv = Base64.getDecoder().decode(wrappedKey.ivBase64)
        val ct = Base64.getDecoder().decode(wrappedKey.ciphertextBase64)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, iv))
        return cipher.doFinal(ct)
    }

    override fun deleteDeviceKey() {
        key = null
    }

    override fun hasDeviceKey(): Boolean = key != null
}

private class FileSnapshotProvider(
    private val dbFile: File,
) : DatabaseSnapshotProvider, BackupIntegrityChecker {
    var closed = false
    var reopened = false

    override suspend fun createConsistentSnapshot(destinationFile: File): DatabaseSnapshotInfo {
        destinationFile.parentFile?.mkdirs()
        Files.copy(dbFile.toPath(), destinationFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        return DatabaseSnapshotInfo(destinationFile, 1, destinationFile.length())
    }

    override fun activeDatabaseFile(): File = dbFile

    override suspend fun closeForRestore() {
        closed = true
    }

    override suspend fun reopenAndMigrate(restoredSchemaVersion: Int) {
        reopened = true
    }

    override suspend fun checkIntegrity(databaseFile: File): IntegrityCheckResult =
        IntegrityCheckResult(databaseFile.exists() && databaseFile.length() > 0L, "ok")

    override suspend fun readSchemaVersion(databaseFile: File): Int = 1
}
