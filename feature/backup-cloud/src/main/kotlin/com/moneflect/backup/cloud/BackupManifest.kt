package com.moneflect.backup.cloud

import com.moneflect.backup.crypto.KdfParams
import com.moneflect.backup.crypto.KeyBundleMetadata
import com.moneflect.backup.crypto.RecoveryWrappedKey
import com.moneflect.backup.crypto.WrappedKey
import kotlinx.serialization.Serializable

@Serializable
enum class BackupVerificationState {
    PENDING,
    VERIFIED,
    FAILED,
}

/**
 * Cloud Firestore metadata manifest for a single encrypted backup blob.
 *
 * Security invariant: Contains ONLY backup metadata and wrapped key parameters.
 * Plaintext financial records and plaintext recovery secrets are NEVER stored here.
 */
@Serializable
data class BackupManifest(
    val backupId: String,
    val objectPath: String,
    val createdAtEpochMs: Long,
    val schemaVersion: Int,
    val sizeBytes: Long,
    val sha256Checksum: String,
    val encryptionVersion: Int,
    val verificationState: BackupVerificationState,
    val keyBundleMetadata: KeyBundleMetadata,
) {
    fun toFirestoreMap(): Map<String, Any> = mapOf(
        FIELD_BACKUP_ID to backupId,
        FIELD_OBJECT_PATH to objectPath,
        FIELD_CREATED_AT_EPOCH_MS to createdAtEpochMs,
        FIELD_SCHEMA_VERSION to schemaVersion,
        FIELD_SIZE_BYTES to sizeBytes,
        FIELD_SHA256_CHECKSUM to sha256Checksum,
        FIELD_ENCRYPTION_VERSION to encryptionVersion,
        FIELD_VERIFICATION_STATE to verificationState.name,
        FIELD_KEY_BUNDLE_METADATA to keyBundleMetadata.toFirestoreMap(),
    )

    companion object {
        const val FIELD_BACKUP_ID = "backupId"
        const val FIELD_OBJECT_PATH = "objectPath"
        const val FIELD_CREATED_AT_EPOCH_MS = "createdAtEpochMs"
        const val FIELD_SCHEMA_VERSION = "schemaVersion"
        const val FIELD_SIZE_BYTES = "sizeBytes"
        const val FIELD_SHA256_CHECKSUM = "sha256Checksum"
        const val FIELD_ENCRYPTION_VERSION = "encryptionVersion"
        const val FIELD_VERIFICATION_STATE = "verificationState"
        const val FIELD_KEY_BUNDLE_METADATA = "keyBundleMetadata"

        @Suppress("UNCHECKED_CAST")
        fun fromFirestoreMap(map: Map<String, Any?>): BackupManifest {
            val backupId = map[FIELD_BACKUP_ID] as? String
                ?: throw IllegalArgumentException("Missing $FIELD_BACKUP_ID")
            val objectPath = map[FIELD_OBJECT_PATH] as? String
                ?: throw IllegalArgumentException("Missing $FIELD_OBJECT_PATH")
            val createdAtEpochMs = (map[FIELD_CREATED_AT_EPOCH_MS] as? Number)?.toLong()
                ?: throw IllegalArgumentException("Missing $FIELD_CREATED_AT_EPOCH_MS")
            val schemaVersion = (map[FIELD_SCHEMA_VERSION] as? Number)?.toInt()
                ?: throw IllegalArgumentException("Missing $FIELD_SCHEMA_VERSION")
            val sizeBytes = (map[FIELD_SIZE_BYTES] as? Number)?.toLong()
                ?: throw IllegalArgumentException("Missing $FIELD_SIZE_BYTES")
            val sha256Checksum = map[FIELD_SHA256_CHECKSUM] as? String
                ?: throw IllegalArgumentException("Missing $FIELD_SHA256_CHECKSUM")
            val encryptionVersion = (map[FIELD_ENCRYPTION_VERSION] as? Number)?.toInt()
                ?: throw IllegalArgumentException("Missing $FIELD_ENCRYPTION_VERSION")
            val verificationStateRaw = map[FIELD_VERIFICATION_STATE] as? String
                ?: throw IllegalArgumentException("Missing $FIELD_VERIFICATION_STATE")
            val keyBundleRaw = map[FIELD_KEY_BUNDLE_METADATA] as? Map<String, Any?>
                ?: throw IllegalArgumentException("Missing $FIELD_KEY_BUNDLE_METADATA")

            return BackupManifest(
                backupId = backupId,
                objectPath = objectPath,
                createdAtEpochMs = createdAtEpochMs,
                schemaVersion = schemaVersion,
                sizeBytes = sizeBytes,
                sha256Checksum = sha256Checksum,
                encryptionVersion = encryptionVersion,
                verificationState = BackupVerificationState.valueOf(verificationStateRaw),
                keyBundleMetadata = keyBundleMetadataFromMap(keyBundleRaw),
            )
        }
    }
}

