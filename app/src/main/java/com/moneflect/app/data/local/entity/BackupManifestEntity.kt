package com.moneflect.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "backup_manifest",
    indices = [
        Index(value = ["created_at"]),
        Index(value = ["verification_state"])
    ]
)
data class BackupManifestEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "schema_version")
    val schemaVersion: Int,
    @ColumnInfo(name = "backup_format_version")
    val backupFormatVersion: Int = 1,
    @ColumnInfo(name = "size_bytes")
    val sizeBytes: Long,
    @ColumnInfo(name = "checksum_sha256")
    val checksumSha256: String,
    @ColumnInfo(name = "encryption_version")
    val encryptionVersion: String = "AES-256-GCM-V1",
    @ColumnInfo(name = "storage_path")
    val storagePath: String? = null,
    @ColumnInfo(name = "verification_state")
    val verificationState: String = BackupVerificationStates.PENDING,
    @ColumnInfo(name = "verified_at")
    val verifiedAt: Long? = null
)

object BackupVerificationStates {
    const val PENDING = "PENDING"
    const val VERIFIED = "VERIFIED"
    const val FAILED = "FAILED"
}
