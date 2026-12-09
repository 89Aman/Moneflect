package com.moneflect.backup.cloud

import com.moneflect.backup.crypto.BackupIntegrityChecker
import com.moneflect.backup.crypto.DatabaseSnapshotInfo
import com.moneflect.backup.crypto.DatabaseSnapshotProvider
import com.moneflect.backup.crypto.DeviceKeyStore
import com.moneflect.backup.crypto.IntegrityCheckResult
import com.moneflect.backup.crypto.KeyManagementException
import com.moneflect.backup.crypto.WrappedKey
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal class FakeCloudAuthProvider(
    private var user: CloudUser? = CloudUser(uid = "uid-alice-123", email = "alice@example.com"),
) : CloudAuthProvider {
    var revokeCalledCount: Int = 0
        private set

    override fun currentUser(): CloudUser? = user

    override suspend fun disconnectAndRevoke(): Result<Unit> {
        revokeCalledCount++
        user = null
        return Result.success(Unit)
    }
}

internal class InMemoryCloudBlobStorage(
    private val eventLog: MutableList<String> = mutableListOf(),
) : CloudBlobStorage {
    val blobs: MutableMap<String, ByteArray> = linkedMapOf()
    var failNextUpload: Boolean = false
    var failNextVerify: Boolean = false
    var corruptVerifySizeDelta: Long = 0L

    override suspend fun uploadEncryptedBlob(
        userId: String,
        backupId: String,
        localFile: File,
    ): RemoteBlobMetadata {
        eventLog.add("upload:$backupId")
        if (failNextUpload) {
            failNextUpload = false
            throw RuntimeException("Simulated upload failure")
        }
        val path = CloudBlobStorage.objectPathFor(userId, backupId)
        val bytes = localFile.readBytes()
        blobs[path] = bytes
        return RemoteBlobMetadata(objectPath = path, sizeBytes = bytes.size.toLong())
    }

    override suspend fun verifyRemoteBlob(
        objectPath: String,
        expectedSizeBytes: Long,
    ): RemoteBlobMetadata? {
        eventLog.add("verify:$objectPath")
        if (failNextVerify) {
            failNextVerify = false
            return null
        }
        val bytes = blobs[objectPath] ?: return null
        val reportedSize = bytes.size.toLong() + corruptVerifySizeDelta
        if (reportedSize != expectedSizeBytes) return null
        return RemoteBlobMetadata(objectPath = objectPath, sizeBytes = reportedSize)
    }

    override suspend fun downloadEncryptedBlob(
        objectPath: String,
        destinationFile: File,
    ): Long {
        eventLog.add("download:$objectPath")
        val bytes = blobs[objectPath] ?: throw IllegalStateException("Blob not found: $objectPath")
        destinationFile.parentFile?.mkdirs()
        destinationFile.writeBytes(bytes)
        return bytes.size.toLong()
    }

    override suspend fun deleteBlob(objectPath: String) {
        eventLog.add("deleteBlob:$objectPath")
        blobs.remove(objectPath)
    }

    override suspend fun listUserBackupPaths(userId: String): List<String> {
        val prefix = CloudBlobStorage.historyPrefixFor(userId) + "/"
        return blobs.keys.filter { it.startsWith(prefix) }.sorted()
    }
}

internal class InMemoryBackupManifestStore(
    private val eventLog: MutableList<String> = mutableListOf(),
) : BackupManifestStore {
    val manifests: MutableMap<String, MutableMap<String, BackupManifest>> = linkedMapOf()

    override suspend fun saveManifest(userId: String, manifest: BackupManifest) {
        eventLog.add("saveManifest:${manifest.backupId}")
        manifests.getOrPut(userId) { linkedMapOf() }[manifest.backupId] = manifest
    }

    override suspend fun listManifests(userId: String): List<BackupManifest> {
        return manifests[userId]?.values?.sortedByDescending { it.createdAtEpochMs } ?: emptyList()
    }

    override suspend fun getManifest(userId: String, backupId: String): BackupManifest? {
        return manifests[userId]?.get(backupId)
    }

    override suspend fun deleteManifest(userId: String, backupId: String) {
        eventLog.add("deleteManifest:$backupId")
        manifests[userId]?.remove(backupId)
    }
}

internal class FakeDeviceKeyStore(
    private var keyBytes: ByteArray? = ByteArray(32).also { SecureRandom().nextBytes(it) },
) : DeviceKeyStore {

    override fun wrapDek(dek: ByteArray): WrappedKey {
        val key = keyBytes ?: throw KeyManagementException("No device key")
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        val ciphertext = cipher.doFinal(dek)
        return WrappedKey(
            ciphertextBase64 = Base64.getEncoder().encodeToString(ciphertext),
            ivBase64 = Base64.getEncoder().encodeToString(iv),
        )
    }

    override fun unwrapDek(wrappedKey: WrappedKey): ByteArray {
        val key = keyBytes ?: throw KeyManagementException("No device key")
        val iv = Base64.getDecoder().decode(wrappedKey.ivBase64)
        val ciphertext = Base64.getDecoder().decode(wrappedKey.ciphertextBase64)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }

    override fun deleteDeviceKey() {
        keyBytes = null
    }

    override fun hasDeviceKey(): Boolean = keyBytes != null
}

internal class FakeDatabaseSnapshotProvider(
    private val dbFile: File,
    var schemaVersion: Int = 3,
) : DatabaseSnapshotProvider {
    var closedCount: Int = 0
        private set
    var reopenedSchemaVersions: MutableList<Int> = mutableListOf()
        private set

    override suspend fun createConsistentSnapshot(destinationFile: File): DatabaseSnapshotInfo {
        destinationFile.parentFile?.mkdirs()
        dbFile.copyTo(destinationFile, overwrite = true)
        return DatabaseSnapshotInfo(
            snapshotFile = destinationFile,
            schemaVersion = schemaVersion,
            uncompressedSizeBytes = destinationFile.length(),
        )
    }

    override fun activeDatabaseFile(): File = dbFile

    override suspend fun closeForRestore() {
        closedCount++
    }

    override suspend fun reopenAndMigrate(restoredSchemaVersion: Int) {
        reopenedSchemaVersions.add(restoredSchemaVersion)
        schemaVersion = restoredSchemaVersion
    }
}

internal class FakeBackupIntegrityChecker(
    private val expectedMagicPrefix: String = "MONEFLECT_DB_V",
) : BackupIntegrityChecker {
    override suspend fun checkIntegrity(databaseFile: File): IntegrityCheckResult {
        if (!databaseFile.isFile) return IntegrityCheckResult(false, "missing")
        val content = databaseFile.readText(Charsets.UTF_8)
        return if (content.startsWith(expectedMagicPrefix)) {
            IntegrityCheckResult(true, "ok")
        } else {
            IntegrityCheckResult(false, "corrupted_magic")
        }
    }

    override suspend fun readSchemaVersion(databaseFile: File): Int {
        val content = databaseFile.readText(Charsets.UTF_8)
        val afterPrefix = content.removePrefix(expectedMagicPrefix)
        return afterPrefix.substringBefore(':').toInt()
    }
}