private fun KeyBundleMetadata.toFirestoreMap(): Map<String, Any> {
    val map = mutableMapOf<String, Any>(
        "version" to version,
        "keyId" to keyId,
        "createdAtEpochMs" to createdAtEpochMs,
        "recoveryWrappedDek" to recoveryWrappedDek.toFirestoreMap(),
    )
    deviceWrappedDek?.let { map["deviceWrappedDek"] = it.toFirestoreMap() }
    return map
}

private fun RecoveryWrappedKey.toFirestoreMap(): Map<String, Any> = mapOf(
    "kdfParams" to kdfParams.toFirestoreMap(),
    "wrappedDek" to wrappedDek.toFirestoreMap(),
)

private fun KdfParams.toFirestoreMap(): Map<String, Any> = mapOf(
    "algorithm" to algorithm,
    "version" to version,
    "memoryKiB" to memoryKiB,
    "iterations" to iterations,
    "parallelism" to parallelism,
    "saltBase64" to saltBase64,
    "hashLengthBytes" to hashLengthBytes,
)

private fun WrappedKey.toFirestoreMap(): Map<String, Any> = mapOf(
    "ciphertextBase64" to ciphertextBase64,
    "ivBase64" to ivBase64,
    "keyAlias" to keyAlias,
    "version" to version,
)

@Suppress("UNCHECKED_CAST")
private fun keyBundleMetadataFromMap(map: Map<String, Any?>): KeyBundleMetadata {
    val deviceWrappedRaw = map["deviceWrappedDek"] as? Map<String, Any?>
    val recoveryWrappedRaw = map["recoveryWrappedDek"] as? Map<String, Any?>
        ?: throw IllegalArgumentException("Missing recoveryWrappedDek")
    return KeyBundleMetadata(
        version = (map["version"] as? Number)?.toInt() ?: KeyBundleMetadata.CURRENT_VERSION,
        keyId = map["keyId"] as? String ?: throw IllegalArgumentException("Missing keyId"),
        createdAtEpochMs = (map["createdAtEpochMs"] as? Number)?.toLong()
            ?: throw IllegalArgumentException("Missing createdAtEpochMs"),
        deviceWrappedDek = deviceWrappedRaw?.let { wrappedKeyFromMap(it) },
        recoveryWrappedDek = recoveryWrappedKeyFromMap(recoveryWrappedRaw),
    )
}

@Suppress("UNCHECKED_CAST")
private fun recoveryWrappedKeyFromMap(map: Map<String, Any?>): RecoveryWrappedKey {
    val kdfParamsRaw = map["kdfParams"] as? Map<String, Any?>
        ?: throw IllegalArgumentException("Missing kdfParams")
    val wrappedDekRaw = map["wrappedDek"] as? Map<String, Any?>
        ?: throw IllegalArgumentException("Missing wrappedDek")
    return RecoveryWrappedKey(
        kdfParams = kdfParamsFromMap(kdfParamsRaw),
        wrappedDek = wrappedKeyFromMap(wrappedDekRaw),
    )
}

private fun kdfParamsFromMap(map: Map<String, Any?>): KdfParams = KdfParams(
    algorithm = map["algorithm"] as? String ?: KdfParams.ALGORITHM_ARGON2ID,
    version = (map["version"] as? Number)?.toInt() ?: KdfParams.ARGON2_VERSION_13,
    memoryKiB = (map["memoryKiB"] as? Number)?.toInt() ?: KdfParams.DEFAULT_MEMORY_KIB,
    iterations = (map["iterations"] as? Number)?.toInt() ?: KdfParams.DEFAULT_ITERATIONS,
    parallelism = (map["parallelism"] as? Number)?.toInt() ?: KdfParams.DEFAULT_PARALLELISM,
    saltBase64 = map["saltBase64"] as? String ?: throw IllegalArgumentException("Missing saltBase64"),
    hashLengthBytes = (map["hashLengthBytes"] as? Number)?.toInt() ?: KdfParams.DERIVED_KEY_BYTES,
)

private fun wrappedKeyFromMap(map: Map<String, Any?>): WrappedKey = WrappedKey(
    ciphertextBase64 = map["ciphertextBase64"] as? String
        ?: throw IllegalArgumentException("Missing ciphertextBase64"),
    ivBase64 = map["ivBase64"] as? String
        ?: throw IllegalArgumentException("Missing ivBase64"),
    keyAlias = map["keyAlias"] as? String ?: WrappedKey.DEFAULT_DEVICE_KEY_ALIAS,
    version = (map["version"] as? Number)?.toInt() ?: WrappedKey.CURRENT_VERSION,
)
