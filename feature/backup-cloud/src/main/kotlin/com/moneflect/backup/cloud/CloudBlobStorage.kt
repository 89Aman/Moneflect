package com.moneflect.backup.cloud

import android.net.Uri
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageMetadata
import java.io.File

data class RemoteBlobMetadata(
    val objectPath: String,
    val sizeBytes: Long,
    val md5Hash: String? = null,
    val updatedTimeMillis: Long = 0L,
)

/**
 * Abstraction over Firebase Cloud Storage storing encrypted .enc backup blobs ONLY
 * under `finance-backups/{uid}/history/{backupId}.enc`.
 */
interface CloudBlobStorage {
    suspend fun uploadEncryptedBlob(
        userId: String,
        backupId: String,
        localFile: File,
    ): RemoteBlobMetadata

    /**
     * Verifies that the remote object exists and matches [expectedSizeBytes].
     * Returns [RemoteBlobMetadata] when valid, or null if missing or size-mismatched.
     */
    suspend fun verifyRemoteBlob(
        objectPath: String,
        expectedSizeBytes: Long,
    ): RemoteBlobMetadata?

    suspend fun downloadEncryptedBlob(
        objectPath: String,
        destinationFile: File,
    ): Long

    suspend fun deleteBlob(objectPath: String)

    suspend fun listUserBackupPaths(userId: String): List<String>

    companion object {
        const val CONTENT_TYPE_ENCRYPTED_BACKUP = "application/octet-stream"
        private val VALID_ID_REGEX = Regex("^[a-zA-Z0-9_-]{1,128}$")

        fun objectPathFor(userId: String, backupId: String): String {
            require(userId.isNotBlank() && !userId.contains('/')) {
                "Invalid userId for backup object path."
            }
            require(VALID_ID_REGEX.matches(backupId)) {
                "Invalid backupId '$backupId': must match ^[a-zA-Z0-9_-]{1,128}$"
            }
            return "finance-backups/$userId/history/$backupId.enc"
        }

        fun historyPrefixFor(userId: String): String {
            require(userId.isNotBlank() && !userId.contains('/')) {
                "Invalid userId for backup history prefix."
            }
            return "finance-backups/$userId/history"
        }
    }
}

class FirebaseCloudBlobStorage(
    private val storageProvider: () -> FirebaseStorage = { FirebaseStorage.getInstance() },
) : CloudBlobStorage {

    override suspend fun uploadEncryptedBlob(
        userId: String,
        backupId: String,
        localFile: File,
    ): RemoteBlobMetadata {
        require(localFile.exists() && localFile.isFile && localFile.length() > 0L) {
            "Local encrypted backup file must exist and be non-empty."
        }
        val objectPath = CloudBlobStorage.objectPathFor(userId, backupId)
        val ref = storageProvider().reference.child(objectPath)
        val metadata = StorageMetadata.Builder()
            .setContentType(CloudBlobStorage.CONTENT_TYPE_ENCRYPTED_BACKUP)
            .build()
        val snapshot = ref.putFile(Uri.fromFile(localFile), metadata).awaitTask()
        val remoteMeta = snapshot.metadata
        return RemoteBlobMetadata(
            objectPath = objectPath,
            sizeBytes = remoteMeta?.sizeBytes ?: snapshot.bytesTransferred,
            md5Hash = remoteMeta?.md5Hash,
            updatedTimeMillis = remoteMeta?.updatedTimeMillis ?: 0L,
        )
    }

    override suspend fun verifyRemoteBlob(
        objectPath: String,
        expectedSizeBytes: Long,
    ): RemoteBlobMetadata? {
        val ref = storageProvider().reference.child(objectPath)
        val meta = try {
            ref.metadata.awaitTask()
        } catch (_: Exception) {
            return null
        }
        if (meta.sizeBytes != expectedSizeBytes) {
            return null
        }
        return RemoteBlobMetadata(
            objectPath = objectPath,
            sizeBytes = meta.sizeBytes,
            md5Hash = meta.md5Hash,
            updatedTimeMillis = meta.updatedTimeMillis,
        )
    }

    override suspend fun downloadEncryptedBlob(
        objectPath: String,
        destinationFile: File,
    ): Long {
        destinationFile.parentFile?.mkdirs()
        val ref = storageProvider().reference.child(objectPath)
        ref.getFile(destinationFile).awaitTask()
        return destinationFile.length()
    }

    override suspend fun deleteBlob(objectPath: String) {
        val ref = storageProvider().reference.child(objectPath)
        ref.delete().awaitTask()
    }

    override suspend fun listUserBackupPaths(userId: String): List<String> {
        val prefixRef = storageProvider().reference.child(CloudBlobStorage.historyPrefixFor(userId))
        val listResult = prefixRef.listAll().awaitTask()
        return listResult.items.map { it.path.trimStart('/') }
    }
}
