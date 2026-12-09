package com.moneflect.backup.cloud

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query

/**
 * Abstraction over Cloud Firestore storing per-user backup manifests under
 * `users/{uid}/backup_manifests/{backupId}`.
 */
interface BackupManifestStore {
    suspend fun saveManifest(userId: String, manifest: BackupManifest)

    suspend fun listManifests(userId: String): List<BackupManifest>

    suspend fun getManifest(userId: String, backupId: String): BackupManifest?

    suspend fun deleteManifest(userId: String, backupId: String)

    companion object {
        const val COLLECTION_USERS = "users"
        const val COLLECTION_BACKUP_MANIFESTS = "backup_manifests"
    }
}

class FirebaseBackupManifestStore(
    private val firestoreProvider: () -> FirebaseFirestore = { FirebaseFirestore.getInstance() },
) : BackupManifestStore {

    private fun manifestsCollection(userId: String) =
        firestoreProvider()
            .collection(BackupManifestStore.COLLECTION_USERS)
            .document(userId)
            .collection(BackupManifestStore.COLLECTION_BACKUP_MANIFESTS)

    override suspend fun saveManifest(userId: String, manifest: BackupManifest) {
        manifestsCollection(userId)
            .document(manifest.backupId)
            .set(manifest.toFirestoreMap())
            .awaitTask()
    }

    override suspend fun listManifests(userId: String): List<BackupManifest> {
        val snapshot = manifestsCollection(userId)
            .orderBy(BackupManifest.FIELD_CREATED_AT_EPOCH_MS, Query.Direction.DESCENDING)
            .get()
            .awaitTask()
        return snapshot.documents.mapNotNull { doc ->
            val data = doc.data ?: return@mapNotNull null
            BackupManifest.fromFirestoreMap(data)
        }
    }

    override suspend fun getManifest(userId: String, backupId: String): BackupManifest? {
        val doc = manifestsCollection(userId)
            .document(backupId)
            .get()
            .awaitTask()
        val data = doc.data ?: return null
        return BackupManifest.fromFirestoreMap(data)
    }

    override suspend fun deleteManifest(userId: String, backupId: String) {
        manifestsCollection(userId)
            .document(backupId)
            .delete()
            .awaitTask()
    }
}
