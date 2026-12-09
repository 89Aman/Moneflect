package com.moneflect.backup.crypto

import kotlinx.serialization.Serializable

/**
 * Versioned, authenticated metadata stored in the header of every `.enc` backup file.
 *
 * The serialized header (together with the envelope framing prefix) is passed as AAD
 * (Additional Authenticated Data) to AES-256-GCM so any tampering with metadata fails decryption.
 */
@Serializable
data class BackupEnvelopeHeader(
    val formatVersion: Int = CURRENT_FORMAT_VERSION,
    val encryptionAlgorithm: String = ENCRYPTION_ALGORITHM_AES_256_GCM,
    val compressionAlgorithm: String = COMPRESSION_ALGORITHM_GZIP,
    val backupId: String,
    val schemaVersion: Int,
    val createdAtEpochMs: Long,
    val nonceBase64: String,
    val keyBundle: KeyBundleMetadata,
) {
    companion object {
        const val CURRENT_FORMAT_VERSION: Int = 1
        const val ENCRYPTION_ALGORITHM_AES_256_GCM: String = "AES-256-GCM"
        const val COMPRESSION_ALGORITHM_GZIP: String = "GZIP"
    }
}

/**
 * Parsed view of an encrypted `.enc` backup file header and its framing prefix (used as GCM AAD).
 */
data class ParsedBackupEnvelope(
    val header: BackupEnvelopeHeader,
    val aadBytes: ByteArray,
    val ciphertextOffset: Long,
    val ciphertextLength: Long,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ParsedBackupEnvelope) return false
        return header == other.header &&
            aadBytes.contentEquals(other.aadBytes) &&
            ciphertextOffset == other.ciphertextOffset &&
            ciphertextLength == other.ciphertextLength
    }

    override fun hashCode(): Int {
        var result = header.hashCode()
        result = 31 * result + aadBytes.contentHashCode()
        result = 31 * result + ciphertextOffset.hashCode()
        result = 31 * result + ciphertextLength.hashCode()
        return result
    }
}

/**
 * Metadata describing a locally created, encrypted, and checksummed `.enc` backup artifact.
 */
@Serializable
data class LocalBackupArtifact(
    val backupId: String,
    val encryptedFilePath: String,
    val createdAtEpochMs: Long,
    val schemaVersion: Int,
    val encryptedSizeBytes: Long,
    val sha256Checksum: String,
    val encryptionVersion: Int,
    val keyBundle: KeyBundleMetadata,
    val verified: Boolean = true,
)
